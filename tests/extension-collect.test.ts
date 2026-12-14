import { describe, expect, it } from 'vitest';
import type { ComponentType } from 'react';
import type { AllowlistEntry, ExtensionDescriptor, ResolvedExtension } from '../packages/extension-sdk/src/types.ts';
import {
  collectExtensions, collectExtensionsResult, ExtensionCollectError, withExtensionDeclaration,
} from '../packages/extension-sdk/src/collect.ts';

const hash = (ch: string) => `sha256:${ch.repeat(64)}`;
const BuiltinA = (() => null) as ComponentType<any>;
const BuiltinB = (() => null) as ComponentType<any>;
const Extra = (() => null) as ComponentType<any>;

function descriptor(over: Partial<ExtensionDescriptor> = {}): ExtensionDescriptor {
  return {
    id: '@acme/chart', name: '@acme/chart', version: '1.0.0', type: 'material', trust: 'bundled',
    codeHash: hash('a'), displayName: '示例图表', hostRange: '>=0.1.0 <0.2.0',
    sdkVersion: '^0.1.0', license: 'MIT', capabilities: ['render'],
    materials: [{
      type: 'ui.acmeChart', entry: './dist/index.js', codeHash: hash('b'),
      contract: { version: '1.0.0', props: { title: { type: 'string' } } },
    }],
    ...over,
  };
}
function resolved(d = descriptor()): ResolvedExtension {
  return { descriptor: d, materials: { 'ui.acmeChart': Extra } };
}
const builtin = {
  materials: { 'ui.builtinA': BuiltinA, 'ui.builtinB': BuiltinB },
  contracts: { 'ui.builtinA': { version: '1.0.0', props: {} } },
};
const allowlistOf = (name = '@acme/chart', version = '1.0.0'): AllowlistEntry[] => [{ name, version }];

describe('collectExtensions (AC-EX-01 / §4)', () => {
  it('未装扩展时保持 builtin 原引用与顺序，产物仍是 ReactMaterials', () => {
    const result = collectExtensionsResult({ builtin });
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.value.materials).toBe(builtin.materials);
    expect(result.value.contracts).toBe(builtin.contracts);
    expect(Object.keys(result.value.materials)).toEqual(['ui.builtinA', 'ui.builtinB']);
    expect(result.value.declaration.extensions).toEqual([]);
  });

  it('allowlist 命中的扩展物料/contracts 合入，声明只含 Descriptor 无 JS 源码', () => {
    const result = collectExtensionsResult({ builtin, allowlist: allowlistOf(), resolved: [resolved()] });
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.value.materials['ui.acmeChart']).toBe(Extra);
    expect(result.value.contracts['ui.acmeChart']).toEqual(descriptor().materials[0].contract);
    expect(result.value.declaration.extensions).toEqual([descriptor()]);
    expect(JSON.stringify(result.value.declaration)).not.toContain('function');
    expect(Object.keys(result.value.materials)).toEqual(['ui.builtinA', 'ui.builtinB', 'ui.acmeChart']);
  });

  it('缺失引用大声失败并指名包（§9.3）', () => {
    const result = collectExtensionsResult({ builtin, allowlist: allowlistOf('@acme/missing') });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.reason).toBe('policy_violation');
    expect(result.detail).toContain('@acme/missing');
  });

  it('版本漂移大声失败并指名两个版本（闸门二）', () => {
    const result = collectExtensionsResult({ builtin, allowlist: allowlistOf('@acme/chart', '2.0.0'), resolved: [resolved()] });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.reason).toBe('incompatible');
    expect(result.detail).toContain('allowlist=2.0.0');
    expect(result.detail).toContain('实际=1.0.0');
  });

  it('未登记的包拒绝加载，不静默并入', () => {
    const result = collectExtensionsResult({ builtin, resolved: [resolved()] });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.detail).toContain('未在 allowlist 登记');
  });

  it('type 与 builtin 碰撞时 E-EXT-08 拒绝静默覆盖', () => {
    const collision = resolved(descriptor({
      materials: [{ ...descriptor().materials[0], type: 'ui.builtinA' }],
    }));
    const result = collectExtensionsResult({ builtin, allowlist: allowlistOf(), resolved: [collision] });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.issues?.some((i) => i.rule === 'E-EXT-08')).toBe(true);
    expect(() => collectExtensions({ builtin, allowlist: allowlistOf(), resolved: [collision] })).toThrow(ExtensionCollectError);
  });

  it('sandboxed / 非渲染能力 / GPL 许可证在聚合阶段即被拒', () => {
    for (const over of [
      { trust: 'sandboxed' as const },
      { capabilities: ['data' as const] },
      { license: 'GPL-3.0-only' },
    ]) {
      const result = collectExtensionsResult({ builtin, allowlist: allowlistOf(), resolved: [resolved(descriptor(over))] });
      expect(result.ok).toBe(false);
      if (result.ok) return;
      expect(result.detail).not.toBe('');
    }
  });

  it('withExtensionDeclaration 只写命名空间位，不新增顶层字段、不动 schemaVersion', () => {
    const schema: { schemaVersion: string; id: string; extensions: Record<string, unknown> } = {
      schemaVersion: '0.1.0', id: 'app', extensions: { 'other:key': { a: 1 } },
    };
    const next = withExtensionDeclaration(schema, { schemaVersion: '0.1.0', extensions: [descriptor()] });
    expect(next.schemaVersion).toBe('0.1.0');
    expect(Object.keys(next).sort()).toEqual(['extensions', 'id', 'schemaVersion']);
    expect(next.extensions['other:key']).toEqual({ a: 1 });
    expect(next.extensions['dimlu:extensions']).toEqual({ schemaVersion: '0.1.0', extensions: [descriptor()] });
  });
});
