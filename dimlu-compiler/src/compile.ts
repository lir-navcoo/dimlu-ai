// P3 Node 编译服务——编译入口。
// 语义权威复用（P3-SPEC §5.4，ADR-0002「跑同一个 npm 包」）：本文件只做装配，不含任何校验逻辑。
// P4-SPEC-ORCHESTRATION §6.2：流程声明校验（flow.* issue code 唯一产地）与 JSON→BPMN 确定性
// 翻译在此接入；bpmnHash = 翻译产物 sha256（翻译权威在 TS，内容寻址哈希随翻译产出）。
import { createHash } from 'node:crypto';
import { validateApplication } from '../../packages/schema/validate.ts';
import { validateFlows } from '../../packages/schema/validate-flows.ts';
import { translateFlow } from '../../packages/runtime/flow/translate.ts';
import type { FlowsPayload } from '../../packages/runtime/flow/flow-model.ts';
import { registry } from '../../src/materials.tsx';

/** compilerVersion 白名单常量（P3-SPEC §6.3 契约 C5：代码常量写死，升级走发版）。 */
export const COMPILER_VERSION = 'node-0.1.0';
/** irFormat 定案（P3-SPEC §2.3 契约 C2：本批不引入 plan IR，仍为 application-schema@0.1）。 */
export const IR_FORMAT = 'application-schema@0.1';

export interface Diagnostic {
  path: string;
  code: string;
  message: string;
}

export interface TranslatedFlow {
  flowId: string;
  bpmnXml: string;
  bpmnHash: string;
}

/**
 * 深度校验唯一入口：与浏览器侧编辑器同一份 validateApplication（packages/schema/validate.ts）
 * + 同一份 registry（src/materials.tsx 的契约集构造）+ 流程声明校验（validate-flows）。
 * 纯函数：同输入必同输出，无副作用、无 IO（schema 文件读取除外）、无 document hash/digest
 * （canonical 仍 Java 唯一实现，§5.2 红线；bpmnHash 是翻译产物哈希，属翻译权威辖区）。
 */
export function compileDocument(document: unknown): Diagnostic[] {
  const issues = validateApplication(document, registry);
  issues.push(...flowContextIssues(document));
  return issues;
}

/** 从 document 提取 dimlu:dataModels / dimlu:connections 声明 id 集（flow.* 引用存在性判据）。 */
export function flowContextIssues(document: unknown): Diagnostic[] {
  const extensions = (document as { extensions?: Record<string, unknown> })?.extensions;
  const modelIds = new Set<string>();
  const models = extensions?.['dimlu:dataModels'] as { models?: { id?: unknown }[] } | undefined;
  for (const model of models?.models ?? []) {
    if (typeof model?.id === 'string') modelIds.add(model.id);
  }
  const transportIds = new Set<string>();
  const connections = extensions?.['dimlu:connections'] as
    | { queries?: Record<string, unknown> }
    | undefined;
  for (const transportId of Object.keys(connections?.queries ?? {})) {
    transportIds.add(transportId);
  }
  return validateFlows(document, { modelIds, transportIds }) as Diagnostic[];
}

/** sha256 hex（翻译产物内容寻址；同一声明两次翻译必同哈希，AC-OR-02 黄金锚点）。 */
export function sha256Hex(text: string): string {
  return createHash('sha256').update(text, 'utf8').digest('hex');
}

/**
 * 流程声明翻译（§6.2）：校验 + 逐流程确定性翻译 + bpmnHash 计算。
 * diagnostics 非空时不产出翻译（冻结链：校验不过不发布）。
 */
export function translateFlows(document: unknown): { diagnostics: Diagnostic[]; flows: TranslatedFlow[] } {
  const diagnostics = flowContextIssues(document);
  if (diagnostics.length > 0) return { diagnostics, flows: [] };
  const payload = ((document as { extensions?: Record<string, unknown> })?.extensions?.['dimlu:flows'] ??
    null) as FlowsPayload | null;
  if (payload === null || !Array.isArray(payload.flows)) return { diagnostics, flows: [] };
  const flows: TranslatedFlow[] = payload.flows.map((flow) => {
    const bpmnXml = translateFlow(flow);
    return { flowId: flow.id, bpmnXml, bpmnHash: sha256Hex(bpmnXml) };
  });
  return { diagnostics, flows };
}
