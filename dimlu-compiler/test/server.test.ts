// 服务自身单测：端点契约形状、诊断结构、2MB 上限、超时、健康检查（P3-SPEC §5）。
import assert from 'node:assert/strict';
import { after, before, describe, it } from 'node:test';
import type { Server } from 'node:http';
import {
  createCompilerServer,
  DEADLINE_MS,
  MAX_BODY_BYTES,
} from '../src/server.ts';
import { exampleApplication } from '../../tests/fixtures/examples.ts';

let server: Server;
let port: number;

before(async () => {
  server = createCompilerServer();
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  assert.ok(address && typeof address === 'object');
  port = address.port;
});

after(async () => {
  await new Promise<void>((resolve) => server.close(() => resolve()));
});

async function post(body: string, path = '/internal/compile'): Promise<Response> {
  return fetch(`http://127.0.0.1:${port}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body,
  });
}

describe('GET /internal/compile/health', () => {
  it('返回 200 与契约固定形状（§5.3）', async () => {
    const res = await fetch(`http://127.0.0.1:${port}/internal/compile/health`);
    assert.equal(res.status, 200);
    assert.deepEqual(await res.json(), { status: 'ok', compilerVersion: 'node-0.1.0' });
  });
  it('非 GET 返回 405', async () => {
    const res = await fetch(`http://127.0.0.1:${port}/internal/compile/health`, { method: 'POST' });
    assert.equal(res.status, 405);
    assert.equal(res.headers.get('allow'), 'GET');
  });
});

describe('POST /internal/compile', () => {
  it('合法 document → 200 ok=true，响应键恰为 {ok,irFormat,compilerVersion,diagnostics}，无任何 hash/digest 字段（§5.2 红线）', async () => {
    const res = await post(JSON.stringify({ document: exampleApplication }));
    assert.equal(res.status, 200);
    const body = (await res.json()) as Record<string, unknown>;
    assert.deepEqual(
      Object.keys(body).sort(),
      ['compilerVersion', 'diagnostics', 'irFormat', 'ok'],
    );
    assert.equal(body.ok, true);
    assert.deepEqual(body.diagnostics, []);
    assert.equal(body.irFormat, 'application-schema@0.1');
    assert.equal(body.compilerVersion, 'node-0.1.0');
    assert.ok(!JSON.stringify(body).match(/hash|digest|schemaHash|diagnosticsDigest|ir":/));
  });

  it('语义损坏 document → 200 ok=false，diagnostics 为 {path,code,message}，path 是 JSON Pointer（§5.2/§3.4）', async () => {
    const document = structuredClone(exampleApplication);
    document.pages[0].children[0].props.value = { kind: 'stateRef', stateId: 'missing' };
    const res = await post(JSON.stringify({ document }));
    assert.equal(res.status, 200);
    const body = (await res.json()) as {
      ok: boolean;
      diagnostics: { path: string; code: string; message: string }[];
    };
    assert.equal(body.ok, false);
    assert.ok(body.diagnostics.length > 0);
    const missing = body.diagnostics.find((d) => d.code === 'state.missing');
    assert.ok(missing);
    assert.ok(missing.path.startsWith('/pages/'));
    assert.equal(typeof missing.message, 'string');
    assert.ok(missing.message.length > 0);
    for (const d of body.diagnostics) {
      assert.deepEqual(Object.keys(d).sort(), ['code', 'message', 'path']);
      assert.ok(d.path.startsWith('/'));
    }
    // ok 语义：ok == (diagnostics 为空)
    assert.equal(body.ok, body.diagnostics.length === 0);
  });

  it('结构非法 document（缺 schemaVersion）→ 200 + shape.* 诊断，与前端 validateApplication 一致', async () => {
    const document = structuredClone(exampleApplication);
    delete (document as unknown as Record<string, unknown>).schemaVersion;
    const res = await post(JSON.stringify({ document }));
    assert.equal(res.status, 200);
    const body = (await res.json()) as { ok: boolean; diagnostics: { code: string }[] };
    assert.equal(body.ok, false);
    assert.ok(body.diagnostics.some((d) => d.code.startsWith('shape.')));
  });

  it('document 缺失 / 非对象 / 非法 JSON → 400 bad_request（§5.2 形状非法）', async () => {
    for (const body of ['{}', '{"document":null}', '{"document":"text"}', '{"document":[]}', 'not-json{']) {
      const res = await post(body);
      assert.equal(res.status, 400, `body=${body}`);
      assert.deepEqual(await res.json(), { ok: false, error: 'bad_request' });
    }
  });

  it('请求体 > 2MB → 413，不截断（§5.2 / AC-12）', async () => {
    const oversized = JSON.stringify({
      document: exampleApplication,
      junk: 'a'.repeat(MAX_BODY_BYTES + 1024),
    });
    assert.ok(oversized.length > MAX_BODY_BYTES);
    const res = await post(oversized);
    assert.equal(res.status, 413);
    assert.deepEqual(await res.json(), { ok: false, error: 'payload_too_large' });
  });

  it('未知路径 404；编译端点非 POST 405', async () => {
    const missing = await fetch(`http://127.0.0.1:${port}/internal/other`);
    assert.equal(missing.status, 404);
    const wrongMethod = await fetch(`http://127.0.0.1:${port}/internal/compile`);
    assert.equal(wrongMethod.status, 405);
    assert.equal(wrongMethod.headers.get('allow'), 'POST');
  });
});

describe('资源约束（§7.1）', () => {
  it('编译超出内部 deadline → 500 {ok:false,error:"timeout"}（结构化超时错误）', async () => {
    const slow = createCompilerServer({
      deadlineMs: 5,
      compile: () => {
        const started = Date.now();
        while (Date.now() - started < 50) {
          /* 模拟超限的同步编译 */
        }
        return [];
      },
    });
    await new Promise<void>((resolve) => slow.listen(0, '127.0.0.1', resolve));
    const address = slow.address();
    assert.ok(address && typeof address === 'object');
    try {
      const res = await fetch(
        `http://127.0.0.1:${(address as { port: number }).port}/internal/compile`,
        { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"document":{}}' },
      );
      assert.equal(res.status, 500);
      assert.deepEqual(await res.json(), { ok: false, error: 'timeout' });
    } finally {
      await new Promise<void>((resolve) => slow.close(() => resolve()));
    }
  });

  it('编译内部异常 → 500 {ok:false,error:"internal"}，不回显堆栈（§5.2）', async () => {
    const throwing = createCompilerServer({
      compile: () => {
        throw new Error('secret stack');
      },
    });
    await new Promise<void>((resolve) => throwing.listen(0, '127.0.0.1', resolve));
    const address = throwing.address();
    assert.ok(address && typeof address === 'object');
    try {
      const res = await fetch(
        `http://127.0.0.1:${(address as { port: number }).port}/internal/compile`,
        { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{"document":{}}' },
      );
      assert.equal(res.status, 500);
      const body = (await res.json()) as { ok: boolean; error: string };
      assert.deepEqual(body, { ok: false, error: 'internal' });
      assert.ok(!JSON.stringify(body).includes('secret stack'));
    } finally {
      await new Promise<void>((resolve) => throwing.close(() => resolve()));
    }
  });

  it('默认预算常量与契约一致：deadline 2500ms、请求体上限 2MB', () => {
    assert.equal(DEADLINE_MS, 2500);
    assert.equal(MAX_BODY_BYTES, 2 * 1024 * 1024);
  });
});
