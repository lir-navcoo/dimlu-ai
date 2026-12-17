/**
 * run 详情弹层（P4-SPEC-CONSOLE §6.3）：#30 steps 时间线 + lastError 展示。
 * A-2 过渡期口径如实呈现（AC-CN-11）：state=running 且步骤明细含失败分类
 * （deadletter 事实）时显示「运行中（含失败步骤明细）」，不伪造 failed——
 * deadletter→failed 收敛（C3 后续批次）落地后此处自动恢复正确形态，无状态伪造逻辑。
 */
import { useEffect, useState } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { Button } from '../../ui/primitives';
import { getFlowRun } from '../api';
import { EmptyBlock, ErrorBlock, LoadingRows } from '../shared/Notice';
import { formatDuration, formatTime } from '../shared/format';
import type { FlowRunDetail, FlowRunStep } from '../types';

/**
 * A-2 失败步骤证据判定：steps 中出现 failed/中断状态或 deadletter 类型投影
 * （ACT_RU_DEADLETTER_JOB 的 exception_msg_ 投影由服务端 #30 透出）即认定存在失败明细。
 * 只读呈现，不改写 run.state。
 */
export function hasFailedStepEvidence(detail: FlowRunDetail): boolean {
  return detail.steps.some((step: FlowRunStep) => {
    const state = `${step.status ?? ''} ${step.type ?? ''}`.toLowerCase();
    return state.includes('fail') || state.includes('deadletter') || state.includes('error');
  });
}

export function RunDetailDialog({
  appId,
  processInstanceId,
  onDismiss,
}: {
  appId: string;
  processInstanceId: string | null;
  onDismiss: () => void;
}) {
  const [detail, setDetail] = useState<FlowRunDetail | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    if (!processInstanceId) {
      setDetail(null);
      setError(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    getFlowRun(appId, processInstanceId)
      .then((outcome) => {
        if (!cancelled) setDetail(outcome.data);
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
  }, [appId, processInstanceId]);

  if (!processInstanceId) return null;
  const a2RunningWithFailures = detail?.state === 'running' && hasFailedStepEvidence(detail);
  return (
    <Dialog.Root open onOpenChange={(next) => !next && onDismiss()}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup className="material-modal admin-console-dialog" aria-label={`运行详情 ${processInstanceId}`}>
          <header>
            <Dialog.Title>
              运行详情 {a2RunningWithFailures ? '（运行中，含失败步骤明细）' : ''}
            </Dialog.Title>
            {detail && (
              <p className="admin-console-note">
                run <code>{detail.processInstanceId}</code> · 流程 {detail.flowId} · 触发 {detail.triggerType} · 状态 {detail.state} · 耗时 {formatDuration(durationOf(detail))}
              </p>
            )}
          </header>
          <div className="material-modal-body">
            {a2RunningWithFailures && (
              <p className="admin-console-state admin-console-error" role="status">
                该 run 仍处于运行中，但步骤明细里存在失败记录（deadletter 明细）。系统不把 running 改写为 failed；失败事实以下方步骤明细为准。
              </p>
            )}
            {loading ? (
              <LoadingRows label="正在读取运行详情…" />
            ) : error ? (
              <ErrorBlock error={error} />
            ) : detail ? (
              <>
                <ol className="admin-console-steps" aria-label="步骤时间线">
                  {detail.steps.map((step, index) => (
                    <li key={`${step.activityId}-${index}`}>
                      <span>{step.name ?? step.activityId}</span>{' '}
                      <small>
                        {step.type} · {step.status} · {formatTime(step.startTime)} → {formatTime(step.endTime)}
                      </small>
                    </li>
                  ))}
                </ol>
                {detail.lastError && (
                  <div role="alert" className="admin-console-state admin-console-error">
                    lastError：{detail.lastError}
                  </div>
                )}
                {detail.steps.length === 0 && <EmptyBlock>该 run 暂无步骤明细。</EmptyBlock>}
              </>
            ) : null}
          </div>
          <footer>
            <Button variant="ghost" onClick={onDismiss} aria-label="关闭运行详情">
              关闭
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

function durationOf(detail: FlowRunDetail): number | null {
  if (!detail.startTime) return null;
  const start = new Date(detail.startTime).getTime();
  const end = detail.endTime ? new Date(detail.endTime).getTime() : Date.now();
  if (!Number.isFinite(start)) return null;
  return Math.max(0, end - start);
}
