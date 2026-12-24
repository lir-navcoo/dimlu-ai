import { useEffect, useMemo, useRef, useState } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { Plus, X } from 'lucide-react';
import { Button, Tip } from '../ui/primitives';
import type { EditorDocument } from '../../packages/editor/document';
import {
  FLOWS_SCHEMA_VERSION,
  readFlowsPayload,
  type FlowIssue,
  type FlowsPayload,
  type FlowStep,
} from '../../packages/flow-model/flow-types';
import { FlowCanvas } from './FlowCanvas';
import { FlowPropertyPanel, type FlowSelection } from './FlowPropertyPanel';
import {
  addFlow,
  addStep,
  patchFlowMeta,
  patchStep,
  patchTrigger,
  removeFlow,
  removeStep,
} from './flow-mutations';
import { annotateIssues, flowValidateContext, guardAddStep } from './flow-limits';
import { layoutFlow } from './flow-layout';
import { FlowSourceView } from './FlowSourceView';
import { FlowListSidebar } from './FlowListSidebar';
import { validateForSave } from './flow-schema';
import './flow-editor.css';

/** 流程编排编辑器（§3.5 契约 C2b）：图视图为主作者面 + JSON 源码视图为逃生舱，等价读写同一份声明。 */

type ViewMode = 'graph' | 'source';

const serialize = (payload: FlowsPayload): string => JSON.stringify(payload, null, 2);

const emptyPayload = (): FlowsPayload => ({ schemaVersion: FLOWS_SCHEMA_VERSION, flows: [] });

