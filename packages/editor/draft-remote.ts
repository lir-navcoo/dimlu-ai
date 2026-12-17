import type { ApplicationSchema } from '../schema/types';

/**
 * 服务端草稿端口（P1-SPEC §4.2 #3/#4/#11）。由 src/api 侧适配实现；
 * 领域层只依赖该端口，不 import fetch/ApiClient，保持 packages → src 无反向依赖。
 */
export interface DraftRemoteDocument {
  version: number;
  schema: ApplicationSchema;
  documentHash: string;
}
export interface DraftRemoteSave {
  version: number;
  documentHash: string;
}
export interface DraftImportInput {
  idempotencyKey: string;
  savedAt: string;
  schema: ApplicationSchema;
}
export interface DraftImportOutcome {
  version: number;
  documentHash: string;
  resolution: 'created' | 'noop';
}

export interface DraftRemoteStore {
  /** GET /draft；null 表示 404 NOT_FOUND（服务端暂无草稿）。 */
  load(appId: string): Promise<DraftRemoteDocument | null>;
  /** PUT /draft + If-Match；冲突时以 code=REVISION_CONFLICT 抛出。 */
  save(appId: string, schema: ApplicationSchema, ifMatch: string): Promise<DraftRemoteSave>;
  /** POST /draft/import + Idempotency-Key；冲突 409 附双方 hash。 */
  import(appId: string, input: DraftImportInput): Promise<DraftImportOutcome>;
}

/** 409 冲突负载（§4.3）。结构判断，不依赖具体错误类。 */
export interface DraftConflictState {
  code: 'REVISION_CONFLICT';
  serverVersion?: number;
  currentVersion?: number;
  serverHash?: string;
  localHash?: string;
  /**
   * 冲突来源（P4-SPEC-RBAC §8.3）：
   * - 'save'：共编 PUT /draft 的 409 → 前端二选一弹层（覆盖 / 让步）；
   * - 'load'：引导/导入路径的 409 → 既有三选一弹层（P1 §8.1）；
   * - 缺省：未知来源，按 'load' 处理（兼容既有弹层行为）。
   */
  origin?: 'save' | 'load';
}

export type RemoteStatus =
  | 'off'
  | 'idle'
  | 'import-pending'
  | 'saving'
  | 'saved'
  | 'conflict'
  | 'error';
export interface RemoteDraftState {
  status: RemoteStatus;
  version: number | null;
  documentHash: string | null;
  conflict: DraftConflictState | null;
  error: string | null;
}

export const OFFLINE_REMOTE_STATE: RemoteDraftState = Object.freeze({
  status: 'off',
  version: null,
  documentHash: null,
  conflict: null,
  error: null,
});

/** 用户三选一（§8.1）：绝不自动覆盖。 */
export type ConflictChoice = 'use-local' | 'keep-server' | 'new-app';

/** 从任意错误中结构性提取 REVISION_CONFLICT；ApiClientError 也满足该形状。 */
export function asDraftConflict(error: unknown): DraftConflictState | null {
  if (!error || typeof error !== 'object') return null;
  const source = error as Record<string, unknown>;
  if (source['code'] !== 'REVISION_CONFLICT') return null;
  const data = source['details'] ?? source['data'];
  const conflict: DraftConflictState = { code: 'REVISION_CONFLICT' };
  if (data && typeof data === 'object' && !Array.isArray(data)) {
    const raw = data as Record<string, unknown>;
    if (typeof raw['serverVersion'] === 'number') conflict.serverVersion = raw['serverVersion'];
    if (typeof raw['currentVersion'] === 'number') conflict.currentVersion = raw['currentVersion'];
    if (typeof raw['serverHash'] === 'string') conflict.serverHash = raw['serverHash'];
    if (typeof raw['localHash'] === 'string') conflict.localHash = raw['localHash'];
  }
  return conflict;
}
