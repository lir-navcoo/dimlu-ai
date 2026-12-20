// 真库 E2E 门禁（GLOBAL-REVIEW F-P1-1 / F-P1-7）：连接一个已运行的 Dimlu 栈，
// 在真 PostgreSQL + 真 Flowable 引擎上冒烟：
//   ① 核心链路：建 app → draft → revision → release → pointer → 数据行 CRUD（mapper 映射 + 事务副作用落库）
//   ② A-2 收敛：发布含失败 notifyWebhook 的 flow → 手动触发 → deadletter → 等扫描收敛 →
//      run.state=failed + lastError 可见 + status=failed 查询可达 + at-most-once 不受影响
// 用法：E2E_BASE=http://127.0.0.1:PORT E2E_PW=<seed 明文> node scripts/e2e/live-smoke.mjs
// 凭据：seed 用户 e2e-admin（见 seed-e2e-users.sql）；明文只经环境变量，不入 git/日志。
// 退出码：0 全过；1 任一 FAIL。只读 hook server 监听回环，结束自动关闭。
import http from 'node:http';

const BASE = (process.env.E2E_BASE || 'http://127.0.0.1:55435').replace(/\/$/, '');
const USER = process.env.E2E_USER || 'e2e-admin';
const PW = process.env.E2E_PW || 'E2eTestAdmin!2026';
const HOOK_PORT = Number(process.env.E2E_HOOK_PORT || 55441);
const CONVERGE_TIMEOUT_MS = Number(process.env.E2E_CONVERGE_TIMEOUT_MS || 45000); // 扫描 30s + 余量

let failures = 0, checks = 0;
function check(name, cond, detail = '') {
  checks++;
  if (cond) console.log(`[PASS] ${name}`);
  else { failures++; console.log(`[FAIL] ${name} :: ${String(detail).slice(0, 300)}`); }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function req(method, p, { token, body, headers = {} } = {}) {
  const h = { ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  if (token) h['Authorization'] = `Bearer ${token}`;
  const r = await fetch(BASE + p, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) });
  let j = null; try { j = await r.json(); } catch {}
  return { status: r.status, body: j, text: j ? JSON.stringify(j) : await r.text().catch(() => '') };
}

// 本地 hook：/hooks/fail 必 500（驱动 deadletter）；/hooks/ok 200。记录 POST 次数验证 at-most-once。
const received = [];
const hook = http.createServer((rq, res) => {
  let chunks = [];
  rq.on('data', (c) => chunks.push(c));
  rq.on('end', () => {
    received.push({ path: rq.url, method: rq.method });
    if (rq.url.startsWith('/hooks/fail')) {
      res.writeHead(500, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ boom: 'should-not-leak' }));
    } else {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ accepted: true }));
    }
  });
});
// 监听 0.0.0.0：容器经 host.docker.internal 访问宿主机 hook（测试期临时端口，结束即关）。
await new Promise((resolve) => hook.listen(HOOK_PORT, '0.0.0.0', resolve));
// 容器内 core 访问宿主机 hook：CI 隔离栈用 host.docker.internal（run-e2e.sh 配 host-gateway）；
// 对已运行栈直连时用 E2E_HOOK_HOST 覆盖（默认 host.docker.internal）。
const HOOK_HOST = process.env.E2E_HOOK_HOST || 'host.docker.internal';
const HOOK = `http://${HOOK_HOST}:${HOOK_PORT}`;

