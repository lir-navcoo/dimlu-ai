import { describe, expect, it, vi } from 'vitest';
import { createPublishWorkflow } from '../src/api/publish';
import type { ProjectStorage } from '../packages/editor/project-storage';
import type { ReleaseApi } from '../src/api/release';
import { ApiClientError } from '../src/api/client';

function project(publishable: boolean, version: number | null = 3) {
  return {
    isRemoteDraftPublishable: () => publishable,
    getSnapshot: () => ({ remote: { version, documentHash: version ? 'hash' : null } }),
  } as unknown as ProjectStorage;
}

describe('publish workflow', () => {
  it('creates revision, release with fresh idempotency key, then CAS activates pointer', async () => {
    const calls: string[] = [];
    const api = {
      createRevision: vi.fn(async (appId: string, version: number) => { calls.push(`revision:${appId}:${version}`); return { data: { revisionId: 'rev-1' } }; }),
      createRelease: vi.fn(async (_appId: string, input: { revisionId: string; idempotencyKey: string }) => { calls.push(`release:${input.revisionId}:${input.idempotencyKey}`); return { data: { releaseId: 'rel-1', releaseNo: 4 } }; }),
      getPointer: vi.fn(async () => { calls.push('pointer:get'); return { data: { version: 3 } }; }),
      setPointer: vi.fn(async (_appId: string, input: { releaseId: string; expectedVersion: number }) => { calls.push(`pointer:set:${input.releaseId}:${input.expectedVersion}`); return { data: { releaseId: input.releaseId, releaseNo: 4, version: 4, activatedAt: 'now' } }; }),
    } as unknown as ReleaseApi;
    const result = await createPublishWorkflow(api, () => 'new-key')(project(true), 'uuid-1');
    expect(result.pointer.version).toBe(4);
    expect(calls).toEqual(['revision:uuid-1:3', 'release:rev-1:new-key', 'pointer:get', 'pointer:set:rel-1:3']);
  });

  it('does not activate a release if the draft changes during creation', async () => {
    let publishable = true;
    const store = project(true) as ProjectStorage & { isRemoteDraftPublishable: () => boolean };
    store.isRemoteDraftPublishable = () => publishable;
    const api = {
      createRevision: vi.fn(async () => ({ data: { revisionId: 'rev-1' } })),
      createRelease: vi.fn(async () => { publishable = false; return { data: { releaseId: 'rel-1', releaseNo: 1 } }; }),
      getPointer: vi.fn(),
      setPointer: vi.fn(),
    } as unknown as ReleaseApi;
    await expect(createPublishWorkflow(api, () => 'key')(store, 'uuid-1')).rejects.toThrow('草稿发生变化');
    expect(api.setPointer).not.toHaveBeenCalled();
  });

  it('blocks publish unless the remote draft is confirmed current', async () => {
    const api = {} as ReleaseApi;
    await expect(createPublishWorkflow(api)(project(false), 'uuid-1')).rejects.toThrow('发布已阻止');
  });

  it('does not treat pointer 409 as a missing pointer or retry', async () => {
    const api = {
      createRevision: vi.fn(async () => ({ data: { revisionId: 'rev-1' } })),
      createRelease: vi.fn(async () => ({ data: { releaseId: 'rel-1', releaseNo: 1 } })),
      getPointer: vi.fn(async () => ({ data: { version: 4 } })),
      setPointer: vi.fn(async () => { throw new ApiClientError('REVISION_CONFLICT', 409, 'pointer conflict', 'req'); }),
    } as unknown as ReleaseApi;
    await expect(createPublishWorkflow(api, () => 'key')(project(true), 'uuid-1')).rejects.toThrow('Pointer 已被其他发布更新');
    expect(api.setPointer).toHaveBeenCalledTimes(1);
  });

  it('does not retry pointer activation after an ambiguous network result', async () => {
    const api = {
      createRevision: vi.fn(async () => ({ data: { revisionId: 'rev-1' } })),
      createRelease: vi.fn(async () => ({ data: { releaseId: 'rel-1', releaseNo: 1 } })),
      getPointer: vi.fn(async () => ({ data: { version: 4 } })),
      setPointer: vi.fn(async () => { throw new ApiClientError('INTERNAL_ERROR', 0, 'timeout', 'req', null, 'timeout'); }),
    } as unknown as ReleaseApi;
    await expect(createPublishWorkflow(api, () => 'key')(project(true), 'uuid-1')).rejects.toThrow('激活结果未知');
    expect(api.setPointer).toHaveBeenCalledTimes(1);
  });

  it('uses expected version 1 when pointer does not exist', async () => {
    const api = {
      createRevision: vi.fn(async () => ({ data: { revisionId: 'rev-1' } })),
      createRelease: vi.fn(async () => ({ data: { releaseId: 'rel-1', releaseNo: 1 } })),
      getPointer: vi.fn(async () => { throw new ApiClientError('NOT_FOUND', 404, 'missing', 'req'); }),
      setPointer: vi.fn(async (_appId: string, input: { expectedVersion: number }) => ({ data: { releaseId: 'rel-1', releaseNo: 1, version: input.expectedVersion, activatedAt: 'now' } })),
    } as unknown as ReleaseApi;
    const result = await createPublishWorkflow(api, () => 'key')(project(true, 1), 'uuid-1');
    expect(result.pointer.version).toBe(1);
    expect(api.setPointer).toHaveBeenCalledWith('uuid-1', { releaseId: 'rel-1', expectedVersion: 1 });
  });
});
