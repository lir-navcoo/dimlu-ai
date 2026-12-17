/**
 * 查询面板（P4-SPEC-CONSOLE §5.1 契约 C4，主理人拍板形态 A）：
 * transportId 下拉（active release bundle 的 dimlu:connections queries 声明）
 * + input 参数表单（按声明 params 生成，字面量输入）+ 结果表 + truncated/source 显式展示。
 * 不做可视化查询构建器（声明式白名单的安全语义不容 UI 重组）。
 * 失败三类就地展示：超时/截断/外部不可达（503）不伪装成功。
 */
import { useMemo, useState } from 'react';
import { Button, Input, Select } from '../../ui/primitives';
import { executeQuery, issuesOf } from '../api';
import { ApiClientError } from '../../api/client';
import { ErrorBlock, IssuesList, LoadingRows } from '../shared/Notice';
import type { QueryResultView } from '../types';
import type { ReleaseDeclarations } from '../shared/useReleaseDeclarations';

type ParamValues = Record<string, string>;

export function QueryPanel({
  appId,
  declarations,
}: {
  appId: string;
  declarations: ReleaseDeclarations;
}) {
  const transportIds = useMemo(
    () => Object.keys(declarations.connections?.queries ?? {}),
    [declarations],
  );
  const [transportId, setTransportId] = useState(transportIds[0] ?? '');
  const declaration = transportId
    ? (declarations.connections?.queries?.[transportId] ?? null)
    : null;
  const [paramValues, setParamValues] = useState<ParamValues>({});
  const [result, setResult] = useState<QueryResultView | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [issues, setIssues] = useState<{ path: string; code: string; message: string }[]>([]);

  // transportId 切换：声明参数重置为声明字面量默认值；结果随查询声明更换而失效。
  const resetParams = (nextTransportId: string) => {
    setTransportId(nextTransportId);
    const decl = declarations.connections?.queries?.[nextTransportId];
    const defaults: ParamValues = {};
    for (const [key, value] of Object.entries(decl?.params ?? {})) defaults[key] = String(value);
    setParamValues(defaults);
    setResult(null);
    setError(null);
    setIssues([]);
  };

  const paramNames = useMemo(() => Object.keys(declaration?.params ?? {}), [declaration]);

  const run = async () => {
    if (!transportId || busy) return;
    setBusy(true);
    setError(null);
    setIssues([]);
    try {
      // model 声明无 params；sql/http 按声明参数名组装 input.params（#27 input 形状）。
      const input = paramNames.length
        ? { params: Object.fromEntries(Object.entries(paramValues).filter(([, v]) => v !== '')) }
        : {};
      const outcome = await executeQuery(appId, transportId, input);
      setResult(outcome.data);
    } catch (reason) {
      setResult(null);
      setIssues(issuesOf(reason));
      setError(reason);
    } finally {
      setBusy(false);
    }
  };

  if (transportIds.length === 0)
    return (
      <p className="admin-console-note" role="note">
        当前 active release 没有声明数据查询（dimlu:connections.queries），查询面板无可执行项。
      </p>
    );

  const columns = result ? collectColumns(result.rows) : [];
  return (
    <section className="admin-console-section" aria-label="数据查询">
      <h2>数据查询</h2>
      <div className="admin-console-query-form">
        <label className="admin-console-field">
          <span>查询</span>
          <Select value={transportId} onValueChange={resetParams} aria-label="选择查询 transportId">
            {transportIds.map((id) => (
              <option key={id} value={id}>
                {id}
                {declarations.connections?.queries?.[id]?.kind
                  ? `（${declarations.connections?.queries?.[id]?.kind}）`
                  : ''}
              </option>
            ))}
          </Select>
        </label>
        {paramNames.map((name) => (
          <label key={name} className="admin-console-field">
            <span>{name}</span>
            <Input
              value={paramValues[name] ?? ''}
              onChange={(event) =>
                setParamValues((current) => ({ ...current, [name]: event.target.value }))
              }
              aria-label={`参数 ${name}`}
            />
          </label>
        ))}
        <Button variant="primary" disabled={busy} onClick={run} aria-label="执行查询">
          {busy ? '执行中…' : '执行查询'}
        </Button>
      </div>
      {busy && <LoadingRows label="正在执行查询…" />}
      {issues.length > 0 && <IssuesList issues={issues} />}
      {!busy && error instanceof ApiClientError && issues.length === 0 && (
        <ErrorBlock error={error} onRetry={run} />
      )}
      {result && (
        <div className="admin-console-query-result">
          <p className="admin-console-note" role="status">
            来源 {result.source}
            {typeof result.total === 'number' ? ` · 共 ${result.total} 行` : ''}
            {result.truncated ? ' · 已截断（上限 1000 行）' : ''}
          </p>
          {result.rows.length === 0 ? (
            <p className="admin-console-state">查询成功，无匹配行。</p>
          ) : (
            <table className="admin-console-table">
              <thead>
                <tr>
                  {columns.map((column) => (
                    <th key={column} scope="col">
                      {column}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {result.rows.map((row, index) => (
                  <tr key={index}>
                    {columns.map((column) => (
                      <td key={column}>{renderCell(row[column])}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}
    </section>
  );
}

function collectColumns(rows: Record<string, unknown>[]): string[] {
  const columns = new Set<string>();
  for (const row of rows.slice(0, 50)) for (const key of Object.keys(row)) columns.add(key);
  return [...columns];
}

function renderCell(value: unknown): string {
  if (value === null || value === undefined) return 'null';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}
