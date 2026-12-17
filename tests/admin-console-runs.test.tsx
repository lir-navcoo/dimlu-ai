import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { FlowRunsPage } from '../src/admin-console/runs/FlowRunsPage';
import { RunDetailDialog, hasFailedStepEvidence } from '../src/admin-console/runs/RunDetailDialog';
import { resetAuthRoleForTests, setAuthRole } from '../src/api/auth-token';

/**
 * 流程运行历史（P4-SPEC-CONSOLE §6.3 / AC-CN-11/15）：
 * 手动刷新 + A-2 过渡期口径如实呈现 + #28 手动触发的「已入队」提示。
 */

const listFlowRuns = vi.fn();
const triggerFlowRun = vi.fn();
const getFlowRun = vi.fn();

vi.mock('../src/admin-console/api', () => ({
  listFlowRuns: (...args: unknown[]) => listFlowRuns(...args),
  triggerFlowRun: (...args: unknown[]) => triggerFlowRun(...args),
  getFlowRun: (...args: unknown[]) => getFlowRun(...args),
}));

afterEach(cleanup);

function ok<T>(data: T) {
  return { data, etag: null, requestId: 'r', status: 200 };
}

const runList = () => ({
  items: [
    {
      processInstanceId: 'run-100',
      flowId: 'flow-a',
      triggerType: 'manual',
      businessKey: 'run-100',
      startTime: '2026-12-17T08:00:00Z',
      endTime: null,
      durationMs: null,
      state: 'running',
    },
    {
      processInstanceId: 'run-99',
      flowId: 'flow-a',
      triggerType: 'scheduled',
      businessKey: 'row:orders:row-1',
      startTime: '2026-12-16T08:00:00Z',
      endTime: '2026-12-16T08:00:05Z',
      durationMs: 5000,
      state: 'completed',
    },
  ],
  total: 2,
  page: 1,
  limit: 20,
  hasMore: false,
});

beforeEach(() => {
  resetAuthRoleForTests();
  localStorage.clear();
  listFlowRuns.mockReset().mockResolvedValue(ok(runList()));
  triggerFlowRun.mockReset();
  getFlowRun.mockReset();
});

describe('FlowRunsPage', () => {
  it('渲染 #29 历史列表：state/triggerType/耗时/刷新时间戳', async () => {
    render(<FlowRunsPage appId="app-1" />);
    expect(await screen.findByText('run-100')).not.toBeNull();
    expect(screen.getByText('run-99')).not.toBeNull();
    expect(screen.getByText(/刷新于/)).not.toBeNull();
    expect(screen.getByText(/无自动轮询/)).not.toBeNull();
  });

  it('editor+ 可见手动触发按钮；202 → 「已入队（异步执行）」提示，不做进度假象（AC-CN-15）', async () => {
    setAuthRole('editor');
    triggerFlowRun.mockResolvedValue(ok({ runId: 'run-new', flowId: 'flow-a', status: 'running' }));
    render(<FlowRunsPage appId="app-1" />);
    await screen.findByText('run-100');
    fireEvent.click(screen.getAllByRole('button', { name: /手动触发流程 flow-a/ })[0]!);
    expect(await screen.findByText(/run 已入队（异步执行）/)).not.toBeNull();
    expect(triggerFlowRun).toHaveBeenCalledWith('app-1', 'flow-a');
  });

  it('viewer 不可见手动触发按钮（flow:run editor+ 显隐）', async () => {
    setAuthRole('viewer');
    render(<FlowRunsPage appId="app-1" />);
    await screen.findByText('run-100');
    expect(screen.queryByRole('button', { name: /手动触发/ })).toBeNull();
  });

  it('手动刷新按钮触发重拉（无 SSE/无轮询，显式刷新 §12-7 拍板 A）', async () => {
    render(<FlowRunsPage appId="app-1" />);
    await screen.findByText('run-100');
    fireEvent.click(screen.getByRole('button', { name: '手动刷新运行历史' }));
    await waitFor(() => expect(listFlowRuns).toHaveBeenCalledTimes(2));
  });
});

describe('RunDetailDialog A-2 过渡期口径（AC-CN-11）', () => {
  const base = {
    processInstanceId: 'run-100',
    flowId: 'flow-a',
    triggerType: 'manual',
    businessKey: null,
    state: 'running',
    startTime: '2026-12-17T08:00:00Z',
    endTime: null,
    steps: [
      { activityId: 's1', name: '开始', type: 'StartEvent', startTime: '2026-12-17T08:00:00Z', endTime: '2026-12-17T08:00:01Z', status: 'completed' },
      { activityId: 's2', name: '更新行', type: 'ServiceTask', startTime: '2026-12-17T08:00:01Z', endTime: null, status: 'running' },
    ],
    lastError: null,
    initiator: 'u-1',
  };

  it('hasFailedStepEvidence：deadletter/failed 投影被识别；正常步骤不误报', () => {
    expect(
      hasFailedStepEvidence({
        ...base,
        steps: [{ ...base.steps[0]!, type: 'ServiceTask (deadletter)', status: 'failed' }],
      }),
    ).toBe(true);
    expect(hasFailedStepEvidence(base)).toBe(false);
  });

  it('state=running 且含失败步骤 → 显示「运行中（含失败步骤明细）」，不伪造 failed', async () => {
    getFlowRun.mockResolvedValue(
      ok({
        ...base,
        steps: [
          ...base.steps,
          {
            activityId: 's3',
            name: '通知',
            type: 'ServiceTask',
            startTime: '2026-12-17T08:00:02Z',
            endTime: null,
            status: 'failed',
          },
        ],
      }),
    );
    render(<RunDetailDialog appId="app-1" processInstanceId="run-100" onDismiss={() => {}} />);
    const titles = await screen.findAllByText((_, element) =>
      (element?.textContent ?? '').replace(/\s+/g, '').includes('运行详情（运行中，含失败步骤明细）'),
    );
    expect(titles.length).toBeGreaterThan(0);
    expect(screen.getByRole('status').textContent).toContain('不把 running 改写为 failed');
    // 弹层内不出现伪造的 failed 状态行（run 状态保持如实 running）
    const statusLines = screen.getAllByText((_, element) =>
      (element?.textContent ?? '').includes('状态 running'),
    );
    expect(statusLines.length).toBeGreaterThan(0);
  });

  it('state=running 无失败明细 → 无 A-2 提示；lastError 就地展示', async () => {
    getFlowRun.mockResolvedValue(ok({ ...base, lastError: '步骤 s2 执行失败：超时' }));
    render(<RunDetailDialog appId="app-1" processInstanceId="run-100" onDismiss={() => {}} />);
    await screen.findByText('开始');
    expect(screen.queryByText(/含失败步骤明细/)).toBeNull();
    expect(screen.getByText(/lastError：步骤 s2 执行失败/)).not.toBeNull();
  });
});
