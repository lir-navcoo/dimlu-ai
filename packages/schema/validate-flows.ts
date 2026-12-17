// P4-SPEC-ORCHESTRATION §6.2：编译期流程校验（TS 唯一权威，issue code 全集 §6.2 签发表）。
// 只在 document.extensions['dimlu:flows'] 存在时执行；结构性形状由 flow-model.v0.1.json
// （服务端 structural 层）约束，本文件做语义规则：重复 id、触发器形状、引用存在性、
// $path 结构前缀、条件白名单、forEach 限额、真实环检测（DFS）、规模上限、
// notifyWebhook 形状（P4-SPEC-INTEGRATION §3.2/§4.2，flow.webhook.invalid，存在性权威在运行期）。
// Java 侧零复刻（§6.1 判据 1）——本文件是 flow.* issue code 的唯一产地。

import type { Issue } from './types';
import type { Flow, FlowsPayload, Step } from '../runtime/flow/flow-model';
import { BODY_STEP_TYPES, STEP_TYPES, isPathRef } from '../runtime/flow/flow-model';

const MAX_FLOWS = 20;
const MAX_MAIN_STEPS = 20;
const MAX_BODY_STEPS = 10;
const INTERVAL_MIN = 5;
const INTERVAL_MAX = 1440;
/** C5 §4.2：notifyWebhook body 序列化上限（编译期 issue；运行期 delegate 兜底同值）。 */
const WEBHOOK_BODY_MAX_BYTES = 16 * 1024;
/** C5 §3.2：connectionId 形状校验（存在性权威在运行期——双模式差距登记）。
 *  形状 = bundle 声明 id（letter 开头 id pattern）或物理表连接 UUID（可数字开头）二选一。 */
const ID_PATTERN = /^[a-zA-Z][a-zA-Z0-9_.-]{0,63}$/;
const UUID_PATTERN = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

export interface FlowValidateContext {
  /** extensions['dimlu:dataModels'] 中声明的模型 id 集（flow.model.missing 判据）。 */
  modelIds: Set<string>;
  /** extensions['dimlu:connections'] queries 声明的 transport id 集（flow.transport.missing 判据）。 */
  transportIds: Set<string>;
}

function issueOf(path: string, code: string, message: string): Issue {
  return { path, code, message };
}

function validateTrigger(flow: Flow, at: string, add: (i: Issue) => void): void {
  const trigger = flow.trigger;
  const type = trigger.type;
  if (type === 'scheduled') {
    const hasInterval = trigger.intervalMinutes !== undefined;
    const hasDaily = trigger.dailyAt !== undefined;
    if (hasInterval === hasDaily) {
      add(issueOf(`${at}/trigger`, 'flow.trigger.invalid',
        'scheduled 触发器必须且只能二选一：intervalMinutes 或 dailyAt'));
      return;
    }
    if (hasInterval) {
      const v = trigger.intervalMinutes as number;
      if (!Number.isInteger(v) || v < INTERVAL_MIN || v > INTERVAL_MAX) {
        add(issueOf(`${at}/trigger/intervalMinutes`, 'flow.trigger.invalid',
          `intervalMinutes 必须是 ${INTERVAL_MIN}–${INTERVAL_MAX} 的整数`));
      }
    } else if (!/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(trigger.dailyAt as string)) {
      add(issueOf(`${at}/trigger/dailyAt`, 'flow.trigger.invalid', 'dailyAt 必须是 HH:mm 格式'));
    }
  } else if (type === 'data.changed') {
    if (typeof trigger.modelId !== 'string' || trigger.modelId.length === 0) {
      add(issueOf(`${at}/trigger/modelId`, 'flow.trigger.invalid', 'data.changed 必须声明 modelId'));
    }
    const ops = trigger.ops;
    if (!Array.isArray(ops) || ops.length === 0) {
      add(issueOf(`${at}/trigger/ops`, 'flow.trigger.invalid', 'data.changed 的 ops 至少一项'));
    } else if (ops.some((op) => op !== 'create' && op !== 'update' && op !== 'delete')) {
      add(issueOf(`${at}/trigger/ops`, 'flow.trigger.invalid', 'ops 只允许 create/update/delete'));
    }
  }
  // manual/webhook：{}（存在性即声明，无附加参数）
}

