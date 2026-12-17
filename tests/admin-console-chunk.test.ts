import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import path from 'node:path';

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
});
