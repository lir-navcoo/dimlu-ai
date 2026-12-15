// P4-SPEC-ORCHESTRATION §3.2：Flow 声明类型（契约字段，与 flow-model.v0.1.json 对齐）。
// 本文件只承载类型与读取辅助，零校验语义（校验在 packages/schema/validate-flows.ts，
// 翻译在 translate.ts）——单一声明权威的 TS 权威分工。

export interface FlowPathRef {
  $path: string;
}

export type Literal =
  | string
  | number
  | boolean
  | null
  | { [key: string]: unknown }
  | unknown[];

export type LiteralOrPath = Literal | FlowPathRef;

export type TriggerType = 'manual' | 'scheduled' | 'data.changed' | 'webhook';

export interface FlowTrigger {
  type: TriggerType;
  /** scheduled 二选一：intervalMinutes ∈ [5,1440]。 */
  intervalMinutes?: number;
  /** scheduled 二选一：HH:mm（服务器本地时区）。 */
  dailyAt?: string;
  /** data.changed：模型 id 与监听操作集（至少一项）。 */
  modelId?: string;
  ops?: ('create' | 'update' | 'delete')[];
}

export interface QueryStep {
  id: string;
  type: 'query';
  transportId: string;
  input?: Record<string, unknown>;
}

export interface CreateRowStep {
  id: string;
  type: 'createRow';
  modelId: string;
  data: Record<string, LiteralOrPath>;
}

export interface UpdateRowStep {
  id: string;
  type: 'updateRow';
  modelId: string;
  rowId: FlowPathRef;
  data: Record<string, LiteralOrPath>;
}

export interface DeleteRowStep {
  id: string;
  type: 'deleteRow';
  modelId: string;
  rowId: FlowPathRef;
}

export interface ConditionStep {
  id: string;
  type: 'condition';
  left: FlowPathRef;
  op: 'eq' | 'ne' | 'gt' | 'lt' | 'gte' | 'lte' | 'exists';
  right?: LiteralOrPath;
  onFalse?: 'skipRest';
}

export interface ForEachStep {
  id: string;
  type: 'forEach';
  items: FlowPathRef;
  body: BodyStep[];
}

export type BodyStep =
  | QueryStep
  | CreateRowStep
  | UpdateRowStep
  | DeleteRowStep
  | ConditionStep;

export type Step =
  | QueryStep
  | CreateRowStep
  | UpdateRowStep
  | DeleteRowStep
  | ConditionStep
  | ForEachStep;

export interface Flow {
  id: string;
  title: string;
  trigger: FlowTrigger;
  steps: Step[];
}

export interface FlowsPayload {
  schemaVersion: '0.1.0';
  flows: Flow[];
}

/** 引擎 process key = flow id（§3.2）；翻译产物的内容寻址哈希由调用方计算。 */
export function isPathRef(value: unknown): value is FlowPathRef {
  return (
    value !== null &&
    typeof value === 'object' &&
    !Array.isArray(value) &&
    typeof (value as Record<string, unknown>).$path === 'string'
  );
}

/** 步骤类型白名单（§4.2 六类）；body 内禁 forEach（§3.2 深度=1）。 */
export const STEP_TYPES = [
  'query',
  'createRow',
  'updateRow',
  'deleteRow',
  'condition',
  'forEach',
] as const;

export const BODY_STEP_TYPES = [
  'query',
  'createRow',
  'updateRow',
  'deleteRow',
  'condition',
] as const;
