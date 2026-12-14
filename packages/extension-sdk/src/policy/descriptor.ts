// Descriptor 静态校验：实现 E-EXT-05/06/07/10/11 与契约 §3.2 字段约束。
// 只做结构/语义判定，不做 IO、不读文件（外部不可信输入在编译期边界校验，§9.4）。
import type { ExtensionDescriptor, ExtensionIssue, ExtensionMaterial } from '../types.ts';
import { isStrictSemver, isCompatibleLine, parseRange, satisfiesRange } from './semver.ts';

const ID_RE = /^@[a-z0-9-]+\/[a-z0-9-]+$/;
const MATERIAL_TYPE_RE = /^ui\.[a-zA-Z][a-zA-Z0-9]*$/;
const ENTRY_RE = /^\.{1,2}\/(?:[A-Za-z0-9._-]+\/)*[A-Za-z0-9._-]+\.js$/;
const HASH_RE = /^sha256:[0-9a-f]{64}$/;
// SPDX 白名单（fail-closed）：GPL 家族一律禁入（E-EXT-06，§5.4 许可证门禁）。
const SPDX_ALLOW = new Set([
  'MIT', 'MIT-0', 'Apache-2.0', 'BSD-2-Clause', 'BSD-3-Clause', '0BSD',
  'ISC', 'MPL-2.0', 'Unlicense', 'CC0-1.0',
]);
const GPL_FAMILY = /^(a?gpl|lgpl)(-[0-9.]+(only|or-later)?)?$/i;

export interface DescriptorContext {
  hostVersion: string;
  sdkVersion: string;
  knownIds?: readonly string[];
  knownTypes?: readonly string[];
  /** 包级 codeHash 期望值（由构建产物计算后从 CLI 传入；本函数只比对，不算哈希）。 */
  expectedCodeHash?: string;
}

export function isCodeHash(value: unknown): value is string {
  return typeof value === 'string' && HASH_RE.test(value);
}

function checkMaterial(
  material: ExtensionMaterial,
  at: string,
  file: string,
  knownTypes: readonly string[],
  issues: ExtensionIssue[],
): void {
  const add = (rule: string, message: string) =>
    issues.push({ file, line: 0, rule, message: `${at}: ${message}` });
  if (typeof material.type !== 'string' || !MATERIAL_TYPE_RE.test(material.type))
    add('E-EXT-08', `物料 type ${String(material.type)} 不符合 ui.<Name> 命名空间`);
  else if (knownTypes.includes(material.type))
    add('E-EXT-08', `物料 type ${material.type} 与已注册物料碰撞，拒绝静默覆盖`);
  if (typeof material.entry !== 'string' || !ENTRY_RE.test(material.entry))
    add('invalid_descriptor', `entry ${String(material.entry)} 必须是包内相对 .js 路径`);
  if (!isCodeHash(material.codeHash))
    add('E-EXT-07', `codeHash ${String(material.codeHash)} 必须是 sha256:<64hex>`);
  const contract = material.contract as { version?: unknown; props?: unknown } | undefined;
  if (!contract || typeof contract.version !== 'string' || typeof contract.props !== 'object' || !contract.props)
    add('invalid_descriptor', 'contract 必须含 version 与 props（对齐 extendedContracts 形态）');
}

