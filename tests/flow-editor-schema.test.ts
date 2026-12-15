import { readFileSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import flowModelSchema from '../src/flow-editor/__generated__/flow-model.v0.1.json';
import { isFlowsPayloadValid, validateFlowSchema } from '../src/flow-editor/flow-schema';
import { emptyPayload, stepDefaults } from '../src/flow-editor/flow-mutations';
import { FLOWS_SCHEMA_VERSION } from '../packages/flow-model/flow-types';

/**
 * AC-OR-19：前端 AJV 消费 dimlu-core 唯一签发文件的构建期同步副本。
 * 本组测试同时锁定「禁复制内容」纪律：副本必须与签发文件逐字节一致。
 */

const repoRoot = path.resolve(__dirname, '..');
const signed = path.join(repoRoot, 'dimlu-core/src/main/resources/schema/flow-model.v0.1.json');
const generated = path.join(repoRoot, 'src/flow-editor/__generated__/flow-model.v0.1.json');

describe('flow-model schema 构建期同步', () => {
  it('生成副本与 dimlu-core 唯一签发文件逐字节一致（禁复制内容=只允许生成副本）', () => {
    expect(readFileSync(generated, 'utf8')).toBe(readFileSync(signed, 'utf8'));
  });
  it('签发文件锚定 §3.2 契约元数据', () => {
    const schema = flowModelSchema as unknown as { $id: string; description: string };
    expect(schema.$id).toBe('https://dimlu.dev/schema/flow-model.v0.1.json');
    expect(schema.description).toContain('P4-SPEC-ORCHESTRATION §3.2');
    expect(schema.description).toContain('待架构师复核');
  });
});

describe('flow-model AJV 即时校验（AC-OR-19）', () => {
  it('合法载荷通过：触发器 + query/createRow/condition 主链', () => {
    const payload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'orderFollowup',
          title: '订单跟进',
          trigger: { type: 'scheduled', intervalMinutes: 15 },
          steps: [
            { id: 's1', type: 'query', transportId: 'ordersQuery', input: {} },
            {
              id: 's2',
              type: 'createRow',
              modelId: 'orders',
              data: { status: 'done', source: { $path: 'steps.s1' } },
            },
            {
              id: 's3',
              type: 'condition',
              left: { $path: '$trigger.body.amount' },
              op: 'gt',
              right: 100,
              onFalse: 'skipRest',
            },
          ],
        },
      ],
    };
    expect(validateFlowSchema(payload)).toEqual([]);
    expect(isFlowsPayloadValid(payload)).toBe(true);
  });

  it('forEach body 含嵌套 forEach → 拒绝（深度=1）', () => {
    const payload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'loopFlow',
          title: '循环',
          trigger: { type: 'manual' },
          steps: [
            {
              id: 's1',
              type: 'forEach',
              items: { $path: '$trigger.body.rows' },
              body: [stepDefaults.forEach()],
            },
          ],
        },
      ],
    };
    const issues = validateFlowSchema(payload);
    expect(issues.length).toBeGreaterThan(0);
    expect(JSON.stringify(issues)).toContain('oneOf');
  });

  it('触发器 scheduled 缺 intervalMinutes 与 dailyAt 时 schema 允许（互斥语义由编辑器语义拦截）', () => {
    const payload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: 'x', trigger: { type: 'scheduled' }, steps: [] }],
    };
    expect(validateFlowSchema(payload)).toEqual([]);
  });

  it('intervalMinutes 越界（<5 或 >1440）→ 拒绝', () => {
    for (const intervalMinutes of [4, 1441]) {
      const payload = {
        schemaVersion: FLOWS_SCHEMA_VERSION,
        flows: [{ id: 'f1', title: 'x', trigger: { type: 'scheduled', intervalMinutes }, steps: [] }],
      };
      expect(validateFlowSchema(payload).length).toBeGreaterThan(0);
    }
  });

  it('dailyAt 非 HH:mm → 拒绝', () => {
    const payload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: 'x', trigger: { type: 'scheduled', dailyAt: '9:30' }, steps: [] }],
    };
    expect(validateFlowSchema(payload).length).toBeGreaterThan(0);
  });

  it('data.changed 触发器缺 ops → 拒绝；ops 超白名单 → 拒绝', () => {
    const missing = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: 'x', trigger: { type: 'data.changed', modelId: 'orders' }, steps: [] }],
    };
    expect(validateFlowSchema(missing).length).toBeGreaterThan(0);
    const badOp = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'data.changed', modelId: 'orders', ops: ['purge'] },
          steps: [],
        },
      ],
    };
    expect(validateFlowSchema(badOp).length).toBeGreaterThan(0);
  });

  it('step id 不符合 pattern → 拒绝；flows 超过 20 → 拒绝', () => {
    const badId = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [
        {
          id: 'f1',
          title: 'x',
          trigger: { type: 'manual' },
          steps: [{ id: '1bad', type: 'query', transportId: 't', input: {} }],
        },
      ],
    };
    expect(validateFlowSchema(badId).length).toBeGreaterThan(0);
    const payload = emptyPayload();
    for (let index = 0; index < 21; index++) {
      payload.flows.push({
        id: `f${index + 1}`,
        title: 'x',
        trigger: { type: 'manual' },
        steps: [],
      });
    }
    expect(validateFlowSchema(payload).length).toBeGreaterThan(0);
  });

  it('主链步骤超过 20 → 拒绝（flow.size.limit 结构面）', () => {
    const steps = Array.from({ length: 21 }, (_, index) => ({
      id: `s${index + 1}`,
      type: 'query' as const,
      transportId: 't',
      input: {},
    }));
    const payload = {
      schemaVersion: FLOWS_SCHEMA_VERSION,
      flows: [{ id: 'f1', title: 'x', trigger: { type: 'manual' }, steps }],
    };
    expect(validateFlowSchema(payload).length).toBeGreaterThan(0);
  });

  it('载荷不是对象 / schemaVersion 不符 → 拒绝', () => {
    expect(validateFlowSchema([]).length).toBeGreaterThan(0);
    expect(validateFlowSchema({ schemaVersion: '0.2.0', flows: [] }).length).toBeGreaterThan(0);
  });
});
