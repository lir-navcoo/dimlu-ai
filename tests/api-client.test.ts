import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ApiClient,
  ApiClientError,
  versionFromETag,
} from '../src/api/client';
import {
  createDraftApi,
  draftIfMatch,
  conflictDetail,
  resolveImportConflict,
} from '../src/api/draft';
import { createReleaseApi } from '../src/api/release';
import type { ApplicationSchema } from '../packages/schema/types';

const ok = (data: unknown, requestId = 'srv-1', init?: ResponseInit) =>
  new Response(
    JSON.stringify({ code: 0, data, message: '', requestId }),
    { status: 200, ...init },
  );
const fail = (code: string, data: unknown, requestId = 'srv-err', status = 409) =>
  new Response(JSON.stringify({ code, data, message: '操作失败', requestId }), { status });

afterEach(() => vi.unstubAllGlobals());

function schema(id = 'demo'): ApplicationSchema {
  return {
    schemaVersion: '0.1.0',
    id,
    title: '演示',
    entryPageId: 'home',
    dependencies: { components: {}, actions: {} },
    pages: [{ id: 'home', title: '首页', state: [], children: [] }],
  };
}

describe('ApiClient envelope + errors', () => {
  it('unwraps {code,data,message,requestId} and passes requestId through', async () => {
    const fetchMock = vi.fn(async () => ok({ version: 2 }, 'srv-ok', { headers: { etag: '"v2"' } }));
    vi.stubGlobal('fetch', fetchMock);
    const client = new ApiClient({ fetch: fetchMock });
    const result = await client.request<{ version: number }>('/apps/demo/draft', {
      requestId: 'client-1',
    });
    expect(result.data.version).toBe(2);
    expect(result.requestId).toBe('srv-ok');
    expect(result.etag).toBe('"v2"');
    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect((init.headers as Record<string, string>)['X-Request-Id']).toBe('client-1');
  });

  it.each([
    ['VALIDATION_FAILED', 422],
    ['REVISION_CONFLICT', 409],
    ['NOT_FOUND', 404],
    ['STORAGE_UNSUPPORTED', 503],
  ])('normalizes %s into ApiClientError', async (code, status) => {
    const fetchMock = vi.fn(async () => fail(code, { currentVersion: 3 }, 'srv-x', status));
    vi.stubGlobal('fetch', fetchMock);
    const client = new ApiClient({ fetch: fetchMock });
    await expect(client.request('/x')).rejects.toMatchObject({
      code,
      httpStatus: status,
      requestId: 'srv-x',
      kind: 'api',
    });
  });

  it('normalizes malformed JSON and network failures to INTERNAL_ERROR', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('not-json', { status: 200 })),
    );
    await expect(new ApiClient().request('/x')).rejects.toMatchObject({
      code: 'INTERNAL_ERROR',
      kind: 'malformed',
    });
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new Error('ECONNRESET'))));
    await expect(new ApiClient().request('/x')).rejects.toMatchObject({
      code: 'INTERNAL_ERROR',
      kind: 'network',
    });
  });

  it('aborts on timeout and reports timeout kind', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(
        (_url: unknown, init?: RequestInit) =>
          new Promise<Response>((_resolve, reject) => {
            init?.signal?.addEventListener('abort', () =>
              reject(new DOMException('Aborted', 'AbortError')),
            );
          }),
      ),
    );
    const client = new ApiClient({ timeoutMs: 5 });
    const error = await client.request('/x').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiClientError);
    expect((error as ApiClientError).kind).toBe('timeout');
  });

  it('parses ETag version', () => {
    expect(versionFromETag('"v3"')).toBe(3);
    expect(versionFromETag('v11')).toBe(11);
    expect(versionFromETag(null)).toBeNull();
  });
});

