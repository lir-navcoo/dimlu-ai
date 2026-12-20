import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, renderHook, act } from '@testing-library/react';
import { useModelExport } from '../src/admin-console/data/useModelExport';

/**
 * F-04（GLOBAL-REVIEW）：导出失败后错误态必须可清空。
 * 旧实现只有 clearExportNotice（清 notice），exportError 无法通过 UI 清空 → 整页卡 ErrorBlock。
 */
const exportMock = vi.fn();
vi.mock('../src/admin-console/data/exportCsv', async () => {
  const actual = await vi.importActual<typeof import('../src/admin-console/data/exportCsv')>(
    '../src/admin-console/data/exportCsv',
  );
  return { ...actual, exportModelCsv: (...args: unknown[]) => exportMock(...args) };
});

afterEach(() => {
  cleanup();
  exportMock.mockReset();
});

describe('useModelExport 错误态可清空（F-04）', () => {
  it('导出失败置 exportError，clearExportError 后清空 error 与 issues', async () => {
    exportMock.mockRejectedValueOnce(new Error('网络异常'));
    const { result } = renderHook(() => useModelExport('app-1', 'orders'));

    await act(async () => {
      await result.current.runExport([], undefined);
    });
    expect(result.current.exportError).toBeInstanceOf(Error);

    act(() => result.current.clearExportError());
    expect(result.current.exportError).toBeNull();
    expect(result.current.exportIssues).toEqual([]);
  });

  it('再次导出成功时错误态自然复位', async () => {
    exportMock
      .mockRejectedValueOnce(new Error('网络异常'))
      .mockResolvedValueOnce({ verified: true, filename: 'orders.csv', rowCount: 1 });
    const { result } = renderHook(() => useModelExport('app-1', 'orders'));

    await act(async () => { await result.current.runExport([], undefined); });
    expect(result.current.exportError).not.toBeNull();
    await act(async () => { await result.current.runExport([], undefined); });
    expect(result.current.exportError).toBeNull();
    expect(result.current.exportNotice).toContain('导出完成');
  });
});
