// C9 扩展契约类型（P4-SPEC-EXTENSIBILITY §3/§7，架构师签发）。
// 本文件只定义类型与常量，不含任何网络/存储/凭据能力（E-EXT-02/03/05）。
import type { ComponentType } from 'react';
import type { ComponentContract } from '../../runtime/registry';

/** bundle 内扩展声明的固定命名空间（复用既有 extensions 位，不动 schemaVersion）。 */
export const DIMLU_EXTENSIONS_KEY = 'dimlu:extensions' as const;
export const EXTENSION_SCHEMA_VERSION = '0.1.0' as const;
/** 当前宿主与 SDK 主版本——兼容矩阵由 E-EXT-11 编译期校验。 */
export const HOST_VERSION = '0.1.0' as const;
export const SDK_VERSION = '0.1.0' as const;

export const LIMITS = {
  maxExtensionsPerApp: 20,
  maxMaterialTypes: 200,
  maxBundleBytes: 200 * 1024,
} as const;

/** 信任分层：T0 builtin / T1 bundled 本批支持；T2 sandboxed 仅留枚举位，编译期拒绝。 */
export type ExtensionTrust = 'builtin' | 'bundled' | 'sandboxed';
/** 能力白名单：本批只有 render；data/api/storage 明确无消费者、编译期拒绝。 */
export type ExtensionCapability = 'render';
export type ExtensionCapabilityClaim = ExtensionCapability | 'data' | 'api' | 'storage';

/** 归一化失败语义（P4-SPEC §9.2）：调用方只判断 reason，不猜 throw 来源。 */
export type ExtensionFailureReason =
  | 'invalid_descriptor'
  | 'policy_violation'
  | 'hash_mismatch'
  | 'incompatible'
  | 'license_denied';

export interface ExtensionFailure {
  ok: false;
  reason: ExtensionFailureReason;
  detail: string;
  /** 逐条诊断，供 CLI / 构建日志精确定位（文件:行:字段）。 */
  issues?: readonly ExtensionIssue[];
}
export type ExtensionResult<T> = { ok: true; value: T } | ExtensionFailure;

/** 单个物料声明：代码不进 JSON，只以 codeHash 引用同域静态资源。 */
export interface ExtensionMaterial {
  type: string;
  entry: string;
  codeHash: string;
  contract: ComponentContract;
}

/**
 * Descriptor 全字段——会内嵌进 ir.extensions["dimlu:extensions"] 被签名覆盖。
 * 字段以 P4-SPEC §3.2 签发的 id/version/trust/license/materials/capabilities 为准；
 * name 为 npm 包名别名（须等于 id），type 固定 material 落实「本批只做物料一类」，
 * 顶层 codeHash 是包级指纹（物料 codeHash 的确定性聚合，供验签边界整体比对）。
 */
export interface ExtensionDescriptor {
  id: string;
  name?: string;
  version: string;
  type: 'material';
  trust: ExtensionTrust;
  codeHash: string;
  displayName: string;
  hostRange: string;
  sdkVersion: string;
  license: string;
  materials: ExtensionMaterial[];
  capabilities: ExtensionCapabilityClaim[];
}

/** extensions["dimlu:extensions"] 载荷。 */
export interface ExtensionDeclaration {
  schemaVersion: typeof EXTENSION_SCHEMA_VERSION;
  extensions: ExtensionDescriptor[];
}

/** allowlist 条目（宿主构建配置 dimlu.extensions.allowlist）。 */
export interface AllowlistEntry {
  name: string;
  version: string;
  /** 构建期解析到本地包目录或已装配模块；不参与签名 JSON。 */
  resolve?: string;
}

/** 结构化诊断（与 node sidecar 的 issue 形状一致：文件/行/规则/消息）。 */
export interface ExtensionIssue {
  file: string;
  line: number;
  rule: string;
  message: string;
}

/** 构建期解析出的扩展物料（组件形态，与 builtin 同构）。 */
export interface ResolvedExtension {
  descriptor: ExtensionDescriptor;
  materials: Record<string, ComponentType<any>>;
}

/** 扩展包运行时导出面：defineExtension 产物 + 物料组件表。 */
export interface ExtensionPackageExports {
  descriptor: ExtensionDescriptor;
  materials: Record<string, ComponentType<any>>;
}

/** 构建期 collectExtensions 的输入/输出（产物仍是 ReactMaterials + contracts）。 */
export interface CollectInput {
  builtin: {
    materials: Record<string, ComponentType<any>>;
    contracts: Record<string, ComponentContract>;
  };
  allowlist?: readonly AllowlistEntry[];
  /** 构建期注入：按包名解析已装配扩展；未装扩展时为空数组，行为与现状逐字节一致。 */
  resolved?: readonly ResolvedExtension[];
  hostVersion?: string;
  sdkVersion?: string;
}
export interface CollectOutput {
  materials: Record<string, ComponentType<any>>;
  contracts: Record<string, ComponentContract>;
  /** 供 bundle 声明使用（Descriptor 全字段）；不含 JS 源码。 */
  declaration: ExtensionDeclaration;
}
