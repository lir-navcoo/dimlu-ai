// C6 数据后台独立预算断言（P4-SPEC-CONSOLE §7.2 / AC-CN-02）：
// admin-console chunk gzip 后 ≤250KB(gz)；chunk 必须存在（代码分割生效）。
// 由 npm run build 链调用；超出预算 = build 失败，禁止静默放宽。
// 先例：scripts/check-flow-editor-budget.mjs（AC-OR-22）。
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const LIMIT_BYTES = 250 * 1024;
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assetsDir = path.join(repoRoot, 'dist', 'assets');

function findAdminConsoleChunks() {
  if (!existsSync(assetsDir)) {
    throw new Error(`dist/assets 不存在：请先执行 vite build。目录=${assetsDir}`);
  }
  const files = readdirSync(assetsDir).filter((file) => /^admin-console.*\.js$/.test(file));
  if (!files.length) {
    throw new Error('未找到 admin-console chunk：代码分割配置失效（vite.config advancedChunks）。');
  }
  return files;
}

const files = findAdminConsoleChunks();
let total = 0;
const report = files.map((file) => {
  const bytes = gzipSync(readFileSync(path.join(assetsDir, file))).length;
  total += bytes;
  return { file, kb: (bytes / 1024).toFixed(1) };
});

console.log(
  `[admin-console 预算] ${report.map(({ file, kb }) => `${file} ${kb}KB(gz)`).join(' + ')} = ${(total / 1024).toFixed(1)}KB(gz) / 上限 250KB(gz)`,
);
if (total > LIMIT_BYTES) {
  console.error(
    `[admin-console 预算] 超限：${(total / 1024).toFixed(1)}KB(gz) > 250KB(gz)。` +
      '请检查是否把重量级依赖（Monaco/运行时引擎）误引入 admin-console chunk；禁止调高预算，需回 P4-SPEC-CONSOLE §7.2 重签。',
  );
  process.exit(1);
}
