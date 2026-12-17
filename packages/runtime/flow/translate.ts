// P4-SPEC-ORCHESTRATION §6.1：JSON→BPMN 2.0 确定性翻译器（TS 唯一权威）。
// 翻译规则：触发器→timer start event（scheduled）/ 普通起点（其余三类由平台服务启动）；
// 动作→白名单 delegate 服务任务（§5.3 固定 5 bean，closed set）；
// condition→serviceTask 求值 + 排他网关路由标记（§6.3：谓词求值全在 delegate，
// conditionExpression 只引用 delegate 写出的路由变量）；forEach→顺序多实例内嵌子流程。
// 确定性纪律：同输入必同输出——固定元素顺序、无时间戳、无随机 id、无 map 迭代序依赖。

import type {
  BodyStep,
  ConditionStep,
  CreateRowStep,
  DeleteRowStep,
  Flow,
  ForEachStep,
  LiteralOrPath,
  NotifyWebhookStep,
  QueryStep,
  Step,
  UpdateRowStep,
} from './flow-model';

/** 白名单 delegate（§5.3 固定集合 + C5 §4.5 第 6 bean 扩签，P4-SPEC-INTEGRATION 签发——翻译器只产出这六个 bean 引用）。 */
export const DELEGATE_BEANS = [
  'flowQueryDelegate',
  'flowCreateRowDelegate',
  'flowUpdateRowDelegate',
  'flowDeleteRowDelegate',
  'flowConditionDelegate',
  'flowNotifyWebhookDelegate',
] as const;

const DEFINITIONS_NS = 'http://dimlu.dev/flow/bpmn';
const BPMN_NS = 'http://www.omg.org/spec/BPMN/20100524/MODEL';
const FLOWABLE_NS = 'http://flowable.org/bpmn';
const XSI_NS = 'http://www.w3.org/2001/XMLSchema-instance';

/** 步骤配置 JSON 注入字段名：delegate 通过该字段读取步骤参数（翻译期冻结；mode/flowId 内嵌其中）。 */
const FIELD_STEP_JSON = 'stepJson';

function esc(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/**
 * CDATA 切分（XML 标准手法，F-1 P0 修复）：内容中的每个 `]]>` 改写为 `]]]]><![CDATA[>`，
 * 引擎/解析器重组后逐字节还原原文——注入的 `<scriptTask/>` 等标记在解析后是**数据**，
 * 不会被 BPMN 引擎当作节点执行（判据③：对抗输入不能打破闭合集合）。
 * 纯字符串函数，确定性翻译语义不变（同输入逐字节同输出）。
 */
function cdata(raw: string): string {
  return raw.split(']]>').join(']]]]><![CDATA[>');
}

/** 翻译期注入 delegate 的步骤参数（紧凑 JSON，键序固定——对象字面量按写入顺序）。 */
function stepJson(step: Record<string, unknown>, flowId: string, mode: string): string {
  return JSON.stringify({ mode, flowId, step });
}

function fieldBlock(fields: Array<[string, string]>): string {
  const inner = fields
    .map(([name, value]) => `<flowable:field name="${esc(name)}"><flowable:string><![CDATA[${cdata(value)}]]></flowable:string></flowable:field>`)
    .join('');
  return inner === '' ? '' : `<extensionElements>${inner}</extensionElements>`;
}

function serviceTask(
  id: string,
  delegate: (typeof DELEGATE_BEANS)[number],
  fields: Array<[string, string]>,
): string {
  return (
    `<serviceTask id="${esc(id)}" name="${esc(id)}" flowable:delegateExpression="\${${delegate}}" flowable:async="true">` +
    fieldBlock(fields) +
    `</serviceTask>`
  );
}

function sequenceFlow(id: string, source: string, target: string, condition?: string): string {
  const cond = condition === undefined
    ? ''
    : `<conditionExpression xsi:type="tFormalExpression">${esc(condition)}</conditionExpression>`;
  return `<sequenceFlow id="${esc(id)}" sourceRef="${esc(source)}" targetRef="${esc(target)}">${cond}</sequenceFlow>`;
}

/** 主链 next id：链内后继（forEach 的入口是其 __items 解析任务）；链尾/condition 落点为终点。 */
function entryId(steps: Step[], index: number): string {
  const step = steps[index];
  return step.type === 'forEach' ? `${step.id}__items` : step.id;
}

function nextOf(steps: Step[], index: number): string {
  return index + 1 < steps.length ? entryId(steps, index + 1) : '__flow_end';
}

function translateQuery(step: QueryStep, flowId: string): string {
  return serviceTask(step.id, 'flowQueryDelegate', [
    [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'query')],
  ]);
}

function translateCreateRow(step: CreateRowStep, flowId: string): string {
  return serviceTask(step.id, 'flowCreateRowDelegate', [
    [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'createRow')],
  ]);
}

