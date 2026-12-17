import {
  STEP_TYPE_LABELS,
  TRIGGER_TYPE_LABELS,
  type FlowDefinition,
  type FlowIssue,
  type FlowStep,
} from '../../packages/flow-model/flow-types';

/**
 * 自动布局（P4-SPEC-ORCHESTRATION §3.5）：自上而下分层，坐标不进声明，
 * 每次打开重排。触发器 → 主链线性节点；forEach 体展开为子流程框内节点。
 */

export const TRIGGER_NODE_ID_PREFIX = 'trigger:';
export const CHAIN_NODE_W = 224;
export const NODE_H = 56;
export const NODE_GAP_Y = 28;
export const BODY_NODE_W = 188;
export const BODY_NODE_H = 44;
export const BODY_PAD_X = 24;
export const BODY_PAD_TOP = 44;
export const BODY_PAD_BOTTOM = 20;
export const BODY_GAP_Y = 16;

export interface FlowGraphNode {
  /** xyflow 节点 id：步骤 id 或 trigger:<flowId> 或 body:<stepId>。 */
  id: string;
  parentId?: string;
  extent?: 'parent';
  label: string;
  subtitle: string;
  kind: 'trigger' | 'chain' | 'body';
  stepId?: string;
  /** 选中/高亮由画布维护；此处只携带声明态。 */
  issues: FlowIssue[];
  position: { x: number; y: number };
  width: number;
  height: number;
}

export interface FlowGraphEdge {
  id: string;
  source: string;
  target: string;
  /** body 内边（子流程框内）或主链边。 */
  kind: 'chain' | 'body';
}

export interface FlowGraph {
  nodes: FlowGraphNode[];
  edges: FlowGraphEdge[];
  /** forEach 节点 id → 其 body 内首个子节点 id（连线入口）。 */
  bodyEntry: Record<string, string>;
}

function stepLabel(step: FlowStep): string {
  return STEP_TYPE_LABELS[step.type as FlowStep['type']];
}

function stepSubtitle(step: FlowStep): string {
  if (step.type === 'query') return step.transportId || '未选择连接';
  if (step.type === 'condition') return `左值 ${step.left.$path} · ${step.op}`;
  if (step.type === 'forEach') return `遍历 ${step.items.$path}`;
  if (step.type === 'notifyWebhook') return step.connectionId || '未选择连接';
  return step.modelId || '未选择模型';
}

export function issuesFor(issues: FlowIssue[], flowId: string, stepId?: string): FlowIssue[] {
  return issues.filter(
    (issue) =>
      (stepId ? issue.stepId === stepId : issue.flowId === flowId && !issue.stepId) ||
      (!stepId && issue.flowId === flowId),
  );
}

/** 从声明推导节点与连线（唯一布局入口；不可变输入，纯函数）。 */
export function layoutFlow(flow: FlowDefinition, issues: FlowIssue[]): FlowGraph {
  const nodes: FlowGraphNode[] = [];
  const edges: FlowGraphEdge[] = [];
  const bodyEntry: Record<string, string> = {};
  const flowIssues = issues.filter((issue) => issue.flowId === flow.id);
  const triggerId = `${TRIGGER_NODE_ID_PREFIX}${flow.id}`;
  nodes.push({
    id: triggerId,
    label: TRIGGER_TYPE_LABELS[flow.trigger.type] ?? flow.trigger.type,
    subtitle: flow.trigger.type,
    kind: 'trigger',
    issues: flowIssues.filter((issue) => !issue.stepId && issue.path.includes('/trigger')),
    position: { x: 0, y: 0 },
    width: CHAIN_NODE_W,
    height: NODE_H,
  });
  let cursorY = NODE_H + NODE_GAP_Y;
  let previousId = triggerId;
  const frameWidth = CHAIN_NODE_W + 320;
  for (const step of flow.steps) {
    const stepIssues = flowIssues.filter((issue) => issue.stepId === step.id);
    if (step.type === 'forEach') {
      const bodyHeight =
        step.body.length === 0
          ? BODY_PAD_TOP + BODY_NODE_H + BODY_PAD_BOTTOM
          : BODY_PAD_TOP +
            step.body.length * BODY_NODE_H +
            (step.body.length - 1) * BODY_GAP_Y +
            BODY_PAD_BOTTOM;
      nodes.push({
        id: step.id,
        label: stepLabel(step),
        subtitle: stepSubtitle(step),
        kind: 'chain',
        stepId: step.id,
        issues: stepIssues,
        position: { x: (frameWidth - CHAIN_NODE_W) / 2, y: cursorY },
        width: CHAIN_NODE_W,
        height: bodyHeight,
      });
      edges.push({ id: `${previousId}->${step.id}`, source: previousId, target: step.id, kind: 'chain' });
      let bodyCursorY = BODY_PAD_TOP;
      let bodyPrevious: string | null = null;
      for (const [bodyIndex, bodyStep] of step.body.entries()) {
        const bodyNodeId = `body:${bodyStep.id}`;
        nodes.push({
          id: bodyNodeId,
          parentId: step.id,
          extent: 'parent',
          label: stepLabel(bodyStep),
          subtitle: stepSubtitle(bodyStep),
          kind: 'body',
          stepId: bodyStep.id,
          issues: flowIssues.filter((issue) => issue.stepId === bodyStep.id),
          position: {
            x: (frameWidth - BODY_NODE_W) / 2,
            y: bodyCursorY,
          },
          width: BODY_NODE_W,
          height: BODY_NODE_H,
        });
        if (bodyIndex === 0) bodyEntry[step.id] = bodyNodeId;
        if (bodyPrevious)
          edges.push({
            id: `${bodyPrevious}->${bodyNodeId}`,
            source: bodyPrevious,
            target: bodyNodeId,
            kind: 'body',
          });
        bodyPrevious = bodyNodeId;
        bodyCursorY += BODY_NODE_H + BODY_GAP_Y;
      }
      cursorY += bodyHeight + NODE_GAP_Y;
    } else {
      nodes.push({
        id: step.id,
        label: stepLabel(step),
        subtitle: stepSubtitle(step),
        kind: 'chain',
        stepId: step.id,
        issues: stepIssues,
        position: { x: (frameWidth - CHAIN_NODE_W) / 2, y: cursorY },
        width: CHAIN_NODE_W,
        height: NODE_H,
      });
      edges.push({ id: `${previousId}->${step.id}`, source: previousId, target: step.id, kind: 'chain' });
      cursorY += NODE_H + NODE_GAP_Y;
    }
    previousId = step.id;
  }
  return { nodes, edges, bodyEntry };
}

export const flowCanvasSize = (graph: FlowGraph): { width: number; height: number } => {
  const maxY = graph.nodes.reduce(
    (acc, node) => Math.max(acc, node.position.y + node.height),
    NODE_H,
  );
  return { width: CHAIN_NODE_W + 320, height: maxY + 40 };
};
