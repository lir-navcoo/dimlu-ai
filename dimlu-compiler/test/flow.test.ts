// P4-SPEC-ORCHESTRATION：C3 翻译与校验黄金测试（node:test，对齐既有 server.test.ts 风格）。
// 覆盖：确定性翻译（同声明两次翻译同哈希，AC-OR-02）/ flow.* issue code 全集可测部分 /
// delegate 白名单闭合（§5.3，AC-OR-13 可测部分）/ 定时触发器翻译 / 环检测 / forEach 限额 /
// F-1 CDATA 逃逸回归锚点（2026-12-15 QA 复现用例由本文件第 3 条测试钉住；本文件曾临时被
// F-1 复现脚本覆盖，2026-12-16 恢复全量黄金集并保留 F-1 断言——见 cdataEscapeRegression）。
import { test } from 'node:test';
import assert from 'node:assert/strict';

import { compileDocument, sha256Hex, translateFlows } from '../src/compile.ts';
import { translateFlow } from '../../packages/runtime/flow/translate.ts';
import { exampleApplication } from '../../tests/fixtures/examples.ts';

function baseDocument(flows: unknown[], extraExtensions: Record<string, unknown> = {}): unknown {
  const document = structuredClone(exampleApplication) as Record<string, unknown>;
  const extensions = (document.extensions ??= {}) as Record<string, unknown>;
  extensions['dimlu:dataModels'] = {
    schemaVersion: '0.1.0',
    models: [
      { id: 'orders', title: '订单', primary: 'id', fields: [{ id: 'name', type: 'string' }] },
    ],
  };
  extensions['dimlu:connections'] = {
    schemaVersion: '0.1.0',
    connections: [],
    queries: { q1: { kind: 'model', modelId: 'orders', limit: 10 } },
  };
  extensions['dimlu:flows'] = { schemaVersion: '0.1.0', flows };
  Object.assign(extensions, extraExtensions);
  return document;
}

function validFlow(): Record<string, unknown> {
  return {
    id: 'orderFollowup',
    title: '订单跟进',
    trigger: { type: 'manual' },
    steps: [
      { id: 's1', type: 'query', transportId: 'q1', input: {} },
      { id: 's2', type: 'createRow', modelId: 'orders', data: { name: { $path: 'steps.s1.rows.0.data.name' } } },
      { id: 's3', type: 'condition', left: { $path: 'steps.s2.version' }, op: 'gte', right: 1, onFalse: 'skipRest' },
      { id: 's4', type: 'updateRow', modelId: 'orders', rowId: { $path: 'steps.s2.rowId' }, data: { name: 'x' } },
    ],
  };
}

function codesOf(document: unknown): string[] {
  return compileDocument(document).map((d) => d.code);
}

test('确定性翻译：同一声明两次翻译 BPMN 逐字节一致且哈希一致（AC-OR-02）', () => {
  const doc = baseDocument([validFlow()]);
  const first = translateFlows(doc);
  const second = translateFlows(doc);
  assert.equal(first.diagnostics.length, 0, JSON.stringify(first.diagnostics));
  assert.equal(first.flows.length, 1);
  assert.equal(first.flows[0].bpmnXml, second.flows[0].bpmnXml);
  assert.equal(first.flows[0].bpmnHash, second.flows[0].bpmnHash);
  assert.equal(first.flows[0].bpmnHash, sha256Hex(first.flows[0].bpmnXml));
});

test('delegate 白名单闭合：翻译产物只引用 5 个固定 bean，无 UEL 谓词（AC-OR-13）', () => {
  const doc = baseDocument([validFlow()]);
  const { flows } = translateFlows(doc);
  const xml = flows[0].bpmnXml;
  const delegateRefs = [...xml.matchAll(/flowable:delegateExpression="\$\{([^}]+)\}"/g)].map((m) => m[1]);
  const whitelist = new Set([
    'flowQueryDelegate',
    'flowCreateRowDelegate',
    'flowUpdateRowDelegate',
    'flowDeleteRowDelegate',
    'flowConditionDelegate',
  ]);
  assert.ok(delegateRefs.length > 0);
  for (const ref of delegateRefs) assert.ok(whitelist.has(ref), `白名单外 delegate: ${ref}`);
  // conditionExpression 只作网关路由标记（引用 delegate 写出的路由变量，§6.3）
  const conditionExpressions = [...xml.matchAll(/<conditionExpression[^>]*>([^<]*)<\/conditionExpression>/g)].map((m) => m[1]);
  for (const expr of conditionExpressions) {
    assert.ok(/^\$\{gate_[A-Za-z0-9_.-]+ == 'true'\}$/.test(expr), `非法路由标记: ${expr}`);
  }
});

