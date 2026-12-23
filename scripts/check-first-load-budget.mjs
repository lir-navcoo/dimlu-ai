// 首屏静态 JS 预算断言（F-02 / GLOBAL-REVIEW）：按 dist/index.html 入口的静态依赖图计算 gzip，
// 覆盖 <script type=module> + <link rel=modulepreload> + 静态 import/export-from + bootstrap mapDeps。
// 旧门禁只查 chunk 自身大小（flow-editor/admin-console 各自 ≤250KB），入口静态图从未被计入——
// 假绿：单个 chunk 达标但入口把 flow-editor 静态 import，首屏实际 572.8KB(gz)。
// 由 npm run build 链调用。默认报告真实首屏值（打破旧门禁"只查 chunk 自身"的假绿）；
// --strict 模式（CI 用）超预算 exit 1。禁止调高预算（契约 180KB(gz) 已签发）。
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { firstLoadGraph } from './lib/first-load-graph.mjs';

const STRICT = process.argv.includes('--strict');
const LIMIT_BYTES = 180 * 1024;
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
// --dist <dir> 供测试夹具注入；默认仓库 dist。
const distArgIdx = process.argv.indexOf('--dist');
const distDir = distArgIdx >= 0 ? path.resolve(process.argv[distArgIdx + 1]) : path.join(repoRoot, 'dist');

const { assets, report, totalBytes } = firstLoadGraph(distDir);
const top = report.slice(0, 8).map((r) => `${r.asset} ${(r.bytes / 1024).toFixed(1)}KB`).join(' + ');
console.log(
  `[首屏预算] 入口静态依赖图 ${assets.length} 个 JS，gzip 合计 ${(totalBytes / 1024).toFixed(1)}KB(gz) / 上限 180KB(gz)`,
);
console.log(`[首屏预算] Top: ${top}${report.length > 8 ? ' …' : ''}`);
if (totalBytes > LIMIT_BYTES) {
  const msg =
    `[首屏预算] 超限：${(totalBytes / 1024).toFixed(1)}KB(gz) > 180KB(gz)。` +
    '入口静态图不得包含重 chunk（flow-editor/admin-console 必须 lazy 且无静态共享依赖回流）。禁止调高预算。';
  if (STRICT) {
    console.error(msg);
    process.exit(1);
  }
  console.warn(msg + '（当前为非 strict 报告模式；CI 用 --strict 阻断）');
}
