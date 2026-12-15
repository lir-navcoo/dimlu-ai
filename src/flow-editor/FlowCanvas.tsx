import { useCallback, useMemo } from 'react';
import {
  Background,
  Handle,
  Position,
  ReactFlow,
  type Edge,
  type Node,
  type NodeProps,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { CircleAlert } from 'lucide-react';
import {
  flowCanvasSize,
  type FlowGraph,
  type FlowGraphNode,
} from './flow-layout';

/** 图视图画布（§3.5）：只渲染声明推导的自动布局；不支持自由连线/拖拽布局持久化。 */

export interface FlowCanvasSelection {
  stepId: string | null;
}

type FlowNodeData = FlowGraphNode & {
  selected: boolean;
  onSelect: (stepId: string | null) => void;
} & Record<string, unknown>;

type FlowNode = Node<FlowNodeData, 'flowNode'>;

function FlowNodeCard({ data, selected }: NodeProps<FlowNode>) {
  const hasIssues = data.issues.length > 0;
  return (
    <button
      type="button"
      className={`flow-node kind-${data.kind}${selected ? ' is-selected' : ''}${hasIssues ? ' has-issues' : ''}`}
      style={{ width: data.width, minHeight: data.kind === 'chain' && data.issues.length ? 76 : data.height }}
      onClick={() => data.onSelect(data.stepId ?? null)}
      aria-label={`${data.label} ${data.subtitle}${hasIssues ? `，${data.issues.length} 个校验问题` : ''}`}
      aria-pressed={selected}
    >
      <Handle type="target" position={Position.Top} isConnectable={false} className="flow-node-handle" />
      <span className="flow-node-label">{data.label}</span>
      <span className="flow-node-subtitle">{data.subtitle}</span>
      {hasIssues && (
        <span className="flow-node-issue" role="img" aria-label={`${data.issues.length} 个校验问题`}>
          <CircleAlert size={14} />
        </span>
      )}
      <Handle type="source" position={Position.Bottom} isConnectable={false} className="flow-node-handle" />
    </button>
  );
}

const nodeTypes = { flowNode: FlowNodeCard };

export function FlowCanvas({
  graph,
  selection,
  onSelect,
  ariaLabel,
}: {
  graph: FlowGraph;
  selection: FlowCanvasSelection;
  onSelect: (stepId: string | null) => void;
  ariaLabel: string;
}) {
  const onSelectData = useCallback((stepId: string | null) => onSelect(stepId), [onSelect]);
  const nodes = useMemo<FlowNode[]>(
    () =>
      graph.nodes.map((node) => ({
        id: node.id,
        type: 'flowNode' as const,
        position: node.position,
        data: {
          ...node,
          issues: node.issues,
          selected: node.stepId === selection.stepId || (node.stepId === undefined && selection.stepId === null),
          onSelect: onSelectData,
        },
        ...(node.parentId
          ? { parentId: node.parentId, extent: 'parent' as const, width: node.width, height: node.height }
          : {}),
        draggable: false,
        selectable: true,
        deletable: false,
      })),
    [graph, selection.stepId, onSelectData],
  );
  const edges = useMemo<Edge[]>(
    () =>
      graph.edges.map((edge) => ({
        id: edge.id,
        source: edge.source,
        target: edge.target,
        type: 'smoothstep',
        deletable: false,
        ...(edge.kind === 'body' ? { style: { strokeDasharray: '4 3' } } : {}),
      })),
    [graph],
  );
  const size = flowCanvasSize(graph);
  return (
    <div className="flow-canvas" style={{ width: size.width, height: size.height }} aria-label={ariaLabel}>
      <ReactFlow
        nodes={nodes}
        edges={edges}
        nodeTypes={nodeTypes}
        nodesDraggable={false}
        nodesConnectable={false}
        edgesFocusable={false}
        edgesReconnectable={false}
        deleteKeyCode={null}
        fitView
        proOptions={{ hideAttribution: false }}
        minZoom={0.4}
        maxZoom={1.6}
      >
        <Background gap={18} />
      </ReactFlow>
    </div>
  );
}
