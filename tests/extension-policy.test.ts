import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  checkDescriptor, checkExtensionPackage, formatIssue, failureReason,
  isStrictSemver, parseRange, satisfiesRange, isCompatibleLine,
} from '../packages/extension-sdk/src/policy/index.ts';
import type { ExtensionDescriptor } from '../packages/extension-sdk/src/types.ts';

const samples = JSON.parse(
  readFileSync(resolve(process.cwd(), 'tests/fixtures/extension-samples.json'), 'utf8'),
) as Record<string, string>;

const hash = (ch: string) => `sha256:${ch.repeat(64)}`;

function descriptor(overrides: Partial<ExtensionDescriptor> = {}): ExtensionDescriptor {
  return {
    id: '@acme/chart', name: '@acme/chart', version: '1.0.0', type: 'material', trust: 'bundled',
    codeHash: hash('a'), displayName: '示例图表', hostRange: '>=0.1.0 <0.2.0',
    sdkVersion: '^0.1.0', license: 'MIT', capabilities: ['render'],
    materials: [{
      type: 'ui.acmeChart', entry: './dist/index.js', codeHash: hash('b'),
      contract: { version: '1.0.0', props: { title: { type: 'string' } } },
    }],
    ...overrides,
  };
}

const ctx = { hostVersion: '0.1.0', sdkVersion: '0.1.0' };
const rules = (d: unknown, over: Partial<typeof ctx> = {}, known: string[] = []) =>
  checkDescriptor(d, { ...ctx, ...over, knownTypes: known }).map((i) => i.rule);

describe('extension policy E-EXT-05..11 (Descriptor)', () => {
  it('accepts a valid bundled material descriptor', () => {
    expect(rules(descriptor())).toEqual([]);
  });
  it('E-EXT-10 rejects sandboxed trust by field name', () => {
    const issues = checkDescriptor(descriptor({ trust: 'sandboxed' }), ctx);
    expect(issues.map((i) => i.rule)).toContain('E-EXT-10');
    expect(issues[0].message).toContain('/trust');
  });
  it('E-EXT-05 rejects data/api/storage capabilities', () => {
    expect(rules(descriptor({ capabilities: ['render', 'data'] }))).toContain('E-EXT-05');
    expect(rules(descriptor({ capabilities: ['api'] }))).toContain('E-EXT-05');
  });
  it('E-EXT-06 rejects GPL family and unknown SPDX', () => {
    expect(rules(descriptor({ license: 'GPL-3.0' }))).toContain('E-EXT-06');
    expect(rules(descriptor({ license: 'AGPL-3.0' }))).toContain('E-EXT-06');
    expect(rules(descriptor({ license: 'Proprietary' }))).toContain('E-EXT-06');
    expect(rules(descriptor({ license: 'Apache-2.0' }))).toEqual([]);
  });
  it('E-EXT-07 checks codeHash shape and expected build artifact hash', () => {
    expect(rules(descriptor({ codeHash: 'md5:abc' }))).toContain('E-EXT-07');
    expect(checkDescriptor(descriptor(), { ...ctx, expectedCodeHash: hash('c') })[0].message)
      .toContain('与构建产物不符');
  });
  it('E-EXT-08 rejects duplicate type and duplicate id', () => {
    expect(rules(descriptor(), ctx, ['ui.acmeChart'])).toContain('E-EXT-08');
    expect(checkDescriptor(descriptor(), { ...ctx, knownIds: ['@acme/chart'] }).map((i) => i.rule))
      .toContain('E-EXT-08');
  });
  it('E-EXT-11 rejects host/sdk version mismatches and latest drift', () => {
    expect(rules(descriptor({ hostRange: '>=0.2.0 <0.3.0' }))).toContain('E-EXT-11');
    expect(rules(descriptor({ sdkVersion: '^0.2.0' }))).toContain('E-EXT-11');
    expect(rules(descriptor({ hostRange: 'latest' }))).toContain('E-EXT-11');
    expect(rules(descriptor({ sdkVersion: '*' }))).toContain('E-EXT-11');
  });
  it('checks id/name consistency and material type namespace', () => {
    expect(rules(descriptor({ name: '@other/chart' }))).toContain('invalid_descriptor');
    expect(rules(descriptor({ materials: [{} as never] }))).toContain('invalid_descriptor');
  });
});

