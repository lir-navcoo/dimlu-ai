// 首屏静态 JS 预算断言（F-02 / ADR-0023 契约裁决）：按 dist/index.html 入口的静态依赖图计算 gzip，
// 覆盖 <script type=module> + <link rel=modulepreload> + 静态 import/export-from + bootstrap mapDeps。
// 旧门禁只查 chunk 自身大小（flow-editor/admin-console 各自 ≤250KB），入口静态图从未被计入——
// 假绿：单个 chunk 达标但入口把 flow-editor 静态 import，首屏实际 572.8KB(gz)。
// 由 npm run build 链调用。默认报告真实首屏值；--strict 模式（CI 用）超预算 exit 1。
//
// ADR-0023（2026-12-27 主理人裁决）：旧 180KB(gz) 单一口径为 P4 之前无数据面/流程/后台时代预算，
// 在当前 React 19 + 编辑器 shell 架构下不可达（main 自身硬下限 340KB）。正式退役 180KB，
// 改为三层契约：① main-* 组 ≤350KB(gz)；② 入口静态依赖图总集 ≤500KB(gz)（守住 F-02
// 回流修复成果，禁止 lazy chunk 静态回流）；③ lazy chunk 独立预算 ≤250KB(gz)
// （check-flow-editor-budget.mjs / check-admin-console-budget.mjs，未改）。
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { firstLoadGraph } from './lib/first-load-graph.mjs';

const STRICT = process.argv.includes('--strict');
const MAIN_LIMIT_BYTES = 350 * 1024;
const GRAPH_LIMIT_BYTES = 500 * 1024;
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
// --dist <dir> 供测试夹具注入；默认仓库 dist。
const distArgIdx = process.argv.indexOf('--dist');
const distDir = distArgIdx >= 0 ? path.resolve(process.argv[distArgIdx + 1]) : path.join(repoRoot, 'dist');

const { assets, report, totalBytes } = firstLoadGraph(distDir);
const isMain = (asset) => /^main(?:-.*)?\.js$/.test(path.posix.basename(asset));
const mainBytes = report.filter((r) => isMain(r.asset)).reduce((sum, r) => sum + r.bytes, 0);
const mainAssets = report.filter((r) => isMain(r.asset)).map((r) => r.asset);
const top = report.slice(0, 8).map((r) => `${r.asset} ${(r.bytes / 1024).toFixed(1)}KB`).join(' + ');
console.log(
  `[首屏预算] main 组 ${mainAssets.length} 个 JS，gzip 合计 ${(mainBytes / 1024).toFixed(1)}KB(gz) / 上限 350KB(gz)`,
);
console.log(
  `[首屏预算] 入口静态依赖图 ${assets.length} 个 JS，gzip 合计 ${(totalBytes / 1024).toFixed(1)}KB(gz) / 上限 500KB(gz)`,
);
console.log(`[首屏预算] Top: ${top}${report.length > 8 ? ' …' : ''}`);

const violations = [];
if (mainBytes > MAIN_LIMIT_BYTES) {
  violations.push(`main 组 ${(mainBytes / 1024).toFixed(1)}KB(gz) > 350KB(gz)`);
}
if (totalBytes > GRAPH_LIMIT_BYTES) {
  violations.push(
    `入口静态图 ${(totalBytes / 1024).toFixed(1)}KB(gz) > 500KB(gz)（CodeEditor / rich-text-view / ` +
      'flow-types 等 lazy chunk 不得静态回流；flow-editor/admin-console 必须 lazy）',
  );
}
if (violations.length) {
  const msg = `[首屏预算] 超限：${violations.join('；')}。ADR-0023 契约禁止静默放宽。`;
  if (STRICT) {
    console.error(msg);
    process.exit(1);
  }
  console.warn(msg + '（当前为非 strict 报告模式；CI 用 --strict 阻断）');
}
