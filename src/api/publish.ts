import type { ProjectStorage } from '../../packages/editor/project-storage';
import type { ReleaseApi, PointerState } from './release';
import { ApiClientError } from './client';

export interface PublishResult {
  releaseId: string;
  releaseNo: number;
  pointer: PointerState;
}

export function createPublishWorkflow(api: ReleaseApi, makeId: () => string = () => crypto.randomUUID()) {
  return async (project: ProjectStorage, appId: string): Promise<PublishResult> => {
    if (!project.isRemoteDraftPublishable())
      throw new Error('当前草稿尚未确认保存到服务端，或存在冲突/错误；发布已阻止。');
    const initialRemote = project.getSnapshot().remote;
    const version = initialRemote.version;
    const documentHash = initialRemote.documentHash;
    if (!version || !documentHash) throw new Error('服务端草稿版本不可用，发布已阻止。');

    const revision = await api.createRevision(appId, version);
    const release = await api.createRelease(appId, {
      revisionId: revision.data.revisionId,
      idempotencyKey: makeId(),
    });

    const currentRemote = project.getSnapshot().remote;
    if (
      !project.isRemoteDraftPublishable() ||
      currentRemote.version !== version ||
      currentRemote.documentHash !== documentHash
    )
      throw new Error('发布过程中草稿发生变化，Release 未激活；请确认最新草稿已保存后重试。');

    let expectedVersion = 1;
    try {
      const pointer = await api.getPointer(appId);
      expectedVersion = pointer.data.version;
    } catch (error) {
      if (!(error instanceof ApiClientError) || error.httpStatus !== 404 || error.code !== 'NOT_FOUND')
        throw error;
    }
    let activated: Awaited<ReturnType<ReleaseApi['setPointer']>>;
    try {
      activated = await api.setPointer(appId, {
        releaseId: release.data.releaseId,
        expectedVersion,
      });
    } catch (error) {
      if (error instanceof ApiClientError && error.code === 'REVISION_CONFLICT')
        throw new Error('Pointer 已被其他发布更新；本次 Release 未激活。请重新加载后再次发布。', { cause: error });
      if (error instanceof ApiClientError && (error.kind === 'network' || error.kind === 'timeout'))
        throw new Error('Pointer 激活结果未知，未自动重试或更换 Release 幂等键。请先检查当前工作台版本，再决定是否重试。', { cause: error });
      throw error;
    }
    return {
      releaseId: release.data.releaseId,
      releaseNo: release.data.releaseNo,
      pointer: activated.data,
    };
  };
}
