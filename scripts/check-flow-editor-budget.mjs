// 流程图编辑器独立预算断言（P4-SPEC-ORCHESTRATION §3.5/§10.1 / AC-OR-22）：
// flow-editor chunk（含 @xyflow/react）gzip 后 ≤250KB；chunk 必须存在（代码分割生效）。
// 由 npm run build 链调用；超出预算 = build 失败，禁止静默放宽。
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const LIMIT_BYTES = 250 * 1024;
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assetsDir = path.join(repoRoot, 'dist', 'assets');

function findFlowEditorChunks() {
  if (!existsSync(assetsDir)) {
    throw new Error(`dist/assets 不存在：请先执行 vite build。目录=${assetsDir}`);
  }
  const files = readdirSync(assetsDir).filter((file) => /^flow-editor.*\.js$/.test(file));
  if (!files.length) {
    throw new Error('未找到 flow-editor chunk：代码分割配置失效（vite.config advancedChunks）。');
  }
  return files;
}

const files = findFlowEditorChunks();
let total = 0;
const report = files.map((file) => {
  const bytes = gzipSync(readFileSync(path.join(assetsDir, file))).length;
  total += bytes;
  return { file, kb: (bytes / 1024).toFixed(1) };
});

console.log(
  `[flow-editor 预算] ${report.map(({ file, kb }) => `${file} ${kb}KB(gz)`).join(' + ')} = ${(total / 1024).toFixed(1)}KB(gz) / 上限 250KB(gz)`,
);
if (total > LIMIT_BYTES) {
  console.error(
    `[flow-editor 预算] 超限：${(total / 1024).toFixed(1)}KB(gz) > 250KB(gz)。` +
      '请检查是否把重量级依赖（Monaco/运行时）误引入 flow-editor chunk；禁止调高预算，需回 P4-SPEC-ORCHESTRATION §10.1 重签。',
  );
  process.exit(1);
}
