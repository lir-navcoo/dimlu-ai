// 首屏静态依赖图解析（单一权威）：由 scripts/check-first-load-budget.mjs 与
// tests/flow-editor-split.test.ts / tests/admin-console-chunk.test.ts 共用，
// 避免「配置字符串断言」与「真实产物依赖图」各算各的导致假绿（F-02 / F-10）。
import { readFileSync, existsSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import path from 'node:path';

/** 解析 dist/index.html 的入口静态加载集（含 bootstrap 的 mapDeps 预加载集）。 */
export function firstLoadGraph(distDir) {
  const indexHtml = path.join(distDir, 'index.html');
  if (!existsSync(indexHtml)) {
    throw new Error(`dist/index.html 不存在：请先执行 vite build。目录=${distDir}`);
  }

  const html = readFileSync(indexHtml, 'utf8');
  const entryAssets = new Set();
  for (const m of html.matchAll(/<script[^>]+src="\/?([^"]+\.js)"/g)) entryAssets.add(m[1]);
  for (const m of html.matchAll(/<link[^>]+rel="modulepreload"[^>]+href="\/?([^"]+\.js)"/g)) entryAssets.add(m[1]);
  for (const m of html.matchAll(/<link[^>]+href="\/?([^"]+\.js)"[^>]+rel="modulepreload"/g)) entryAssets.add(m[1]);
  // 只有 <script type=module> 的入口是 bootstrap，可展开其 mapDeps 预加载集。
  const bootstrapAssets = new Set();
  for (const m of html.matchAll(/<script[^>]+src="\/?([^"]+\.js)"/g)) bootstrapAssets.add(m[1]);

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

    // (1) 静态 import / export-from（递归；动态 import() 不计）
    for (const m of code.matchAll(staticRelRe)) {
      const rel = m[1];
      const before = code.slice(Math.max(0, m.index - 8), m.index);
      if (/\bimport\s*\($/.test(before) || /\bimport\($/.test(before)) continue;
      addAsset(path.posix.join(path.posix.dirname(asset), rel));
    }

    // (2) __vite__mapDeps 预加载：仅 bootstrap 入口展开（深层 chunk 的 mapDeps 服务于 lazy 入口）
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

  const report = [...visited].map((asset) => ({
    asset,
    bytes: gzipSync(readFileSync(path.join(distDir, asset))).length,
  }));
  report.sort((a, b) => b.bytes - a.bytes);
  return {
    assets: report.map((r) => r.asset),
    report,
    totalBytes: report.reduce((sum, r) => sum + r.bytes, 0),
    entryPreloads: [...entryAssets].filter((a) => !bootstrapAssets.has(a)),
  };
}
