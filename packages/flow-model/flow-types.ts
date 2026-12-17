/**
 * 契约类型唯一产地 = packages/runtime/flow/flow-model.ts（后端签发，前端零复制、零平行定义）。
 * 本文件只是前端表现层的引用别名 + UI 标签 + draft 读写辅助；不含任何校验语义
 * （语义校验唯一产地 = packages/schema/validate-flows.ts，编辑器通过 flow-limits.ts 委托调用）。
 */
export type {
  FlowPathRef,
  Literal,
  LiteralOrPath,
  TriggerType,
  FlowTrigger,
  QueryStep,
  CreateRowStep,
  UpdateRowStep,
  DeleteRowStep,
  ConditionStep,
  ForEachStep,
  BodyStep,
  Step,
  Flow,
  FlowsPayload,
} from '../runtime/flow/flow-model';
export { isPathRef, STEP_TYPES, BODY_STEP_TYPES } from '../runtime/flow/flow-model';
export type { Json } from '../schema/types';

import type { Flow, FlowsPayload, Step, TriggerType } from '../runtime/flow/flow-model';
import type { Json } from '../schema/types';
import { STEP_TYPES } from '../runtime/flow/flow-model';
import type { ConditionStep } from '../runtime/flow/flow-model';

/** 编辑器 UI 别名（与契约同物异名，方便表现层阅读）。 */
export type FlowDefinition = Flow;
export type FlowStep = Step;
export type FlowChainStep = import('../runtime/flow/flow-model').BodyStep;
export type FlowStepType = (typeof STEP_TYPES)[number];
export type FlowTriggerType = TriggerType;
export type FlowConditionOp = ConditionStep['op'];
/** UI 侧别名：与 STEP_TYPES 同一常量（零复制）。 */
export const FLOW_STEP_TYPES = STEP_TYPES;

/** 前端表现层常量（选择项/标签，无校验语义）。 */
export const FLOWS_EXTENSION_KEY = 'dimlu:flows' as const;
export const FLOWS_SCHEMA_VERSION = '0.1.0' as const;

export const FLOW_TRIGGER_TYPES = ['manual', 'scheduled', 'data.changed', 'webhook'] as const;
export const FLOW_CONDITION_OPS = ['eq', 'ne', 'gt', 'lt', 'gte', 'lte', 'exists'] as const;
export const FLOW_TRIGGER_OPS = ['create', 'update', 'delete'] as const;
/** body 白名单（= 契约 §3.2 + C5 §4.5 notifyWebhook，与 BODY_STEP_TYPES 同源）。 */
export const FLOW_BODY_STEP_TYPES = [
  'query',
  'createRow',
  'updateRow',
  'deleteRow',
  'condition',
  'notifyWebhook',
] as const;

export const STEP_TYPE_LABELS: Record<FlowStepType, string> = {
  query: '查询',
  createRow: '新建行',
  updateRow: '更新行',
  deleteRow: '删除行',
  condition: '条件门',
  forEach: '循环',
  notifyWebhook: '通知',
};
export const TRIGGER_TYPE_LABELS: Record<FlowTriggerType, string> = {
  manual: '手动触发',
  scheduled: '定时触发',
  'data.changed': '数据变更',
  webhook: 'Webhook',
};

/** 编辑器就地标注的 issue（path/code/message + 可选锚点）。 */
export interface FlowIssue {
  /** 声明内路径，规范化为 /flows/<n>/... 前缀。 */
  path: string;
  code: string;
  message: string;
  /** 就地标注锚点：指向 flow id 或 step id，缺省挂在画布级。 */
  flowId?: string;
  stepId?: string;
}

export const flowIdPattern = /^[a-zA-Z][a-zA-Z0-9_.-]*$/;

/** 从应用草稿 schema 读取流程声明载荷；形状不符返回 undefined（不静默修补）。 */
export function readFlowsPayload(schema: {
  extensions?: Record<string, Json>;
}): FlowsPayload | undefined {
  const value = schema.extensions?.[FLOWS_EXTENSION_KEY];
  if (value === undefined) return undefined;
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return undefined;
  const payload = value as Partial<FlowsPayload>;
  if (payload.schemaVersion !== FLOWS_SCHEMA_VERSION || !Array.isArray(payload.flows)) return undefined;
  return payload as FlowsPayload;
}

/** 写回应用草稿 schema 的扩展位（纯函数，返回新对象）。 */
export function writeFlowsPayload(
  schema: { extensions?: Record<string, Json> },
  payload: FlowsPayload | undefined,
): { extensions?: Record<string, Json> } {
  const extensions = { ...(schema.extensions ?? {}) };
  if (payload) extensions[FLOWS_EXTENSION_KEY] = payload as unknown as Json;
  else delete extensions[FLOWS_EXTENSION_KEY];
  return { extensions };
}

export const emptyFlowsPayload = (): FlowsPayload => ({
  schemaVersion: FLOWS_SCHEMA_VERSION,
  flows: [],
});
