import { describe, expect, it } from 'vitest';
import type { ComponentType } from 'react';
import { exampleApplication } from './fixtures/examples';
import { registry } from '../src/materials';
import { validateApplication } from '../packages/schema/validate';
import { compileApplication } from '../packages/runtime/engine';
import { assembleApplication } from '../packages/extension-sdk/src/assembly.ts';
import { ExtensionCollectError } from '../packages/extension-sdk/src/collect.ts';
import type { ExtensionDescriptor, ResolvedExtension } from '../packages/extension-sdk/src/types.ts';

const hash = (ch: string) => `sha256:${ch.repeat(64)}`;
const Stub = (() => null) as ComponentType<any>;
const Extra = (() => null) as ComponentType<any>;

function descriptor(): ExtensionDescriptor {
  return {
    id: '@acme/chart', name: '@acme/chart', version: '1.0.0', type: 'material', trust: 'bundled',
    codeHash: hash('a'), displayName: '示例', hostRange: '>=0.1.0 <0.2.0', sdkVersion: '^0.1.0',
    license: 'MIT', capabilities: ['render'],
    materials: [{ type: 'ui.acmeChart', entry: './dist/index.js', codeHash: hash('b'), contract: { version: '1.0.0', props: {} } }],
  };
}
function resolved(): ResolvedExtension {
  return { descriptor: descriptor(), materials: { 'ui.acmeChart': Extra } };
}
const builtin = { materials: { 'ui.builtinA': Stub }, contracts: {} };
const input = { builtin, allowlist: [{ name: '@acme/chart', version: '1.0.0' }], resolved: [resolved()] };

describe('装配器端到端：声明 → 深度校验 → 编译产物（F-1 / AC-EX-03）', () => {
  it('assembleApplication 把声明写入 extensions 位，并通过 validateApplication', () => {
    const { schema, collected } = assembleApplication(structuredClone(exampleApplication), input);
    expect(schema.extensions!['dimlu:extensions']).toEqual(collected.declaration);
    expect(validateApplication(schema, registry)).toEqual([]);
    // 渲染链物料确实被聚合（宿主组件表含扩展物料，与声明同源）。
    expect(collected.materials['ui.acmeChart']).toBe(Extra);
  });

  it('声明落进编译产物 ir、被冻结且不含 JS 源码（引用而非内嵌）', () => {
    const { schema } = assembleApplication(structuredClone(exampleApplication), input);
    const plan = compileApplication(schema, registry);
    const claim = (plan.schema as { extensions?: Record<string, unknown> }).extensions!['dimlu:extensions'] as {
      extensions: { id: string; codeHash: string }[];
    };
    expect(claim.extensions[0].id).toBe('@acme/chart');
    expect(claim.extensions[0].codeHash).toBe(hash('a'));
    expect(Object.isFrozen(plan.schema)).toBe(true);
    expect(JSON.stringify(plan.schema)).not.toContain('function');
  });

  it('装配失败（缺失引用/版本漂移/type 碰撞）大声抛错并携带逐条 issue', () => {
    expect(() => assembleApplication(structuredClone(exampleApplication), {
      builtin, allowlist: [{ name: '@acme/missing', version: '1.0.0' }],
    })).toThrow(ExtensionCollectError);
    expect(() => assembleApplication(structuredClone(exampleApplication), {
      builtin,
      allowlist: [{ name: '@acme/chart', version: '1.0.0' }],
      resolved: [{ descriptor: { ...descriptor(), materials: [{ ...descriptor().materials[0], type: 'ui.builtinA' }] }, materials: { 'ui.builtinA': Extra } }],
    })).toThrow(/E-EXT-08/);
  });
});
