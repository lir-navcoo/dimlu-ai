// 首屏静态 JS 预算断言（F-02 / GLOBAL-REVIEW）：按 dist/index.html 入口的静态依赖图计算 gzip，
// 覆盖 <script type=module> + <link rel=modulepreload> + 递归的静态 import/export-from。
// 旧门禁只查 chunk 自身大小（flow-editor/admin-console 各自 ≤250KB），入口静态图从未被计入——
// 假绿：单个 chunk 达标但入口把 flow-editor 静态 import，首屏实际 572.8KB(gz)。
// 由 npm run build 链调用。默认报告真实首屏值（打破旧门禁"只查 chunk 自身"的假绿）；
// --strict 模式（CI 用）超预算 exit 1。禁止调高预算（契约 180KB(gz) 已签发）。
import { readFileSync, existsSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const STRICT = process.argv.includes('--strict');
const LIMIT_BYTES = 180 * 1024;
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
// --dist <dir> 供测试夹具注入；默认仓库 dist。
const distArgIdx = process.argv.indexOf('--dist');
const distDir = distArgIdx >= 0 ? path.resolve(process.argv[distArgIdx + 1]) : path.join(repoRoot, 'dist');
const indexHtml = path.join(distDir, 'index.html');

if (!existsSync(indexHtml)) {
  throw new Error(`dist/index.html 不存在：请先执行 vite build。目录=${distDir}`);
}

const html = readFileSync(indexHtml, 'utf8');
// 入口静态资源：module script + modulepreload link（两者都阻塞首屏下载）。
const entryAssets = new Set();
for (const m of html.matchAll(/<script[^>]+src="\/?([^"]+\.js)"/g)) entryAssets.add(m[1]);
for (const m of html.matchAll(/<link[^>]+rel="modulepreload"[^>]+href="\/?([^"]+\.js)"/g)) entryAssets.add(m[1]);
for (const m of html.matchAll(/<link[^>]+href="\/?([^"]+\.js)"[^>]+rel="modulepreload"/g)) entryAssets.add(m[1]);
// 只有 <script type=module> 的入口是 bootstrap，可展开其 mapDeps 预加载集；
// modulepreload link（如 flow-editor）是被 bootstrap 提升的依赖，其自身 mapDeps 服务于内部 lazy 入口，不展开。
const bootstrapAssets = new Set();
for (const m of html.matchAll(/<script[^>]+src="\/?([^"]+\.js)"/g)) bootstrapAssets.add(m[1]);

// 递归解析首屏加载集：
//  1) 静态 import/export-from（压缩产物形如 `import{X as e}from"./x.js"`）；
//  2) __vite__mapDeps 预加载集：rolldown 的 bootstrap 用 `import("./main-x.js").then(...,__vite__mapDeps([...]))`
//     动态加载真 main，但 mapDeps 会对索引对应资源做 modulepreload——这是首屏阻塞加载，必须计入。
//     只把「被实际调用的 mapDeps 索引」纳入，不把整个文件的 deps 表都算进来（避免把纯 lazy chunk 误计）。
const visited = new Set();
const queue = [...entryAssets];
const staticRelRe = /(?:from|import)\s*["'](\.\.?\/[^"']+\.js)["']/g;
const addAsset = (asset) => {
  const norm = path.posix.normalize(asset);
  if (!visited.has(norm)) queue.push(norm);
};
while (queue.length) {
  const asset = queue.shift();
  if (visited.has(asset)) continue;
  visited.add(asset);
  const file = path.join(distDir, asset);
  if (!existsSync(file)) throw new Error(`首屏依赖图引用了不存在的资源：${asset}`);
  const code = readFileSync(file, 'utf8');

  // (1) 静态 import / export-from —— 所有层级都递归（ESM 静态依赖在模块加载时即下载）
  for (const m of code.matchAll(staticRelRe)) {
    const rel = m[1];
    const before = code.slice(Math.max(0, m.index - 8), m.index);
    if (/\bimport\s*\($/.test(before) || /\bimport\($/.test(before)) continue; // 动态 import() 不计
    addAsset(path.posix.join(path.posix.dirname(asset), rel));
  }

  // (2) __vite__mapDeps 预加载：仅对 <script type=module> 的 bootstrap 入口展开。
  // modulepreload link（如 flow-editor）及深层 chunk 内的 mapDeps 服务于各自 lazy 入口
  // （如 flow-editor 内部的 monaco/editor.api），只有对应 dynamic import 触发才预加载，不属首屏。
  if (bootstrapAssets.has(asset)) {
    const depsTableMatch = code.match(/__vite__mapDeps[\s\S]*?m\.f\s*=\s*\[([^\]]*)\]/);
    if (depsTableMatch) {
      const deps = [...depsTableMatch[1].matchAll(/["']([^"']+\.js)["']/g)].map((x) => x[1]);
      const callIndices = [...code.matchAll(/__vite__mapDeps\(\[([0-9,\s]*)\]\)/g)]
        .flatMap((x) => x[1].split(',').map((s) => s.trim()).filter((s) => /^\d+$/.test(s)).map(Number));
      for (const idx of callIndices) {
        const dep = deps[idx];
        if (dep) addAsset(dep);
      }
    }
  }
}

const report = [...visited].map((asset) => {
  const bytes = gzipSync(readFileSync(path.join(distDir, asset))).length;
  return { asset, bytes };
});
report.sort((a, b) => b.bytes - a.bytes);
const total = report.reduce((sum, r) => sum + r.bytes, 0);
const top = report.slice(0, 8).map((r) => `${r.asset} ${(r.bytes / 1024).toFixed(1)}KB`).join(' + ');
console.log(
  `[首屏预算] 入口静态依赖图 ${visited.size} 个 JS，gzip 合计 ${(total / 1024).toFixed(1)}KB(gz) / 上限 180KB(gz)`,
);
console.log(`[首屏预算] Top: ${top}${report.length > 8 ? ' …' : ''}`);
if (total > LIMIT_BYTES) {
  const msg =
    `[首屏预算] 超限：${(total / 1024).toFixed(1)}KB(gz) > 180KB(gz)。` +
    '入口静态图不得包含重 chunk（flow-editor/admin-console 必须 lazy 且无静态共享依赖回流）。禁止调高预算。';
  if (STRICT) {
    console.error(msg);
    process.exit(1);
  }
  console.warn(msg + '（当前为非 strict 报告模式；CI 用 --strict 阻断）');
}
