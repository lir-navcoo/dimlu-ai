import { afterEach, describe, expect, it } from 'vitest';
import { ApiClient, ApiClientError, API_ERROR_CODES } from '../src/api/client';
import { issuesOf, currentVersionOf } from '../src/admin-console/api';

/**
 * C6 console API 层（P4-SPEC-CONSOLE §7.4）：新错误码可被统一信封消费
 * （DATA_QUERY_INVALID #27 issues 就地、EXPORT_LIMIT_EXCEEDED #43 上限、RATE_LIMITED #28）。
 */

function envelope(code: string, httpStatus: number, data: unknown) {
  return new Response(JSON.stringify({ code, data, message: '拒绝', requestId: 'r-1' }), {
    status: httpStatus,
    headers: { 'Content-Type': 'application/json' },
  });
}

afterEach(() => {
  localStorage.clear();
});

describe('console API 错误码消费', () => {
  it('新增三个错误码进入 API_ERROR_CODES 全集', () => {
    expect(API_ERROR_CODES).toContain('DATA_QUERY_INVALID');
    expect(API_ERROR_CODES).toContain('EXPORT_LIMIT_EXCEEDED');
    expect(API_ERROR_CODES).toContain('RATE_LIMITED');
  });

  it('DATA_QUERY_INVALID 422 归一为 ApiClientError 而非 malformed，issues 可取', async () => {
    const client = new ApiClient({
      fetch: (async () =>
        envelope('DATA_QUERY_INVALID', 422, {
          issues: [{ path: '/filter', code: 'invalid', message: 'filter field or operator not allowed' }],
        })) as typeof fetch,
    });
    const error = await client
      .request('/apps/a/data/orders', { method: 'POST', body: {} })
      .catch((reason: unknown) => reason);
    expect(error).toBeInstanceOf(ApiClientError);
    expect((error as ApiClientError).code).toBe('DATA_QUERY_INVALID');
    expect(issuesOf(error)).toHaveLength(1);
    expect(issuesOf(error)[0].path).toBe('/filter');
  });

  it('EXPORT_LIMIT_EXCEEDED 422 归一携带 {limit,total}', async () => {
    const client = new ApiClient({
      fetch: (async () =>
        envelope('EXPORT_LIMIT_EXCEEDED', 422, { limit: 50000, total: 81234 })) as typeof fetch,
    });
    const error = await client
      .request('/apps/a/data/orders/export', {})
      .catch((reason: unknown) => reason);
    expect(error).toBeInstanceOf(ApiClientError);
    expect((error as ApiClientError).code).toBe('EXPORT_LIMIT_EXCEEDED');
    expect((error as ApiClientError).details).toMatchObject({ limit: 50000, total: 81234 });
  });

  it('409 REVISION_CONFLICT 的 currentVersion 可解析；形状不合法返回 null 不猜', async () => {
    const conflict = new ApiClientError('REVISION_CONFLICT', 409, '版本冲突', 'r', { currentVersion: 7 });
    expect(currentVersionOf(conflict)).toBe(7);
    const malformed = new ApiClientError('REVISION_CONFLICT', 409, '版本冲突', 'r', {});
    expect(currentVersionOf(malformed)).toBeNull();
  });

  it('console API 封装走既有 ApiClient 路径（#35 列表带分页参数）', async () => {
    const requested: string[] = [];
    const client = new ApiClient({
      fetch: (async (input: RequestInfo | URL) => {
        requested.push(String(input));
        return new Response(
          JSON.stringify({
            code: 0,
            data: { items: [], total: 0, page: 2, limit: 20, hasMore: false },
            message: 'ok',
            requestId: 'r',
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        );
      }) as typeof fetch,
    });
    await client.request('/apps/app-1/members?page=2&limit=20');
    expect(requested[0]).toBe('/api/v1/apps/app-1/members?page=2&limit=20');
  });
});
