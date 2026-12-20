import { describe, expect, it } from 'vitest';
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  initCommand, validateCommand, buildCommand, previewCommand, sha256Hex,
} from '../packages/extension-cli/src/commands.ts';

function tempDir(prefix: string): string {
  return mkdtempSync(join(tmpdir(), `dimlu-ext-${prefix}-`));
}
function readDescriptor(dir: string): Record<string, unknown> {
  return JSON.parse(readFileSync(join(dir, 'extension.descriptor.json'), 'utf8')) as Record<string, unknown>;
}
function writeDescriptor(dir: string, descriptor: Record<string, unknown>): void {
  writeFileSync(join(dir, 'extension.descriptor.json'), `${JSON.stringify(descriptor, null, 2)}\n`, 'utf8');
}

describe('dimlu-ext CLI（AC-EX-08）', () => {
  it('init 生成骨架，目录已存在则拒绝覆盖并指名路径', () => {
    const parent = tempDir('init');
    const dest = join(parent, 'my-material');
    const created = initCommand(dest);
    expect(created.ok).toBe(true);
    expect(readFileSync(join(dest, 'extension.descriptor.json'), 'utf8')).toContain('"capabilities"');
    expect(readFileSync(join(dest, 'src/index.tsx'), 'utf8')).toContain('defineMaterial');
    const again = initCommand(dest);
    expect(again.ok).toBe(false);
    expect(again.output).toContain(dest);
    expect(again.output).toContain('拒绝覆盖');
    rmSync(parent, { recursive: true, force: true });
  });

  it('validate 通过合法模板包', () => {
    const parent = tempDir('validate');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    const result = validateCommand(dir);
    expect(result.ok).toBe(true);
    expect(result.output).toContain('validate 通过');
    rmSync(parent, { recursive: true, force: true });
  });

  it('validate 违规 Descriptor 逐条输出 file:line:rule 并失败', () => {
    const parent = tempDir('invalid');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    const d = readDescriptor(dir);
    d.trust = 'sandboxed';
    d.capabilities = ['data'];
    d.license = 'GPL-3.0-only';
    writeDescriptor(dir, d);
    const result = validateCommand(dir);
    expect(result.ok).toBe(false);
    expect(result.output).toContain('E-EXT-10');
    expect(result.output).toContain('E-EXT-05');
    expect(result.output).toContain('E-EXT-06');
    expect(result.output).toMatch(/extension\.descriptor\.json:\d+:/);
    rmSync(parent, { recursive: true, force: true });
  });

  it('validate 源码 AST 违规（网络/eval）在编译期被拒', () => {
    const parent = tempDir('ast');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    writeFileSync(join(dir, 'src/illegal.ts'), 'export function load() { return fetch("/api/v1/apps"); }\n', 'utf8');
    const result = validateCommand(dir);
    expect(result.ok).toBe(false);
    expect(result.output).toContain('E-EXT-02');
    expect(result.output).toContain('src/illegal.ts:1');
    rmSync(parent, { recursive: true, force: true });
  });

  it('F-03：validate 递归扫描 src 子目录，不得用深层文件绕过 AST lint', () => {
    const parent = tempDir('nested-ast');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    mkdirSync(join(dir, 'src/utils'), { recursive: true });
    writeFileSync(join(dir, 'src/utils/hidden.ts'), 'export function load() { return globalThis["eval"]("1+1"); }\n', 'utf8');
    const result = validateCommand(dir);
    expect(result.ok).toBe(false);
    expect(result.output).toContain('E-EXT-01');
    expect(result.output).toContain('src/utils/hidden.ts:1');
    rmSync(parent, { recursive: true, force: true });
  });

  it('build 计算 codeHash、回填 Descriptor、产出可登记声明', () => {
    const parent = tempDir('build');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    mkdirSync(join(dir, 'dist'), { recursive: true });
    const artifact = new Uint8Array([1, 2, 3, 4]);
    writeFileSync(join(dir, 'dist/index.js'), artifact);
    const result = buildCommand(dir);
    expect(result.ok).toBe(true);
    const expected = sha256Hex(artifact);
    expect(result.output).toContain(expected);
    expect(result.descriptor?.codeHash).toBe(expected);
    const published = JSON.parse(readFileSync(join(dir, 'dist/extension.descriptor.json'), 'utf8')) as { materials: { codeHash: string }[] };
    expect(published.materials[0].codeHash).toBe(expected);
    rmSync(parent, { recursive: true, force: true });
  });

  it('build 缺产物时失败并指名路径，不静默兜底', () => {
    const parent = tempDir('nobuild');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    const result = buildCommand(dir);
    expect(result.ok).toBe(false);
    expect(result.output).toContain('dist/index.js');
    rmSync(parent, { recursive: true, force: true });
  });

  it('F-2：CLI 阶段即报 builtin type 碰撞（E-EXT-08），不再等到宿主 collect', () => {
    const parent = tempDir('builtin-collision');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    const d = readDescriptor(dir);
    (d.materials as { type: string }[])[0].type = 'ui.container';
    writeDescriptor(dir, d);
    const result = validateCommand(dir);
    expect(result.ok).toBe(false);
    expect(result.output).toContain('E-EXT-08');
    expect(result.output).toContain('ui.container');
    rmSync(parent, { recursive: true, force: true });
  });

  it('preview 宿主可达才通过；不可达/失败状态报错退出', async () => {
    const parent = tempDir('preview');
    const dir = join(parent, 'pkg');
    expect(initCommand(dir).ok).toBe(true);
    const ok = await previewCommand(dir, 'http://127.0.0.1:5173', async () => 200);
    expect(ok.ok).toBe(true);
    const bad = await previewCommand(dir, 'http://127.0.0.1:5173', async () => 503);
    expect(bad.ok).toBe(false);
    expect(bad.output).toContain('503');
    const down = await previewCommand(dir, 'http://127.0.0.1:5173', async () => {
      throw new Error('ECONNREFUSED');
    });
    expect(down.ok).toBe(false);
    expect(down.output).toContain('ECONNREFUSED');
    rmSync(parent, { recursive: true, force: true });
  });
});
