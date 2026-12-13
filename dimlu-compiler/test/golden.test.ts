// golden 对拍（P3-SPEC §11 AC-11 / §13.5）：
// node 服务（HTTP 全链路）诊断 vs 前端语义权威 validateApplication 直接调用，逐条全等。
// fixture 全部转写自前端既有测试用例（见 fixtures/golden.ts）。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import type { Server } from 'node:http';
import { createCompilerServer } from '../src/server.ts';
import { validateApplication } from '../../packages/schema/validate.ts';
import { goldenFixtures, goldenRegistry, type GoldenFixture } from '../fixtures/golden.ts';

let server: Server;
let port: number;

before(async () => {
  server = createCompilerServer();
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  assert.ok(address && typeof address === 'object');
  port = (address as { port: number }).port;
});

after(async () => {
  await new Promise<void>((resolve) => server.close(() => resolve()));
});

async function serviceDiagnostics(document: unknown) {
  const res = await fetch(`http://127.0.0.1:${port}/internal/compile`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ document }),
  });
  assert.equal(res.status, 200);
  return (await res.json()) as {
    ok: boolean;
    irFormat: string;
    compilerVersion: string;
    diagnostics: { path: string; code: string; message: string }[];
  };
}

test(`golden 对拍集规模 ≥30（实际 ${goldenFixtures.length} 条，含正反向用例）`, () => {
  assert.ok(goldenFixtures.length >= 30);
});

for (const fixture of goldenFixtures as GoldenFixture[]) {
  test(`golden/${fixture.name}`, async () => {
    const document = structuredClone(fixture.document);
    // 前端侧（语义权威）：与编辑器内即时校验同一入口、同一 registry。
    const expected = validateApplication(structuredClone(document), goldenRegistry);
    // node 服务侧：HTTP 全链路（JSON 序列化 → 服务 → 反序列化）。
    const actual = await serviceDiagnostics(document);

    assert.deepEqual(
      actual.diagnostics,
      expected,
      `node 服务诊断与前端 validateApplication 不全等`,
    );
    // ok 语义（§5.2）
    assert.equal(actual.ok, actual.diagnostics.length === 0);
    // 版本声明（§2.3 / §6.3）
    assert.equal(actual.compilerVersion, 'node-0.1.0');
    assert.equal(actual.irFormat, 'application-schema@0.1');
    // 响应键恰为契约四键，无 hash/digest（§5.2 红线）
    assert.deepEqual(Object.keys(actual).sort(), ['compilerVersion', 'diagnostics', 'irFormat', 'ok']);
    // 转写保真度自检：正向用例诊断为空；反向用例非空且包含前端测试断言过的 code
    if (fixture.expectEmpty) {
      assert.deepEqual(actual.diagnostics, []);
    } else {
      assert.ok(actual.diagnostics.length > 0, `反向用例应产生非空诊断`);
      for (const code of fixture.expectCodes ?? []) {
        assert.ok(
          actual.diagnostics.some((d) => d.code === code),
          `诊断应包含 code=${code}，实际 codes=${actual.diagnostics.map((d) => d.code).join(',')}`,
        );
      }
    }
  });
}
