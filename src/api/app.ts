import { ApiClient, defaultApiClient } from './client';

export interface CreatedApp {
  appId: string;
  appKey: string;
  title: string;
}

/** P2-SPEC §3.2 #12：GET /apps 列表条目（pageCount 实时由当前用户草稿派生）。 */
export interface AppListItem {
  appId: string;
  appKey: string;
  title: string;
  status: string;
  pageCount: number;
  version: number;
  createdAt: string;
  updatedAt: string;
}

/** P2-SPEC §3.2 #12：分页响应统一形状（hasMore = page*limit < total）。 */
export interface AppListResult {
  items: AppListItem[];
  total: number;
  page: number;
  limit: number;
  hasMore: boolean;
}

/** P2-SPEC §3.2 #13：PATCH 只改 title（app_key 不可改），返回新 version。 */
export interface RenamedApp {
  appId: string;
  appKey: string;
  title: string;
  status: string;
  version: number;
}

function buildAppListQuery(query: { page?: number; limit?: number; appKey?: string }): string {
  const params = new URLSearchParams();
  if (query.page !== undefined) params.set('page', String(query.page));
  if (query.limit !== undefined) params.set('limit', String(query.limit));
  if (query.appKey !== undefined) params.set('appKey', query.appKey);
  const serialized = params.toString();
  return serialized ? `?${serialized}` : '';
}

export function createAppApi(client: ApiClient = defaultApiClient) {
  return {
    create(input: { appKey: string; title: string }) {
      return client.request<CreatedApp>('/apps', {
        method: 'POST',
        body: input,
      });
    },

    /** GET /apps：分页 + appKey 精确过滤（供迁移身份采用）；越界 page/limit 由服务端 400，不 clamp。 */
    list(query: { page?: number; limit?: number; appKey?: string } = {}) {
      return client.request<AppListResult>(`/apps${buildAppListQuery(query)}`);
    },

    /**
     * PATCH /apps/{appId}：乐观锁二取一（If-Match 头或 body expectedVersion）；
     * 同时出现且不一致由服务端 400 VALIDATION_FAILED。
     */
    rename(appId: string, input: { title: string; expectedVersion?: number }, ifMatch?: string) {
      const body: { title: string; expectedVersion?: number } = { title: input.title };
      if (input.expectedVersion !== undefined) body.expectedVersion = input.expectedVersion;
      return client.request<RenamedApp>(`/apps/${encodeURIComponent(appId)}`, {
        method: 'PATCH',
        body,
        headers: ifMatch ? { 'If-Match': ifMatch } : undefined,
      });
    },

    /** DELETE /apps/{appId}：软删除；重复删除返回 404，无二次副作用（重试安全）。 */
    remove(appId: string) {
      return client.request<{ appId: string }>(`/apps/${encodeURIComponent(appId)}`, {
        method: 'DELETE',
      });
    },
  };
}

export type AppApi = ReturnType<typeof createAppApi>;
