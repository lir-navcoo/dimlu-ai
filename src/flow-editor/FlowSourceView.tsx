import { CodeEditor } from '../ui/CodeEditor';
import type { FlowIssue, FlowsPayload } from '../../packages/flow-model/flow-types';
import type { FlowValidateContext } from '../../packages/schema/validate-flows';
import { validateForSave } from './flow-schema';

/** JSON 源码视图（§3.5 逃生舱）：与图视图等价读写；存在校验问题时图视图拒绝打开并就地展示 issues。 */

export function FlowSourceView({
  sourceText,
  sourceProblems,
  validateContext,
  onTextChange,
}: {
  sourceText: string;
  sourceProblems: FlowIssue[] | null;
  validateContext: FlowValidateContext;
  onTextChange: (
    value: string,
    problems: FlowIssue[],
    dirty: boolean,
  ) => void;
}) {
  return (
    <section className="flow-source-pane" aria-label="JSON 源码视图">
      {sourceProblems && (
        <div className="flow-source-blocked" role="alert">
          <strong>图视图拒绝打开：声明存在校验问题（不静默重排）。</strong>
          <ul>
            {sourceProblems.slice(0, 8).map((problem, index) => (
              <li key={index}>
                {problem.code} @ {problem.path}：{problem.message}
              </li>
            ))}
          </ul>
        </div>
      )}
      <CodeEditor
        label="流程声明 JSON"
        language="json"
        value={sourceText}
        expandable={false}
        fill
        onChange={(value) => {
          try {
            const parsed = JSON.parse(value) as FlowsPayload;
            const problems = validateForSave(parsed, validateContext);
            onTextChange(value, problems.length ? problems : [], true);
          } catch (reason) {
            onTextChange(
              value,
              [
                {
                  path: '/',
                  code: 'flow.schema.invalid',
                  message: `JSON 解析失败：${reason instanceof Error ? reason.message : String(reason)}`,
                },
              ],
              true,
            );
          }
        }}
      />
    </section>
  );
}
