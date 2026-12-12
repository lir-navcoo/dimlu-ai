import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { webcrypto } from 'node:crypto';
import { ApiClient } from '../src/api/client';
import { createAppApi } from '../src/api/app';
import {
  createDirectoryMigrationPorts,
  directoryRemoteEnabled,
  pendingDirectoryMigrationCount,
  runDirectoryMigration,
} from '../src/api/directory-remote';
import { canonicalJson, sha256Hex } from '../src/api/draft-remote';
import { AppIdentityStore } from '../src/api/app-identity';
import {
  ACTIVE_APP_PREFERENCE_KEY,
  deriveAppKey,
  DIRECTORY_MIGRATION_TOMBSTONE_PREFIX,
} from '../packages/editor/directory-migration';
import {
  ApplicationDirectory,
  applicationProjectStorageKey,
} from '../packages/editor/application-directory';
import type { ProjectStorageAdapter } from '../packages/editor/project-storage';
import { purchaseManagementExample } from '../src/purchase-management-example';
import { registry } from '../src/materials';

const ok = (data: unknown, requestId = 'srv-1') =>
  new Response(JSON.stringify({ code: 0, data, message: '', requestId }), { status: 200 });
const fail = (code: string, data: unknown, status: number) =>
  new Response(JSON.stringify({ code, data, message: '操作失败', requestId: 'srv-err' }), { status });

const SERVER_APP_ID = '11111111-2222-4333-8444-555555555555';

function memoryStorage(seed: Record<string, string> = {}) {
  const data = new Map(Object.entries(seed));
  const adapter: ProjectStorageAdapter = {
    getItem: (key) => data.get(key) ?? null,
    setItem: (key, value) => void data.set(key, value),
  };
  return { adapter, data };
}

interface LoggedRequest {
  method: string;
  url: string;
  body: unknown;
  headers: Record<string, string>;
}

function makeFetchMock(options: { existingApp?: boolean } = {}) {
  const calls: LoggedRequest[] = [];
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = init?.method ?? 'GET';
    const headers = (init?.headers ?? {}) as Record<string, string>;
    const body = init?.body ? (JSON.parse(String(init.body)) as unknown) : undefined;
    calls.push({ method, url, body, headers });
    if (method === 'GET' && /\/apps\?/.test(url))
      return ok({
        items: options.existingApp
          ? [
              {
                appId: SERVER_APP_ID,
                appKey: new URLSearchParams(url.split('?')[1]).get('appKey'),
                title: '服务端已有',
                status: 'active',
                pageCount: 0,
                version: 1,
                createdAt: '2026-12-12T00:00:00Z',
                updatedAt: '2026-12-12T00:00:00Z',
              },
            ]
          : [],
        total: options.existingApp ? 1 : 0,
        page: 1,
        limit: 20,
        hasMore: false,
      });
    if (method === 'GET' && url.endsWith('/apps'))
      return ok({ items: [], total: 0, page: 1, limit: 20, hasMore: false });
    if (method === 'POST' && url.endsWith('/apps')) {
      const input = body as { appKey: string; title: string };
      return ok({ appId: SERVER_APP_ID, appKey: input.appKey, title: input.title }, 'srv-create');
    }
    if (method === 'GET' && /\/apps\/[^/]+\/draft$/.test(url))
      return fail('NOT_FOUND', {}, 404);
    if (method === 'PATCH' && /\/apps\/[^/]+$/.test(url)) {
      const input = body as { title: string };
      return ok(
        { appId: url.split('/apps/')[1], appKey: 'patched-key', title: input.title, status: 'active', version: 5 },
        'srv-patch',
      );
    }
    if (method === 'DELETE' && /\/apps\/[^/]+$/.test(url))
      return ok({ appId: url.split('/apps/')[1] }, 'srv-delete');
    if (method === 'POST' && /\/draft\/import$/.test(url)) {
      const input = body as { localHash: string };
      return ok({ version: 1, documentHash: input.localHash, resolution: 'created' }, 'srv-import');
    }
    return fail('INTERNAL_ERROR', {}, 500);
  });
  return { fetchMock, calls };
}

function makeDirectory(adapter: ProjectStorageAdapter) {
  return new ApplicationDirectory(adapter, registry, purchaseManagementExample);
}