function translateUpdateRow(step: UpdateRowStep, flowId: string): string {
  return serviceTask(step.id, 'flowUpdateRowDelegate', [
    [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'updateRow')],
  ]);
}

function translateDeleteRow(step: DeleteRowStep, flowId: string): string {
  return serviceTask(step.id, 'flowDeleteRowDelegate', [
    [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'deleteRow')],
  ]);
}

/**
 * C5 notifyWebhook（§4.5）：服务任务 + 第 6 bean；参数经 stepJson 冻结。
 * 与其余动作不同：flowable:failedJobRetryTimeCycle = R0/PT0S（引擎作业级零重试）——
 * §4.4 幂等声明「不可安全重试（外部副作用）」要求压过 C3 §15 H 引擎默认 3 次重试，
 * 保证 at-most-once（失败 run 立即终止，不重复 POST 外部端点）。
 */
function translateNotifyWebhook(step: NotifyWebhookStep, flowId: string): string {
  const inner =
    `<flowable:failedJobRetryTimeCycle>R0/PT0S</flowable:failedJobRetryTimeCycle>` +
    `<flowable:field name="${FIELD_STEP_JSON}"><flowable:string><![CDATA[${cdata(stepJson(step as unknown as Record<string, unknown>, flowId, 'notifyWebhook'))}]]></flowable:string></flowable:field>`;
  return (
    `<serviceTask id="${esc(step.id)}" name="${esc(step.id)}" flowable:delegateExpression="\${flowNotifyWebhookDelegate}" flowable:async="true">` +
    `<extensionElements>${inner}</extensionElements>` +
    `</serviceTask>`
  );
}

/**
 * condition：serviceTask（flowConditionDelegate 求值）→ 排他网关（路由标记引用 gate_&lt;id&gt; 变量）。
 * endId = onFalse（skipRest）落点：主链为主流程终点，forEach body 为 body 终点（§3.2）。
 */
function translateCondition(step: ConditionStep, flowId: string, target: string, endId: string): string {
  const gwId = `${step.id}__gw`;
  const passId = `${step.id}__pass`;
  const skipId = `${step.id}__skip`;
  return (
    serviceTask(step.id, 'flowConditionDelegate', [
      [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'predicate')],
    ]) +
    sequenceFlow(`${step.id}__t`, step.id, gwId) +
    `<exclusiveGateway id="${esc(gwId)}" name="${esc(step.id)}" default="${esc(skipId)}" />` +
    sequenceFlow(passId, gwId, target, `\${gate_${step.id} == 'true'}`) +
    // onFalse 仅 skipRest：路由到 endId（§3.2 单值枚举，跳过剩余步骤）
    sequenceFlow(skipId, gwId, endId)
  );
}

/** forEach：items 解析服务任务（flowConditionDelegate mode=forEachItems，白名单内唯一
 *  路径解析权威）→ 顺序多实例内嵌子流程（flowable:collection 引用已解析集合变量）。 */
function translateForEach(step: ForEachStep, flowId: string, target: string): string {
  const itemsVar = `items_${step.id}`;
  const resolverId = `${step.id}__items`;
  const body = step.body;
  const inner: string[] = [`<startEvent id="${esc(step.id)}__bodyStart" />`];
  const innerFlows: string[] = [
    sequenceFlow(`${step.id}__bodyStart__f`, `${step.id}__bodyStart`, body[0].id),
  ];
  for (let i = 0; i < body.length; i++) {
    const next = i + 1 < body.length ? body[i + 1].id : `${step.id}__bodyEnd`;
    inner.push(translateBodyStep(body[i], flowId, next, `${step.id}__bodyEnd`));
    if (body[i].type !== 'condition') {
      innerFlows.push(sequenceFlow(`${body[i].id}__f`, body[i].id, next));
    }
  }
  inner.push(`<endEvent id="${esc(step.id)}__bodyEnd" />`);
  return (
    serviceTask(resolverId, 'flowConditionDelegate', [
      [FIELD_STEP_JSON, stepJson(step as unknown as Record<string, unknown>, flowId, 'forEachItems')],
    ]) +
    sequenceFlow(`${resolverId}__f`, resolverId, `${step.id}__loop`) +
    `<subProcess id="${esc(step.id)}__loop" name="${esc(step.id)}">` +
    `<multiInstanceLoopCharacteristics isSequential="true" ` +
    // itemsVar 含步骤 id；防御性 esc（translateFlow 可被直接调用，不假设上游已过结构层）
    `flowable:collection="\${${esc(itemsVar)}}" flowable:elementVariable="loopItem" />` +
    inner.join('') +
    innerFlows.join('') +
    `</subProcess>` +
    sequenceFlow(`${step.id}__loop__f`, `${step.id}__loop`, target)
  );
}

