/**
 * 数据行筛选条（P4-SPEC-CONSOLE §4.1）：「字段 + 操作符（按字段 type 限定）+ 值」的
 * 筛选行，多条件 AND；序列化为服务端 #23 白名单表达式 field:op:value。
 * 不提供自由输入 filter 表达式（白名单是服务端安全面，UI 绕过它 = 假功能）。
 * 非法组合由服务端 400 VALIDATION_FAILED 兜底展示 issues（AC-CN-06）。
 */
import { Button, Input, Select } from '../../ui/primitives';
import type { DataFieldDecl } from '../types';

export interface FilterRow {
  field: string;
  op: string;
  value: string;
}

/** 白名单表达式的 UI 限定：string → eq/contains；number/integer → eq/gt；boolean → eq。 */
export function operatorsOf(fields: DataFieldDecl[], field: string): string[] {
  const declared = fields.find((candidate) => candidate.id === field);
  if (!declared) return ['eq'];
  if (declared.type === 'string') return ['eq', 'contains'];
  if (declared.type === 'number' || declared.type === 'integer') return ['eq', 'gt'];
  return ['eq'];
}

/** 筛选行 → filter 表达式数组（空行不参与查询）。 */
export function toFilterExpressions(filters: FilterRow[]): string[] {
  return filters
    .filter((row) => row.field && row.op && row.value !== '')
    .map((row) => `${row.field}:${row.op}:${row.value}`);
}

export function RowFilterBar({
  fields,
  filters,
  sortField,
  sortDir,
  onFiltersChange,
  onSortFieldChange,
  onSortDirChange,
}: {
  fields: DataFieldDecl[];
  filters: FilterRow[];
  sortField: string;
  sortDir: 'asc' | 'desc';
  onFiltersChange: (next: FilterRow[]) => void;
  onSortFieldChange: (field: string) => void;
  onSortDirChange: (dir: 'asc' | 'desc') => void;
}) {
  const update = (index: number, patch: Partial<FilterRow>) =>
    onFiltersChange(filters.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  return (
    <div className="admin-console-filterbar" role="group" aria-label="筛选与排序">
      {filters.map((row, index) => (
        <div key={index} className="admin-console-filter-row">
          <Select
            value={row.field}
            onValueChange={(next) => update(index, { field: next, op: 'eq' })}
            aria-label={`筛选字段 ${index + 1}`}
          >
            <option value="">选择字段</option>
            {fields.map((field) => (
              <option key={field.id} value={field.id}>
                {field.id}
              </option>
            ))}
          </Select>
          <Select
            value={row.op}
            onValueChange={(next) => update(index, { op: next })}
            aria-label={`筛选操作符 ${index + 1}`}
          >
            {operatorsOf(fields, row.field).map((op) => (
              <option key={op} value={op}>
                {op}
              </option>
            ))}
          </Select>
          <Input
            value={row.value}
            onChange={(event) => update(index, { value: event.target.value })}
            aria-label={`筛选值 ${index + 1}`}
            placeholder="值"
          />
          <Button
            variant="ghost"
            onClick={() => onFiltersChange(filters.filter((_, i) => i !== index))}
            aria-label={`移除筛选条件 ${index + 1}`}
          >
            移除
          </Button>
        </div>
      ))}
      <div className="admin-console-filter-actions">
        {fields.length > 0 && (
          <Button
            variant="ghost"
            onClick={() =>
              onFiltersChange([...filters, { field: fields[0].id, op: 'eq', value: '' }])
            }
            aria-label="添加筛选条件"
          >
            添加筛选条件
          </Button>
        )}
        <label className="admin-console-field admin-console-sort">
          <span>排序</span>
          <Select value={sortField} onValueChange={onSortFieldChange} aria-label="排序字段">
            <option value="">created_at 降序（默认）</option>
            {fields.map((field) => (
              <option key={field.id} value={field.id}>
                {field.id}
              </option>
            ))}
          </Select>
        </label>
        {sortField && (
          <Select
            value={sortDir}
            onValueChange={(next) => onSortDirChange(next as 'asc' | 'desc')}
            aria-label="排序方向"
          >
            <option value="asc">升序</option>
            <option value="desc">降序</option>
          </Select>
        )}
      </div>
    </div>
  );
}
