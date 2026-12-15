import { Plus, Trash2 } from 'lucide-react';
import { Button, Input, Tip } from '../ui/primitives';
import { FLOW_LIMITS, guardAddFlow } from './flow-limits';
import type { FlowsPayload } from '../../packages/flow-model/flow-types';

/** 流程清单侧栏（§3.5）：新建/删除/切换流程 + 流程元信息编辑；超限就地拦截文案就地展示。 */

export function FlowListSidebar({
  payload,
  activeFlowId,
  onSelect,
  onCreate,
  onRemove,
  onPatchMeta,
}: {
  payload: FlowsPayload;
  activeFlowId: string | null;
  onSelect: (flowId: string) => void;
  onCreate: () => void;
  onRemove: (flowId: string) => void;
  onPatchMeta: (flowId: string, patch: { id?: string; title?: string }) => void;
}) {
  const activeFlow = payload.flows.find((flow) => flow.id === activeFlowId) ?? null;
  const blocked = guardAddFlow(payload.flows.length);
  return (
    <aside className="flow-list" aria-label="流程清单">
      <div className="flow-list-heading">
        <span>
          流程（{payload.flows.length}/{FLOW_LIMITS.maxFlows}）
        </span>
        <Tip content={blocked ?? '新建流程'}>
          <Button
            variant="ghost"
            aria-label="新建流程"
            disabled={!!blocked}
            onClick={onCreate}
          >
            <Plus size={14} />
          </Button>
        </Tip>
      </div>
      <ul className="flow-list-items">
        {payload.flows.map((flow) => (
          <li key={flow.id} className="flow-list-row">
            <button
              type="button"
              className={`flow-list-item${flow.id === activeFlowId ? ' is-active' : ''}`}
              aria-pressed={flow.id === activeFlowId}
              onClick={() => onSelect(flow.id)}
            >
              {flow.title}
            </button>
            <Tip content={`删除流程 ${flow.title}`}>
              <button
                type="button"
                className="ui-button flow-list-remove"
                aria-label={`删除流程 ${flow.title}`}
                onClick={() => onRemove(flow.id)}
              >
                <Trash2 size={13} />
              </button>
            </Tip>
          </li>
        ))}
        {!payload.flows.length && <li className="editor-note">尚无流程，点击 + 新建。</li>}
      </ul>
      {activeFlow && (
        <div className="flow-meta-editor" aria-label="流程信息">
          <label className="flow-field-row">
            <span className="flow-field-label">流程名称</span>
            <Input
              value={activeFlow.title}
              aria-label="流程名称"
              onChange={(event) => onPatchMeta(activeFlow.id, { title: event.target.value })}
            />
          </label>
          <label className="flow-field-row">
            <span className="flow-field-label">流程 ID</span>
            <Input
              value={activeFlow.id}
              aria-label="流程 ID"
              onChange={(event) => onPatchMeta(activeFlow.id, { id: event.target.value.trim() })}
            />
          </label>
        </div>
      )}
    </aside>
  );
}