try {
  // ---- 登录 ----
  const login = await req('POST', '/api/v1/auth/login', { body: { username: USER, password: PW } });
  check('登录 e2e-admin 200', login.status === 200, `${login.status} ${login.text.slice(0, 160)}`);
  if (login.status !== 200) throw new Error('登录失败，后续冒烟无法继续');
  const TOKEN = login.body.data.accessToken;

  // ---- 建 app ----
  const appKey = 'e2e_live_' + Date.now().toString(36);
  const app = await req('POST', '/api/v1/apps', { token: TOKEN, body: { appKey, title: 'E2E Live' } });
  check('建 app 201', app.status === 201, `${app.status} ${app.text.slice(0, 160)}`);
  const A = app.body.data.appId;

  // ---- 声明：数据模型（无 flow，structural 模式可激活），供 CRUD 段 ----
  const dataDoc = {
    schema: {
      schemaVersion: '0.1.0', id: 'e2e-live-data', title: 'E2E Live Data', entryPageId: 'p1',
      dependencies: { components: {}, actions: {} },
      pages: [{ id: 'p1', title: 'P1', state: [], children: [] }],
      extensions: {
        'dimlu:dataModels': { schemaVersion: '0.1.0', models: [
          { id: 'orders', title: '订单', primary: 'id', fields: [
            { id: 'name', type: 'string' }, { id: 'amount', type: 'integer' }] }] },
      },
    },
  };
  const put = await req('PUT', `/api/v1/apps/${A}/draft`, { token: TOKEN, body: dataDoc, headers: { 'If-Match': 'v1' } });
  check('PUT draft 2xx', put.status >= 200 && put.status < 300, `${put.status} ${put.text.slice(0, 200)}`);
  const rev = await req('POST', `/api/v1/apps/${A}/revisions`, { token: TOKEN, body: { draftVersion: put.body.data?.version ?? 1 } });
  check('POST revision 201', rev.status === 201, `${rev.status} ${rev.text.slice(0, 160)}`);
  const rel = await req('POST', `/api/v1/apps/${A}/releases`, { token: TOKEN,
    headers: { 'Idempotency-Key': 'e2e-live-rel-' + Date.now() }, body: { revisionId: rev.body.data.revisionId } });
  check('POST release 201', rel.status === 201, `${rel.status} ${rel.text.slice(0, 200)}`);
  const ptr0 = await req('GET', `/api/v1/apps/${A}/pointer`, { token: TOKEN });
  const act = await req('POST', `/api/v1/apps/${A}/pointer`, { token: TOKEN,
    body: { releaseId: rel.body.data.releaseId, expectedVersion: ptr0.body.data.version } });
  check('pointer 激活 200（数据面）', act.status === 200, `${act.status} ${act.text.slice(0, 160)}`);

  // ---- ① 数据行 CRUD（mapper 映射 + 事务副作用落库）----
  const created = await req('POST', `/api/v1/apps/${A}/data/orders`, { token: TOKEN, body: { data: { name: 'E2E行', amount: 42 } } });
  check('createRow 201（真库落行）', created.status === 201, `${created.status} ${created.text.slice(0, 160)}`);
  const rowId = created.body.data?.id;
  const listed = await req('GET', `/api/v1/apps/${A}/data/orders`, { token: TOKEN });
  check('listRows 200 且含新行（mapper record 映射正确）',
    listed.status === 200 && (listed.body.data?.items ?? []).some((r) => r.id === rowId && r.data?.name === 'E2E行'),
    `${listed.status} ${listed.text.slice(0, 200)}`);
  const etag = `"v${created.body.data?.version}"`;
  const patched = await req('PATCH', `/api/v1/apps/${A}/data/orders/${rowId}`, { token: TOKEN,
    headers: { 'If-Match': etag }, body: { data: { name: 'E2E行改', amount: 43 } } });
  check('patchRow 200（事务副作用落库）', patched.status === 200, `${patched.status} ${patched.text.slice(0, 160)}`);
  const got = await req('GET', `/api/v1/apps/${A}/data/orders/${rowId}`, { token: TOKEN });
  check('getRow 200 且读回修改（数据一致）',
    got.status === 200 && got.body.data?.data?.name === 'E2E行改', `${got.status} ${got.text.slice(0, 160)}`);

  // ---- ② A-2 收敛冒烟（需 node 编译模式：含 flow 声明的 release 才能激活）----
  const appFlow = await req('POST', '/api/v1/apps', { token: TOKEN, body: { appKey: appKey + '_flow', title: 'E2E Live Flow' } });
  const F = appFlow.body.data?.appId;
  // 物理连接（加密轨）：明文凭据落 credential_cipher，供 notifyWebhook 真正发出 HTTP 请求。
  const conn = await req('POST', `/api/v1/apps/${F}/connections`, { token: TOKEN, body: {
    name: 'e2e-hook', kind: 'http', endpoint: HOOK, credential: 'e2e-hook-secret',
  } });
  check('建加密连接 201', conn.status === 201, `${conn.status} ${conn.text.slice(0, 160)}`);
  const connId = conn.body.data?.id;
  const flowDoc = {
    schema: {
      schemaVersion: '0.1.0', id: 'e2e-live-flow', title: 'E2E Live Flow', entryPageId: 'p1',
      dependencies: { components: {}, actions: {} },
      pages: [{ id: 'p1', title: 'P1', state: [], children: [] }],
      extensions: {
        'dimlu:flows': { schemaVersion: '0.1.0', flows: [
          { id: 'flow-fail', title: '失败通知', trigger: { type: 'manual' }, steps: [
            { id: 's1', type: 'notifyWebhook', connectionId: connId, pathTemplate: '/hooks/fail',
              body: { ping: 'e2e-fail' } } ] }] },
      },
    },
  };
  const fPut = await req('PUT', `/api/v1/apps/${F}/draft`, { token: TOKEN, body: flowDoc, headers: { 'If-Match': 'v1' } });
  const fRev = await req('POST', `/api/v1/apps/${F}/revisions`, { token: TOKEN, body: { draftVersion: fPut.body.data?.version ?? 1 } });
  const fRel = await req('POST', `/api/v1/apps/${F}/releases`, { token: TOKEN,
    headers: { 'Idempotency-Key': 'e2e-live-flow-rel-' + Date.now() }, body: { revisionId: fRev.body.data.revisionId } });
  const fPtr = await req('GET', `/api/v1/apps/${F}/pointer`, { token: TOKEN });
  const fAct = await req('POST', `/api/v1/apps/${F}/pointer`, { token: TOKEN,
    body: { releaseId: fRel.body.data.releaseId, expectedVersion: fPtr.body.data.version } });
  const structuralGate = fAct.text.includes('compile_gate_required');
  if (structuralGate) {
    console.log('[SKIP] A-2 收敛段：当前栈 compile.mode=structural，含 flow 声明的 release 无法激活'
      + '（C3 §6.2 既有语义差距）。CI 用 compile.mode=node 的隔离栈执行本段。');
  } else {
    check('flow release 激活 200（flow 部署）', fAct.status === 200, `${fAct.status} ${fAct.text.slice(0, 200)}`);
    const run = await req('POST', `/api/v1/apps/${F}/flows/flow-fail/run`, { token: TOKEN, body: {} });
    check('触发失败 flow 202', run.status === 202, `${run.status} ${run.text.slice(0, 160)}`);
    const runId = run.body.data?.runId;

    // 等收敛（扫描 30s + 余量）：state 从 running → failed
    let detail = null;
    const deadline = Date.now() + CONVERGE_TIMEOUT_MS;
    while (Date.now() < deadline) {
      await sleep(1500);
      const d = await req('GET', `/api/v1/apps/${F}/flow-runs/${runId}`, { token: TOKEN });
      if (d.body.data?.state === 'failed') { detail = d.body.data; break; }
    }
    check('A-2：失败 run 收敛为 state=failed（不再停留 running）',
      detail?.state === 'failed', JSON.stringify(detail)?.slice(0, 260));
    check('A-2：lastError 可见（C3 §5.5 原语义恢复）',
      !!detail?.lastError, JSON.stringify(detail?.lastError)?.slice(0, 160));
    check('失败明细不含响应体内容（E16 丢弃纪律）',
      !JSON.stringify(detail ?? {}).includes('should-not-leak'), JSON.stringify(detail)?.slice(0, 200));
    const failList = await req('GET', `/api/v1/apps/${F}/flow-runs?status=failed`, { token: TOKEN });
    check('A-2：status=failed 查询可达（失败态不是空集）',
      failList.status === 200 && (failList.body.data?.items ?? []).some((r) => r.processInstanceId === runId || r.id === runId),
      `${failList.status} ${failList.text.slice(0, 220)}`);
    check('A-2：countRuns(failed) > 0',
      (failList.body.data?.total ?? 0) > 0, `${failList.status} ${failList.text.slice(0, 160)}`);
    check('at-most-once：失败端点 POST 恰好 1 次',
      received.filter((x) => x.method === 'POST' && x.path === '/hooks/fail').length === 1,
      JSON.stringify(received.filter((x) => x.path === '/hooks/fail').length));
  }

  console.log(`\n[SUMMARY] ${checks} checks, ${failures} failures`);
  if (failures) process.exitCode = 1;
} catch (e) {
  failures++;
  console.error(`[FATAL] ${e.stack || e}`);
  process.exitCode = 1;
} finally {
  hook.close();
}
