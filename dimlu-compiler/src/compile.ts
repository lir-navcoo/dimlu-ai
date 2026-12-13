// P3 Node 编译服务——编译入口。
// 语义权威复用（P3-SPEC §5.4，ADR-0002「跑同一个 npm 包」）：本文件只做装配，不含任何校验逻辑。
import { validateApplication } from '../../packages/schema/validate.ts';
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

/**
 * 深度校验唯一入口：与浏览器侧编辑器同一份 validateApplication（packages/schema/validate.ts）
 * + 同一份 registry（src/materials.tsx 的契约集构造）。
 * 纯函数：同输入必同输出，无副作用、无 IO、无 hash/digest（canonical 仍 Java 唯一实现，§5.2 红线）。
 */
export function compileDocument(document: unknown): Diagnostic[] {
  return validateApplication(document, registry);
}
