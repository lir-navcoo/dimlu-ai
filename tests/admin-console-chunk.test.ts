import { describe, expect, it } from 'vitest';
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { firstLoadGraph } from '../scripts/lib/first-load-graph.mjs';

/**
 * C6 chunk 预算登记（P4-SPEC-CONSOLE §7.2 / AC-CN-02）：
 * vite advancedChunks +1 admin-console 组；build 链挂独立预算脚本 ≤250KB(gz)。
 * 数值断言由 scripts/check-admin-console-budget.mjs 在真实 build 后执行；
 * 本文件防配置漂移（组被删/脚本被摘 = 回归）。
 */
const repoRoot = path.resolve(__dirname, '..');

describe('admin-console chunk 预算门禁登记', () => {
  it('vite.config.ts 存在 admin-console advancedChunks 组', () => {
    const config = readFileSync(path.join(repoRoot, 'vite.config.ts'), 'utf8');
    expect(config).toContain("name: 'admin-console'");
    expect(config).toContain('src[\\\\/]admin-console');
  });

  it('build 链包含 admin-console 预算断言脚本', () => {
    const pkg = JSON.parse(readFileSync(path.join(repoRoot, 'package.json'), 'utf8'));
    expect(pkg.scripts['build']).toContain('check-admin-console-budget.mjs');
  });

  it('预算脚本上限 = 250KB(gz)，与 §7.2 契约一致', () => {
    const script = readFileSync(path.join(repoRoot, 'scripts/check-admin-console-budget.mjs'), 'utf8');
    expect(script).toContain('250 * 1024');
    expect(script).toContain('process.exit(1)');
  });

  it('F-10：真实产物入口依赖图不含 admin-console chunk（懒加载真生效，非仅配置字符串）', () => {
    const distDir = path.join(repoRoot, 'dist');
    if (!existsSync(path.join(distDir, 'index.html'))) {
      console.warn('[admin-console split] dist 不存在，跳过产物依赖图断言（npm run build 后有效）');
      return;
    }
    const graph = firstLoadGraph(distDir);
    const isConsoleChunk = (asset: string) => /(^|\/)admin-console-.*\.js$/.test(asset);
    expect(graph.assets.filter(isConsoleChunk)).toEqual([]);
    expect(graph.entryPreloads.filter(isConsoleChunk)).toEqual([]);
  });
});
