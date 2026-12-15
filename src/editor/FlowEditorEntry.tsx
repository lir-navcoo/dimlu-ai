import { lazy, Suspense } from 'react';
import type { EditorDocument } from '../../packages/editor/document';

/**
 * 流程编辑器按需加载入口（AC-OR-22）：主包只携带这个 3 行桥接文件，
 * @xyflow/react 与编辑器本体走独立 chunk，仅在编辑器 shell 打开流程编排时加载，
 * 不进运行时首屏预算（≤250KB(gz) 独立预算，scripts/check-flow-editor-budget.mjs 断言）。
 */
const FlowEditorDialog = lazy(() => import('../flow-editor/FlowEditorDialog'));

export function FlowEditorEntry({
  document,
  onClose,
}: {
  document: EditorDocument;
  onClose: () => void;
}) {
  return (
    <Suspense fallback={<div className="flow-editor-loading" role="status">正在加载流程编辑器…</div>}>
      <FlowEditorDialog document={document} onClose={onClose} />
    </Suspense>
  );
}
