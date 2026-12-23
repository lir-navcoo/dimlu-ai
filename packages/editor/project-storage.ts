/**
 * project-storage 聚合入口（拆分设计见 docs/refactors/project-storage-split.md §3）。
 * 所有调用方（含 2 处 vi.mock 按 specifier 拦截的透明旁证）必须从本模块导入，
 * 不得绕过 barrel 直接引用深层模块。公开导出面与拆分前逐名一致。
 */
export {
  asDraftConflict,
  type ConflictChoice,
  type DraftConflictState,
  type DraftImportInput,
  type DraftImportOutcome,
  type DraftRemoteDocument,
  type DraftRemoteSave,
  type DraftRemoteStore,
  type RemoteDraftState,
} from './draft-remote';
export {
  PROJECT_STORAGE_KEY,
  draftIfMatch,
  emptyApplicationSchema,
  type ProjectStorageAdapter,
  type ProjectStorageSnapshot,
  type SavedProject,
} from './project-storage-types';
export { browserProjectStorage, restoreProjectDocument } from './project-storage-legacy';
export { ProjectStorage } from './project-storage-remote';
