import { describe, expect, it } from 'vitest';
import { createHash } from 'node:crypto';
import type { ExtensionDescriptor } from '../packages/extension-sdk/src/types.ts';
import {
  extensionAssetUrl, verifyExtensionHash, assertExtensionReady, ExtensionLoadError,
} from '../packages/extension-sdk/src/loader.ts';

const bytes = new TextEncoder().encode('extension-artifact-v1');
const digest = async (input: Uint8Array): Promise<ArrayBuffer> => {
  const d = createHash('sha256').update(input).digest();
  return d.buffer.slice(d.byteOffset, d.byteOffset + d.byteLength) as ArrayBuffer;
};
const hash = (ch: string) => `sha256:${ch.repeat(64)}`;
const good = `sha256:${createHash('sha256').update(bytes).digest('hex')}`;
const descriptor = (): ExtensionDescriptor => ({
  id: '@acme/chart', name: '@acme/chart', version: '1.0.0', type: 'material', trust: 'bundled',
  codeHash: good, displayName: '示例', hostRange: '>=0.1.0 <0.2.0', sdkVersion: '^0.1.0',
  license: 'MIT', capabilities: ['render'],
  materials: [{
    type: 'ui.acmeChart', entry: './dist/index.js', codeHash: good,
    contract: { version: '1.0.0', props: {} },
  }],
});

describe('codeHash 加载前比对（AC-EX-04 / 闸门三）', () => {
  it('同源静态路径由 hash 决定，离线可用、无 CDN 与远程 descriptor', () => {
    const url = extensionAssetUrl(good);
    expect(url).toBe(`/assets/extensions/${good.slice(7)}.js`);
    expect(url.startsWith('http')).toBe(false);
    expect(() => extensionAssetUrl('https://cdn.example.com/x.js')).toThrow(ExtensionLoadError);
  });

  it('hash 一致通过；不符抛 hash_mismatch，不静默降级', async () => {
    await expect(verifyExtensionHash(good, bytes, digest)).resolves.toBeUndefined();
    await expect(verifyExtensionHash(hash('a'), bytes, digest)).rejects.toMatchObject({
      name: 'ExtensionLoadError', reason: 'hash_mismatch',
    });
  });

  it('装配前逐物料比对：缺装配 / 版本不符 / 字节不符均结构化报错', async () => {
    const d = descriptor();
    await expect(assertExtensionReady(d, { 'ui.acmeChart': good }, () => bytes, digest))
      .resolves.toBeUndefined();
    await expect(assertExtensionReady(d, {}, () => bytes, digest)).rejects.toMatchObject({
      reason: 'invalid_descriptor',
    });
    await expect(assertExtensionReady(d, { 'ui.acmeChart': hash('b') }, () => bytes, digest))
      .rejects.toMatchObject({ reason: 'hash_mismatch' });
    await expect(assertExtensionReady(d, { 'ui.acmeChart': good }, () => new TextEncoder().encode('tampered'), digest))
      .rejects.toMatchObject({ reason: 'hash_mismatch' });
  });

  it('错误 detail 同时写出期望值与实际值，符合配置错误大声失败', async () => {
    try {
      await verifyExtensionHash(hash('a'), bytes, digest);
      throw new Error('should have thrown');
    } catch (error) {
      const e = error as ExtensionLoadError;
      expect(e.detail).toContain('期望');
      expect(e.detail).toContain('实际');
      expect(e.detail).toContain('不降级');
    }
  });
});
