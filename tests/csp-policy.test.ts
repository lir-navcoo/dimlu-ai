import { readFileSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

/**
 * F-07 CSP 纵深防御门禁：
 * - nginx 配置含完整 CSP 指令，且 server 与所有带 add_header 的 location 均挂 CSP
 *   （nginx add_header 不继承，漏挂会让对应路径无 CSP）；
 * - 入口 HTML 无内联 script（保证 script-src 'self' 不破坏首屏）。
 */
const repoRoot = path.resolve(__dirname, '..');
const nginxConf = readFileSync(path.join(repoRoot, 'dimlu-core/nginx/default.conf'), 'utf8');
const indexHtml = readFileSync(path.join(repoRoot, 'index.html'), 'utf8');
const canvasRuntimeHtml = readFileSync(path.join(repoRoot, 'canvas-runtime.html'), 'utf8');

describe('F-07 CSP 纵深防御', () => {
  it('CSP 含核心指令：default-src/script-src/frame-src/frame-ancestors/object-src/worker-src', () => {
    const set = nginxConf.match(/set \$dimlu_csp "([^"]+)"/)?.[1];
    expect(set).toBeTruthy();
    for (const directive of [
      "default-src 'self'",
      "script-src 'self'",
      "frame-src 'self'",
      "frame-ancestors 'none'",
      "object-src 'none'",
      "worker-src 'self' blob:",
      "connect-src 'self'",
    ]) {
      expect(set).toContain(directive);
    }
  });

  it('nginx add_header 不继承：server 与每个带 Cache-Control 的 location 均挂 CSP', () => {
    const blocks = nginxConf.split(/(?=^\s*(?:server|location)\b)/m);
    const withCacheControl = blocks.filter((b) => /add_header Cache-Control/.test(b));
    expect(withCacheControl.length).toBeGreaterThanOrEqual(3);
    for (const block of withCacheControl) {
      expect(block, '带 Cache-Control 的块必须显式挂 CSP').toContain(
        'add_header Content-Security-Policy $dimlu_csp always;',
      );
    }
    expect(nginxConf).toContain('add_header Content-Security-Policy $dimlu_csp always;');
  });

  it('两个入口 HTML 无内联 script（script-src self 不破坏首屏）', () => {
    expect(indexHtml).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>[\s\S]*?<\/script>/i);
    expect(canvasRuntimeHtml).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>[\s\S]*?<\/script>/i);
  });

  it('D-04 安全头：HSTS 仅 HTTPS 条件触发，nosniff/Referrer-Policy 全覆盖', () => {
    expect(nginxConf).toContain('map $http_x_forwarded_proto $dimlu_xproto');
    expect(nginxConf).toContain('map "$scheme:$dimlu_xproto" $dimlu_hsts');
    expect(nginxConf).toContain('~^https:  "max-age=31536000; includeSubDomains"');
    const blocks = nginxConf.split(/(?=^\s*(?:server|location)\b)/m);
    const withCsp = blocks.filter((b) => /add_header Content-Security-Policy/.test(b));
    expect(withCsp.length).toBeGreaterThanOrEqual(4);
    for (const block of withCsp) {
      expect(block).toContain('add_header Strict-Transport-Security $dimlu_hsts always;');
      expect(block).toContain('add_header X-Content-Type-Options "nosniff" always;');
      expect(block).toContain('add_header Referrer-Policy "strict-origin-when-cross-origin" always;');
    }
  });
});