/** $path 结构前缀校验（§3.2）：根为 $trigger/$loop/steps；中间段为字段名或数字下标。 */
function validatePathPrefix(
  rawPath: string,
  at: string,
  insideLoopBody: boolean,
  stepIds: Set<string>,
  add: (i: Issue) => void,
): void {
  const root = rawPath.split('.')[0];
  if (root === '$loop') {
    if (!insideLoopBody) {
      add(issueOf(at, 'flow.path.invalid', '$loop 只允许出现在 forEach body 内'));
    }
    const second = rawPath.split('.')[1];
    if (second !== 'item' && second !== 'index') {
      add(issueOf(at, 'flow.path.invalid', '$loop 根下只允许 item/index'));
    }
    return;
  }
  if (root === '$trigger') return;
  if (root === 'steps') {
    const second = rawPath.split('.')[1];
    if (!second || !stepIds.has(second)) {
      add(issueOf(at, 'flow.path.invalid', `steps 前缀指向未声明步骤: ${String(second)}`));
    }
    return;
  }
  add(issueOf(at, 'flow.path.invalid', `$path 根必须是 $trigger/$loop/steps: ${rawPath}`));
}

function validateOperand(
  operand: unknown,
  at: string,
  insideLoopBody: boolean,
  stepIds: Set<string>,
  add: (i: Issue) => void,
): void {
  if (isPathRef(operand)) {
    validatePathPrefix(operand.$path, `${at}/$path`, insideLoopBody, stepIds, add);
  }
}

/**
 * C5 notifyWebhook 形状校验（P4-SPEC-INTEGRATION §3.2/§4.2）：
 * 只做形状（connectionId id pattern、pathTemplate、body 叶子 = 字面量|$path、序列化 ≤16KB），
 * issue code = flow.webhook.invalid；connectionId 存在性权威移运行期（bundle 内查 + 物理表点查，
 * 双模式差距登记——node sidecar 无 DB 连接是 P3 §5.1 契约边界，不新增编译期门禁补这层）。
 */
function validateNotifyWebhook(
  step: Extract<Step, { type: 'notifyWebhook' }>,
  at: string,
  insideLoopBody: boolean,
  stepIds: Set<string>,
  add: (i: Issue) => void,
): void {
  if (typeof step.connectionId !== 'string'
    || !(ID_PATTERN.test(step.connectionId) || UUID_PATTERN.test(step.connectionId))) {
    add(issueOf(`${at}/connectionId`, 'flow.webhook.invalid',
      'connectionId 必须是声明 id（letter 开头，≤64 字符）或连接 UUID（存在性在运行期判定）'));
  }
  const pathTemplate = step.pathTemplate;
  if (typeof pathTemplate !== 'string' || !pathTemplate.startsWith('/') || pathTemplate.length > 512) {
    add(issueOf(`${at}/pathTemplate`, 'flow.webhook.invalid',
      'pathTemplate 必须是以 / 开头的字符串（≤512 字符）'));
  }
  if (step.params !== undefined) {
    if (step.params === null || typeof step.params !== 'object' || Array.isArray(step.params)) {
      add(issueOf(`${at}/params`, 'flow.webhook.invalid', 'params 必须是对象（值 = 字面量 | $path）'));
    } else {
      for (const [name, operand] of Object.entries(step.params)) {
        if (!isPathRef(operand) && operand !== null && typeof operand === 'object') {
          add(issueOf(`${at}/params/${name}`, 'flow.webhook.invalid',
            'params 值只允许字面量或 $path 引用'));
          continue;
        }
        validateOperand(operand, `${at}/params/${name}`, insideLoopBody, stepIds, add);
      }
    }
  }
  const body = step.body;
  if (body === undefined || body === null || typeof body !== 'object' || Array.isArray(body)) {
    add(issueOf(`${at}/body`, 'flow.webhook.invalid', 'body 必须是 JSON object（叶子 = 字面量 | $path）'));
    return;
  }
  for (const [key, leaf] of Object.entries(body)) {
    if (!isPathRef(leaf) && leaf !== null && typeof leaf === 'object') {
      add(issueOf(`${at}/body/${key}`, 'flow.webhook.invalid', 'body 叶子值只允许字面量或 $path 引用'));
      continue;
    }
    validateOperand(leaf, `${at}/body/${key}`, insideLoopBody, stepIds, add);
  }
  const serialized = JSON.stringify(body);
  // UTF-8 字节长度（TextEncoder 在 node/browser 双端全局可用；Blob 在 node 侧不可依赖）
  if (serialized !== undefined && new TextEncoder().encode(serialized).length > WEBHOOK_BODY_MAX_BYTES) {
    add(issueOf(`${at}/body`, 'flow.webhook.invalid',
      `body 序列化超过 ${WEBHOOK_BODY_MAX_BYTES} 字节上限`));
  }
}