describe('extension policy E-EXT-01..04 / E-EXT-09 (source AST)', () => {
  const lint = (key: string) =>
    checkExtensionPackage(descriptor(), [{ file: 'src/index.tsx', content: samples[key] }], ctx)
      .map((i) => i.rule);
  it('accepts lucide-react only', () => {
    expect(lint('clean')).toEqual([]);
  });
  it('E-EXT-01 rejects eval / new Function / dynamic import', () => {
    expect(lint('evalBad')).toContain('E-EXT-01');
    expect(lint('newFunctionBad')).toContain('E-EXT-01');
    expect(lint('dynamicImportBad')).toContain('E-EXT-01');
  });
  it('E-EXT-02 rejects fetch / WebSocket / API client import and api endpoints', () => {
    expect(lint('fetchBad')).toContain('E-EXT-02');
    expect(lint('websocketBad')).toContain('E-EXT-02');
    expect(lint('apiImportBad')).toContain('E-EXT-02');
  });
  it('E-EXT-03 rejects storage and cookie', () => {
    expect(lint('storageBad')).toContain('E-EXT-03');
  });
  it('E-EXT-04 rejects dangerouslySetInnerHTML', () => {
    expect(lint('htmlBad')).toContain('E-EXT-04');
  });
  it('E-EXT-09 rejects second icon library and emoji as icon', () => {
    expect(lint('iconBad')).toContain('E-EXT-09');
    expect(lint('emojiBad')).toContain('E-EXT-09');
  });
  it('F-3/F-4 QA 回归样例：点前缀网络调用、括号 cookie、process.env 密钥', () => {
    const lintSource = (src: string) =>
      checkExtensionPackage(descriptor(), [{ file: 'src/index.tsx', content: src }], ctx).map((i) => i.rule);
    expect(lintSource('const x = new window.XMLHttpRequest();\n')).toContain('E-EXT-02');
    expect(lintSource('const x = new globalThis.WebSocket("wss://a");\n')).toContain('E-EXT-02');
    expect(lintSource('navigator.sendBeacon("/collect", "{}");\n')).toContain('E-EXT-02');
    expect(lintSource('document["cookie"] = "a=b";\n')).toContain('E-EXT-03');
    expect(lintSource('const k = process.env.DIMLU_API_KEY;\n')).toContain('E-EXT-02');
  });
  it('F-03 假阴性夹具：计算属性/括号成员访问不得绕过 E-EXT-01/03/04', () => {
    const lintSource = (src: string) =>
      checkExtensionPackage(descriptor(), [{ file: 'src/index.tsx', content: src }], ctx).map((i) => i.rule);
    // globalThis["eval"](...) / window["eval"](...) —— 计算成员访问仍须命中 E-EXT-01
    expect(lintSource('globalThis["eval"]("1+1");\n')).toContain('E-EXT-01');
    expect(lintSource("window['eval']('1+1');\n")).toContain('E-EXT-01');
    // el["innerHTML"] / el['outerHTML'] —— 括号成员访问仍须命中 E-EXT-04
    expect(lintSource('el["innerHTML"] = "<b>x</b>";\n')).toContain('E-EXT-04');
    expect(lintSource("el['outerHTML'] = '<b>x</b>';\n")).toContain('E-EXT-04');
    // process["env"] —— 括号成员访问仍须命中 E-EXT-02
    expect(lintSource('const k = process["env"].DIMLU_API_KEY;\n')).toContain('E-EXT-02');
    // 模板字符串键同理
    expect(lintSource('globalThis[`eval`]("1+1");\n')).toContain('E-EXT-01');
  });
  it('diagnostics expose file:line:rule and map to normalized reason', () => {
    const issues = checkExtensionPackage(descriptor({ capabilities: ['data'] }), [{ file: 'src/index.tsx', content: samples.fetchBad }], ctx);
    expect(issues.some((i) => i.file === 'src/index.tsx' && i.line > 0)).toBe(true);
    expect(formatIssue(issues[0])).toMatch(/:\d+:E-EXT-/);
    expect(failureReason(issues)).toBe('policy_violation');
    expect(failureReason(checkDescriptor(descriptor({ license: 'GPL-2.0' }), ctx))).toBe('license_denied');
  });
});

describe('semver compatibility matrix (E-EXT-11)', () => {
  it('parses exact / caret / range and rejects floating latest', () => {
    expect(isStrictSemver('1.2.0')).toBe(true);
    expect(isStrictSemver('1.2')).toBe(false);
    expect(parseRange('^0.1.0')).toHaveLength(2);
    expect(parseRange('>=0.1.0 <0.2.0')).toHaveLength(2);
    expect(parseRange('latest')).toBeNull();
    expect(satisfiesRange('>=0.1.0 <0.2.0', '0.1.9')).toBe(true);
    expect(satisfiesRange('>=0.1.0 <0.2.0', '0.2.0')).toBe(false);
  });
  it('binds SDK major line to host major line (0.x minor is breaking)', () => {
    expect(isCompatibleLine('0.1.0', '0.1.5')).toBe(true);
    expect(isCompatibleLine('0.1.0', '0.2.0')).toBe(false);
  });
});