describe('Draft api', () => {
  it('PUT sends If-Match and body {schema}', async () => {
    const fetchMock = vi.fn(async () => ok({ version: 3, documentHash: 'h', updatedAt: 't' }));
    vi.stubGlobal('fetch', fetchMock);
    await createDraftApi(new ApiClient({ fetch: fetchMock })).put('demo', {
      schema: schema(),
      ifMatch: draftIfMatch(2),
    });
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/v1/apps/demo/draft');
    expect((init.headers as Record<string, string>)['If-Match']).toBe('"v2"');
    expect(JSON.parse(String(init.body))).toEqual({ schema: schema() });
  });

  it('surfaces REVISION_CONFLICT detail and refuses auto-overwrite', async () => {
    const detail = { serverVersion: 7, serverHash: 'srv', localHash: 'loc' };
    const fetchMock = vi.fn(async () => fail('REVISION_CONFLICT', detail));
    vi.stubGlobal('fetch', fetchMock);
    const api = createDraftApi(new ApiClient({ fetch: fetchMock }));
    const error = await api.put('demo', { schema: schema(), ifMatch: '"v1"' }).catch((e) => e);
    expect(conflictDetail(error)).toEqual(detail);
    // 三选一：用本地覆盖必须显式带服务端版本，保持乐观锁，不静默覆盖。
    expect(resolveImportConflict('use-local', detail)).toEqual({
      kind: 'reput',
      ifMatch: '"v7"',
      serverVersion: 7,
    });
    expect(resolveImportConflict('keep-server', detail)).toEqual({ kind: 'tombstone' });
    expect(resolveImportConflict('new-app', detail)).toEqual({ kind: 'new-app' });
    expect(() => resolveImportConflict('use-local', {})).toThrow(/版本号/);
  });

  it('import result created|noop and Idempotency-Key header', async () => {
    const fetchMock = vi.fn(async () => ok({ version: 1, documentHash: 'h', resolution: 'noop' }));
    vi.stubGlobal('fetch', fetchMock);
    const result = await createDraftApi(new ApiClient({ fetch: fetchMock })).import('demo', {
      idempotencyKey: 'idem-1',
      savedAt: '2026-11-29T00:00:00Z',
      schema: schema(),
      localHash: 'loc',
    });
    expect(result.data.resolution).toBe('noop');
    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect((init.headers as Record<string, string>)['Idempotency-Key']).toBe('idem-1');
  });
});

// AC-15：前端解析链必须按 Pointer → Release → bundle 顺序执行并核对 schemaHash。
describe('AC-15 Release api chain', () => {
  it('chains pointer → release → bundle and checks schemaHash', async () => {
    const pointer = { releaseId: 'r1', releaseNo: 1, version: 1, activatedAt: 't' };
    const bundle = {
      bundleVersion: 1,
      irFormat: 'application-schema@0.1',
      ir: schema(),
      schemaHash: 'hash-1',
      compilerVersion: 'structural-0.1.0',
      diagnosticsDigest: 'd',
      diagnostics: [],
      capabilities: [],
      signature: 'sig',
    };
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith('/pointer')) return ok(pointer);
      if (url.endsWith('/releases/1')) return ok({ ...pointer, schemaHash: 'hash-1' });
      if (url.endsWith('/releases/1/bundle')) return ok({ bundle });
      throw new Error(`unexpected url ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);
    const published = await createReleaseApi(new ApiClient({ fetch: fetchMock })).resolvePublished(
      'demo',
    );
    expect(published.pointer.releaseNo).toBe(1);
    expect(published.bundle.ir.id).toBe('demo');
  });

  // AC-15：schemaHash 不一致必须拒绝后续渲染。
  it('rejects a bundle whose schemaHash does not match the release', async () => {
    const pointer = { releaseId: 'r1', releaseNo: 1, version: 1, activatedAt: 't' };
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith('/pointer')) return ok(pointer);
      if (url.endsWith('/releases/1')) return ok({ ...pointer, schemaHash: 'expected' });
      return ok({ bundle: { schemaHash: 'actual', ir: schema() } });
    });
    vi.stubGlobal('fetch', fetchMock);
    await expect(
      createReleaseApi(new ApiClient({ fetch: fetchMock })).resolvePublished('demo'),
    ).rejects.toThrow(/不一致/);
  });
});
