import {
  FLOW_STEP_TYPES,
  FLOW_TRIGGER_TYPES,
  emptyFlowsPayload,
  flowIdPattern,
  type BodyStep,
  type FlowDefinition,
  type FlowsPayload,
  type FlowStep,
  type FlowStepType,
  type FlowTrigger,
  type FlowTriggerType,
} from '../../packages/flow-model/flow-types';
import { FLOW_LIMITS, guardAddFlow, guardAddStep } from './flow-limits';

/**
 * 图编辑器的纯编辑操作（P4-SPEC-ORCHESTRATION §3.5）：全部产出 dimlu:flows JSON 声明，
 * 坐标不进声明；超限就地拦截（抛错，由 UI 显示在触发处）。
 */

export class FlowEditorLimitError extends Error {}

function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new FlowEditorLimitError(message);
}

function nextStepId(flow: FlowDefinition): string {
  const used = new Set<string>([
    ...flow.steps.map((step) => step.id),
    ...flow.steps.flatMap((step) =>
      step.type === 'forEach' ? step.body.map((item) => item.id) : [],
    ),
  ]);
  for (let index = 1; ; index++) {
    const candidate = `s${index}`;
    if (!used.has(candidate)) return candidate;
  }
}

export const stepDefaults: Record<FlowStepType, () => FlowStep> = {
  query: () => ({ id: '', type: 'query', transportId: '', input: {} }),
  createRow: () => ({ id: '', type: 'createRow', modelId: '', data: {} }),
  updateRow: () => ({
    id: '',
    type: 'updateRow',
    modelId: '',
    rowId: { $path: '$trigger.body.id' },
    data: {},
  }),
  deleteRow: () => ({ id: '', type: 'deleteRow', modelId: '', rowId: { $path: '$trigger.body.id' } }),
  condition: () => ({
    id: '',
    type: 'condition',
    left: { $path: '$trigger.body.op' },
    op: 'eq',
    right: true,
    onFalse: 'skipRest',
  }),
  forEach: () => ({ id: '', type: 'forEach', items: { $path: '$trigger.body.rows' }, body: [] }),
  notifyWebhook: () => ({
    id: '',
    type: 'notifyWebhook',
    connectionId: '',
    pathTemplate: '/hooks/event',
    body: {},
  }),
};

export const triggerDefaults: Record<FlowTriggerType, FlowTrigger> = {
  manual: { type: 'manual' },
  webhook: { type: 'webhook' },
  scheduled: { type: 'scheduled', intervalMinutes: FLOW_LIMITS.intervalMinutesMin },
  'data.changed': { type: 'data.changed', modelId: '', ops: ['create'] },
};

export function createFlow(index: number): FlowDefinition {
  return {
    id: `flow${index + 1}`,
    title: `新建流程 ${index + 1}`,
    trigger: { type: 'manual' },
    steps: [],
  };
}

export function addFlow(payload: FlowsPayload): FlowsPayload {
  const blocked = guardAddFlow(payload.flows.length);
  assert(!blocked, blocked!);
  const flow = createFlow(payload.flows.length);
  return { ...payload, flows: [...payload.flows, flow] };
}

export function removeFlow(payload: FlowsPayload, flowId: string): FlowsPayload {
  return { ...payload, flows: payload.flows.filter((flow) => flow.id !== flowId) };
}

export function patchFlowMeta(
  payload: FlowsPayload,
  flowId: string,
  patch: Partial<Pick<FlowDefinition, 'id' | 'title'>>,
): FlowsPayload {
  const flows = payload.flows.map((flow) => {
    if (flow.id !== flowId) return flow;
    const next = { ...flow, ...patch };
    if (patch.id !== undefined) {
      assert(flowIdPattern.test(next.id), `流程 id ${next.id} 不符合 ^[a-zA-Z][a-zA-Z0-9_.-]*$`);
      assert(
        !payload.flows.some((other) => other.id === patch.id && other !== flow),
        `流程 id ${next.id} 已被占用`,
      );
    }
    assert(next.title.trim().length > 0, '流程名称不能为空');
    return next;
  });
  return { ...payload, flows };
}

