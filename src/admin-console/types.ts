/**
 * C6 数据后台契约类型（P4-SPEC-CONSOLE §3.2/§4/§5/§6）。
 * 形状逐字段对齐后端控制器与 openapi（#22–27/#29/#30/#35–37/#42/#43）；
 * 服务端为权威，本文件只做消费侧声明，不改契约字段。
 */

/** 通用分页信封（P1-SPEC §4.1）：{items,total,page,limit,hasMore}，limit≤100。 */
export interface PageResult<T> {
  items: T[];
  total: number;
  page: number;
  limit: number;
  hasMore: boolean;
}

/** 服务端 422/400 issue 形状（P4-SPEC-DATA §4.4 data.issues）。 */
export interface IssueView {
  path: string;
  code: string;
  message: string;
}

// ---- #35–37 成员管理（P4-SPEC-RBAC §6.5）----

export interface MemberView {
  userId: string;
  role: 'admin' | 'editor' | 'viewer';
  createdAt: string;
  updatedAt: string;
}

// ---- #38–42 连接管理（P4-SPEC-INTEGRATION §5.2）----

export type CredentialSource = 'env' | 'encrypted' | null;

export interface ConnectionView {
  id: string;
  name: string;
  kind: 'postgres' | 'http';
  endpoint: string;
  /** 列表响应不回 credentialEnv 值；credentialSource 是来源唯一暴露面。 */
  credentialSource: CredentialSource;
  createdAt: string;
  updatedAt?: string;
}

/** #42 测试结果：reason 五分类（C5 §5.2-3），不含 host/凭据。 */
export interface ConnectionTestResult {
  ok: boolean;
  reason?: 'credential_missing' | 'credential_decrypt' | 'unreachable' | 'allowlist_denied' | 'timeout';
  latencyMs: number;
}

// ---- #22–26 数据行（P4-SPEC-DATA §4.2）----

export interface DataRowView {
  id: string;
  data: Record<string, unknown>;
  version: number;
  createdAt: string;
  updatedAt: string;
}

// ---- #27 统一查询（P4-SPEC-DATA §4.3）----

export interface QueryResultView {
  rows: Record<string, unknown>[];
  total?: number;
  truncated: boolean;
  source: 'model' | 'sql' | 'http';
}

// ---- #29/#30 流程运行历史（P4-SPEC-ORCHESTRATION §7.2）----

export interface FlowRunProjection {
  processInstanceId: string;
  flowId: string;
  triggerType: string;
  businessKey: string | null;
  startTime: string | null;
  endTime: string | null;
  durationMs: number | null;
  state: 'running' | 'completed' | 'failed';
}

export interface FlowRunStep {
  activityId: string;
  name: string | null;
  type: string;
  startTime: string | null;
  endTime: string | null;
  status: string;
}

export interface FlowRunDetail {
  processInstanceId: string;
  flowId: string;
  triggerType: string;
  businessKey: string | null;
  state: string;
  startTime: string | null;
  endTime: string | null;
  steps: FlowRunStep[];
  lastError: string | null;
  initiator: string | null;
}

// ---- active release 声明（data-model.v0.1.json 载荷，只读展示）----

export type DataFieldType = 'string' | 'number' | 'integer' | 'boolean' | 'object' | 'array' | 'null';

export interface DataFieldDecl {
  id: string;
  type: DataFieldType;
  required?: boolean;
  enum?: unknown[];
  minimum?: number;
  maximum?: number;
  minLength?: number;
  maxLength?: number;
}

export interface DataModelDecl {
  id: string;
  title: string;
  fields: DataFieldDecl[];
}

export interface DataModelsPayload {
  schemaVersion?: string;
  models?: DataModelDecl[];
}

export interface QueryDecl {
  kind: 'model' | 'sql' | 'http';
  modelId?: string;
  connectionId?: string;
  fields?: string[];
  filter?: Record<string, unknown>;
  sort?: string;
  limit?: number;
  template?: string;
  pathTemplate?: string;
  /** 声明参数：键 = 参数名，值 = 字面量（#27 input 参数表单的生成依据）。 */
  params?: Record<string, string | number | boolean | null>;
}

export interface ConnectionsPayload {
  connections?: { id: string; name: string; kind: string; endpoint: string; credentialEnv?: string }[];
  queries?: Record<string, QueryDecl>;
}

/** #43 导出结果（前端核对 X-Dimlu-Export-Total 与实际 CSV 行数，AC-CN-07）。 */
export interface ExportOutcome {
  filename: string;
  declaredTotal: number | null;
  rowCount: number;
  /** true = 行数一致，可静默交付；false = 提示「导出不完整，请重试」。 */
  verified: boolean;
}