beforeEach(() => {
  // jsdom 环境没有 WebCrypto；用 Node webcrypto 提供 crypto.subtle（sha256Hex）。
  vi.stubGlobal('crypto', webcrypto);
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});

describe('directory remote assembly (P2-SPEC §5/§6)', () => {
  it('migrates a local entry end-to-end: create identity, import draft, write tombstone', async () => {
    const { adapter, data } = memoryStorage();
    const directory = makeDirectory(adapter);
    const identityStore = new AppIdentityStore(adapter);
    const { fetchMock, calls } = makeFetchMock();
    const client = new ApiClient({ fetch: fetchMock });
    const localId = directory.getStorageIds()[0]!;
    const summary = await runDirectoryMigration(directory, { client, identityStore, adapter });
    expect(summary).toMatchObject({ total: 1, migrated: 1, skipped: 0, conflicted: 0, failed: 0 });
    // S1 探测 → S1 创建 → S3 导入，顺序与请求形状符合契约。
    expect(calls.map((call) => `${call.method} ${call.url}`)).toEqual([
      `GET /api/v1/apps?appKey=${encodeURIComponent(purchaseManagementExample.id)}`,
      'POST /api/v1/apps',
      `GET /api/v1/apps/${SERVER_APP_ID}/draft`,
      `POST /api/v1/apps/${SERVER_APP_ID}/draft/import`,
    ]);
    expect(calls[1]!.body).toMatchObject({
      appKey: purchaseManagementExample.id,
      title: purchaseManagementExample.title,
    });
    expect(calls[3]!.headers['Idempotency-Key']).toBe(
      `import-${await sha256Hex(canonicalJson(purchaseManagementExample))}`,
    );
    expect(calls[3]!.body).toHaveProperty('schema');
    // 身份采用：appKey→UUID 映射写入 AppIdentityStore。
    const identities = JSON.parse(data.get('dimlu.workbench.app-identities.v1')!) as unknown[];
    expect(identities[0]).toMatchObject({ appKey: purchaseManagementExample.id, appId: SERVER_APP_ID });
    // S6：per-entry tombstone；本地目录与项目 key 字节未动。
    const tombstone = JSON.parse(
      data.get(`${DIRECTORY_MIGRATION_TOMBSTONE_PREFIX}${encodeURIComponent(localId)}`)!,
    ) as Record<string, string>;
    expect(tombstone).toMatchObject({ appKey: purchaseManagementExample.id, appId: SERVER_APP_ID });
    expect(data.get(applicationProjectStorageKey(localId))).toBeTruthy();
    expect(data.get('dimlu.workbench.applications.v1')).toBeTruthy();
    // §6.2：全部完成后折叠 activeAppId 初值（服务端 UUID）。
    expect(JSON.parse(data.get(ACTIVE_APP_PREFERENCE_KEY)!).activeAppId).toBe(SERVER_APP_ID);
  });

  it('re-entry skips tombstoned entries with zero server calls', async () => {
    const { adapter } = memoryStorage();
    const directory = makeDirectory(adapter);
    const identityStore = new AppIdentityStore(adapter);
    const { fetchMock, calls } = makeFetchMock();
    const client = new ApiClient({ fetch: fetchMock });
    await runDirectoryMigration(directory, { client, identityStore, adapter });
    const callsAfterFirstRun = calls.length;
    expect(callsAfterFirstRun).toBeGreaterThan(0);
    await runDirectoryMigration(directory, { client, identityStore, adapter });
    expect(calls.length).toBe(callsAfterFirstRun);
    expect(pendingDirectoryMigrationCount(directory, adapter)).toBe(0);
  });

  it('S1 hit adopts the server identity without POST /apps', async () => {
    const { adapter, data } = memoryStorage();
    const directory = makeDirectory(adapter);
    const identityStore = new AppIdentityStore(adapter);
    const { fetchMock, calls } = makeFetchMock({ existingApp: true });
    const client = new ApiClient({ fetch: fetchMock });
    const summary = await runDirectoryMigration(directory, { client, identityStore, adapter });
    expect(summary).toMatchObject({ migrated: 1 });
    expect(calls.filter((call) => call.method === 'POST' && call.url.endsWith('/apps'))).toHaveLength(0);
    const identities = JSON.parse(data.get('dimlu.workbench.app-identities.v1')!) as Array<Record<string, string>>;
    expect(identities[0]).toMatchObject({ appKey: purchaseManagementExample.id, appId: SERVER_APP_ID });
  });

  it('server failure keeps the entry local and retries safely (no tombstone, no local writes)', async () => {
    const { adapter, data } = memoryStorage();
    const directory = makeDirectory(adapter);
    const identityStore = new AppIdentityStore(adapter);
    const localId = directory.getStorageIds()[0]!;
    const projectBytes = data.get(applicationProjectStorageKey(localId));
    const fetchMock = vi.fn(async () => fail('INTERNAL_ERROR', {}, 500));
    const client = new ApiClient({ fetch: fetchMock });
    const summary = await runDirectoryMigration(directory, { client, identityStore, adapter });
    expect(summary).toMatchObject({ migrated: 0, failed: 1 });
    expect(data.get(`${DIRECTORY_MIGRATION_TOMBSTONE_PREFIX}${encodeURIComponent(localId)}`)).toBeUndefined();
    expect(data.get(applicationProjectStorageKey(localId))).toBe(projectBytes);
    expect(data.get('dimlu.workbench.app-identities.v1')).toBeUndefined();
  });

  it('S2 derives deterministic app-<sha256 8hex> for legacy dirty schema ids', async () => {
    const expected = `app-${(await sha256Hex('遗留 应用 01')).slice(0, 8)}`;
    expect(await deriveAppKey('遗留 应用 01', sha256Hex)).toBe(expected);
  });

  it('AC-P2-19 (§5.6 方案A): dirty-id entry migrates via in-memory rewrite, re-enters, never sends the raw id', async () => {
    const dirtyId = '遗留 脏 id 测试!';
    const dirtySchema = {
      schemaVersion: '0.1.0',
      id: dirtyId,
      title: '遗留脏 ID 应用',
      entryPageId: 'home',
      dependencies: { components: {}, actions: {} },
      pages: [{ id: 'home', title: '首页', state: [], children: [] }],
    };
    const appKey = `app-${(await sha256Hex(dirtyId)).slice(0, 8)}`;
    // 直接以遗留字节播种：脏 id 条目本地编译（ajv shape）必然失败，只能走原始字节兜底。
    const { adapter, data } = memoryStorage({
      [applicationProjectStorageKey('legacy-dirty')]: JSON.stringify({
        storageVersion: 1,
        savedAt: '2026-01-01T00:00:00Z',
        schema: dirtySchema,
      }),
      'dimlu.workbench.applications.v1': JSON.stringify({
        directoryVersion: 1,
        activeAppId: 'legacy-dirty',
        appIds: ['legacy-dirty'],
      }),
    });
    const directory = new ApplicationDirectory(adapter, registry, purchaseManagementExample);
    const identityStore = new AppIdentityStore(adapter);
    const { fetchMock, calls } = makeFetchMock();
    const client = new ApiClient({ fetch: fetchMock });
    const summary = await runDirectoryMigration(directory, { client, identityStore, adapter });
    // 迁移成功、无永久 failed。
    expect(summary).toMatchObject({ total: 1, migrated: 1, failed: 0 });
    // 脏 id 原文不跨 API 边界：URL 与任何请求体都不含原文。
    for (const call of calls) {
      expect(call.url).not.toContain(encodeURIComponent(dirtyId));
      expect(JSON.stringify(call.body ?? {})).not.toContain(dirtyId);
    }
    // S2 派生 appKey 与 POST /apps 身份、import 文档 schema.id 三者同值。
    expect(calls[0]!.url).toBe(`/api/v1/apps?appKey=${appKey}`);
    expect(calls[1]!.body).toMatchObject({ appKey });
    const importCall = calls[3]!;
    expect(importCall.url).toBe(`/api/v1/apps/${SERVER_APP_ID}/draft/import`);
    expect((importCall.body as { schema: { id: string } }).schema.id).toBe(appKey);
    // 幂等键基于规范化后 schema 的 canonical hash。
    const normalized = { ...dirtySchema, id: appKey };
    expect(importCall.headers['Idempotency-Key']).toBe(`import-${await sha256Hex(canonicalJson(normalized))}`);
    // 仅重写顶层 id：页面内容原样。
    expect((importCall.body as { schema: { pages: unknown } }).schema.pages).toEqual(
      dirtySchema.pages,
    );
    // 本地原始字节未动；tombstone appKey ≡ 规范化 schema.id。
    expect(JSON.parse(data.get(applicationProjectStorageKey('legacy-dirty'))!).schema.id).toBe(dirtyId);
    const tombstone = JSON.parse(
      data.get(`${DIRECTORY_MIGRATION_TOMBSTONE_PREFIX}${encodeURIComponent('legacy-dirty')}`)!,
    ) as { appKey: string };
    expect(tombstone.appKey).toBe(appKey);
    // 可重入：第二次运行零服务端调用。
    const callsAfterFirstRun = calls.length;
    await runDirectoryMigration(directory, { client, identityStore, adapter });
    expect(calls.length).toBe(callsAfterFirstRun);
  });

  it('exposes the directoryRemote switch (off by default, VITE flag turns it on)', () => {
    expect(directoryRemoteEnabled()).toBe(false);
    vi.stubEnv('VITE_DIMLU_DIRECTORY_REMOTE', '1');
    expect(directoryRemoteEnabled()).toBe(true);
    vi.stubEnv('VITE_DIMLU_DIRECTORY_REMOTE', 'true');
    expect(directoryRemoteEnabled()).toBe(true);
    vi.stubEnv('VITE_DIMLU_DIRECTORY_REMOTE', '0');
    expect(directoryRemoteEnabled()).toBe(false);
  });
});