function validateSteps(
  steps: Step[],
  at: string,
  insideLoopBody: boolean,
  stepIds: Set<string>,
  ctx: FlowValidateContext,
  add: (i: Issue) => void,
): void {
  steps.forEach((step, index) => {
    const stepAt = `${at}/${index}`;
    if (!(STEP_TYPES as readonly string[]).includes(step.type)) {
      add(issueOf(`${stepAt}/type`, 'flow.step.type', `动作类型白名单外: ${String(step.type)}`));
      return;
    }
    if (step.type === 'query') {
      if (!ctx.transportIds.has(step.transportId)) {
        add(issueOf(`${stepAt}/transportId`, 'flow.transport.missing',
          `transport 未在 dimlu:connections 声明: ${step.transportId}`));
      }
    } else if (step.type === 'createRow' || step.type === 'updateRow' || step.type === 'deleteRow') {
      if (!ctx.modelIds.has(step.modelId)) {
        add(issueOf(`${stepAt}/modelId`, 'flow.model.missing',
          `模型未在 dimlu:dataModels 声明: ${step.modelId}`));
      }
      if (step.type === 'updateRow' || step.type === 'deleteRow') {
        validatePathPrefix(step.rowId.$path, `${stepAt}/rowId/$path`, insideLoopBody, stepIds, add);
      }
      if (step.type === 'createRow' || step.type === 'updateRow') {
        for (const [field, operand] of Object.entries(step.data)) {
          validateOperand(operand, `${stepAt}/data/${field}`, insideLoopBody, stepIds, add);
        }
      }
    } else if (step.type === 'condition') {
      const OPS = ['eq', 'ne', 'gt', 'lt', 'gte', 'lte', 'exists'];
      if (!(OPS as string[]).includes(step.op)) {
        add(issueOf(`${stepAt}/op`, 'flow.condition.invalid', `操作符白名单外: ${String(step.op)}`));
      }
      validatePathPrefix(step.left.$path, `${stepAt}/left/$path`, insideLoopBody, stepIds, add);
      if (step.right !== undefined) {
        validateOperand(step.right, `${stepAt}/right`, insideLoopBody, stepIds, add);
      }
      if (step.onFalse !== undefined && step.onFalse !== 'skipRest') {
        add(issueOf(`${stepAt}/onFalse`, 'flow.condition.invalid', 'onFalse 仅允许 skipRest'));
      }
    } else if (step.type === 'notifyWebhook') {
      validateNotifyWebhook(
        step as Extract<Step, { type: 'notifyWebhook' }>,
        stepAt,
        insideLoopBody,
        stepIds,
        add,
      );
    } else if (step.type === 'forEach') {
      if (insideLoopBody) {
        add(issueOf(`${stepAt}/type`, 'flow.loop.limit', 'forEach 禁止嵌套（深度=1）'));
      }
      if (step.body.length > MAX_BODY_STEPS) {
        add(issueOf(`${stepAt}/body`, 'flow.loop.limit', `forEach body 最多 ${MAX_BODY_STEPS} 个步骤`));
      }
      if (step.body.length === 0) {
        add(issueOf(`${stepAt}/body`, 'flow.loop.limit', 'forEach body 至少 1 个步骤'));
      }
      validatePathPrefix(step.items.$path, `${stepAt}/items/$path`, insideLoopBody, stepIds, add);
      validateSteps(step.body as Step[], `${stepAt}/body`, true, stepIds, ctx, add);
    }
  });
}

/**
 * 真实环检测（§4.2）：主链顺序边 + condition 边（pass 边到后继、skip 边到终点）
 * + forEach 体边展开为有向图，DFS 检测环。发现环 → flow.cycle 拒绝发布。
 */
