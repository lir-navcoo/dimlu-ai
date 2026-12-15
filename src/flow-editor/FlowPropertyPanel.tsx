import { CircleAlert, Trash2 } from 'lucide-react';
import { Button, Input, Select, Tip } from '../ui/primitives';
import {
  FLOW_CONDITION_OPS,
  FLOW_STEP_TYPES,
  FLOW_TRIGGER_TYPES,
  STEP_TYPE_LABELS,
  TRIGGER_TYPE_LABELS,
  type FlowDefinition,
  type FlowIssue,
  type FlowStep,
  type FlowStepType,
  type FlowTriggerType,
} from '../../packages/flow-model/flow-types';

/** 属性面板（§3.5）：节点字段编辑 + issue 就地标注；字段定义对齐 flow-model.v0.1.json。 */

export interface FlowSelection {
  flowId: string;
  /** null = 触发器节点。 */
  stepId: string | null;
}

function IssueList({ issues }: { issues: FlowIssue[] }) {
  if (!issues.length) return null;
  return (
    <ul className="flow-issue-list" role="alert">
      {issues.map((issue, index) => (
        <li key={index}>
          <CircleAlert size={13} aria-hidden="true" />
          <span>
            {issue.code}: {issue.message}
          </span>
        </li>
      ))}
    </ul>
  );
}

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <label className="flow-field-row">
      <span className="flow-field-label">{label}</span>
      {children}
    </label>
  );
}

function pathField(label: string, ref: { $path: string } | undefined, onChange: (value: string) => void) {
  return (
    <Row label={label}>
      <Input
        value={ref?.$path ?? ''}
        onChange={(event) => onChange(event.target.value)}
        placeholder="$trigger.body.id"
        aria-label={label}
      />
    </Row>
  );
}

