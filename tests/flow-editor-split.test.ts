import { readFileSync, existsSync, readdirSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { firstLoadGraph } from '../scripts/lib/first-load-graph.mjs';

/**
 * AC-OR-22 代码分割接线锁定：
 * - FlowEditorEntry 走 React.lazy 动态 import（主包不携带图编辑器本体）；
 * - vite.config 有 flow-editor 独立 chunk 组（src/flow-editor + @xyflow/react）；
 * - build 链含 250KB(gz) 预算断言与构建期 schema 同步；
 * - dist 实际产物存在 flow-editor chunk 且 ≤250KB(gz)（build 后运行有效）。
 */

const repoRoot = path.resolve(__dirname, '..');
const entrySource = readFileSync(path.join(repoRoot, 'src/editor/FlowEditorEntry.tsx'), 'utf8');
const viteConfig = readFileSync(path.join(repoRoot, 'vite.config.ts'), 'utf8');
const packageJson = JSON.parse(readFileSync(path.join(repoRoot, 'package.json'), 'utf8'));
const lockfile = readFileSync(path.join(repoRoot, 'package-lock.json'), 'utf8');

describe('图编辑器代码分割与预算接线（AC-OR-22）', () => {
  it('编辑器入口按需加载：React.lazy + 动态 import', () => {
    expect(entrySource).toContain('lazy(');
    expect(entrySource).toContain("import('../flow-editor/FlowEditorDialog')");
    expect(entrySource).toContain('Suspense');
  });

  it('vite.config 声明 flow-editor 独立 chunk 组（含 @xyflow/react）', () => {
    expect(viteConfig).toContain("name: 'flow-editor'");
    expect(viteConfig).toContain('@xyflow');
  });

  it('build 链含构建期 schema 同步与 250KB(gz) 预算断言', () => {
    expect(packageJson.scripts.build).toContain('sync-flow-schema.mjs');
    expect(packageJson.scripts.build).toContain('check-flow-editor-budget.mjs');
    expect(packageJson.scripts.build).toContain('tsc --noEmit');
  });

  it('@xyflow/react 锁定 12.x minor（§0.2 版本锚定，MIT）', () => {
    const version = packageJson.dependencies['@xyflow/react'];
    expect(version).toMatch(/^~12\./);
    const lock = JSON.parse(lockfile);
    const resolved =
      lock.packages?.['node_modules/@xyflow/react']?.version ??
      lock.dependencies?.['@xyflow/react']?.version;
    expect(resolved).toMatch(/^12\./);
  });

  it('dist 存在 flow-editor chunk 且 gzip 后 ≤250KB（build 产物在时生效）', () => {
    const distAssets = path.join(repoRoot, 'dist', 'assets');
    if (!existsSync(distAssets)) {
      console.warn('[flow-editor split] dist 不存在，跳过产物断言（npm run build 后有效）');
      return;
    }
    const chunks = readdirSync(distAssets).filter((name) => /^flow-editor.*\.js$/.test(name));
    expect(chunks.length).toBeGreaterThan(0);
    const total = chunks.reduce(
      (sum, name) => sum + gzipSync(readFileSync(path.join(distAssets, name))).length,
      0,
    );
    expect(total).toBeLessThanOrEqual(250 * 1024);
  });

  it('F-10：真实产物入口依赖图不含 flow-editor chunk（懒加载真生效，非仅配置字符串）', () => {
    const distDir = path.join(repoRoot, 'dist');
    if (!existsSync(path.join(distDir, 'index.html'))) {
      console.warn('[flow-editor split] dist 不存在，跳过产物依赖图断言（npm run build 后有效）');
      return;
    }
    const graph = firstLoadGraph(distDir);
    const isFlowChunk = (asset: string) => /(^|\/)flow-editor-.*\.js$/.test(asset);
    expect(graph.assets.filter(isFlowChunk)).toEqual([]);
    expect(graph.entryPreloads.filter(isFlowChunk)).toEqual([]);
  });
});
