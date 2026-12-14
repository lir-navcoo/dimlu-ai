import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import Ajv from 'ajv';
import { exampleApplication } from './fixtures/examples';
import { registry } from '../src/materials';
import { validateApplication } from '../packages/schema/validate';
import * as sdk from '../packages/extension-sdk/src/index.ts';
import type { ExtensionDescriptor } from '../packages/extension-sdk/src/types.ts';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');
const hash = (ch: string) => `sha256:${ch.repeat(64)}`;
const descriptor = (over: Partial<ExtensionDescriptor> = {}): ExtensionDescriptor => ({
  id: '@acme/chart', name: '@acme/chart', version: '1.0.0', type: 'material', trust: 'bundled',
  codeHash: hash('a'), displayName: '示例', hostRange: '>=0.1.0 <0.2.0', sdkVersion: '^0.1.0',
  license: 'MIT', capabilities: ['render'],
  materials: [{ type: 'ui.acmeChart', entry: './dist/index.js', codeHash: hash('b'), contract: { version: '1.0.0', props: {} } }],
  ...over,
});

describe('AC-EX-11 builtin 29 物料逐字节不变', () => {
  it('builtinMaterials 段落 29 行保持原样（含顺序与组件名）', () => {
    const text = read('../src/materials/index.ts');
    const start = text.indexOf('const builtinMaterials: ReactMaterials = {');
    expect(start).toBeGreaterThan(-1);
    const end = text.indexOf('\n};', start);
    const block = text.slice(start, end + 3);
    const expected = `const builtinMaterials: ReactMaterials = {
  'ui.container': ContainerMaterial,
  'ui.layout': LayoutMaterial,
  'ui.form': FormMaterial,
  'ui.radioGroup': RadioGroupMaterial,
  'ui.checkboxGroup': CheckboxGroupMaterial,
  'ui.date': DateMaterial,
  'ui.time': TimeMaterial,
  'ui.rate': RateMaterial,
  'ui.slider': SliderMaterial,
  'ui.colorPicker': ColorPickerMaterial,
  'ui.cascader': CascaderMaterial,
  'ui.upload': UploadMaterial,
  'ui.richText': RichTextMaterial,
  'ui.richTextDisplay': RichTextDisplayMaterial,
  'ui.fieldArray': FieldArrayMaterial,
  'ui.card': CardMaterial,
  'ui.divider': DividerMaterial,
  'ui.tabs': TabsMaterial,
  'ui.tabPanel': TabPanelMaterial,
  'ui.image': ImageMaterial,
  'ui.link': LinkMaterial,
  'ui.descriptions': DescriptionsMaterial,
  'ui.list': ListMaterial,
  'ui.table': TableMaterial,
  'ui.pagination': PaginationMaterial,
  'ui.dialog': DialogMaterial,
  'ui.drawer': DrawerMaterial,
  'ui.alert': AlertMaterial,
  'ui.loading': LoadingMaterial,
};`;
    expect(block).toBe(expected);
    expect(expected.match(/Material,/g)).toHaveLength(29);
  });

  it('F-2：CLI builtin type 清单与 src/materials/index.ts 逐项一致（防漂移）', () => {
    const text = read('../src/materials/index.ts');
    const start = text.indexOf('const builtinMaterials: ReactMaterials = {');
    const keys = text.slice(start).match(/^  '(ui\.[a-zA-Z]+)':/gm)?.map((k) => k.replace(/^  '|':/g, ''));
    expect(keys).toHaveLength(29);
    expect([...sdk.BUILTIN_MATERIAL_TYPES]).toEqual(keys);
  });
});