export function FlowPropertyPanel({
  flow,
  selection,
  issues,
  onPatchTrigger,
  onPatchStep,
  onRemoveStep,
  disabled,
}: {
  flow: FlowDefinition;
  selection: FlowSelection;
  issues: FlowIssue[];
  onPatchTrigger: (patch: Partial<FlowDefinition['trigger']>) => void;
  onPatchStep: (stepId: string, patch: Partial<FlowStep>) => void;
  onRemoveStep: (stepId: string) => void;
  disabled?: boolean;
}) {
  const step = selection.stepId ? findStep(flow, selection.stepId) : undefined;
  const triggerIssues = issues.filter((issue) => !issue.stepId);
  if (!selection.stepId) {
    const trigger = flow.trigger;
    return (
      <div className="flow-property-panel" aria-label="触发器属性">
        <h3 className="flow-panel-title">触发器</h3>
        <Row label="触发类型">
          <Select
            value={trigger.type}
            disabled={disabled}
            aria-label="触发器类型"
            onValueChange={(value) => onPatchTrigger({ type: value as FlowTriggerType })}
          >
            {FLOW_TRIGGER_TYPES.map((type) => (
              <option key={type} value={type}>
                {TRIGGER_TYPE_LABELS[type]}
              </option>
            ))}
          </Select>
        </Row>
        {trigger.type === 'scheduled' && (
          <>
            <Row label="间隔分钟（5–1440）">
              <Input
                type="number"
                min={5}
                max={1440}
                disabled={disabled}
                value={trigger.intervalMinutes ?? ''}
                aria-label="间隔分钟"
                onChange={(event) =>
                  onPatchTrigger({
                    intervalMinutes: event.target.value === '' ? undefined : Number(event.target.value),
                    dailyAt: undefined,
                  })
                }
              />
            </Row>
            <Row label="每日时刻 HH:mm（与间隔二选一）">
              <Input
                value={trigger.dailyAt ?? ''}
                disabled={disabled}
                placeholder="09:30"
                aria-label="每日时刻"
                onChange={(event) =>
                  onPatchTrigger({ dailyAt: event.target.value || undefined, intervalMinutes: undefined })
                }
              />
            </Row>
          </>
        )}
        {trigger.type === 'data.changed' && (
          <>
            <Row label="数据模型 ID">
              <Input
                value={trigger.modelId ?? ''}
                disabled={disabled}
                aria-label="触发模型"
                onChange={(event) => onPatchTrigger({ modelId: event.target.value })}
              />
            </Row>
            <fieldset className="flow-field-row">
              <legend className="flow-field-label">监听操作</legend>
              <div className="flow-checkbox-row">
                {(['create', 'update', 'delete'] as const).map((op) => (
                  <label key={op} className="flow-checkbox">
                    <input
                      type="checkbox"
                      checked={trigger.ops?.includes(op) ?? false}
                      disabled={disabled}
                      onChange={(event) => {
                        const current = new Set(trigger.ops ?? []);
                        if (event.target.checked) current.add(op);
                        else current.delete(op);
                        onPatchTrigger({ ops: [...current] });
                      }}
                    />
                    {op}
                  </label>
                ))}
              </div>
            </fieldset>
          </>
        )}
        {trigger.type === 'manual' && <p className="editor-note">由用户在运行端手动启动（用户态 API）。</p>}
        {trigger.type === 'webhook' && (
          <p className="editor-note">secret 与 URL 绑定是运行期数据，在应用管理侧配置。</p>
        )}
        <IssueList issues={triggerIssues} />
      </div>
    );
  }
  if (!step) return <div className="flow-property-panel">步骤已不存在。</div>;
  const stepIssues = issues.filter((issue) => issue.stepId === step.id);
  const patch = (value: Partial<FlowStep>) => onPatchStep(step.id, value);
  return (
    <div className="flow-property-panel" aria-label={`步骤 ${step.id} 属性`}>
      <div className="flow-panel-heading">
        <h3 className="flow-panel-title">步骤 {step.id}</h3>
        <Tip content="删除该步骤">
          <Button variant="ghost" disabled={disabled} aria-label={`删除步骤 ${step.id}`} onClick={() => onRemoveStep(step.id)}>
            <Trash2 size={14} />
          </Button>
        </Tip>
      </div>
      <Row label="动作类型">
        <Select
          value={step.type}
          disabled={disabled}
          aria-label="动作类型"
          onValueChange={(value) => patch({ type: value as FlowStepType })}
        >
          {FLOW_STEP_TYPES.map((type) => (
            <option key={type} value={type}>
              {STEP_TYPE_LABELS[type]}
            </option>
          ))}
        </Select>
      </Row>
      {step.type === 'query' && (
        <Row label="连接 transportId">
          <Input
            value={step.transportId}
            disabled={disabled}
            aria-label="连接 transportId"
            onChange={(event) => patch({ transportId: event.target.value })}
          />
        </Row>
      )}
      {(step.type === 'createRow' || step.type === 'updateRow' || step.type === 'deleteRow') && (
        <Row label="数据模型 ID">
          <Input
            value={step.modelId}
            disabled={disabled}
            aria-label="步骤模型"
            onChange={(event) => patch({ modelId: event.target.value })}
          />
        </Row>
      )}
      {(step.type === 'updateRow' || step.type === 'deleteRow') &&
        pathField('行 ID $path 引用', step.rowId, (value) =>
          patch({ rowId: { $path: value } } as Partial<FlowStep>),
        )}
      {step.type === 'condition' && (
        <>
          {pathField('条件左值 $path 引用', step.left, (value) =>
            patch({ left: { $path: value } } as Partial<FlowStep>),
          )}
          <Row label="操作符">
            <Select
              value={step.op}
              disabled={disabled}
              aria-label="条件操作符"
              onValueChange={(value) => patch({ op: value as typeof step.op })}
            >
              {FLOW_CONDITION_OPS.map((op) => (
                <option key={op} value={op}>
                  {op}
                </option>
              ))}
            </Select>
          </Row>
          <Row label="比较值（$ 开头按 $path 解析）">
            <Input
              value={serializeOperand(step.right)}
              disabled={disabled}
              aria-label="条件比较值"
              onChange={(event) => patch({ right: parseOperand(event.target.value) } as Partial<FlowStep>)}
            />
          </Row>
        </>
      )}
      {step.type === 'forEach' && (
        pathField('遍历集合 $path 引用', step.items, (value) =>
          patch({ items: { $path: value } } as Partial<FlowStep>),
        )
      )}
      <IssueList issues={stepIssues} />
    </div>
  );
}

function findStep(flow: FlowDefinition, stepId: string): FlowStep | undefined {
  for (const step of flow.steps) {
    if (step.id === stepId) return step;
    if (step.type === 'forEach') {
      const found = step.body.find((item) => item.id === stepId);
      if (found) return found;
    }
  }
  return undefined;
}

function serializeOperand(value: unknown): string {
  if (value !== undefined && value !== null && typeof value === 'object' && '$path' in (value as object))
    return String((value as { $path: unknown }).$path);
  if (value === undefined) return '';
  return typeof value === 'string' ? value : JSON.stringify(value);
}

function parseOperand(raw: string): unknown {
  const trimmed = raw.trim();
  if (trimmed.startsWith('$')) return { $path: trimmed };
  try {
    return JSON.parse(trimmed);
  } catch {
    return raw;
  }
}
