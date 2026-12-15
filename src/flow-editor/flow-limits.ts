import type { FlowsPayload } from '../../packages/flow-model/flow-types';
import { validateFlows, type FlowValidateContext } from '../../packages/schema/validate-flows';
import type { Issue } from '../../packages/schema/types';
import type { FlowIssue } from '../../packages/flow-model/flow-types';

/**
 * 编辑器侧就地拦截（AC-OR-19，与 flow.size.limit / flow.loop.limit 同源）。
 * 数值逐字取自 P4-SPEC-ORCHESTRATION §6.2 issue code 集与 §3.2 契约。
 * 语义校验唯一产地 = packages/schema/validate-flows.ts（§6.1 判据 1 的前端延伸：
 * 编辑器零平行实现，issue 检测全部委托权威，本文件只保留 UI 准入判定与委托适配）。
 */
export const FLOW_LIMITS = {
  maxFlows: 20,
  maxChainSteps: 20,
  maxBodySteps: 10,
  intervalMinutesMin: 5,
  intervalMinutesMax: 1440,
} as const;

/** 就地拦截的准入判定：返回 null 表示允许，否则返回给用户的拦截文案。 */
export function guardAddFlow(count: number): string | null {
  return count >= FLOW_LIMITS.maxFlows
    ? `流程数量已达上限 ${FLOW_LIMITS.maxFlows}（与 flow.size.limit 同源），无法新建`
    : null;
}

export function guardAddStep(count: number, scope: 'chain' | 'body'): string | null {
  const limit = scope === 'chain' ? FLOW_LIMITS.maxChainSteps : FLOW_LIMITS.maxBodySteps;
  const code = scope === 'chain' ? 'flow.size.limit' : 'flow.loop.limit';
  return count >= limit ? `步骤数已达上限 ${limit}（与 ${code} 同源），无法添加` : null;
}

/** 从应用草稿 schema 提取校验上下文（模型/连接声明，供 flow.model.missing / flow.transport.missing 判定）。 */
export function flowValidateContext(schema: {
  extensions?: Record<string, unknown>;
}): FlowValidateContext {
  const dataModels = schema.extensions?.['dimlu:dataModels'] as
    | { models?: { id?: unknown }[] }
    | undefined;
  const connections = schema.extensions?.['dimlu:connections'] as
    | { queries?: Record<string, unknown> }
    | undefined;
  return {
    modelIds: new Set(
      (Array.isArray(dataModels?.models) ? dataModels.models : [])
        .filter((model) => typeof model?.id === 'string')
        .map((model) => model.id as string),
    ),
    transportIds: new Set(Object.keys(connections?.queries ?? {})),
  };
}

const emptyContext: FlowValidateContext = { modelIds: new Set(), transportIds: new Set() };

/** 把权威 issue 的 /extensions/dimlu:flows/flows/N/... 路径规范化为 /flows/N/...。 */
function normalizePath(path: string): string {
  const marker = '/flows/';
  const index = path.indexOf(marker);
  return index >= 0 ? path.slice(index) : path;
}

/**
 * 流程声明语义校验（委托 TS 权威 validateFlows，§6.2 issue code 全集）。
 * ctx 缺省为空集：编辑中未声明的 model/transport 引用会就地标注为 missing，与发布行为一致。
 */
export function validateFlowDeclaration(
  payload: FlowsPayload,
  context: FlowValidateContext = emptyContext,
): FlowIssue[] {
  const issues: Issue[] = validateFlows({ extensions: { 'dimlu:flows': payload } }, context);
  return issues.map((issue) => ({ ...issue, path: normalizePath(issue.path) }));
}

/** 把 issue 路径（已规范化为 /flows/N/... 前缀）映射为 flowId/stepId，便于图上就地标注。 */
export function annotateIssues(payload: FlowsPayload, issues: FlowIssue[]): FlowIssue[] {
  return issues.map((issue) => {
    const segments = issue.path.split('/').filter(Boolean);
    if (segments[0] !== 'flows') return issue;
    const flowIndex = Number(segments[1]);
    const flow = Number.isInteger(flowIndex) ? payload.flows[flowIndex] : undefined;
    if (!flow) return issue;
    const stepIndex = segments[2] === 'steps' ? Number(segments[3]) : undefined;
    const step =
      stepIndex !== undefined && Number.isInteger(stepIndex) ? flow.steps[stepIndex] : undefined;
    return { ...issue, flowId: flow.id, stepId: step?.id };
  });
}
