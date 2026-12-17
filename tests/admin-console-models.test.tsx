import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { DataModelsPage } from '../src/admin-console/data/ModelsPage';
import { QueryPanel } from '../src/admin-console/data/QueryPanel';
import { ApiClientError } from '../src/api/client';

/**
 * 数据模型列表页 + 查询面板（P4-SPEC-CONSOLE §3.1/§5.1，主理人拍板形态 A）：
 * 模型清单只来自 active release（草稿态不出现，AC-CN-13）；
 * 查询面板 = transportId 下拉 + 声明参数表单 + 结果表 + truncated/source 显式展示。
 */

const executeQuery = vi.fn();

vi.mock('../src/admin-console/api', () => ({
  executeQuery: (...args: unknown[]) => executeQuery(...args),
  issuesOf: (error: unknown) => {
    const details =
      error && typeof error === 'object' && 'details' in error
        ? (error as { details?: unknown }).details
        : null;
    if (!!details && typeof details === 'object' && Array.isArray((details as { issues?: unknown }).issues))
      return (details as { issues: { path: string; code: string; message: string }[] }).issues;
    return [];
  },
}));

vi.mock('../src/admin-console/shared/useReleaseDeclarations', () => ({
  useReleaseDeclarations: vi.fn(),
}));

import { useReleaseDeclarations } from '../src/admin-console/shared/useReleaseDeclarations';

const mockedDeclarations = vi.mocked(useReleaseDeclarations);

afterEach(cleanup);

function ok<T>(data: T) {
  return { data, etag: null, requestId: 'r', status: 200 };
}

beforeEach(() => {
  localStorage.clear();
  executeQuery.mockReset();
  mockedDeclarations.mockReset();
});

const DECLARATIONS = {
  dataModels: {
    models: [
      { id: 'orders', title: '订单', fields: [{ id: 'name', type: 'string' as const }] },
      { id: 'customers', title: '客户', fields: [{ id: 'name', type: 'string' as const }] },
    ],
  },
  connections: {
    queries: {
      recentOrders: { kind: 'model' as const, modelId: 'orders', limit: 50 },
      searchApi: {
        kind: 'http' as const,
        connectionId: 'c-2',
        pathTemplate: '/search/{keyword}',
        params: { keyword: '默认词' as string | number | boolean | null, pageSize: 20 },
      },
    },
  },
};

describe('DataModelsPage', () => {
  it('渲染 active release 声明的模型与行管理入口（草稿态模型不可能出现）', () => {
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<DataModelsPage appId="app-1" />);
    expect(screen.getByText('orders')).not.toBeNull();
    expect(screen.getByText('customers')).not.toBeNull();
    expect(screen.getAllByRole('link', { name: '管理数据行' }).length).toBe(2);
    expect(screen.getByText(/模型清单来自当前 active release/)).not.toBeNull();
  });

  it('无 active release → 如实空态，不做草稿假入口', () => {
    mockedDeclarations.mockReturnValue({
      status: 'no-release',
      message: '当前应用还没有已发布版本，数据后台只管理已发布模型。',
    });
    render(<DataModelsPage appId="app-1" />);
    expect(screen.getByText(/还没有已发布版本/)).not.toBeNull();
    expect(screen.queryByText('orders')).toBeNull();
  });

  it('声明缺失 → 指向编辑器草稿声明路径的具体文案，不给空洞占位', () => {
    mockedDeclarations.mockReturnValue({
      status: 'ready',
      declarations: { dataModels: null, connections: null },
    });
    render(<DataModelsPage appId="app-1" />);
    expect(screen.getByText(/没有声明数据模型/)).not.toBeNull();
    expect(screen.getByText(/dimlu:dataModels/)).not.toBeNull();
  });
});

function pickTransport(label: string) {
  const trigger = screen.getByRole('combobox', { name: '选择查询 transportId' });
  fireEvent.keyDown(trigger, { key: 'ArrowDown', bubbles: true });
  // 选项文本节点拼接可能带空白，用包含匹配定位
  const option = screen
    .getAllByRole('option')
    .find((candidate) => (candidate.textContent ?? '').replace(/\s+/g, '').includes(label));
  if (!option) throw new Error(`option ${label} 未渲染`);
  fireEvent.keyDown(option, { key: 'Enter', bubbles: true });
}