export default function FlowEditorDialog({
  document,
  onClose,
}: {
  document: EditorDocument;
  onClose: () => void;
}) {
  const [payload, setPayload] = useState<FlowsPayload>(() => {
    const existing = readFlowsPayload(document.getSnapshot().plan.schema);
    return existing ? structuredClone(existing) : emptyPayload();
  });
  const [savedJson, setSavedJson] = useState<string>(() => serialize(payload));
  const [view, setView] = useState<ViewMode>('graph');
  const [sourceText, setSourceText] = useState<string>(() => serialize(payload));
  const [sourceDirty, setSourceDirty] = useState(false);
  const [sourceProblems, setSourceProblems] = useState<FlowIssue[] | null>(null);
  const [activeFlowId, setActiveFlowId] = useState<string | null>(payload.flows[0]?.id ?? null);
  const [selection, setSelection] = useState<FlowSelection | null>(null);
  const [limitMessage, setLimitMessage] = useState<string | null>(null);
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  // F-11：确认层的焦点接管（aria-modal + 移入 + Tab 循环 + 关闭归还）。
  // 注意 prop 名为 document，DOM 需经 globalThis.document 访问。
  const confirmLayerRef = useRef<HTMLDivElement>(null);
  const keepEditingRef = useRef<HTMLButtonElement>(null);
  const returnFocusRef = useRef<HTMLElement | null>(null);
  useEffect(() => {
    if (!confirmDiscard) return;
    returnFocusRef.current = globalThis.document.activeElement as HTMLElement | null;
    queueMicrotask(() => keepEditingRef.current?.focus());
    return () => queueMicrotask(() => returnFocusRef.current?.focus());
  }, [confirmDiscard]);
  const onConfirmKeyDown = (event: React.KeyboardEvent<HTMLDivElement>) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      setConfirmDiscard(false);
      return;
    }
    if (event.key !== 'Tab') return;
    const buttons = Array.from(
      confirmLayerRef.current?.querySelectorAll<HTMLButtonElement>('button:not([disabled])') ?? [],
    );
    if (buttons.length === 0) return;
    event.preventDefault();
    const active = globalThis.document.activeElement;
    const index = buttons.indexOf(active as HTMLButtonElement);
    const next = event.shiftKey
      ? index <= 0
        ? buttons.length - 1
        : index - 1
      : index === buttons.length - 1 || index < 0
        ? 0
        : index + 1;
    buttons[next]?.focus();
  };
  // 校验上下文来自当前草稿（dimlu:dataModels / dimlu:connections 声明），随文档刷新。
  // F-06：依赖快照对象本身（publish 每次生成新的冻结 snapshot），而非 [document, payload]——
  // 文档对象不变而外部声明变化时也能重算，避免共编/声明更新后基于旧上下文校验。
  const snapshot = document.getSnapshot();
  const validateContext = useMemo(
    () => flowValidateContext(snapshot.plan.schema as unknown as Record<string, unknown>),
    [snapshot],
  );
  const issues = useMemo(
    () => annotateIssues(payload, validateForSave(payload, validateContext)),
    [payload, validateContext],
  );
  const activeFlow = payload.flows.find((flow) => flow.id === activeFlowId) ?? null;
  const graph = useMemo(() => (activeFlow ? layoutFlow(activeFlow, issues) : null), [activeFlow, issues]);
  const dirty = serialize(payload) !== savedJson;

  const apply = (next: FlowsPayload) => {
    setPayload(next);
    setLimitMessage(null);
    if (!next.flows.some((flow) => flow.id === activeFlowId)) {
      setActiveFlowId(next.flows[0]?.id ?? null);
      setSelection(null);
    }
  };
  const guarded = (operation: () => FlowsPayload) => {
    try {
      apply(operation());
    } catch (reason) {
      setLimitMessage(reason instanceof Error ? reason.message : String(reason));
    }
  };

  const switchView = (next: ViewMode) => {
    if (next === view) return;
    if (next === 'source') {
      setSourceText(serialize(payload));
      setSourceDirty(false);
      setSourceProblems(null);
      setView('source');
      return;
    }
    // 切回图视图：源码脏时全量重解析；有解析/校验问题 → 拒绝打开并展示（AC-OR-20，不静默重排）。
    if (sourceDirty) {
      let parsed: unknown;
      try {
        parsed = JSON.parse(sourceText);
      } catch (reason) {
        setSourceProblems([
          {
            path: '/',
            code: 'flow.schema.invalid',
            message: `JSON 解析失败：${reason instanceof Error ? reason.message : String(reason)}`,
          },
        ]);
        return;
      }
      const problems = validateForSave(parsed as FlowsPayload, validateContext);
      if (problems.length) {
        setSourceProblems(annotateIssues(parsed as FlowsPayload, problems));
        return;
      }
      apply(parsed as FlowsPayload);
    } else setSourceProblems(null);
    setView('graph');
  };

  const save = () => {
    if (issues.length) return;
    document.setFlowsDeclaration(payload, '修改流程编排声明');
    setSavedJson(serialize(payload));
    setSourceDirty(false);
  };

  const chainLimit = activeFlow ? guardAddStep(activeFlow.steps.length, 'chain') : null;
  const selectedStep =
    activeFlow && selection?.stepId
      ? activeFlow.steps.find((item) => item.id === selection.stepId)
      : undefined;
  const selectedIsForEach = selectedStep?.type === 'forEach';
  const bodyLimit = selectedIsForEach ? guardAddStep(selectedStep.body.length, 'body') : null;

  return (
    <Dialog.Root open onOpenChange={(open) => !open && setConfirmDiscard(dirty)}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup className="flow-editor" aria-label="流程编排编辑器">
          <header className="flow-editor-header">
            <Dialog.Title className="flow-editor-title">流程编排</Dialog.Title>
            <div className="flow-view-switch" role="tablist" aria-label="声明视图切换">
              <button
                type="button"
                role="tab"
                aria-selected={view === 'graph'}
                className={`ui-button${view === 'graph' ? ' is-active' : ''}`}
                onClick={() => switchView('graph')}
              >
                图视图
              </button>
              <button
                type="button"
                role="tab"
                aria-selected={view === 'source'}
                className={`ui-button${view === 'source' ? ' is-active' : ''}`}
                onClick={() => switchView('source')}
              >
                JSON 源码
              </button>
            </div>
            <div className="flow-editor-actions">
              <Button
                variant="primary"
                disabled={issues.length > 0 || sourceProblems !== null || !dirty}
                onClick={save}
              >
                保存到草稿
              </Button>
              <Dialog.Close className="ui-button" aria-label="关闭流程编排编辑器" onClick={() => setConfirmDiscard(dirty)}>
                <X size={14} />
              </Dialog.Close>
            </div>
          </header>
          <div className="flow-editor-body">
            <FlowListSidebar
              payload={payload}
              activeFlowId={activeFlowId}
              onSelect={(flowId) => {
                setActiveFlowId(flowId);
                setSelection(null);
              }}
              onCreate={() => guarded(() => addFlow(payload))}
              onRemove={(flowId) => {
                setSelection(null);
                guarded(() => removeFlow(payload, flowId));
              }}
              onPatchMeta={(flowId, patch) =>
                guarded(() => patchFlowMeta(payload, flowId, patch))
              }
            />
            {view === 'graph' ? (
              <section className="flow-graph-pane" aria-label="流程图视图">
                {activeFlow && graph ? (
                  <>
                    <div className="flow-graph-toolbar">
                      <Tip content={chainLimit ?? '在主链末尾添加步骤'}>
                        <Button
                          disabled={!!chainLimit}
                          aria-label="添加步骤"
                          onClick={() => guarded(() => addStep(payload, activeFlow.id, { type: 'query' }))}
                        >
                          <Plus size={14} />
                          添加步骤
                        </Button>
                      </Tip>
                      {selectedIsForEach && (
                        <Tip content={bodyLimit ?? '向循环体添加步骤'}>
                          <Button
                            disabled={!!bodyLimit}
                            aria-label="向循环体添加步骤"
                            onClick={() =>
                              guarded(() =>
                                addStep(payload, activeFlow.id, {
                                  bodyOf: selection!.stepId!,
                                  type: 'query',
                                }),
                              )
                            }
                          >
                            <Plus size={14} />
                            循环体加步骤
                          </Button>
                        </Tip>
                      )}
                      {limitMessage && (
                        <span className="flow-limit-message" role="alert">
                          {limitMessage}
                        </span>
                      )}
                      {issues.length > 0 && (
                        <span className="flow-issue-count" role="status">
                          {issues.length} 个校验问题
                        </span>
                      )}
                    </div>
                    <div className="flow-graph-scroll">
                      <FlowCanvas
                        graph={graph}
                        selection={{ stepId: selection?.stepId ?? null }}
                        onSelect={(stepId) =>
                          setSelection(stepId ? { flowId: activeFlow.id, stepId } : null)
                        }
                        ariaLabel={`流程 ${activeFlow.title} 画布`}
                      />
                    </div>
                    <FlowPropertyPanel
                      flow={activeFlow}
                      selection={selection ?? { flowId: activeFlow.id, stepId: null }}
                      issues={issues}
                      onPatchTrigger={(patch) => guarded(() => patchTrigger(payload, activeFlow.id, patch))}
                      onPatchStep={(stepId, patch) =>
                        guarded(() => patchStep(payload, activeFlow.id, stepId, patch as Partial<FlowStep>))
                      }
                      onRemoveStep={(stepId) => guarded(() => removeStep(payload, activeFlow.id, stepId))}
                    />
                  </>
                ) : (
                  <p className="editor-note">选择或新建一个流程开始编辑。</p>
                )}
              </section>
            ) : (
              <FlowSourceView
                sourceText={sourceText}
                sourceProblems={sourceProblems}
                validateContext={validateContext}
                onTextChange={(value, problems, dirty) => {
                  setSourceText(value);
                  setSourceDirty(dirty);
                  setSourceProblems(problems.length ? problems : null);
                  // F-01 修复（GLOBAL-REVIEW P1）：源码合法编辑必须同步进 payload。
                  // dirty 与 save() 均基于 payload，若只改 sourceText，用户在 JSON 源码视图的
                  // 编辑会被静默丢弃；合法编辑时以 payload 为单一数据源承接，非法编辑仍只留
                  // 在 sourceText 并展示 issues（图视图拒绝打开语义不变）。
                  if (dirty && problems.length === 0) {
                    try {
                      apply(JSON.parse(value) as FlowsPayload);
                    } catch {
                      // FlowSourceView 已做 JSON.parse + validateForSave；此处仅防御性兜底。
                    }
                  }
                }}
              />
            )}
          </div>
          {confirmDiscard && (
            <div
              ref={confirmLayerRef}
              className="flow-discard-confirm"
              role="alertdialog"
              aria-modal="true"
              aria-label="放弃未保存的修改？"
              aria-describedby="flow-discard-confirm-desc"
              onKeyDown={onConfirmKeyDown}
            >
              <p id="flow-discard-confirm-desc">有未保存的流程编辑，关闭将丢弃。</p>
              <div className="flow-editor-actions">
                <Button ref={keepEditingRef} onClick={() => setConfirmDiscard(false)}>继续编辑</Button>
                <Button
                  variant="danger"
                  onClick={() => {
                    setConfirmDiscard(false);
                    onClose();
                  }}
                >
                  放弃修改
                </Button>
              </div>
            </div>
          )}
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
