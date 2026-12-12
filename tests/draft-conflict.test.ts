import { describe, expect, it, vi } from 'vitest';
import {
  ProjectStorage,
  draftIfMatch,
  type ProjectStorageAdapter,
} from '../packages/editor/project-storage';
import {
  asDraftConflict,
  type DraftRemoteStore,
} from '../packages/editor/draft-remote';
import type { ApplicationSchema } from '../packages/schema/types';
import { EditorDocument } from '../packages/editor/document';
import { registry } from '../src/materials';
import { exampleApplication } from './fixtures/examples';

function memory(raw: string | null = null): ProjectStorageAdapter & { data: Map<string, string> } {
  const data = new Map<string, string>();
  if (raw !== null) data.set('dimlu.workbench.project.v1', raw);
  return {
    data,
    getItem: (key) => data.get(key) ?? null,
    setItem: (key, value) => void data.set(key, value),
  };
}
const localCache = (schema: ApplicationSchema) =>
  JSON.stringify({ storageVersion: 1, savedAt: '2026-11-29T00:00:00Z', schema });

function conflictError(detail: Record<string, unknown>) {
  return Object.assign(new Error('409'), { code: 'REVISION_CONFLICT', details: detail });
}

function remote(overrides: Partial<DraftRemoteStore> = {}): DraftRemoteStore {
  return {
    load: async () => ({ version: 1, schema: exampleApplication, documentHash: 'srv' }),
    save: async () => ({ version: 2, documentHash: 'new' }),
    import: async () => ({ version: 1, documentHash: 'loc', resolution: 'created' }),
    ...overrides,
  };
}