describe('QueryPanel（形态 A：下拉 + 参数表单 + 结果表）', () => {
  it('transportId 下拉按声明生成；参数表单按声明 params 生成并带默认值', () => {
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<QueryPanel appId="app-1" declarations={DECLARATIONS} />);
    expect(screen.getByRole('combobox', { name: '选择查询 transportId' })).not.toBeNull();
    pickTransport('searchApi（http）');
    const keyword = screen.getByLabelText('参数 keyword') as HTMLInputElement;
    expect(keyword.value).toBe('默认词');
    const pageSize = screen.getByLabelText('参数 pageSize') as HTMLInputElement;
    expect(pageSize.value).toBe('20');
  });

  it('执行 → 结果表渲染 + source/truncated 显式展示（不伪装成功）', async () => {
    executeQuery.mockResolvedValue(
      ok({ rows: [{ id: 'r1', name: '第一单' }], total: 1200, truncated: true, source: 'http' }),
    );
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<QueryPanel appId="app-1" declarations={DECLARATIONS} />);
    pickTransport('searchApi（http）');
    fireEvent.click(screen.getByRole('button', { name: '执行查询' }));
    await screen.findByText('第一单');
    expect(screen.getByText(/来源 http/).textContent).toContain('已截断（上限 1000 行）');
    expect(executeQuery).toHaveBeenCalledWith('app-1', 'searchApi', {
      params: { keyword: '默认词', pageSize: '20' },
    });
  });

  it('DATA_QUERY_INVALID 422 issues 就地标注，不伪装成功', async () => {
    executeQuery.mockRejectedValue(
      new ApiClientError('DATA_QUERY_INVALID', 422, '查询声明不合法', 'r', {
        issues: [{ path: '/transportId', code: 'connection.missing', message: 'transport not declared' }],
      }),
    );
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<QueryPanel appId="app-1" declarations={DECLARATIONS} />);
    pickTransport('searchApi（http）');
    fireEvent.click(screen.getByRole('button', { name: '执行查询' }));
    expect(await screen.findByText(/transport not declared/)).not.toBeNull();
    expect(screen.queryByText(/来源 /)).toBeNull();
  });

  it('503 外部不可达 → 显式错误提示（执行预算语义透传）', async () => {
    executeQuery.mockRejectedValue(
      new ApiClientError('STORAGE_UNSUPPORTED', 503, 'data source unavailable', 'r', null),
    );
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<QueryPanel appId="app-1" declarations={DECLARATIONS} />);
    pickTransport('searchApi（http）');
    fireEvent.click(screen.getByRole('button', { name: '执行查询' }));
    expect(await screen.findByText(/data source unavailable/)).not.toBeNull();
  });

  it('无查询声明 → 如实说明无可执行项', () => {
    mockedDeclarations.mockReturnValue({
      status: 'ready',
      declarations: { dataModels: DECLARATIONS.dataModels, connections: { queries: {} } },
    });
    render(<QueryPanel appId="app-1" declarations={{ dataModels: DECLARATIONS.dataModels, connections: { queries: {} } }} />);
    expect(screen.getByText(/没有声明数据查询/)).not.toBeNull();
  });
});

describe('QueryPanel transportId 下拉按声明展开', () => {
  it('下拉项 = 声明 queries 键集（含 kind 标注）', () => {
    mockedDeclarations.mockReturnValue({ status: 'ready', declarations: DECLARATIONS });
    render(<QueryPanel appId="app-1" declarations={DECLARATIONS} />);
    const trigger = screen.getByRole('combobox', { name: '选择查询 transportId' });
    fireEvent.keyDown(trigger, { key: 'ArrowDown', bubbles: true });
    const labels = screen.getAllByRole('option').map((option) => (option.textContent ?? '').replace(/\s+/g, ''));
    expect(labels.some((label) => label.includes('recentOrders') && label.includes('model'))).toBe(true);
    expect(labels.some((label) => label.includes('searchApi') && label.includes('http'))).toBe(true);
  });
});
