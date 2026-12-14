// 构建期 registry 聚合（P4-SPEC §4）：allowlist → Descriptor → policy → 与
// 现状同构的 ReactMaterials + contracts。运行时无 collect、无 fetch。
import type { ComponentType } from 'react';
import type {
  CollectInput, CollectOutput, ExtensionIssue, ExtensionResult, ExtensionDescriptor,
} from './types.ts';
import {
  DIMLU_EXTENSIONS_KEY, EXTENSION_SCHEMA_VERSION, HOST_VERSION, SDK_VERSION, LIMITS,
} from './types.ts';
import { checkDescriptor } from './policy/descriptor.ts';

/** 配置错误大声失败（§9.3）：携带逐条 issue，调用方可直接结构化报错。 */
export class ExtensionCollectError extends Error {
  readonly issues: readonly ExtensionIssue[];
  constructor(issues: readonly ExtensionIssue[]) {
    super(`扩展聚合失败：${issues.map((i) => `${i.rule}@${i.file}:${i.message}`).join('; ')}`);
    this.name = 'ExtensionCollectError';
    this.issues = issues;
  }
}

function issue(rule: string, message: string, file = 'dimlu.extensions.allowlist'): ExtensionIssue {
  return { file, line: 0, rule, message };
}

/**
 * collectExtensionsResult 是归一化入口；collectExtensions 保留同步抛错形态供构建期装配使用。
 * 未装扩展时直接返回 builtin 原对象引用——前端零业务行为变化（AC-EX-11）。
 */
export function collectExtensionsResult(input: CollectInput): ExtensionResult<CollectOutput> {
  const hostVersion = input.hostVersion ?? HOST_VERSION;
  const sdkVersion = input.sdkVersion ?? SDK_VERSION;
  const allowlist = input.allowlist ?? [];
  const resolved = input.resolved ?? [];
  const problems: ExtensionIssue[] = [];

  if (allowlist.length > LIMITS.maxExtensionsPerApp)
    problems.push(issue('allowlist.limit', `扩展数 ${allowlist.length} 超过上限 ${LIMITS.maxExtensionsPerApp}`));

  // 闸门二：allowlist 显式声明固定版本；缺失引用/版本漂移大声失败，不静默兜底。
  for (const entry of allowlist) {
    const found = resolved.filter((r) => (r.descriptor.name ?? r.descriptor.id) === entry.name);
    if (found.length === 0) {
      problems.push(issue('allowlist.missing', `扩展 ${entry.name}@${entry.version} 已登记但未解析到包`));
      continue;
    }
    if (!found.some((r) => r.descriptor.version === entry.version))
      problems.push(issue('allowlist.version', `扩展 ${entry.name} allowlist=${entry.version}，实际=${found.map((r) => r.descriptor.version).join(',')}`));
  }
  for (const r of resolved) {
    const name = r.descriptor.name ?? r.descriptor.id;
    if (!allowlist.some((e) => e.name === name))
      problems.push(issue('allowlist.unregistered', `扩展 ${name} 未在 allowlist 登记，拒绝加载`, 'extension.descriptor.json'));
  }

  const ordered: ExtensionDescriptor[] = [];
  for (const entry of allowlist) {
    const found = resolved.find(
      (r) => (r.descriptor.name ?? r.descriptor.id) === entry.name && r.descriptor.version === entry.version,
    );
    if (found) ordered.push(found.descriptor);
  }

  const knownIds: string[] = [];
  const knownTypes = Object.keys(input.builtin.materials);
  for (const descriptor of ordered) {
    problems.push(...checkDescriptor(descriptor, { hostVersion, sdkVersion, knownIds, knownTypes }));
    knownIds.push(descriptor.id);
    for (const material of descriptor.materials) knownTypes.push(material.type);
  }
  if (knownTypes.length > LIMITS.maxMaterialTypes)
    problems.push(issue('allowlist.limit', `物料 type 总数 ${knownTypes.length} 超过上限 ${LIMITS.maxMaterialTypes}`));
  if (problems.length) {
    const reason = problems.some((p) => p.rule === 'E-EXT-06')
      ? 'license_denied'
      : problems.some((p) => p.rule === 'E-EXT-11' || p.rule === 'allowlist.version')
        ? 'incompatible'
        : 'policy_violation';
    return { ok: false, reason, detail: problems.map((p) => `${p.file}:${p.rule} ${p.message}`).join('; '), issues: problems };
  }

  // 无扩展 fast path：保持 builtin 原引用与顺序，渲染链逐字节等价。
  if (ordered.length === 0) {
    return { ok: true, value: { materials: input.builtin.materials, contracts: input.builtin.contracts, declaration: { schemaVersion: EXTENSION_SCHEMA_VERSION, extensions: [] } } };
  }

  const materials: Record<string, ComponentType<any>> = { ...input.builtin.materials };
  const contracts: Record<string, (typeof input.builtin.contracts)[string]> = { ...input.builtin.contracts };
  for (const entry of allowlist) {
    const resolvedEntry = resolved.find(
      (r) => (r.descriptor.name ?? r.descriptor.id) === entry.name && r.descriptor.version === entry.version,
    )!;
    Object.assign(materials, resolvedEntry.materials);
    for (const material of resolvedEntry.descriptor.materials)
      contracts[material.type] = material.contract;
  }
  return { ok: true, value: { materials, contracts, declaration: { schemaVersion: EXTENSION_SCHEMA_VERSION, extensions: ordered } } };
}

export function collectExtensions(input: CollectInput): CollectOutput {
  const result = collectExtensionsResult(input);
  if (!result.ok)
    throw new ExtensionCollectError(result.issues ?? [issue(result.reason, result.detail)]);
  return result.value;
}

/** 把声明写入已有 extensions 位（不动顶层字段与 schemaVersion）。 */
export function withExtensionDeclaration<T extends { extensions?: Record<string, unknown> }>(
  schema: T,
  declaration: CollectOutput['declaration'],
): T {
  return { ...schema, extensions: { ...schema.extensions, [DIMLU_EXTENSIONS_KEY]: declaration } };
}