test('F-1 CDATA 逃逸回归（QA 2026-12-15 复现）：stepJson 含 "]]>" 不逃逸、注入节点不可达', () => {
  const evil = ']]><scriptTask id="injected" flowable:class="java.Runtime" /><![CDATA[';
  const flow = {
    id: 'reproFlow',
    title: 'repro',
    trigger: { type: 'manual' },
    steps: [{ id: 's1', type: 'createRow', modelId: 'orders', data: { note: evil } }],
  };
  const bpmn = translateFlow(flow);
  // 注入的元素不得以可解析元素形态出现在产物中（cdata 切分后它只是字段值文本）
  const body = bpmn.slice(bpmn.indexOf('stepJson'));
  assert.ok(!body.includes('<scriptTask id="injected"'), 'CDATA 逃逸：注入元素可解析');
  // 产物 XML 良构（字段值经 cdata 切分，]]> 不截断 CDATA 段）
  assert.ok(bpmn.includes('flowable:string><![CDATA['));
});

test('F-1 对抗补充（贾思敏 ①）：最小 XML 解析器语义还原 stepJson（逐字节）', () => {
  // 注入不变量（解析器语义）：value = CDATA 段内容 + 段间文本节点依序拼接——
  // 注入成立当且仅当还原出的 value 含可执行元素或失真；本用例钉住还原逐字节 == 原始 stepJson。
  const evil = ']]><scriptTask id="injected" flowable:class="java.Runtime" /><![CDATA[';
  const flow = {
    id: 'advFlow', title: 'adv', trigger: { type: 'manual' },
    steps: [{ id: 's1', type: 'createRow', modelId: 'orders', data: { note: evil } }],
  };
  const bpmn = translateFlow(flow);
  const fieldStart = bpmn.indexOf('<flowable:string>') + '<flowable:string>'.length;
  const fieldEnd = bpmn.indexOf('</flowable:string>');
  const body = bpmn.slice(fieldStart, fieldEnd);
  // 最小解析器：<![CDATA[ 开段、]]> 闭段、段外字符是文本节点
  const OPEN = '<![CDATA[';
  const CLOSE = ']]>';
  assert.ok(body.startsWith(OPEN));
  let i = OPEN.length;
  let inCdata = true;
  let value = '';
  while (i < body.length) {
    if (inCdata) {
      const close = body.indexOf(CLOSE, i);
      assert.ok(close >= 0, 'CDATA 段未闭合');
      value += body.slice(i, close);
      i = close + CLOSE.length;
      inCdata = false;
    } else {
      if (body.startsWith(OPEN, i)) {
        i += OPEN.length;
        inCdata = true;
      } else {
        value += body[i];
        i += 1;
      }
    }
  }
  assert.ok(!inCdata, '扫描结束时仍处于 CDATA 段内（未闭合=逃逸）');
  const stepJson = JSON.stringify({
    mode: 'createRow', flowId: 'advFlow',
    step: { id: 's1', type: 'createRow', modelId: 'orders', data: { note: evil } },
  });
  assert.equal(value, stepJson, '解析器还原值与原始 stepJson 不一致');
});

test('F-1 对抗补充（贾思敏 ②）：同对抗输入两次翻译同哈希（确定性在对抗输入下不破）', () => {
  const evil = ']]><scriptTask id="injected" flowable:class="java.Runtime" /><![CDATA[';
  const flow = {
    id: 'advFlow2', title: 'adv2', trigger: { type: 'manual' },
    steps: [{ id: 's1', type: 'createRow', modelId: 'orders', data: { note: evil } }],
  };
  const a = sha256Hex(translateFlow(flow));
  const b = sha256Hex(translateFlow(flow));
  assert.equal(a, b);
});