describe('AC-EX-03 bundle 九字段与验签边界零改动', () => {
  it('CompiledBundle 仍为九字段，顺序与契约一致', () => {
    const text = read('../src/api/release.ts');
    const start = text.indexOf('export interface CompiledBundle {');
    const end = text.indexOf('\n}', start);
    const fields = text.slice(start, end).match(/^  \w+:/gm)?.map((f) => f.trim().replace(':', ''));
    expect(fields).toEqual([
      'bundleVersion', 'irFormat', 'ir', 'schemaHash', 'compilerVersion',
      'diagnosticsDigest', 'diagnostics', 'capabilities', 'signature',
    ]);
  });
  it('验签边界仍是 Pointer → Release → bundle 的 schemaHash 比对，不在浏览器重放签名', () => {
    const text = read('../src/api/release.ts');
    expect(text).toContain('bundle.data.bundle.schemaHash !== release.data.schemaHash');
    expect(text).toContain('拒绝渲染');
    expect(text).not.toContain('dimlu:extensions');
  });
});

describe('AC-EX-02 / AC-EX-09 声明 schema 与 SDK 能力最小化', () => {
  it('extension.v0.1.json 是 draft-07，校验合法 Descriptor 并拒绝 sandboxed/data', () => {
    const schema = JSON.parse(read('../packages/extension-sdk/schema/extension.v0.1.json'));
    expect(schema.$schema).toBe('http://json-schema.org/draft-07/schema#');
    const ajv = new Ajv({ allErrors: true, strict: false });
    const shape = ajv.compile(schema);
    const payload = (d: unknown) => ({ schemaVersion: '0.1.0', extensions: [d] });
    expect(shape(payload(descriptor()))).toBe(true);
    // sandboxed 是契约保留的枚举位（§2.2），结构合法但由 policy E-EXT-10 编译期拒绝。
    expect(shape(payload(descriptor({ trust: 'sandboxed' })))).toBe(true);
    expect(shape(payload(descriptor({ capabilities: ['data'] })))).toBe(false);
  });

  it('SDK 不导出 fetch / API client / tenant / token 入口', () => {
    const names = Object.keys(sdk);
    for (const forbidden of ['fetch', 'apiClient', 'tenant', 'token', 'XMLHttpRequest', 'localStorage'])
      expect(names).not.toContain(forbidden);
    expect(typeof sdk.defineMaterial).toBe('function');
    expect(typeof sdk.collectExtensions).toBe('function');
    expect(typeof sdk.verifyExtensionHash).toBe('function');
  });

  it('扩展聚合与渲染链无 data.mode 耦合（两模式路径一致）', () => {
    for (const file of ['../src/materials/index.ts', '../src/materials/extension-allowlist.generated.ts', '../packages/extension-sdk/src/collect.ts'])
      expect(read(file)).not.toMatch(/data\.mode|dataMode/);
  });
});

describe('validateApplication 复用同一 policy（node sidecar 同链路）', () => {
  const withClaim = (over: Partial<ExtensionDescriptor> = {}) => {
    const input = structuredClone(exampleApplication);
    input.extensions = { 'dimlu:extensions': { schemaVersion: '0.1.0', extensions: [descriptor(over)] } } as unknown as typeof input.extensions;
    return input;
  };
  it('合法声明零 issue；存量其它命名空间扩展零回归', () => {
    expect(validateApplication(withClaim(), registry)).toEqual([]);
    const legacy = structuredClone(exampleApplication);
    legacy.extensions = { 'my-company:extra': { revision: 3 } };
    expect(validateApplication(legacy, registry)).toEqual([]);
  });
  it('违规声明指名 E-EXT 规则码', () => {
    const codes = (over: Partial<ExtensionDescriptor>) =>
      validateApplication(withClaim(over), registry).map((i) => i.code);
    expect(codes({ trust: 'sandboxed' })).toContain('E-EXT-10');
    expect(codes({ capabilities: ['data'] })).toContain('E-EXT-05');
    expect(codes({ license: 'GPL-3.0' })).toContain('E-EXT-06');
    expect(codes({ hostRange: '>=0.2.0 <0.3.0' })).toContain('E-EXT-11');
  });
  it('错误 schemaVersion 立即失败', () => {
    const input = withClaim();
    (input.extensions!['dimlu:extensions'] as { schemaVersion: string }).schemaVersion = '2.0.0';
    expect(validateApplication(input, registry).some((i) => i.code === 'invalid_descriptor')).toBe(true);
  });
});
