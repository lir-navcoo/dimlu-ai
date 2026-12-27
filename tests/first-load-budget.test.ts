import { describe, expect, it } from 'vitest';
import { mkdtempSync, writeFileSync, mkdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';

/**
 * F-02 首屏预算门禁回归（ADR-0023 三层契约）：脚本必须按入口静态依赖图（含 bootstrap 的
 * __vite__mapDeps 预加载集）计算 gzip，而不是只查 chunk 自身大小。用合成 dist 夹具验证
 * 「chunk 自身达标但入口静态引用重 chunk」的假绿场景被检出；同时验证 main 组独立上限。
 */
const SCRIPT = resolve(process.cwd(), 'scripts/check-first-load-budget.mjs');

function fixtureRepo(html: string, files: Record<string, string>): string {
  const repo = mkdtempSync(join(tmpdir(), 'dimlu-budget-'));
  mkdirSync(join(repo, 'dist', 'assets'), { recursive: true });
  writeFileSync(join(repo, 'dist', 'index.html'), html, 'utf8');
  for (const [name, content] of Object.entries(files)) {
    writeFileSync(join(repo, 'dist', 'assets', name), content, 'utf8');
  }
  return repo;
}

function run(repo: string, strict = false) {
  const args = ['node', SCRIPT, '--dist', join(repo, 'dist')];
  if (strict) args.push('--strict');
  const r = spawnSync(args[0], args.slice(1), { encoding: 'utf8' });
  return { status: r.status, text: (r.stdout || '') + (r.stderr || '') };
}

describe('首屏预算门禁（F-02 / ADR-0023）', () => {
  it('假绿场景：入口静态 import 的重 chunk 必须计入并在 strict 下阻断', () => {
    // 高熵 payload（crypto 随机）确保 gzip 后仍 >500KB，模拟真实重 chunk 静态回流。
    const payload = randomBytes(600 * 1024).toString('base64');
    const repo = fixtureRepo('<script type="module" src="/assets/main.js"></script>', {
      'main.js': 'export{m as e}from"./heavy.js";',
      'heavy.js': `export const m=${JSON.stringify(payload)};`,
    });
    try {
      const report = run(repo);
      expect(report.text).toContain('入口静态依赖图 2 个 JS');
      expect(report.text).toContain('上限 500KB(gz)');
      expect(report.text).toMatch(/超限/); // 必须真实报红，不是假绿
      const strict = run(repo, true);
      expect(strict.status).toBe(1);
    } finally {
      rmSync(repo, { recursive: true, force: true });
    }
  });

  it('main 组独立上限 350KB：即使总图未超 500KB 也必须阻断', () => {
    const payload = randomBytes(370 * 1024).toString('base64');
    const repo = fixtureRepo('<script type="module" src="/assets/main.js"></script>', {
      'main.js': `export const m=${JSON.stringify(payload)};`,
    });
    try {
      const report = run(repo, true);
      expect(report.text).toContain('上限 350KB(gz)');
      expect(report.text).toMatch(/main 组 .* > 350KB\(gz\)/);
      expect(report.status).toBe(1);
    } finally {
      rmSync(repo, { recursive: true, force: true });
    }
  });

  it('动态 import() 不计入首屏（懒加载 chunk 不误算）', () => {
    const repo = fixtureRepo('<script type="module" src="/assets/main.js"></script>', {
      'main.js': 'export function f(){return import("./lazy.js");}',
      'lazy.js': 'export const x=1;',
    });
    try {
      const report = run(repo);
      expect(report.text).toContain('入口静态依赖图 1 个 JS');
      expect(report.text).not.toMatch(/超限/);
      expect(report.status).toBe(0);
      expect(run(repo, true).status).toBe(0);
    } finally {
      rmSync(repo, { recursive: true, force: true });
    }
  });

  it('bootstrap 的 __vite__mapDeps 预加载集计入首屏', () => {
    const repo = fixtureRepo('<script type="module" src="/assets/main.js"></script>', {
      'main.js': 'const __vite__mapDeps=(i,m=__vite__mapDeps,d=(m.f||(m.f=["assets/pre.js"])))=>i.map(i=>d[i]);import("./main2.js").then(()=>__vite__mapDeps([0]));',
      'main2.js': 'export const t=1;',
      'pre.js': 'export const p=1;',
    });
    try {
      const report = run(repo);
      // main（bootstrap）+ pre.js（mapDeps[0] 预加载集计入）；动态 import 目标 main2 不计首屏。
      expect(report.text).toContain('pre.js');
      expect(report.text).toContain('入口静态依赖图 2 个 JS');
    } finally {
      rmSync(repo, { recursive: true, force: true });
    }
  });
});
