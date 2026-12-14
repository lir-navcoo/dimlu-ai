// 闸门三：同源静态资源路径 + 加载前 codeHash 比对（P4-SPEC §6.3）。
// 不符立即结构化报错、不降级为 builtin（§10.4）；不做运行时 fetch、不做 iframe 沙箱。
import type { ExtensionDescriptor } from './types.ts';
import { isCodeHash } from './policy/descriptor.ts';

export type ExtensionLoadReason = 'hash_mismatch' | 'invalid_descriptor';

export class ExtensionLoadError extends Error {
  readonly reason: ExtensionLoadReason;
  readonly detail: string;
  constructor(reason: ExtensionLoadReason, detail: string) {
    super(`${reason}: ${detail}`);
    this.name = 'ExtensionLoadError';
    this.reason = reason;
    this.detail = detail;
  }
}

/** 同域静态资源 URL（无 CDN、无远程 descriptor）；hash 非法时大声失败。 */
export function extensionAssetUrl(codeHash: string): string {
  if (!isCodeHash(codeHash))
    throw new ExtensionLoadError('invalid_descriptor', `codeHash ${String(codeHash)} 不是 sha256:<64hex>`);
  return `/assets/extensions/${codeHash.slice('sha256:'.length)}.js`;
}

/**
 * 加载前比对。默认用 Web Crypto（Node 22 / 浏览器同构），测试可注入 digest 以脱离 jsdom。
 * digestFn 返回 32 字节 ArrayBuffer；比对大写/小写归一化后逐字节完成，任何不符立即失败。
 */
export async function verifyExtensionHash(
  codeHash: string,
  bytes: Uint8Array,
  digestFn?: (bytes: Uint8Array) => Promise<ArrayBuffer>,
): Promise<void> {
  if (!isCodeHash(codeHash))
    throw new ExtensionLoadError('invalid_descriptor', `codeHash ${String(codeHash)} 非法`);
  const digest = digestFn
    ? await digestFn(bytes)
    : await globalThis.crypto.subtle.digest('SHA-256', bytes as BufferSource);
  const actual = `sha256:${Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('')}`;
  if (actual !== codeHash.toLowerCase())
    throw new ExtensionLoadError(
      'hash_mismatch',
      `期望 ${codeHash}，实际 ${actual}（拒绝加载，不降级为 builtin）`,
    );
}

/**
 * 运行时装配断言：Descriptor 声明的每个 material 都必须已在构建期 registry 中，
 * 且产物 hash 与签名声明一致。缺资源/不符 → 结构化失败，不静默跳过（§9.3）。
 */
export async function assertExtensionReady(
  descriptor: ExtensionDescriptor,
  available: Readonly<Record<string, string>>,
  bytesFor: (codeHash: string) => Uint8Array,
  digestFn?: (bytes: Uint8Array) => Promise<ArrayBuffer>,
): Promise<void> {
  for (const material of descriptor.materials) {
    if (!Object.hasOwn(available, material.type))
      throw new ExtensionLoadError('invalid_descriptor', `物料 ${material.type} 未装配到构建期 registry`);
    if (available[material.type] !== material.codeHash)
      throw new ExtensionLoadError('hash_mismatch', `物料 ${material.type} 装配版本与声明 codeHash 不符，拒绝加载`);
    await verifyExtensionHash(material.codeHash, bytesFor(material.codeHash), digestFn);
  }
}