function detectCycle(steps: Step[], add: (i: Issue) => void): void {
  type Edge = { to: string; skipRest: boolean };
  const edges = new Map<string, Edge[]>();
  const terminal = '__end';
  const nextOf = (i: number): string => (i + 1 < steps.length ? steps[i + 1].id : terminal);
  steps.forEach((step, i) => {
    const list: Edge[] = [];
    if (step.type === 'condition') {
      list.push({ to: nextOf(i), skipRest: false });
      list.push({ to: terminal, skipRest: true });
    } else {
      list.push({ to: nextOf(i), skipRest: false });
      if (step.type === 'forEach') {
        step.body.forEach((bodyStep, j) => {
          if (bodyStep.type === 'condition') {
            list.push({ to: j + 1 < step.body.length ? step.body[j + 1].id : terminal, skipRest: false });
            list.push({ to: terminal, skipRest: true });
          } else {
            list.push({
              to: j + 1 < step.body.length ? step.body[j + 1].id : terminal,
              skipRest: false,
            });
          }
        });
      }
    }
    edges.set(step.id, list);
  });
  edges.set(terminal, []);
  const state = new Map<string, 0 | 1 | 2>();
  const visit = (node: string): boolean => {
    const st = state.get(node) ?? 0;
    if (st === 1) return true;
    if (st === 2) return false;
    state.set(node, 1);
    for (const edge of edges.get(node) ?? []) {
      if (visit(edge.to)) return true;
    }
    state.set(node, 2);
    return false;
  };
  for (const step of steps) {
    if (visit(step.id)) {
      add(issueOf('/steps', 'flow.cycle', '步骤图存在环（主链/condition/forEach 体边），拒绝发布'));
      return;
    }
  }
}

/**
 * 流程声明校验主入口（diagnostics 为空 = 合法）。
 * 形状（draft-07）+ 语义全在这里跑；node 模式冻结/发布时调用（§6.2）。
 */
export function validateFlows(document: unknown, ctx: FlowValidateContext): Issue[] {
  const issues: Issue[] = [];
  const add = (i: Issue) => issues.push(i);
  const extensions = (document as { extensions?: Record<string, unknown> })?.extensions;
  const payload = extensions?.['dimlu:flows'] as FlowsPayload | undefined;
  if (payload === undefined) return issues;
  const base = `/extensions/dimlu:flows`;
  if (payload === null || typeof payload !== 'object' || Array.isArray(payload)) {
    add(issueOf(base, 'flow.trigger.invalid', '流程声明载荷必须是对象'));
    return issues;
  }
  if (payload.schemaVersion !== '0.1.0') {
    add(issueOf(`${base}/schemaVersion`, 'flow.trigger.invalid',
      `schemaVersion 期望 0.1.0，实际 ${String(payload.schemaVersion)}`));
  }
  // 分层纪律（§3.1/§6.2）：flow-model.v0.1.json 归 structural 侧（Java FlowDeclarationSchemaValidator
  // 与前端 AJV 加载唯一签发文件）；TS 本层只产语义 code（§6.2 签发表），双端 golden 对拍防漂移。
  const flows = Array.isArray(payload.flows) ? payload.flows : [];
  if (flows.length > MAX_FLOWS) {
    add(issueOf(`${base}/flows`, 'flow.size.limit', `flows 最多 ${MAX_FLOWS} 个`));
  }
  const flowIds = new Set<string>();
  for (const [flowIndex, flow] of flows.entries()) {
    const at = `${base}/flows/${flowIndex}`;
    if (typeof flow?.id !== 'string') continue;
    if (flowIds.has(flow.id)) {
      add(issueOf(`${at}/id`, 'flow.duplicate', `flow id 重复: ${flow.id}`));
    }
    flowIds.add(flow.id);
    if (flow.steps.length > MAX_MAIN_STEPS) {
      add(issueOf(`${at}/steps`, 'flow.size.limit', `主链步骤最多 ${MAX_MAIN_STEPS} 个`));
    }
    const stepIds = new Set<string>();
    for (const step of flow.steps) {
      if (typeof step?.id === 'string') {
        if (stepIds.has(step.id)) {
          add(issueOf(`${at}/steps`, 'flow.duplicate', `step id 重复: ${step.id}`));
        }
        stepIds.add(step.id);
      }
      if (step?.type === 'forEach') {
        for (const bodyStep of step.body) {
          if (typeof bodyStep?.id === 'string' && stepIds.has(bodyStep.id)) {
            add(issueOf(`${at}/steps`, 'flow.duplicate', `step id 重复（含 body）: ${bodyStep.id}`));
          }
          if (typeof bodyStep?.id === 'string') stepIds.add(bodyStep.id);
          if (!(BODY_STEP_TYPES as readonly string[]).includes(bodyStep?.type)) {
            add(issueOf(`${at}/steps/${step.id}/body`, 'flow.step.type',
              `body 步骤类型白名单外（禁 forEach）: ${String(bodyStep?.type)}`));
          }
        }
      }
    }
    validateTrigger(flow, at, add);
    validateSteps(flow.steps as Step[], `${at}/steps`, false, stepIds, ctx, add);
    detectCycle(flow.steps as Step[], add);
  }
  return issues;
}
