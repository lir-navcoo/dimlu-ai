import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

/**
 * 前端零翻译纪律（AC-OR-21 / §6.1 判据 2 延伸）：
 * 图编辑器前端不得出现 BPMN 生成/翻译逻辑或对 BPMN 的 fetch。
 * 本 lint 扫描 src/flow-editor 与 packages/flow-model：命中 bpmn/flowable/翻译器构造即 P0 缺陷。
 */

const roots = [path.resolve(__dirname, '../src/flow-editor'), path.resolve(__dirname, '../packages/flow-model')];
const ALLOWED = /^flow-editor\.css$/;

function collectFiles(dir: string): string[] {
  const out: string[] = [];
  for (const name of readdirSync(dir)) {
    const full = path.join(dir, name);
    if (statSync(full).isDirectory()) out.push(...collectFiles(full));
    else if (/\.(ts|tsx|js|mjs)$/.test(name) && !ALLOWED.test(name)) out.push(full);
  }
  return out;
}

// 只匹配「生成/翻译/获取 BPMN」的可执行痕迹，不匹配注释中的禁令声明。
const FORBIDDEN = [
  /new\s+XMLSerializer/,
  /<\?xml[^"']*bpmn/i,
  /bpmn-js|bpmn-moddle|bpmnlint/i,
  /fetch\(\s*['"`][^'"`]*bpmn/i,
  /toBpmn|bpmn2?Xml|generateBpmn|translateToBpmn/i,
  /flowable/i,
  /XML\.createElement|createElementNS\(['"`][^'"`]*(?:bpmn|flowable)/i,
];

describe('前端零翻译纪律（AC-OR-21）', () => {
  it('图编辑器源码无 BPMN/翻译器/Flowable 痕迹', () => {
    const violations: string[] = [];
    for (const root of roots) {
      for (const file of collectFiles(root)) {
        const source = readFileSync(file, 'utf8');
        const withoutComments = source
          .replace(/\/\*[\s\S]*?\*\//g, '')
          .replace(/^\s*\/\/.*$/gm, '');
        for (const pattern of FORBIDDEN) {
          if (pattern.test(withoutComments)) violations.push(`${file} 命中 ${pattern}`);
        }
      }
    }
    expect(violations).toEqual([]);
  });

  it('编辑器产物只经声明 JSON，无任何 XML 产出面', () => {
    for (const root of roots) {
      for (const file of collectFiles(root)) {
        const source = readFileSync(file, 'utf8');
        expect(source).not.toMatch(/\.bpmn/);
        expect(source).not.toMatch(/application\/xml/);
      }
    }
  });
});
