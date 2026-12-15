// flow-model schema 构建期同步（P4-SPEC-ORCHESTRATION §3.5 / AC-OR-19）。
// 唯一签发文件：dimlu-core/src/main/resources/schema/flow-model.v0.1.json（架构师签发）。
// 前端 AJV 只消费这里的构建期生成副本（gitignored），禁手工编辑；签发文件变更自动跟随。
// vite dev/test 走 scripts/vite-plugin-flow-schema.ts（同一逻辑）；本脚本供 tsc/build 链先行执行。
import { copyFileSync, mkdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const SOURCE = path.join(repoRoot, 'dimlu-core/src/main/resources/schema/flow-model.v0.1.json');
const TARGET_DIR = path.join(repoRoot, 'src/flow-editor/__generated__');
const TARGET = path.join(TARGET_DIR, 'flow-model.v0.1.json');

try {
  mkdirSync(TARGET_DIR, { recursive: true });
  copyFileSync(SOURCE, TARGET);
  console.log(`[flow-schema 同步] ${path.relative(repoRoot, SOURCE)} → ${path.relative(repoRoot, TARGET)}`);
} catch (reason) {
  console.error(
    `[flow-schema 同步] 失败：无法读取唯一签发文件 ${SOURCE}。` +
      '该文件由架构师签发（P4-SPEC-ORCHESTRATION §3.2），前端不复制、不代签。' +
      `原始错误：${reason instanceof Error ? reason.message : String(reason)}`,
  );
  process.exit(1);
}
