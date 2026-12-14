// 构建期生成的扩展登记表：未安装任何扩展时保持为空。
// 宿主登记扩展时由构建流程重写本文件（包名 + 固定版本 + 已装配模块）；
// 渲染链只消费 collectExtensions() 的聚合产物，运行时不读取网络与远程 descriptor。
import type { AllowlistEntry, ResolvedExtension } from '../../packages/extension-sdk/src/types.ts';

export const allowlist: readonly AllowlistEntry[] = [];
export const resolved: readonly ResolvedExtension[] = [];