describe('draft remote authority + conflict handling', () => {
  it('If-Match value follows the server contract', () => {
    expect(draftIfMatch(3)).toBe('"v3"');
  });

  it('structurally extracts REVISION_CONFLICT without importing the API error class', () => {
    expect(asDraftConflict(conflictError({ serverVersion: 7, serverHash: 'h', localHash: 'l' })))
      .toMatchObject({ code: 'REVISION_CONFLICT', serverVersion: 7, serverHash: 'h', localHash: 'l' });
    expect(asDraftConflict(new Error('boom'))).toBeNull();
    expect(asDraftConflict({ code: 'NOT_FOUND' })).toBeNull();
  });

  it('hydration prefers the server draft and records its version', async () => {
    const serverSchema = structuredClone(exampleApplication);
    serverSchema.title = '服务端权威';
    const store = memory(localCache(exampleApplication));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load: async () => ({ version: 4, schema: serverSchema, documentHash: 'srv4' }) }),
    });
    const ok = await p.hydrateFromRemote('idem-1');
    expect(ok).toBe(true);
    expect(p.getSnapshot().document.getSnapshot().plan.schema.title).toBe('服务端权威');
    expect(p.getSnapshot().remote).toMatchObject({ status: 'saved', version: 4, documentHash: 'srv4' });
    p.stop();
  });

  it('first upload imports local cache with created resolution', async () => {
    const store = memory(localCache(exampleApplication));
    const importSpy = async () => ({ version: 1, documentHash: 'loc', resolution: 'created' as const });
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load: async () => null, import: importSpy }),
    });
    expect(await p.hydrateFromRemote('idem-stable')).toBe(true);
    expect(p.getSnapshot().remote).toMatchObject({ status: 'saved', version: 1, documentHash: 'loc' });
    p.stop();
  });

  it('409 import conflict is recorded, never auto-overwrites the server', async () => {
    const store = memory(localCache(exampleApplication));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({
        load: async () => null,
        import: async () => {
          throw conflictError({ serverVersion: 9, serverHash: 'srv-hash', localHash: 'local-hash' });
        },
      }),
    });
    expect(await p.hydrateFromRemote('idem-stable')).toBe(false);
    const snap = p.getSnapshot();
    expect(snap.remote.status).toBe('conflict');
    expect(snap.remote.conflict).toMatchObject({
      serverVersion: 9,
      serverHash: 'srv-hash',
      localHash: 'local-hash',
    });
    // 服务端文档未被本地改动覆盖：仍保持 fallback，内存与缓存原样。
    expect(store.data.get('dimlu.workbench.project.v1')).toContain('schema');
    p.stop();
  });

  it('saveRemote uses If-Match and surfaces version conflict without overwriting', async () => {
    const store = memory();
    let seenIfMatch = '';
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({
        save: async (_appId, _schema, ifMatch) => {
          seenIfMatch = ifMatch;
          throw conflictError({ currentVersion: 5 });
        },
      }),
    });
    await p.hydrateFromRemote('idem-1'); // version = 1
    expect(await p.saveRemote()).toBe(false);
    expect(seenIfMatch).toBe('"v1"');
    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(p.getSnapshot().remote.conflict?.currentVersion).toBe(5);
    p.stop();
  });

  it('resolveRemoteConflict keep-server rebinds the server version', async () => {
    const store = memory(localCache(exampleApplication));
    let loadCount = 0;
    const serverSchema = structuredClone(exampleApplication);
    serverSchema.title = '服务端保留版';
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({
        load: async () => {
          loadCount += 1;
          // 首次 404 触发导入冲突；第二次返回服务端草稿供 keep-server 重绑。
          return loadCount === 1 ? null : { version: 8, schema: serverSchema, documentHash: 'h' };
        },
        import: async () => {
          throw conflictError({ serverVersion: 8, serverHash: 'h', localHash: 'l' });
        },
      }),
    });
    await p.hydrateFromRemote('idem-1');
    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(await p.resolveRemoteConflict('keep-server')).toBe(true);
    expect(p.getSnapshot().remote.status).toBe('saved');
    expect(p.getSnapshot().remote.version).toBe(8);
    expect(p.getSnapshot().document.getSnapshot().plan.schema.title).toBe('服务端保留版');
    p.stop();
  });

  it('promptImport stops at import-pending instead of auto-uploading', async () => {
    const store = memory(localCache(exampleApplication));
    const importSpy = vi.fn(async () => ({ version: 1, documentHash: 'loc', resolution: 'created' as const }));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load: async () => null, import: importSpy }),
    });
    expect(await p.hydrateFromRemote('idem-1', { promptImport: true })).toBe(false);
    expect(p.getSnapshot().remote.status).toBe('import-pending');
    expect(importSpy).not.toHaveBeenCalled();
    p.stop();
  });

  it('confirmImport uploads local cache and clears import-pending', async () => {
    const store = memory(localCache(exampleApplication));
    const importSpy = vi.fn(async () => ({ version: 2, documentHash: 'h', resolution: 'created' as const }));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load: async () => null, import: importSpy }),
    });
    await p.hydrateFromRemote('idem-1', { promptImport: true });
    expect(await p.confirmImport('idem-1')).toBe(true);
    expect(importSpy).toHaveBeenCalledTimes(1);
    expect(p.getSnapshot().remote.status).toBe('saved');
    expect(p.getSnapshot().remote.version).toBe(2);
    p.stop();
  });

  it('confirmImport conflict surfaces the same three-choice state', async () => {
    const store = memory(localCache(exampleApplication));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({
        load: async () => null,
        import: async () => {
          throw conflictError({ serverVersion: 4, serverHash: 'srv', localHash: 'loc' });
        },
      }),
    });
    await p.hydrateFromRemote('idem-1', { promptImport: true });
    expect(await p.confirmImport('idem-1')).toBe(false);
    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(p.getSnapshot().remote.conflict).toMatchObject({ serverVersion: 4 });
    p.stop();
  });

  it('skipImport writes a tombstone and clears import-pending', () => {
    const store = memory(localCache(exampleApplication));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load: async () => null }),
    });
    p.skipImport();
    expect(store.data.get('dimlu.workbench.imported.v1:demo')).toBeTruthy();
    expect(p.getSnapshot().remote.status).toBe('idle');
  });

  it('explicit save retry after skip reopens import confirmation without uploading or claiming saved', async () => {
    const store = memory(localCache(exampleApplication));
    const load = vi.fn(async () => null);
    const importSpy = vi.fn(async () => ({ version: 1, documentHash: 'loc', resolution: 'created' as const }));
    const saveSpy = vi.fn(async () => ({ version: 2, documentHash: 'saved' }));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ load, import: importSpy, save: saveSpy }),
    });
    await p.hydrateFromRemote('idem-first', { promptImport: true });
    expect(p.getSnapshot().remote.status).toBe('import-pending');
    p.skipImport();
    expect(p.getSnapshot().remote.status).toBe('idle');

    expect(await p.hydrateFromRemote('idem-retry', { retryImport: true })).toBe(false);
    expect(load).toHaveBeenCalledTimes(2);
    expect(p.getSnapshot().remote.status).toBe('import-pending');
    expect(p.getSnapshot().remote.version).toBeNull();
    expect(importSpy).not.toHaveBeenCalled();
    expect(saveSpy).not.toHaveBeenCalled();
    expect(p.isRemoteDraftPublishable()).toBe(false);
    p.stop();
  });

  it('explicit save retry with a different server schema conflicts without replacing local edits', async () => {
    const local = structuredClone(exampleApplication);
    local.title = '用户本地编辑';
    const store = memory(localCache(local));
    const serverSchema = structuredClone(exampleApplication);
    serverSchema.title = '服务器现有草稿';
    const load = vi.fn(async () => ({ version: 6, schema: serverSchema, documentHash: 'server-hash' }));
    const importSpy = vi.fn(async () => ({ version: 7, documentHash: 'imported', resolution: 'created' as const }));
    const saveSpy = vi.fn(async () => ({ version: 7, documentHash: 'saved' }));
    const p = new ProjectStorage(store, registry, local, {
      appId: 'demo',
      remote: remote({ load, import: importSpy, save: saveSpy }),
    });
    p.start();
    const before = p.getSnapshot().document.getSnapshot().plan.schema;
    await p.hydrateFromRemote('idem-retry', { retryImport: true });

    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(p.getSnapshot().remote.conflict).toMatchObject({ serverVersion: 6, serverHash: 'server-hash' });
    expect(p.getSnapshot().document.getSnapshot().plan.schema).toBe(before);
    expect(p.getSnapshot().document.getSnapshot().plan.schema.title).toBe('用户本地编辑');
    expect(importSpy).not.toHaveBeenCalled();
    expect(saveSpy).not.toHaveBeenCalled();
    expect(p.isRemoteDraftPublishable()).toBe(false);
    p.stop();
  });

  it('stale save response keeps newer local edits dirty and unpublishable', async () => {
    const store = memory(localCache(exampleApplication));
    let resolveSave!: (value: { version: number; documentHash: string }) => void;
    const save = vi.fn(
      () => new Promise<{ version: number; documentHash: string }>((resolve) => { resolveSave = resolve; }),
    );
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ save }),
    });
    await p.hydrateFromRemote('idem-1');
    p.start();
    const first = p.saveRemote();
    const next = structuredClone(exampleApplication);
    next.title = '本地较新编辑';
    p.getSnapshot().document.replace(next);
    resolveSave({ version: 2, documentHash: 'old-hash' });
    expect(await first).toBe(false);
    expect(p.getSnapshot().remote.status).toBe('saving');
    expect(p.getSnapshot().document.getSnapshot().plan.schema.title).toBe('本地较新编辑');
    expect(p.isRemoteDraftPublishable()).toBe(false);
    p.stop();
  });

  it('conflict lock survives local edits and flush until explicit resolution', async () => {
    const store = memory(localCache(exampleApplication));
    const p = new ProjectStorage(store, registry, exampleApplication, {
      appId: 'demo',
      remote: remote({ save: async () => { throw conflictError({ currentVersion: 5 }); } }),
    });
    await p.hydrateFromRemote('idem-1');
    expect(await p.saveRemote()).toBe(false);
    const before = p.getSnapshot().remote.conflict;
    p.start();
    const next = structuredClone(exampleApplication);
    next.title = '冲突后的本地编辑';
    p.getSnapshot().document.replace(next);
    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(p.getSnapshot().remote.conflict).toEqual(before);
    expect(p.flush()).toBe(true);
    expect(p.getSnapshot().remote.status).toBe('conflict');
    expect(p.getSnapshot().remote.conflict).toEqual(before);
    expect(p.isRemoteDraftPublishable()).toBe(false);
    p.stop();
  });

  it('no remote configured keeps the synchronous localStorage path untouched', () => {
    const store = memory();
    const p = new ProjectStorage(store, registry, exampleApplication);
    expect(p.getSnapshot().remote.status).toBe('off');
    p.start();
    const doc = p.getSnapshot().document;
    expect(doc).toBeInstanceOf(EditorDocument);
    p.stop();
  });
});
