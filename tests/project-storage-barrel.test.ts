import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

/**
 * F-12：project-storage barrel 纪律静态门禁。
 * 所有 src/ 调用方必须从 packages/editor/project-storage 导入，不得绕过 barrel
 * 直接引用 project-storage-* / draft-remote 深层模块（防止类型层绕过演变为值导入后
 * 静默破坏 vi.mock 拦截与拆分后的单一权威）。
 */
const repoRoot = path.resolve(__dirname, '..');
const srcDir = path.join(repoRoot, 'src');
const DEEP_IMPORT = /["'][^"']*packages\/editor\/(?:project-storage-[^"']+|draft-remote)(?:\.tsx?)?["']/;

function sourceFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir)) {
    const full = path.join(dir, entry);
    if (statSync(full).isDirectory()) out.push(...sourceFiles(full));
    else if (/\.(ts|tsx)$/.test(entry)) out.push(full);
  }
  return out;
}

describe('project-storage barrel 纪律（F-12）', () => {
  it('src/ 无深层导入绕过 packages/editor/project-storage barrel', () => {
    const violations: string[] = [];
    for (const file of sourceFiles(srcDir)) {
      const lines = readFileSync(file, 'utf8').split('\n');
      lines.forEach((line, index) => {
        if (DEEP_IMPORT.test(line)) violations.push(`${path.relative(repoRoot, file)}:${index + 1}`);
      });
    }
    expect(violations).toEqual([]);
  });
});