/** 返回逐条结构化 issue（文件/行/规则/消息）；空数组 = 通过。 */
export function checkDescriptor(value: unknown, ctx: DescriptorContext, file = 'extension.descriptor.json'): ExtensionIssue[] {
  const issues: ExtensionIssue[] = [];
  const add = (rule: string, field: string, message: string) =>
    issues.push({ file, line: 0, rule, message: `${field}: ${message}` });
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    add('invalid_descriptor', '(root)', 'Descriptor 必须是对象');
    return issues;
  }
  const d = value as Record<string, unknown>;
  const field = (key: string) => `/${key}`;

  if (typeof d.id !== 'string' || !ID_RE.test(d.id)) add('invalid_descriptor', field('id'), `期望 @scope/name，实际 ${String(d.id)}`);
  else if (ctx.knownIds?.includes(d.id)) add('E-EXT-08', field('id'), `扩展 ${d.id} 重复登记`);
  if (d.name !== undefined && d.name !== d.id)
    add('invalid_descriptor', field('name'), `name ${String(d.name)} 必须与 id ${String(d.id)} 一致`);
  if (!isStrictSemver(String(d.version))) add('invalid_descriptor', field('version'), `期望严格 semver，实际 ${String(d.version)}`);
  if (d.type !== 'material') add('invalid_descriptor', field('type'), `本批只支持 material，实际 ${String(d.type)}`);
  if (d.trust === 'sandboxed')
    add('E-EXT-10', field('trust'), 'trust=sandboxed 本批不实现、无消费者，编译期拒绝');
  else if (d.trust !== 'builtin' && d.trust !== 'bundled')
    add('invalid_descriptor', field('trust'), `trust 取值仅 builtin|bundled|sandboxed，实际 ${String(d.trust)}`);

  if (!isCodeHash(d.codeHash)) add('E-EXT-07', field('codeHash'), `包级 codeHash 必须是 sha256:<64hex>，实际 ${String(d.codeHash)}`);
  else if (ctx.expectedCodeHash && d.codeHash !== ctx.expectedCodeHash)
    add('E-EXT-07', field('codeHash'), `codeHash 与构建产物不符：期望 ${ctx.expectedCodeHash}，实际 ${d.codeHash}`);

  if (typeof d.license !== 'string' || GPL_FAMILY.test(d.license))
    add('E-EXT-06', field('license'), `许可证 ${String(d.license)} 属 GPL 家族或非法，禁入`);
  else if (!SPDX_ALLOW.has(d.license))
    add('E-EXT-06', field('license'), `许可证 ${String(d.license)} 不在 SPDX 白名单，禁入`);

  const capabilities = d.capabilities;
  if (!Array.isArray(capabilities) || capabilities.length === 0)
    add('E-EXT-05', field('capabilities'), 'capabilities 必须非空数组');
  else
    for (const [index, capability] of capabilities.entries())
      if (capability !== 'render')
        add('E-EXT-05', `${field('capabilities')}/${index}`, `能力 ${String(capability)} 无消费者/无授权模型，编译期拒绝`);

  if (typeof d.hostRange !== 'string' || !parseRange(d.hostRange))
    add('E-EXT-11', field('hostRange'), `hostRange ${String(d.hostRange)} 非法（禁止 latest/* 浮动）`);
  else if (!satisfiesRange(d.hostRange, ctx.hostVersion))
    add('E-EXT-11', field('hostRange'), `宿主 ${ctx.hostVersion} 不在 ${d.hostRange} 范围内`);
  if (typeof d.sdkVersion !== 'string' || !parseRange(d.sdkVersion))
    add('E-EXT-11', field('sdkVersion'), `sdkVersion ${String(d.sdkVersion)} 非法（禁止 latest/* 浮动）`);
  else if (!satisfiesRange(d.sdkVersion, ctx.sdkVersion))
    add('E-EXT-11', field('sdkVersion'), `运行时 SDK ${ctx.sdkVersion} 不满足 ${d.sdkVersion}`);
  else if (!isCompatibleLine(ctx.hostVersion, ctx.sdkVersion))
    add('E-EXT-11', field('sdkVersion'), `宿主 ${ctx.hostVersion} 与 SDK ${ctx.sdkVersion} 主版本不兼容`);

  const materials = d.materials;
  if (!Array.isArray(materials) || materials.length === 0)
    add('invalid_descriptor', field('materials'), 'materials 必须非空数组');
  else
    materials.forEach((m, i) => checkMaterial(m as ExtensionMaterial, `/materials/${i}`, file, ctx.knownTypes ?? [], issues));

  return issues;
}

export function asDescriptor(value: unknown): ExtensionDescriptor | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  return value as ExtensionDescriptor;
}
