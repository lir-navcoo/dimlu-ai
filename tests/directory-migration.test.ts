import { describe, expect, it } from 'vitest';
import {
  ACTIVE_APP_PREFERENCE_KEY,
  deriveAppKey,
  migrateApplicationDirectory,
  migrateDirectoryEntry,
  pendingMigrationLocalIds,
  type DirectoryMigrationPorts,
  type RemoteAppRef,
} from '../packages/editor/directory-migration';
import type { ApplicationSchema } from '../packages/schema/types';

interface FakeDraft {
  version: number;
  schema: ApplicationSchema;
  documentHash: string;
}
interface FakeApp {
  appId: string;
  appKey: string;
  title: string;
  draft: FakeDraft | null;
}

function schema(id = 'demo-app', title = '演示应用'): ApplicationSchema {
  return {
    schemaVersion: '0.1.0',
    id,
    title,
    entryPageId: 'home',
    dependencies: { components: {}, actions: {} },
    pages: [{ id: 'home', title: '首页', state: [], children: [] }],
  };
}

function makePorts(
  apps: FakeApp[],
  local: Map<string, ApplicationSchema>,
  overrides: Partial<DirectoryMigrationPorts> = {},
) {
  const storage = new Map<string, string>();
  const calls = {
    find: 0,
    create: 0,
    import: 0,
    save: 0,
    remember: [] as { appKey: string; appId: string; title?: string }[],
    imported: [] as { appId: string; input: { idempotencyKey: string; schema: ApplicationSchema } }[],
  };
  // 确定性伪 sha256（hex 输出，模拟真实派生键形状）；hashSchema 保持 JSON 直串便于断言。
  const hashText = async (text: string) => {
    let digest = 0x811c9dc5;
    for (const character of text) {
      digest ^= character.codePointAt(0)!;
      digest = Math.imul(digest, 0x01000193) >>> 0;
    }
    return digest.toString(16).padStart(8, '0').repeat(2);
  };
  const hashSchema = async (input: ApplicationSchema) => `sch-${JSON.stringify(input)}`;
  const ports: DirectoryMigrationPorts = {
    async findAppByKey(appKey) {
      calls.find++;
      const app = apps.find((candidate) => candidate.appKey === appKey);
      const ref: RemoteAppRef | null = app
        ? { appId: app.appId, appKey: app.appKey, title: app.title }
        : null;
      return ref;
    },
    async createApp(input) {
      calls.create++;
      const app: FakeApp = {
        appId: `11111111-2222-4333-8${apps.length}44-55555555555${apps.length}`,
        appKey: input.appKey,
        title: input.title,
        draft: null,
      };
      apps.push(app);
      return { appId: app.appId, appKey: app.appKey, title: app.title };
    },
    async loadDraft(appId) {
      return apps.find((app) => app.appId === appId)?.draft ?? null;
    },
    async importDraft(appId, input) {
      calls.import++;
      calls.imported.push({ appId, input });
      const app = apps.find((candidate) => candidate.appId === appId);
      if (!app) throw new Error('目标应用不存在');
      const documentHash = await hashSchema(input.schema);
      app.draft = { version: 1, schema: input.schema, documentHash };
      return { version: 1, documentHash, resolution: 'created' as const };
    },
    async saveDraft(appId, inputSchema, ifMatch) {
      calls.save++;
      const app = apps.find((candidate) => candidate.appId === appId);
      if (!app || !app.draft) throw new Error('服务端没有可覆盖的草稿');
      if (ifMatch !== `"v${app.draft.version}"`) throw Object.assign(new Error('冲突'), {
        code: 'REVISION_CONFLICT',
      });
      app.draft = { version: app.draft.version + 1, schema: inputSchema, documentHash: await hashSchema(inputSchema) };
      return { version: app.draft.version, documentHash: app.draft.documentHash };
    },
    rememberIdentity(identity) {
      calls.remember.push({ ...identity });
    },
    hashSchema,
    hashText,
    localSchemaFor(localId) {
      return local.get(localId) ?? null;
    },
    readTombstone(localId) {
      const raw = storage.get(`tomb:${localId}`);
      return raw ? (JSON.parse(raw) as { appKey: string; appId: string; importedAt: string }) : null;
    },
    writeTombstone(localId, tombstone) {
      storage.set(`tomb:${localId}`, JSON.stringify(tombstone));
    },
    importIdempotencyKey(localId, normalizedHash) {
      return `idem-${localId}-${normalizedHash}`;
    },
    writeActivePreference(appId) {
      storage.set(ACTIVE_APP_PREFERENCE_KEY, JSON.stringify({ activeAppId: appId }));
    },
    now: () => '2026-12-12T00:00:00Z',
    ...overrides,
  };
  return { ports, storage, calls, hashSchema, hashText };
}

