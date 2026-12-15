import Ajv from 'ajv';
import flowModelSchema from './__generated__/flow-model.v0.1.json';
import { validateFlowDeclaration } from './flow-limits';
import type { FlowValidateContext } from '../../packages/schema/validate-flows';
import type { FlowIssue, FlowsPayload } from '../../packages/flow-model/flow-types';

/**
 * 前端 AJV 即时校验（AC-OR-19）：消费 dimlu-core 唯一签发文件 flow-model.v0.1.json
 * 的构建期同步副本（scripts/vite-plugin-flow-schema.ts 生成，禁手工编辑）。
 * 保存即校验；结构语义（id 唯一性、$path 前缀、触发器互斥）由 flow-limits.ts 与
 * 服务端 TS 编译链兜底，schema 只做结构约束。
 */
const validator = new Ajv({ allErrors: true, strict: false }).compile(
  flowModelSchema as unknown as object,
);

/** AJV 结构校验结果；issues 的 path 直接沿用 AJV instancePath。 */
export function validateFlowSchema(payload: unknown): FlowIssue[] {
  const valid = validator(payload);
  if (valid) return [];
  const errors = validator.errors ?? [];
  return errors.map((error) => ({
    path: error.instancePath || '/',
    code: 'flow.schema.invalid',
    message: `${error.instancePath || '/'} ${error.message ?? '结构不合法'}`,
  }));
}

export function isFlowsPayloadValid(payload: unknown): boolean {
  return validator(payload);
}

/** 编辑器保存门禁：AJV 结构校验 + TS 权威语义校验（flow.* issue 唯一产地 validate-flows.ts）。 */
export function validateForSave(payload: FlowsPayload, context?: FlowValidateContext): FlowIssue[] {
  return [...validateFlowSchema(payload), ...validateFlowDeclaration(payload, context)];
}