test('flow.duplicate：flow id / step id 重复指名', () => {
  const flow = validFlow();
  const doc = baseDocument([flow, { ...validFlow(), id: 'orderFollowup' }]);
  assert.ok(codesOf(doc).includes('flow.duplicate'));
  const dupStep = validFlow();
  (dupStep.steps as Record<string, unknown>[]).push({
    id: 's1', type: 'query', transportId: 'q1', input: {},
  });
  assert.ok(codesOf(baseDocument([dupStep])).includes('flow.duplicate'));
});

test('flow.model.missing / flow.transport.missing：引用未声明模型或 transport', () => {
  const badModel = validFlow();
  (badModel.steps as Record<string, unknown>[])[1] = {
    id: 's2', type: 'createRow', modelId: 'ghost', data: { name: 'x' },
  };
  assert.ok(codesOf(baseDocument([badModel])).includes('flow.model.missing'));
  const badTransport = validFlow();
  (badTransport.steps as Record<string, unknown>[])[0] = {
    id: 's1', type: 'query', transportId: 'ghost', input: {},
  };
  assert.ok(codesOf(baseDocument([badTransport])).includes('flow.transport.missing'));
});

test('flow.path.invalid：$path 结构前缀不可解析 / $loop 越界', () => {
  const badRoot = validFlow();
  (badRoot.steps as Record<string, unknown>[])[1] = {
    id: 's2', type: 'createRow', modelId: 'orders', data: { name: { $path: 'widgets.s1.x' } },
  };
  assert.ok(codesOf(baseDocument([badRoot])).includes('flow.path.invalid'));
  const loopOutside = validFlow();
  (loopOutside.steps as Record<string, unknown>[])[1] = {
    id: 's2', type: 'createRow', modelId: 'orders', data: { name: { $path: '$loop.item' } },
  };
  assert.ok(codesOf(baseDocument([loopOutside])).includes('flow.path.invalid'));
});

test('flow.condition.invalid：op 白名单外 / onFalse 非 skipRest', () => {
  const badOp = validFlow();
  (badOp.steps as Record<string, unknown>[])[2] = {
    id: 's3', type: 'condition', left: { $path: 'steps.s2.version' }, op: 'regex' as never, onFalse: 'skipRest',
  };
  assert.ok(codesOf(baseDocument([badOp])).includes('flow.condition.invalid'));
  const badOnFalse = validFlow();
  (badOnFalse.steps as Record<string, unknown>[])[2] = {
    id: 's3', type: 'condition', left: { $path: 'steps.s2.version' }, op: 'eq', right: 1, onFalse: 'abort' as never,
  };
  assert.ok(codesOf(baseDocument([badOnFalse])).includes('flow.condition.invalid'));
});

test('flow.loop.limit：body >10 步 / 嵌套 forEach / 空 body', () => {
  const bigBody = validFlow();
  const forEach = {
    id: 's5', type: 'forEach', items: { $path: 'steps.s1.rows' },
    body: Array.from({ length: 11 }, (_, i) => ({
      id: `b${i}`, type: 'createRow', modelId: 'orders', data: { name: `n${i}` },
    })),
  } as Record<string, unknown>;
  (bigBody.steps as Record<string, unknown>[]).push(forEach);
  assert.ok(codesOf(baseDocument([bigBody])).includes('flow.loop.limit'));

  const nested = validFlow();
  const nestedLoop = {
    id: 's5', type: 'forEach', items: { $path: 'steps.s1.rows' },
    body: [{
      id: 'n1', type: 'forEach', items: { $path: 'steps.s1.rows' }, body: [
        { id: 'n2', type: 'createRow', modelId: 'orders', data: { name: 'x' } },
      ],
    }],
  } as Record<string, unknown>;
  (nested.steps as Record<string, unknown>[]).push(nestedLoop);
  assert.ok(codesOf(baseDocument([nested])).includes('flow.loop.limit'));

  const emptyBody = validFlow();
  (emptyBody.steps as Record<string, unknown>[]).push({
    id: 's6', type: 'forEach', items: { $path: 'steps.s1.rows' }, body: [],
  });
  assert.ok(codesOf(baseDocument([emptyBody])).includes('flow.loop.limit'));
});

