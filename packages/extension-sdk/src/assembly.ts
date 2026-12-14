// 宿主装配器（F-1）：collectExtensions → 声明写入 schema 的 extensions 命名空间位。
// 这是「声明→bundle」链路的宿主侧消费者：构建/发布流程用它把聚合声明落进 ApplicationSchema，
// 经 validateApplication（node sidecar 同链）→ 编译进 ir → 被签名覆盖（AC-EX-03）。
import type { CollectInput, CollectOutput } from './types.ts';
import { collectExtensionsResult, ExtensionCollectError, withExtensionDeclaration } from './collect.ts';

/** 最小应用 schema 形状（extensions 位已由 application.v0.1 签发，不新增顶层字段）。 */
export interface ApplicationLike {
  schemaVersion?: string;
  extensions?: Record<string, unknown>;
}

export interface AssembledApplication<T extends ApplicationLike> {
  /** 写入 dimlu:extensions 声明后的新 schema（原对象不变）。 */
  schema: T;
  /** 本次聚合产物（materials/contracts/declaration），供装配日志与 bundle 断言复用。 */
  collected: CollectOutput;
}

/**
 * 一步装配：构建期读 allowlist → policy 校验 → 聚合 → 声明写入 extensions 位。
 * 失败大声抛 ExtensionCollectError（携带逐条 issue），不静默跳过（§9.3）。
 */
export function assembleApplication<T extends ApplicationLike>(
  schema: T,
  input: CollectInput,
): AssembledApplication<T> {
  const result = collectExtensionsResult(input);
  if (!result.ok)
    throw new ExtensionCollectError(result.issues ?? [{ file: 'dimlu.extensions.allowlist', line: 0, rule: result.reason, message: result.detail }]);
  return { schema: withExtensionDeclaration(schema, result.value.declaration), collected: result.value };
}