describe('app API client (P2-SPEC §3.2 #12–14)', () => {
  it('GET /apps passes pagination and appKey filter, never clamps client-side', async () => {
    const { fetchMock, calls } = makeFetchMock();
    const api = createAppApi(new ApiClient({ fetch: fetchMock }));
    await api.list({ page: 2, limit: 50, appKey: 'my app' });
    expect(calls[0]!.url).toBe('/api/v1/apps?page=2&limit=50&appKey=my+app');
    await api.list();
    expect(calls[1]!.url).toBe('/api/v1/apps');
  });

  it('PATCH /apps/{id} sends title with either If-Match header or expectedVersion body', async () => {
    const { fetchMock, calls } = makeFetchMock();
    const api = createAppApi(new ApiClient({ fetch: fetchMock }));
    await api.rename(SERVER_APP_ID, { title: '新名称', expectedVersion: 4 });
    expect(calls[0]).toMatchObject({ method: 'PATCH', url: `/api/v1/apps/${SERVER_APP_ID}` });
    expect(calls[0]!.body).toEqual({ title: '新名称', expectedVersion: 4 });
    await api.rename(SERVER_APP_ID, { title: '另一名称' }, '"v7"');
    expect(calls[1]!.body).toEqual({ title: '另一名称' });
    expect(calls[1]!.headers['If-Match']).toBe('"v7"');
  });

  it('DELETE /apps/{id} issues a soft-delete request against the UUID path', async () => {
    const { fetchMock, calls } = makeFetchMock();
    const api = createAppApi(new ApiClient({ fetch: fetchMock }));
    await api.remove(SERVER_APP_ID);
    expect(calls[0]).toMatchObject({ method: 'DELETE', url: `/api/v1/apps/${SERVER_APP_ID}` });
  });

  it('PATCH 409 REVISION_CONFLICT surfaces currentVersion without overwriting', async () => {
    const fetchMock = vi.fn(async () => fail('REVISION_CONFLICT', { currentVersion: 9 }, 409));
    const api = createAppApi(new ApiClient({ fetch: fetchMock }));
    await expect(api.rename(SERVER_APP_ID, { title: 'x', expectedVersion: 1 })).rejects.toMatchObject({
      code: 'REVISION_CONFLICT',
      details: { currentVersion: 9 },
    });
  });
});

describe('assembly ports binding', () => {
  it('localSchemaFor falls back to null instead of throwing for unknown entries', async () => {
    const { adapter } = memoryStorage();
    const directory = makeDirectory(adapter);
    const { fetchMock } = makeFetchMock();
    const ports = createDirectoryMigrationPorts(directory, {
      client: new ApiClient({ fetch: fetchMock }),
      identityStore: new AppIdentityStore(adapter),
      adapter,
    });
    expect(ports.localSchemaFor('ghost')).toBeNull();
    expect(ports.localSchemaFor(directory.activeAppId)).not.toBeNull();
    expect(await ports.hashSchema(purchaseManagementExample)).toBe(
      await sha256Hex(canonicalJson(purchaseManagementExample)),
    );
  });
});
