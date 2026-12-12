import {
  ApiClient,
  ApiClientError,
  defaultApiClient,
  type ApiResult,
} from './client';
import type { ApplicationSchema } from '../../packages/schema/types';

/** PUT /draft 成功响应（P1-SPEC §4.2 #3）。 */
export interface DraftSaveResult {
  version: number;
  documentHash: string;
  updatedAt: string;
}
/** GET /draft 成功响应（§4.2 #4）。 */
export interface DraftSnapshot extends DraftSaveResult {
  schema: ApplicationSchema;
}
export type DraftImportResolution = 'created' | 'noop';
export interface DraftImportResult {
  version: number;
  documentHash: string;
  resolution: DraftImportResolution;
}
/** 409 REVISION_CONFLICT 必带 data（§4.3/§8.1）。 */
export interface DraftConflictDetail {
  currentVersion?: number;
  serverVersion?: number;
  serverHash?: string;
  localHash?: string;
}

function isConflict(error: unknown): error is ApiClientError {
  return error instanceof ApiClientError && error.code === 'REVISION_CONFLICT';
}

/** If-Match 值统一为 `"v<version>"`（§4.1）。 */
export const draftIfMatch = (version: number): string => `"v${version}"`;

/** 只接受乐观锁冲突；其他错误码原样上抛，交调用方决定（runtime-defensive §三）。 */
export function conflictDetail(error: unknown): DraftConflictDetail | null {
  if (!isConflict(error)) return null;
  const data = error.details;
  if (!data || typeof data !== 'object' || Array.isArray(data)) return {};
  const raw = data as Record<string, unknown>;
  const detail: DraftConflictDetail = {};
  if (typeof raw['currentVersion'] === 'number') detail.currentVersion = raw['currentVersion'];
  if (typeof raw['serverVersion'] === 'number') detail.serverVersion = raw['serverVersion'];
  if (typeof raw['serverHash'] === 'string') detail.serverHash = raw['serverHash'];
  if (typeof raw['localHash'] === 'string') detail.localHash = raw['localHash'];
  return detail;
}

/**
 * 首次上传冲突的三选一决策（§8.1）：绝不自动覆盖。
 * 返回重发参数；keep-server 用 tombstone 结束导入，new-app 由调用方另建应用。
 */
export type ImportConflictChoice = 'use-local' | 'keep-server' | 'new-app';
export interface ImportConflictAction {
  kind: 'reput' | 'tombstone' | 'new-app';
  ifMatch?: string;
  serverVersion?: number;
}
export function resolveImportConflict(
  choice: ImportConflictChoice,
  detail: DraftConflictDetail,
): ImportConflictAction {
  if (choice === 'keep-server') return { kind: 'tombstone' };
  if (choice === 'new-app') return { kind: 'new-app' };
  const version = detail.serverVersion ?? detail.currentVersion;
  if (version === undefined)
    throw new Error('本地覆盖需要服务端版本号，冲突响应缺少 serverVersion');
  return { kind: 'reput', ifMatch: draftIfMatch(version), serverVersion: version };
}

export function createDraftApi(client: ApiClient = defaultApiClient) {
  return {
    /** GET /draft；404 NOT_FOUND 表示服务端暂无草稿。 */
    get(appId: string, requestId?: string): Promise<ApiResult<DraftSnapshot>> {
      return client.request<DraftSnapshot>(`/apps/${encodeURIComponent(appId)}/draft`, {
        requestId,
      });
    },

    /** PUT /draft；带 If-Match 乐观锁，409 走 conflictDetail，不自动覆盖。 */
    put(
      appId: string,
      input: { schema: ApplicationSchema; ifMatch: string },
      requestId?: string,
    ): Promise<ApiResult<DraftSaveResult>> {
      return client.request<DraftSaveResult>(`/apps/${encodeURIComponent(appId)}/draft`, {
        method: 'PUT',
        body: { schema: input.schema },
        headers: { 'If-Match': input.ifMatch },
        requestId,
      });
    },

    /** POST /draft/import；带 Idempotency-Key，409 附双方 hash 供用户三选一。 */
    import(
      appId: string,
      input: {
        idempotencyKey: string;
        savedAt: string;
        schema: ApplicationSchema;
        localHash: string;
      },
      requestId?: string,
    ): Promise<ApiResult<DraftImportResult>> {
      return client.request<DraftImportResult>(
        `/apps/${encodeURIComponent(appId)}/draft/import`,
        {
          method: 'POST',
          body: {
            savedAt: input.savedAt,
            schema: input.schema,
            localHash: input.localHash,
          },
          headers: { 'Idempotency-Key': input.idempotencyKey },
          requestId,
        },
      );
    },
  };
}

export type DraftApi = ReturnType<typeof createDraftApi>;
