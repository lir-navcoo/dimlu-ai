import { describe, expect, it } from 'vitest';
import { validateFlowDeclaration, guardAddFlow, guardAddStep, FLOW_LIMITS } from '../src/flow-editor/flow-limits';
import { addFlow, addStep, emptyPayload, FlowEditorLimitError, patchStep, removeStep, stepDefaults } from '../src/flow-editor/flow-mutations';
import { FLOWS_SCHEMA_VERSION } from '../packages/flow-model/flow-types';
import type { BodyStep, FlowsPayload } from '../packages/flow-model/flow-types';

/**
 * AC-OR-19 就地拦截 + §6.2 同源 issue code 的编辑器侧语义检查。
 * 服务端 TS 编译链仍是语义权威；这里锁编辑时拦截行为与数值同源。
 */

const chainStep = (id: string) => ({ id, type: 'query' as const, transportId: 't', input: {} });
const oneFlow = (): FlowsPayload => ({
  schemaVersion: FLOWS_SCHEMA_VERSION,
  flows: [{ id: 'f1', title: '流程', trigger: { type: 'manual' }, steps: [] }],
});

describe('编辑器就地拦截（guard）', () => {
  it('流程数量达到 20 → 拦截新建', () => {
    expect(guardAddFlow(FLOW_LIMITS.maxFlows)).toMatch(/上限 20/);
    expect(guardAddFlow(FLOW_LIMITS.maxFlows - 1)).toBeNull();
  });
  it('主链步骤达到 20 → 拦截（flow.size.limit 同源）', () => {
    expect(guardAddStep(FLOW_LIMITS.maxChainSteps, 'chain')).toMatch(/flow\.size\.limit/);
    expect(guardAddStep(FLOW_LIMITS.maxChainSteps - 1, 'chain')).toBeNull();
  });
  it('循环体步骤达到 10 → 拦截（flow.loop.limit 同源）', () => {
    expect(guardAddStep(FLOW_LIMITS.maxBodySteps, 'body')).toMatch(/flow\.loop\.limit/);
  });
  it('addStep 超限抛 FlowEditorLimitError', () => {
    let payload = emptyPayload();
    payload = addFlow(payload);
    for (let index = 0; index < FLOW_LIMITS.maxChainSteps; index++)
      payload = addStep(payload, 'flow1', { type: 'query' });
    expect(() => addStep(payload, 'flow1', { type: 'query' })).toThrow(FlowEditorLimitError);
  });
});

describe('编辑器语义校验（validateFlowDeclaration）', () => {
  it('触发器 scheduled 二选一互斥 → flow.trigger.invalid', () => {
    const payload: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'scheduled', intervalMinutes: 15, dailyAt: '09:30' },
          steps: [],
        },
      ],
    };
    const issues = validateFlowDeclaration(payload);
    expect(issues.some((issue) => issue.code === 'flow.trigger.invalid')).toBe(true);
  });
  it('缺二选一 → flow.trigger.invalid', () => {
    const issues = validateFlowDeclaration({
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: 'x', trigger: { type: 'scheduled' }, steps: [] }],
    });
    expect(issues.some((issue) => issue.code === 'flow.trigger.invalid')).toBe(true);
  });
  it('$loop 出现在 body 外 → flow.path.invalid', () => {
    const payload: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            {
              id: 's1',
              type: 'condition',
              left: { $path: '$loop.item.id' },
              op: 'exists',
            },
          ],
        },
      ],
    };
    const issues = validateFlowDeclaration(payload);
    expect(issues.some((issue) => issue.code === 'flow.path.invalid')).toBe(true);
  });
  it('$path 引用不存在步骤 → flow.path.invalid；引用存在步骤通过', () => {
    const missing: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            { id: 's1', type: 'condition', left: { $path: 'steps.nope.id' }, op: 'exists' },
          ],
        },
      ],
    };
    expect(validateFlowDeclaration(missing).some((issue) => issue.code === 'flow.path.invalid')).toBe(true);
    const ok: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            { id: 's1', type: 'query', transportId: 't', input: {} },
            { id: 's2', type: 'condition', left: { $path: 'steps.s1.id' }, op: 'exists' },
          ],
        },
      ],
    };
    const issues = validateFlowDeclaration(ok).filter((issue) => issue.code === 'flow.path.invalid');
    expect(issues).toEqual([]);
  });
  it('步骤 id 重复 → flow.duplicate；主链+循环体重复一并检出', () => {
    const payload: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            { id: 's1', type: 'query', transportId: 't', input: {} },
            {
              id: 's2',
              type: 'forEach',
              items: { $path: '$trigger.body.rows' },
              body: [{ id: 's1', type: 'query', transportId: 't', input: {} }],
            },
          ],
        },
      ],
    };
    expect(validateFlowDeclaration(payload).some((issue) => issue.code === 'flow.duplicate')).toBe(true);
  });
  it('onFalse 非 skipRest / op 白名单外 → flow.condition.invalid', () => {
    const payload: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            { id: 's1', type: 'condition', left: { $path: '$trigger.a' }, op: 'regex' as never, onFalse: 'stop' as never },
          ],
        },
      ],
    };
    const codes = validateFlowDeclaration(payload).map((issue) => issue.code);
    expect(codes.filter((code) => code === 'flow.condition.invalid').length).toBe(2);
  });
  it('body 嵌套 forEach → flow.loop.limit', () => {
    const payload: FlowsPayload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [
            {
              id: 's1',
              type: 'forEach',
              items: { $path: '$trigger.rows' },
              body: [stepDefaults.forEach() as BodyStep],
            },
          ],
        },
      ],
    };
    expect(validateFlowDeclaration(payload).some((issue) => issue.code === 'flow.loop.limit')).toBe(true);
  });
});

describe('纯编辑操作不变量', () => {
  it('patchStep 改类型重置参数并保留 id', () => {
    let payload: FlowsPayload = oneFlow();
    payload = addStep(payload, 'f1', { type: 'query' });
    payload = patchStep(payload, 'f1', 's1', { type: 'createRow' });
    const step = payload.flows[0].steps[0];
    expect(step.id).toBe('s1');
    expect(step.type).toBe('createRow');
    if (step.type === 'createRow') expect(step.modelId).toBe('');
  });
  it('removeStep 删除 forEach 会连带 body；删除 body 步骤不影响主链', () => {
    let payload: FlowsPayload = oneFlow();
    payload = addStep(payload, 'f1', { type: 'forEach' });
    payload = addStep(payload, 'f1', { bodyOf: 's1', type: 'query' });
    expect(payload.flows[0].steps[0]).toMatchObject({ type: 'forEach' });
    payload = removeStep(payload, 'f1', 's2');
    expect(payload.flows[0].steps[0]).toMatchObject({ type: 'forEach', body: [] });
    payload = removeStep(payload, 'f1', 's1');
    expect(payload.flows[0].steps).toEqual([]);
  });
});
