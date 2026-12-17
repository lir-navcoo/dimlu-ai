// C5 notifyWebhook 编译期校验与翻译（P4-SPEC-INTEGRATION §3.2/§4.2/§4.5，AC-INT-10/11/12）：
// 形状校验（flow.webhook.invalid）、connectionId 存在性权威移运行期（双模式差距登记）、
// delegate 白名单 6 bean、forEach body 允许 notifyWebhook、加法扩展向后兼容。
import { describe, expect, it } from 'vitest';
import { validateFlows } from '../packages/schema/validate-flows';
import { translateFlow, DELEGATE_BEANS } from '../packages/runtime/flow/translate';
import type { Flow } from '../packages/runtime/flow/flow-model';

const emptyCtx = { modelIds: new Set<string>(), transportIds: new Set<string>() };

function doc(flows: Flow[]): unknown {
  return {
    schemaVersion: '0.1.0',
    extensions: { 'dimlu:flows': { schemaVersion: '0.1.0', flows } },
  };
}

function webhookFlow(steps: Flow['steps'], trigger: Flow['trigger'] = { type: 'manual' }): Flow {
  return { id: 'f1', title: '通知流程', trigger, steps };
}

const validHook = {
  id: 's5',
  type: 'notifyWebhook',
  connectionId: 'opsHook',
  pathTemplate: '/hooks/order-created',
  params: { id: { $path: '$trigger.orderId' } },
  body: { orderId: { $path: '$trigger.orderId' }, source: 'dimlu-flow' },
};

describe('notifyWebhook 编译期形状校验（§4.2/§4.3）', () => {
  it('合法声明零 issue，且翻译为第 6 bean 服务任务', () => {
    const issues = validateFlows(doc([webhookFlow([validHook as never])]), emptyCtx);
    expect(issues).toEqual([]);
    const bpmn = translateFlow(webhookFlow([validHook as never]));
    expect(bpmn).toContain('flowNotifyWebhookDelegate');
    expect(DELEGATE_BEANS).toContain('flowNotifyWebhookDelegate');
    expect(DELEGATE_BEANS).toHaveLength(6);
    // 确定性翻译：同输入逐字节同输出
    expect(translateFlow(webhookFlow([validHook as never]))).toBe(bpmn);
  });

  it('connectionId 兼容物理连接 UUID 形状（数字开头 hex）', () => {
    const uuidForm = { ...validHook, connectionId: '3f1e2d3c-4b5a-6789-8abc-def012345678' } as never;
    const issues = validateFlows(doc([webhookFlow([uuidForm])]), emptyCtx);
    expect(issues).toEqual([]);
  });

  it('connectionId 形状非法 → flow.webhook.invalid', () => {
    const bad = { ...validHook, connectionId: '9bad id!' } as never;
    const issues = validateFlows(doc([webhookFlow([bad])]), emptyCtx);
    expect(issues.some((i) => i.code === 'flow.webhook.invalid' && i.path.includes('/connectionId')))
      .toBe(true);
  });

  it('connectionId 缺失 / body 缺失 / pathTemplate 非法 → flow.webhook.invalid', () => {
    for (const bad of [
      { id: 's1', type: 'notifyWebhook', pathTemplate: '/x', body: { a: 1 } },
      { id: 's2', type: 'notifyWebhook', connectionId: 'c1', pathTemplate: '/x' },
      { id: 's3', type: 'notifyWebhook', connectionId: 'c1', pathTemplate: 'hooks/x', body: { a: 1 } },
    ]) {
      const issues = validateFlows(doc([webhookFlow([bad as never])]), emptyCtx);
      expect(issues.some((i) => i.code === 'flow.webhook.invalid')).toBe(true);
    }
  });

  it('body 叶子为非字面量非 $path 对象 → flow.webhook.invalid（嵌套对象叶拒绝）', () => {
    const bad = {
      ...validHook,
      body: { nested: { deep: 'value' } },
    } as never;
    const issues = validateFlows(doc([webhookFlow([bad])]), emptyCtx);
    expect(issues.some((i) => i.code === 'flow.webhook.invalid' && i.path.includes('/body'))).toBe(true);
  });

  it('body 序列化超过 16KB → flow.webhook.invalid（编译期预算）', () => {
    const bad = {
      ...validHook,
      body: { pad: 'y'.repeat(17 * 1024) },
    } as never;
    const issues = validateFlows(doc([webhookFlow([bad])]), emptyCtx);
    expect(issues.some((i) => i.code === 'flow.webhook.invalid' && i.path.endsWith('/body'))).toBe(true);
  });

  it('无效 connectionId 存在性放行（运行期权威，双模式差距登记 §3.2）', () => {
    // 未在任何 bundle 声明/物理表登记的 connectionId：编译期不拒绝（TS 无 DB 权威）
    const issues = validateFlows(doc([webhookFlow([validHook as never])]), emptyCtx);
    expect(issues).toEqual([]);
  });

  it('forEach body 允许 notifyWebhook（§4.5 类型集合同步扩）', () => {
    const loop: Flow = webhookFlow([
      {
        id: 's1',
        type: 'forEach',
        items: { $path: '$trigger.rows' },
        body: [validHook as never],
      },
    ]);
    const issues = validateFlows(doc([loop]), emptyCtx);
    expect(issues).toEqual([]);
    expect(translateFlow(loop)).toContain('flowNotifyWebhookDelegate');
  });

  it('加法兼容：存量六类声明在新 schema 下逐字节合法（AC-INT-12）', () => {
    const legacy: Flow = webhookFlow([
      { id: 's1', type: 'query', transportId: 'q1', input: {} },
      { id: 's2', type: 'createRow', modelId: 'm1', data: { name: 'x' } },
      { id: 's3', type: 'condition', left: { $path: '$trigger.op' }, op: 'eq', right: 'create' },
    ]);
    const issues = validateFlows(doc([legacy]), {
      modelIds: new Set(['m1']),
      transportIds: new Set(['q1']),
    });
    expect(issues).toEqual([]);
  });
});