describe('directory migration (P2-SPEC §5.2 S1–S7)', () => {
  it('S2 derives appKey: clean id passes through, dirty id uses deterministic sha256 prefix', async () => {
    expect(await deriveAppKey('purchase-management', async () => 'x')).toBe('purchase-management');
    const derived = await deriveAppKey('遗留 应用 01', async (text) => `hash-${text.replace(/\s/g, '')}`);
    expect(derived).toBe('app-hash-遗留应');
    expect(await deriveAppKey('遗留 应用 01', async (text) => `hash-${text.replace(/\s/g, '')}`)).toBe(derived);
  });

  it('AC-P2-19 (§5.6 方案A): dirty-id entry normalizes schema.id in memory, migrates, re-enters', async () => {
    const dirty = schema('本地 脏 id 测试!');
    const local = new Map([['local-dirty', dirty]]);
    const { ports, calls, storage, hashSchema, hashText } = makePorts([], local);
    const outcome = await migrateDirectoryEntry('local-dirty', ports);
    const appKey = await deriveAppKey(dirty.id, hashText);
    // 迁移成功，无永久 failed 态。
    expect(outcome).toMatchObject({ status: 'imported', appKey });
    // 原脏 id 不跨 API 边界：import 文档 schema.id 已规范化为 appKey。
    const imported = calls.imported[0]!;
    expect(imported.input.schema.id).toBe(appKey);
    expect(imported.input.schema.id).not.toBe(dirty.id);
    // 仅重写顶层 schema.id：pages 等内容原样（同引用）。
    expect(imported.input.schema.pages).toBe(dirty.pages);
    expect(imported.input.schema.title).toBe(dirty.title);
    // 幂等键基于规范化后 schema 的 canonical hash。
    expect(imported.input.idempotencyKey).toBe(
      `idem-local-dirty-${await hashSchema({ ...dirty, id: appKey })}`,
    );
    // 本地原字节零写入：原 schema 对象未被改写。
    expect(dirty.id).toBe('本地 脏 id 测试!');
    // 同源不变式：tombstone appKey ≡ 服务端 schema.id。
    const tombstone = JSON.parse(storage.get('tomb:local-dirty')!) as { appKey: string };
    expect(tombstone.appKey).toBe(appKey);
    // 可重入：tombstone 命中即跳过，零服务端调用。
    const reentry = await migrateDirectoryEntry('local-dirty', ports);
    expect(reentry.status).toBe('skipped');
    expect(calls.find).toBe(1);
    expect(calls.import).toBe(1);
  });

  it('§5.6 S5 re-migration: dirty-id entry re-normalizes to the same hash and converges to noop', async () => {
    const dirty = schema('遗留 应用 01');
    const local = new Map([['local-dirty', dirty]]);
    const apps: FakeApp[] = [];
    const { ports, calls, hashSchema, hashText } = makePorts(apps, local);
    const appKey = await deriveAppKey(dirty.id, hashText);
    const normalized = { ...dirty, id: appKey };
    // 另一设备已用规范化文档导入（服务端草稿 hash = 规范化 canonical hash）。
    apps.push({
      appId: '11111111-2222-4333-8444-555555555560',
      appKey,
      title: dirty.title,
      draft: { version: 4, schema: normalized, documentHash: await hashSchema(normalized) },
    });
    const outcome = await migrateDirectoryEntry('local-dirty', ports);
    expect(outcome.status).toBe('imported'); // S4 noop 收敛
    expect(calls.import).toBe(0);
    expect(calls.save).toBe(0);
  });

  it('S1 miss → POST create → import → tombstone; identity remembered; no local writes', async () => {
    const local = new Map([['local-1', schema('purchase-management')]]);
    const { ports, storage, calls } = makePorts([], local);
    const outcome = await migrateDirectoryEntry('local-1', ports);
    expect(outcome.status).toBe('imported');
    expect(outcome.detail).toBe('created');
    expect(calls.create).toBe(1);
    expect(calls.import).toBe(1);
    expect(calls.remember).toEqual([
      { appKey: 'purchase-management', appId: outcome.appId, title: '演示应用' },
    ]);
    const tombstones = [...storage.entries()].filter(([key]) => key.startsWith('tomb:'));
    expect(tombstones).toHaveLength(1);
    expect(JSON.parse(tombstones[0]![1])).toMatchObject({
      appKey: 'purchase-management',
      appId: outcome.appId,
    });
  });

  it('S1 hit adopts the existing app and skips create (another device migrated already)', async () => {
    const local = new Map([['local-1', schema('purchase-management')]]);
    const existing: FakeApp = {
      appId: '11111111-2222-4333-8444-555555555551',
      appKey: 'purchase-management',
      title: '已有应用',
      draft: null,
    };
    const { ports, calls } = makePorts([existing], local);
    const outcome = await migrateDirectoryEntry('local-1', ports);
    expect(outcome.status).toBe('imported');
    expect(outcome.detail).toBe('adopted');
    expect(calls.create).toBe(0);
    expect(calls.remember).toEqual([
      { appKey: 'purchase-management', appId: existing.appId, title: '已有应用' },
    ]);
    expect(calls.import).toBe(1);
  });

  it('S1 duplicate create self-heals by re-probing and adopting the raced identity', async () => {
    const local = new Map([['local-1', schema('purchase-management')]]);
    const existing: FakeApp = {
      appId: '11111111-2222-4333-8444-555555555552',
      appKey: 'purchase-manaage',
      title: '并发已建',
      draft: null,
    };
    let findCalls = 0;
    const { ports, calls } = makePorts([existing], local, {
      async findAppByKey(appKey) {
        findCalls++;
        // 第一次探测当作未命中（并发窗口），duplicate 后回探测命中。
        return findCalls === 1
          ? null
          : { appId: existing.appId, appKey: appKey, title: existing.title };
      },
      async createApp(input) {
        calls.create++;
        throw Object.assign(new Error('应用标识已存在'), { code: 'VALIDATION_FAILED' });
      },
    });
    const outcome = await migrateDirectoryEntry('local-1', ports);
    expect(outcome.status).toBe('imported');
    expect(outcome.detail).toBe('adopted');
    expect(outcome.appId).toBe(existing.appId);
    expect(calls.import).toBe(1);
  });

  it('S4 identical server draft hash finishes as noop tombstone without importing', async () => {
    const localSchema = schema('purchase-management');
    const documentHash = `sch-${JSON.stringify(localSchema)}`;
    const local = new Map([['local-1', localSchema]]);
    const apps: FakeApp[] = [
      {
        appId: '11111111-2222-4333-8444-555555555553',
        appKey: 'purchase-management',
        title: '演示应用',
        draft: { version: 3, schema: localSchema, documentHash },
      },
    ];
    const { ports, calls } = makePorts(apps, local);
    const outcome = await migrateDirectoryEntry('local-1', ports);
    expect(outcome.status).toBe('imported');
    expect(calls.import).toBe(0);
    expect(calls.save).toBe(0);
  });

  it('S5 hash mismatch defers without tombstone and never overwrites the server draft', async () => {
    const local = new Map([['local-1', schema('purchase-management')]]);
    const apps: FakeApp[] = [
      {
        appId: '11111111-2222-4333-8444-555555555554',
        appKey: 'purchase-management',
        title: '演示应用',
        draft: { version: 9, schema: schema('purchase-management', '服务端改过'), documentHash: 'srv' },
      },
    ];
    const { ports, calls, storage } = makePorts(apps, local);
    const outcome = await migrateDirectoryEntry('local-1', ports);
    expect(outcome.status).toBe('conflict');
    expect(storage.size).toBe(0);
    expect(calls.import).toBe(0);
    expect(calls.save).toBe(0);
    expect(apps[0]!.draft!.schema.title).toBe('服务端改过');
  });

  it('S5 three-choice: use-local overwrites with If-Match then tombstones', async () => {
    const localSchema = schema('purchase-management');
    const local = new Map([['local-1', localSchema]]);
    const apps: FakeApp[] = [
      {
        appId: '11111111-2222-4333-8444-555555555555',
        appKey: 'purchase-management',
        title: '演示应用',
        draft: { version: 7, schema: schema('purchase-management', '服务端改过'), documentHash: 'srv' },
      },
    ];
    const { ports, calls } = makePorts(apps, local);
    const outcome = await migrateDirectoryEntry('local-1', ports, {
      resolveConflict: async () => 'use-local',
    });
    expect(outcome).toMatchObject({ status: 'imported', detail: 'use-local' });
    expect(calls.save).toBe(1);
    expect(apps[0]!.draft!.version).toBe(8);
    expect(apps[0]!.draft!.schema).toBe(localSchema);
  });

  it('S5 three-choice: keep-server adopts server authority and tombstones without writes', async () => {
    const local = new Map([['local-1', schema('purchase-management')]]);
    const apps: FakeApp[] = [
      {
        appId: '11111111-2222-4333-8444-555555555556',
        appKey: 'purchase-management',
        title: '演示应用',
        draft: { version: 2, schema: schema('purchase-management', '服务端权威'), documentHash: 'srv' },
      },
    ];
    const { ports, calls } = makePorts(apps, local);
    const outcome = await migrateDirectoryEntry('local-1', ports, {
      resolveConflict: async () => 'keep-server',
    });
    expect(outcome).toMatchObject({ status: 'imported', detail: 'keep-server' });
    expect(calls.save).toBe(0);
    expect(calls.import).toBe(0);
  });

  it('re-entry skips tombstoned entries without any server calls', async () => {
    const local = new Map([['local-1', schema('a')], ['local-2', schema('b')]]);
    const { ports, calls, storage } = makePorts([], local);
    storage.set(
      'tomb:local-1',
      JSON.stringify({ appKey: 'a', appId: '11111111-2222-4333-8444-555555555557', importedAt: 'earlier' }),
    );
    const summary = await migrateApplicationDirectory(['local-1', 'local-2'], ports);
    expect(summary.skipped).toBe(1);
    expect(summary.migrated).toBe(1);
    expect(calls.find).toBe(1);
    expect(calls.create).toBe(1);
  });

  it('S7 failure isolates entries: earlier tombstones survive, later entries still migrate', async () => {
    const local = new Map([
      ['local-1', schema('app-one')],
      ['local-2', schema('app-two')],
      ['local-3', schema('app-three')],
    ]);
    const { ports, calls, storage } = makePorts([], local, {
      async findAppByKey(appKey) {
        if (appKey === 'app-two') throw new Error('网络不可达');
        return null;
      },
    });
    const summary = await migrateApplicationDirectory(['local-1', 'local-2', 'local-3'], ports);
    expect(summary.migrated).toBe(2);
    expect(summary.failed).toBe(1);
    expect(summary.outcomes[1]).toMatchObject({ localId: 'local-2', status: 'failed', error: '网络不可达' });
    expect(storage.has('tomb:local-1')).toBe(true);
    expect(storage.has('tomb:local-2')).toBe(false);
    expect(storage.has('tomb:local-3')).toBe(true);
    expect(calls.create).toBe(2);
  });

  it('missing local project data fails the entry without touching the server', async () => {
    const { ports, calls, storage } = makePorts([], new Map());
    const outcome = await migrateDirectoryEntry('ghost', ports);
    expect(outcome).toMatchObject({ localId: 'ghost', status: 'failed' });
    expect(calls.find).toBe(0);
    expect(storage.size).toBe(0);
  });

  it('§6.2 folds activeAppId preference only after every entry is migrated', async () => {
    const local = new Map([
      ['local-1', schema('app-one')],
      ['local-2', schema('app-two')],
    ]);
    const complete = makePorts([], local);
    await migrateApplicationDirectory(['local-1', 'local-2'], complete.ports, {
      activeLocalId: 'local-2',
    });
    const tomb = JSON.parse(complete.storage.get('tomb:local-2')!) as { appId: string };
    expect(JSON.parse(complete.storage.get(ACTIVE_APP_PREFERENCE_KEY)!).activeAppId).toBe(tomb.appId);
    const blocked = makePorts([], local);
    await migrateApplicationDirectory(['local-1'], blocked.ports, {
      activeLocalId: 'local-2',
    });
    // 只迁了 1/2 条 → 未折叠偏好。
    expect(blocked.storage.has(ACTIVE_APP_PREFERENCE_KEY)).toBe(false);
  });

  it('pendingMigrationLocalIds lists only entries without tombstones', () => {
    const { ports } = makePorts([], new Map());
    const localIds = ['a', 'b'];
    const done = { appKey: 'a', appId: 'x', importedAt: 't' };
    expect(pendingMigrationLocalIds(localIds, () => null)).toEqual(['a', 'b']);
    expect(pendingMigrationLocalIds(localIds, (id) => (id === 'a' ? done : null))).toEqual(['b']);
  });
});