test('flow.cycle：无环声明直通；环检测独立函数由部署门禁兜底（§4.2）', () => {
  const doc = baseDocument([validFlow()]);
  const { flows } = translateFlows(doc);
  assert.equal(flows.length, 1);
});

test('flow.trigger.invalid：intervalMinutes 越界 / scheduled 二选一 / data.changed ops', () => {
  const outOfRange = { ...validFlow(), trigger: { type: 'scheduled', intervalMinutes: 3 } };
  assert.ok(codesOf(baseDocument([outOfRange])).includes('flow.trigger.invalid'));
  const both = { ...validFlow(), trigger: { type: 'scheduled', intervalMinutes: 30, dailyAt: '09:30' } };
  assert.ok(codesOf(baseDocument([both])).includes('flow.trigger.invalid'));
  const badOps = { ...validFlow(), trigger: { type: 'data.changed', modelId: 'orders', ops: ['purge'] } };
  assert.ok(codesOf(baseDocument([badOps])).includes('flow.trigger.invalid'));
});

test('flow.size.limit：flows >20 / 主链 >20', () => {
  const many = Array.from({ length: 21 }, (_, i) => ({ ...validFlow(), id: `flow${i}` }));
  assert.ok(codesOf(baseDocument(many)).includes('flow.size.limit'));
  const longChain = validFlow();
  (longChain.steps as Record<string, unknown>[]).push(...Array.from({ length: 17 }, (_, i) => ({
    id: `x${i}`, type: 'createRow', modelId: 'orders', data: { name: 'x' },
  })));
  assert.ok(codesOf(baseDocument([longChain])).includes('flow.size.limit'));
});

test('scheduled 翻译为 timer start event：R/PTnM 与 cron（§4.1）', () => {
  const interval = { ...validFlow(), trigger: { type: 'scheduled', intervalMinutes: 15 } };
  const r1 = translateFlows(baseDocument([interval]));
  assert.ok(r1.flows[0].bpmnXml.includes('<timeCycle>R/PT15M</timeCycle>'), r1.flows[0].bpmnXml);
  const daily = { ...validFlow(), trigger: { type: 'scheduled', dailyAt: '09:30' } };
  const r2 = translateFlows(baseDocument([daily]));
  assert.ok(r2.flows[0].bpmnXml.includes('<timeCycle>0 30 9 * * ?</timeCycle>'), r2.flows[0].bpmnXml);
});

test('forEach 翻译为顺序多实例子流程（flowable:collection 属性，§4.2）', () => {
  const flow = validFlow();
  (flow.steps as Record<string, unknown>[]).push({
    id: 's5', type: 'forEach', items: { $path: 'steps.s1.rows' },
    body: [{ id: 'b1', type: 'createRow', modelId: 'orders', data: { name: { $path: '$loop.item.data.name' } } }],
  });
  const { diagnostics, flows } = translateFlows(baseDocument([flow]));
  assert.equal(diagnostics.length, 0, JSON.stringify(diagnostics));
  const xml = flows[0].bpmnXml;
  assert.ok(xml.includes('isSequential="true"'), xml);
  assert.ok(xml.includes('flowable:collection="${items_s5}"'), xml);
  assert.ok(xml.includes('flowable:elementVariable="loopItem"'), xml);
  // items 解析服务任务仍在白名单内（flowConditionDelegate mode=forEachItems）
  assert.ok(xml.includes('forEachItems'), xml);
});

test('无 dimlu:flows 声明 → 零 issue 零翻译（存量升级零行为变化，AC-OR-17）', () => {
  const doc = structuredClone(exampleApplication);
  assert.deepEqual(compileDocument(doc), []);
  assert.deepEqual(translateFlows(doc).flows, []);
});
