/**
 * 流程运行历史页（P4-SPEC-CONSOLE §6.3，R3 兑现为只读历史视图）：
 * #29 列表（flowId/status 筛选 + 分页）+ 手动刷新（显式按钮 + 刷新时间戳），
 * 无自动轮询无 SSE（实时跟踪维持 C3 §3.5 登记）；#28 手动触发按钮 editor+ 可见，
 * 202 提示 run 已入队（异步语义，不做进度假象，AC-CN-15）。
 */
import { useCallback, useEffect, useState } from 'react';
import { Button, Input, Select } from '../../ui/primitives';
import { Play, RefreshCw } from 'lucide-react';
import { listFlowRuns, triggerFlowRun } from '../api';
import { ApiClientError } from '../../api/client';
import { authRoleAtLeast } from '../../api/auth-token';
import { Pagination } from '../shared/Pagination';
import { EmptyBlock, ErrorBlock, LoadingRows } from '../shared/Notice';
import { formatDuration, formatTime } from '../shared/format';
import { RunDetailDialog } from './RunDetailDialog';
import type { FlowRunProjection, PageResult } from '../types';

const STATUSES = ['running', 'completed', 'failed'] as const;

export function FlowRunsPage({ appId, flowIdFilter }: { appId: string; flowIdFilter?: string }) {
  const canTrigger = authRoleAtLeast('editor');
  const [result, setResult] = useState<PageResult<FlowRunProjection> | null>(null);
  const [page, setPage] = useState(1);
  const [flowId, setFlowId] = useState(flowIdFilter ?? '');
  const [status, setStatus] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [refreshedAt, setRefreshedAt] = useState<Date | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const refresh = useCallback(() => setReloadKey((key) => key + 1), []);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    listFlowRuns(appId, { page, flowId: flowId || undefined, status: status || undefined })
      .then((outcome) => {
        if (!cancelled) {
          setResult(outcome.data);
          setRefreshedAt(new Date());
        }
      })
      .catch((reason: unknown) => {
        if (!cancelled) setError(reason);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [appId, page, flowId, status, reloadKey]);

  const [notice, setNotice] = useState<string | null>(null);
  const [detail, setDetail] = useState<string | null>(null);

  const trigger = async (flowId: string) => {
    try {
      // #28：202 = 已同步启动、执行异步；提示入队，不展示进度假象。
      await triggerFlowRun(appId, flowId);
      setNotice(`流程 ${flowId} 的新 run 已入队（异步执行），可稍后手动刷新查看。`);
    } catch (reason) {
      setNotice(reason instanceof ApiClientError ? reason.message : String(reason));
    }
  };

  return (
    <section className="admin-console-section" aria-label="流程运行历史">
      <header className="admin-console-section-header">
        <h2>流程运行历史{flowIdFilter ? ` · ${flowIdFilter}` : ''}</h2>
        <Button variant="ghost" disabled={loading} onClick={refresh} aria-label="手动刷新运行历史">
          <RefreshCw size={14} aria-hidden="true" />
          刷新
        </Button>
      </header>
      <p className="admin-console-note">
        {refreshedAt ? `刷新于 ${formatTime(refreshedAt.toISOString())} · 只读历史视图，手动刷新更新（无自动轮询）。` : '只读历史视图，手动刷新更新（无自动轮询）。'}
      </p>
      {notice && (
        <p className="admin-console-state" role="status">
          {notice} <Button variant="ghost" onClick={() => setNotice(null)} aria-label="关闭提示">关闭</Button>
        </p>
      )}
      <div className="admin-console-filterbar" role="group" aria-label="运行历史筛选">
        <label className="admin-console-field">
          <span>flowId</span>
          <Input value={flowId} onChange={(event) => { setFlowId(event.target.value); setPage(1); }} aria-label="按流程 ID 筛选" />
        </label>
        <label className="admin-console-field">
          <span>状态</span>
          <Select value={status} onValueChange={(next) => { setStatus(next); setPage(1); }} aria-label="按状态筛选">
            <option value="">全部</option>
            {STATUSES.map((candidate) => (
              <option key={candidate} value={candidate}>
                {candidate}
              </option>
            ))}
          </Select>
        </label>
      </div>
      {loading ? (
        <LoadingRows />
      ) : error ? (
        <ErrorBlock error={error} onRetry={refresh} />
      ) : (
        result && (
          <>
            {result.items.length === 0 ? (
              <EmptyBlock>没有匹配的运行记录。</EmptyBlock>
            ) : (
              <table className="admin-console-table">
                <thead>
                  <tr>
                    <th scope="col">run</th>
                    <th scope="col">流程</th>
                    <th scope="col">触发</th>
                    <th scope="col">开始</th>
                    <th scope="col">耗时</th>
                    <th scope="col">状态</th>
                    <th scope="col">操作</th>
                  </tr>
                </thead>
                <tbody>
                  {result.items.map((run) => (
                    <tr key={run.processInstanceId}>
                      <td>
                        <code>{run.processInstanceId}</code>
                      </td>
                      <td>{run.flowId}</td>
                      <td>{run.triggerType}</td>
                      <td>{formatTime(run.startTime)}</td>
                      <td>{formatDuration(run.durationMs)}</td>
                      <td>{run.state}</td>
                      <td className="admin-console-row-actions">
                        <Button variant="ghost" onClick={() => setDetail(run.processInstanceId)} aria-label={`查看运行 ${run.processInstanceId} 详情`}>
                          详情
                        </Button>
                        {canTrigger && (
                          <Button variant="ghost" onClick={() => void trigger(run.flowId)} aria-label={`手动触发流程 ${run.flowId}`}>
                            <Play size={13} aria-hidden="true" />
                            手动触发
                          </Button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
            <Pagination page={page} hasMore={result.hasMore} total={result.total} onPageChange={setPage} />
          </>
        )
      )}
      <RunDetailDialog appId={appId} processInstanceId={detail} onDismiss={() => setDetail(null)} />
    </section>
  );
}
