import { afterEach, describe, expect, it, vi } from 'vitest';
import { countCsvRows, exportModelCsv, ExportError } from '../src/admin-console/data/exportCsv';

/**
 * #43 导出前端消费（P4-SPEC-CONSOLE §4.3 / AC-CN-07 / AC-CN-17/18）：
 * 行数核对（X-Dimlu-Export-Total vs 实际 CSV 行数）、错误分类、CSV 计数 RFC 4180 感知。
 * CSV 转义/注入防护服务端权威，前端零转义——这里只验证核对行为。
 */

function csvResponse(body: string, total: string | null, status = 200) {
  const headers: Record<string, string> = { 'Content-Type': 'text/csv; charset=utf-8' };
  if (total !== null) headers['X-Dimlu-Export-Total'] = total;
  headers['Content-Disposition'] = 'attachment; filename="orders-20261217.csv"';
  return new Response(body, { status, headers });
}

afterEach(() => {
  localStorage.clear();
  vi.unstubAllGlobals();
});

describe('countCsvRows（RFC 4180 感知）', () => {
  it('表头不计入行数', () => {
    expect(countCsvRows('id,name\n1,a\n2,b\n')).toBe(2);
  });

  it('引号内的换行不算新行（RFC 4180）', () => {
    expect(countCsvRows('id,name\n1,"多行\n文本"\n')).toBe(1);
  });

  it('转义引号不破坏状态机', () => {
    expect(countCsvRows('id,name\n1,"he said ""hi"""\n')).toBe(1);
  });
});

describe('exportModelCsv', () => {
  it('200 + total 头一致：verified=true 且按 Content-Disposition 命名', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => csvResponse('id,name\n1,a\n2,b\n', '2')),
    );
    const outcome = await exportModelCsv('app-1', 'orders', [], undefined);
    expect(outcome).toMatchObject({
      filename: 'orders-20261217.csv',
      declaredTotal: 2,
      rowCount: 2,
      verified: true,
    });
    const [url, init] = (fetch as ReturnType<typeof vi.fn>).mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toContain('/api/v1/apps/app-1/data/orders/export');
    expect((init.headers as Record<string, string>)['X-Request-Id']).toBeTruthy();
  });

  it('total 头与实际行数不一致：verified=false（提示重试的依据，不静默交付）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => csvResponse('id,name\n1,a\n2,b\n', '5')),
    );
    const outcome = await exportModelCsv('app-1', 'orders', [], undefined);
    expect(outcome.verified).toBe(false);
    expect(outcome.rowCount).toBe(2);
    expect(outcome.declaredTotal).toBe(5);
  });

  it('422 EXPORT_LIMIT_EXCEEDED：携带 {limit,total} 供分类文案', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(
        async () =>
          new Response(JSON.stringify({ code: 'EXPORT_LIMIT_EXCEEDED', data: { limit: 50000, total: 81234 }, message: '导出行数超上限', requestId: 'r' }), {
            status: 422,
            headers: { 'Content-Type': 'application/json' },
          }),
      ),
    );
    const error = await exportModelCsv('app-1', 'orders', [], undefined).catch((reason: unknown) => reason);
    expect(error).toBeInstanceOf(ExportError);
    expect((error as ExportError).code).toBe('EXPORT_LIMIT_EXCEEDED');
    expect((error as ExportError).limit).toBe(50000);
    expect((error as ExportError).total).toBe(81234);
  });

  it('400 VALIDATION_FAILED 携带 issues（筛选非法组合就地标注）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(
        async () =>
          new Response(
            JSON.stringify({
              code: 'VALIDATION_FAILED',
              data: { issues: [{ path: '/filter', code: 'invalid', message: 'not allowed' }] },
              message: '请求不合法',
              requestId: 'r',
            }),
            { status: 400, headers: { 'Content-Type': 'application/json' } },
          ),
      ),
    );
    const error = await exportModelCsv('app-1', 'orders', ['bad:x:1'], undefined).catch(
      (reason: unknown) => reason,
    );
    expect(error).toBeInstanceOf(ExportError);
    expect((error as ExportError).issues).toHaveLength(1);
  });

  it('F-05：X-Dimlu-Export-Total 缺失时 verified=false（不得 fail-open 报成功）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => csvResponse('id,name\n1,a\n', null)));
    const outcome = await exportModelCsv('app-1', 'orders', [], undefined);
    expect(outcome.declaredTotal).toBeNull();
    expect(outcome.verified).toBe(false);
  });

  it('F-05：401 expired_token 走统一 client 单飞刷新并重放导出请求', async () => {
    const { setAccessToken, clearAccessToken } = await import('../src/api/auth-token');
    setAccessToken('stale-token');
    const calls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        calls.push(url);
        if (url.includes('/auth/refresh')) {
          return new Response(
            JSON.stringify({ code: 0, data: { accessToken: 'fresh-token' }, message: 'ok', requestId: 'r2' }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          );
        }
        if ((globalThis.fetch as ReturnType<typeof vi.fn>).mock.calls.length === 1) {
          return new Response(
            JSON.stringify({ code: 'UNAUTHENTICATED', data: { reason: 'expired_token' }, message: 'expired', requestId: 'r1' }),
            { status: 401, headers: { 'Content-Type': 'application/json' } },
          );
        }
        return csvResponse('id,name\n1,a\n', '1');
      }),
    );
    try {
      const outcome = await exportModelCsv('app-1', 'orders', [], undefined);
      expect(outcome.verified).toBe(true);
      expect(calls.some((u) => u.includes('/auth/refresh'))).toBe(true);
      const exportCalls = calls.filter((u) => u.includes('/export'));
      expect(exportCalls).toHaveLength(2);
      const replayInit = (globalThis.fetch as ReturnType<typeof vi.fn>).mock.calls
        .filter((c) => String(c[0]).includes('/export'))[1][1] as RequestInit;
      expect((replayInit.headers as Record<string, string>)['Authorization']).toBe('Bearer fresh-token');
    } finally {
      clearAccessToken();
    }
  });

  it('filter/sort 逐字透传为查询参数（#23 白名单语义复用）', async () => {
    const fetchMock = vi.fn(async () => csvResponse('id\n1\n', '1'));
    vi.stubGlobal('fetch', fetchMock);
    await exportModelCsv('app-1', 'orders', ['name:eq:a', 'amount:gt:5'], 'amount:desc');
    const [url] = fetchMock.mock.calls[0] as unknown as [string];
    expect(url).toContain('/apps/app-1/data/orders/export?');
    expect(url).toContain('filter=name%3Aeq%3Aa');
    expect(url).toContain('filter=amount%3Agt%3A5');
    expect(url).toContain('sort=amount%3Adesc');
  });
});