function translateBodyStep(step: BodyStep, flowId: string, target: string, endId: string): string {
  switch (step.type) {
    case 'query':
      return translateQuery(step, flowId);
    case 'createRow':
      return translateCreateRow(step, flowId);
    case 'updateRow':
      return translateUpdateRow(step, flowId);
    case 'deleteRow':
      return translateDeleteRow(step, flowId);
    case 'condition':
      return translateCondition(step, flowId, target, endId);
    case 'notifyWebhook':
      return translateNotifyWebhook(step, flowId);
    default: {
      const exhaustive: never = step;
      void exhaustive;
      // 翻译器内部不变量失败（§6.2 flow.translate 运行期镜像）：body 不可能有 forEach
      throw new Error('flow.translate: unexpected body step type');
    }
  }
}

function translateStep(step: Step, flowId: string, target: string): string {
  switch (step.type) {
    case 'query':
      return translateQuery(step, flowId);
    case 'createRow':
      return translateCreateRow(step, flowId);
    case 'updateRow':
      return translateUpdateRow(step, flowId);
    case 'deleteRow':
      return translateDeleteRow(step, flowId);
    case 'condition':
      return translateCondition(step, flowId, target, '__flow_end');
    case 'forEach':
      return translateForEach(step, flowId, target);
    case 'notifyWebhook':
      return translateNotifyWebhook(step, flowId);
    default: {
      const exhaustive: never = step;
      void exhaustive;
      throw new Error('flow.translate: unexpected step type');
    }
  }
}

/** 触发器起点（§4.1）：scheduled → timer start event（R/PTnM 或 cron）；其余 → 平台启动。 */
function translateStart(flow: Flow): string {
  const trigger = flow.trigger;
  if (trigger.type === 'scheduled') {
    // intervalMinutes → ISO 8601 R/PTnM；dailyAt → cron（秒 分 时 日 月 周，服务器本地时区）
    const timeCycle =
      trigger.intervalMinutes !== undefined
        ? `R/PT${trigger.intervalMinutes}M`
        : `0 ${Number(trigger.dailyAt?.split(':')[1])} ${Number(trigger.dailyAt?.split(':')[0])} * * ?`;
    return (
      `<startEvent id="start" name="scheduled">` +
      `<timerEventDefinition><timeCycle>${esc(timeCycle)}</timeCycle></timerEventDefinition>` +
      `</startEvent>`
    );
  }
  return `<startEvent id="start" name="${esc(trigger.type)}" />`;
}

function isLiteralOrPathNode(value: LiteralOrPath): boolean {
  return (
    typeof value === 'string' ||
    typeof value === 'number' ||
    typeof value === 'boolean' ||
    value === null ||
    typeof value === 'object'
  );
}

export function assertLiteralOrPath(value: LiteralOrPath, where: string): void {
  if (!isLiteralOrPathNode(value)) {
    throw new Error(`flow.translate: invalid operand at ${where}`);
  }
}

/**
 * 确定性翻译主入口：单个 Flow → BPMN 2.0 XML 字符串。
 * 链接顺序固定（主链 index 顺序、body 数组顺序），condition 双出边顺序固定，
 * __flow_end 单终点——同输入逐字节同输出（AC-OR-02 黄金锚点）。
 */
export function translateFlow(flow: Flow): string {
  const steps = flow.steps;
  const bodyParts: string[] = [translateStart(flow)];
  const flowParts: string[] = [];
  if (steps.length > 0) {
    flowParts.push(sequenceFlow('start__f', 'start', entryId(steps, 0)));
  } else {
    flowParts.push(sequenceFlow('start__f', 'start', '__flow_end'));
  }
  for (let i = 0; i < steps.length; i++) {
    const step = steps[i];
    bodyParts.push(translateStep(step, flow.id, nextOf(steps, i)));
    // condition/forEach 内部自带出边（pass+skip / resolver→loop→target），主链不发重复连线
    if (step.type !== 'condition' && step.type !== 'forEach') {
      flowParts.push(sequenceFlow(`${step.id}__f`, step.id, nextOf(steps, i)));
    }
  }
  bodyParts.push('<endEvent id="__flow_end" />');
  return (
    `<?xml version="1.0" encoding="UTF-8"?>` +
    `<definitions xmlns="${BPMN_NS}" xmlns:flowable="${FLOWABLE_NS}" xmlns:xsi="${XSI_NS}" ` +
    `targetNamespace="${DEFINITIONS_NS}" id="def_${esc(flow.id)}">` +
    `<process id="${esc(flow.id)}" name="${esc(flow.title)}" isExecutable="true">` +
    bodyParts.join('') +
    flowParts.join('') +
    `</process>` +
    `</definitions>`
  );
}