export function patchTrigger(
  payload: FlowsPayload,
  flowId: string,
  patch: Partial<FlowTrigger>,
): FlowsPayload {
  const flows = payload.flows.map((flow) => {
    if (flow.id !== flowId) return flow;
    if (patch.type !== undefined) {
      assert(FLOW_TRIGGER_TYPES.includes(patch.type), `触发器类型 ${patch.type} 不在白名单`);
      return { ...flow, trigger: { ...triggerDefaults[patch.type], ...patch } };
    }
    return { ...flow, trigger: { ...flow.trigger, ...patch } };
  });
  return { ...payload, flows };
}

/** 在主链（afterStepId 为 null 表示追加到末尾）或 forEach body 内添加步骤。 */
export function addStep(
  payload: FlowsPayload,
  flowId: string,
  options: { afterStepId?: string | null; bodyOf?: string; type: FlowStepType },
): FlowsPayload {
  const flows = payload.flows.map((flow) => {
    if (flow.id !== flowId) return flow;
    const step = stepDefaults[options.type]();
    step.id = nextStepId(flow);
    if (options.bodyOf) {
      const parent = flow.steps.find(
        (item) => item.id === options.bodyOf && item.type === 'forEach',
      );
      assert(parent && parent.type === 'forEach', `未找到循环步骤 ${options.bodyOf}`);
      const blocked = guardAddStep(parent.body.length, 'body');
      assert(!blocked, blocked!);
      return {
        ...flow,
        steps: flow.steps.map((item) =>
          item.type === 'forEach' && item.id === parent.id
            ? { ...item, body: [...item.body, step as BodyStep] }
            : item,
        ),
      };
    }
    const blocked = guardAddStep(flow.steps.length, 'chain');
    assert(!blocked, blocked!);
    const steps = [...flow.steps];
    const afterIndex = options.afterStepId
      ? steps.findIndex((item) => item.id === options.afterStepId)
      : steps.length - 1;
    steps.splice(afterIndex + 1, 0, step);
    return { ...flow, steps };
  });
  return { ...payload, flows };
}

export function removeStep(
  payload: FlowsPayload,
  flowId: string,
  stepId: string,
): FlowsPayload {
  const flows = payload.flows.map((flow) => {
    if (flow.id !== flowId) return flow;
    const steps = flow.steps.filter((step) => step.id !== stepId);
    if (steps.length === flow.steps.length) {
      return {
        ...flow,
        steps: flow.steps.map((step) =>
          step.type === 'forEach'
            ? { ...step, body: step.body.filter((item) => item.id !== stepId) }
            : step,
        ),
      };
    }
    return { ...flow, steps };
  });
  return { ...payload, flows };
}

export function patchStep(
  payload: FlowsPayload,
  flowId: string,
  stepId: string,
  patch: Partial<FlowStep>,
): FlowsPayload {
  const flows = payload.flows.map((flow) => {
    if (flow.id !== flowId) return flow;
    const patchInPlace = (list: FlowStep[]): FlowStep[] =>
      list.map((step) => {
        if (step.id !== stepId) {
          return step.type === 'forEach'
            ? { ...step, body: patchInPlace(step.body) as BodyStep[] }
            : step;
        }
        const next = { ...step, ...patch } as FlowStep;
        if (patch.type !== undefined && patch.type !== step.type) {
          assert(FLOW_STEP_TYPES.includes(patch.type), `动作类型 ${patch.type} 不在白名单`);
          const replacement = stepDefaults[patch.type]();
          replacement.id = step.id;
          return replacement;
        }
        return next;
      });
    return { ...flow, steps: patchInPlace(flow.steps) };
  });
  return { ...payload, flows };
}

export const emptyPayload = emptyFlowsPayload;
