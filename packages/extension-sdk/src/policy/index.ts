// Extension policy 唯一入口（TS 语义权威）。CLI、collectExtensions、node sidecar
// 复用同一套规则函数；Java 只做结构校验，不复刻规则（P4-SPEC §5.1）。
import type { ExtensionDescriptor, ExtensionIssue } from '../types.ts';
import { checkDescriptor, type DescriptorContext } from './descriptor.ts';
import { lintExtensionSource } from './source.ts';

export { checkDescriptor, isCodeHash, asDescriptor, type DescriptorContext } from './descriptor.ts';
export { lintExtensionSource } from './source.ts';
export { isStrictSemver, parseSemver, parseRange, satisfiesRange, isCompatibleLine } from './semver.ts';

/** 源码 + Descriptor 一站式审查；返回逐条 file:line:rule 诊断。 */
export function checkExtensionPackage(
  descriptor: unknown,
  sources: readonly { file: string; content: string }[],
  ctx: DescriptorContext,
): ExtensionIssue[] {
  const issues = checkDescriptor(descriptor, ctx);
  for (const source of sources) issues.push(...lintExtensionSource(source.content, source.file));
  return issues;
}

/** CLI 结构化输出（§7.2：逐条列 文件:行:规则，不用空 catch）。 */
export function formatIssue(issue: ExtensionIssue): string {
  return `${issue.file}:${issue.line}:${issue.rule} ${issue.message}`;
}

/** 从 issue 推导归一化失败原因（§9.2）。 */
export function failureReason(issues: readonly ExtensionIssue[]) {
  if (issues.some((i) => i.rule === 'E-EXT-10' || i.rule === 'E-EXT-05')) return 'policy_violation' as const;
  if (issues.some((i) => i.rule === 'E-EXT-06')) return 'license_denied' as const;
  if (issues.some((i) => i.rule === 'E-EXT-07')) return 'hash_mismatch' as const;
  if (issues.some((i) => i.rule === 'E-EXT-11' || i.rule === 'allowlist.version')) return 'incompatible' as const;
  return 'invalid_descriptor' as const;
}

export function isDescriptor(value: unknown): value is ExtensionDescriptor {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}
