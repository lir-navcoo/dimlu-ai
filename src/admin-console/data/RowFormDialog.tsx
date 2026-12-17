/**
 * 数据行新建/编辑表单（P4-SPEC-CONSOLE §4.2）：按模型字段声明生成
 * （type/required/enum/min/max）；字段 JSON 形态（object/array）用既有 CodeEditor JSON 输入，
 * 不做结构化嵌套编辑器。前端即时校验为体验层，服务端 422 为权威（issues 就地标注）。
 */
import { useEffect, useState } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { Button, Input, Select } from '../../ui/primitives';
import { CodeEditor } from '../../ui/CodeEditor';
import { IssuesList } from '../shared/Notice';
import type { DataFieldDecl, DataRowView } from '../types';

type RowData = Record<string, unknown>;

export function RowFormDialog({
  open,
  modelId,
  fields,
  row,
  busy,
  issues,
  error,
  onDismiss,
  onSubmit,
}: {
  open: boolean;
  modelId: string;
  fields: DataFieldDecl[];
  /** 编辑态传入既有行；新建态传 null。 */
  row: DataRowView | null;
  busy: boolean;
  issues: { path: string; code: string; message: string }[];
  error: string | null;
  onDismiss: () => void;
  onSubmit: (data: RowData) => void;
}) {
  const [values, setValues] = useState<RowData>({});
  const [localIssues, setLocalIssues] = useState<string[]>([]);

  useEffect(() => {
    if (!open) return;
    const initial: RowData = {};
    for (const field of fields) {
      const current = row?.data?.[field.id];
      initial[field.id] = current === undefined || current === null ? '' : current;
    }
    setValues(initial);
    setLocalIssues([]);
  }, [open, row, fields]);

  const setField = (id: string, value: unknown) =>
    setValues((current) => ({ ...current, [id]: value }));

  const submit = () => {
    const problems: string[] = [];
    const payload: RowData = {};
    for (const field of fields) {
      const raw = values[field.id];
      const converted = convert(field, raw, problems);
      if (converted !== undefined) payload[field.id] = converted;
    }
    setLocalIssues(problems);
    if (problems.length === 0) onSubmit(payload);
  };

  return (
    <Dialog.Root open={open} onOpenChange={(next) => !next && onDismiss()}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup className="material-modal admin-console-dialog admin-console-row-form" aria-label={row ? `编辑数据行 ${row.id}` : `新建数据行（${modelId}）`}>
          <header>
            <Dialog.Title>{row ? `编辑数据行 ${row.id}` : `新建数据行（${modelId}）`}</Dialog.Title>
            {row && (
              <p className="admin-console-note">
                版本 {row.version} · 创建 {row.createdAt || '—'}
              </p>
            )}
          </header>
          <div className="material-modal-body">
            {fields.map((field) => (
              <fieldset key={field.id} className="admin-console-fieldset">
                <label className="admin-console-field">
                  <span>
                    {field.id}
                    {field.required ? ' *' : ''} <small>（{field.type}）</small>
                  </span>
                  <FieldInput field={field} value={values[field.id]} onChange={setField} />
                </label>
              </fieldset>
            ))}
            {localIssues.length > 0 && (
              <ul className="admin-console-issues" role="alert">
                {localIssues.map((issue, index) => (
                  <li key={index}>{issue}</li>
                ))}
              </ul>
            )}
            <IssuesList issues={issues} />
            {error && (
              <p className="admin-console-dialog-error" role="alert">
                {error}
              </p>
            )}
          </div>
          <footer>
            <Button variant="primary" disabled={busy} onClick={submit}>
              {busy ? '保存中…' : '保存'}
            </Button>
            <Button variant="ghost" disabled={busy} onClick={onDismiss} aria-label="取消编辑">
              取消
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

function FieldInput({
  field,
  value,
  onChange,
}: {
  field: DataFieldDecl;
  value: unknown;
  onChange: (id: string, value: unknown) => void;
}) {
  if (field.enum && field.enum.length > 0)
    return (
      <Select value={String(value ?? '')} onValueChange={(next) => onChange(field.id, next)} aria-label={`字段 ${field.id}`}>
        <option value="">（未设置）</option>
        {field.enum.map((option) => (
          <option key={String(option)} value={String(option)}>
            {String(option)}
          </option>
        ))}
      </Select>
    );
  if (field.type === 'boolean')
    return (
      <Select value={value === true ? 'true' : value === false ? 'false' : ''} onValueChange={(next) => onChange(field.id, next === '' ? null : next === 'true')} aria-label={`字段 ${field.id}`}>
        <option value="">（未设置）</option>
        <option value="true">true</option>
        <option value="false">false</option>
      </Select>
    );
  if (field.type === 'object' || field.type === 'array')
    return (
      <JsonField
        label={`字段 ${field.id}（JSON）`}
        value={value}
        onChange={(next) => onChange(field.id, next)}
      />
    );
  const type = field.type === 'number' || field.type === 'integer' ? 'number' : 'text';
  return (
    <Input
      type={type}
      value={value === null || value === undefined ? '' : String(value)}
      onChange={(event) =>
        onChange(field.id, type === 'number' ? (event.target.value === '' ? null : event.target.value) : event.target.value)
      }
      aria-label={`字段 ${field.id}`}
    />
  );
}

/** object/array 字段走既有 CodeEditor JSON 输入（§4.2）；解析失败给出行内提示。 */
function JsonField({
  label,
  value,
  onChange,
}: {
  label: string;
  value: unknown;
  onChange: (value: unknown) => void;
}) {
  const [text, setText] = useState(() =>
    value === '' || value === null || value === undefined ? '' : JSON.stringify(value),
  );
  const [invalid, setInvalid] = useState(false);
  return (
    <div className="admin-console-json-field">
      <CodeEditor
        value={text}
        language="json"
        label={label}
        onChange={(next) => {
          setText(next);
          if (next.trim() === '') {
            setInvalid(false);
            onChange(null);
            return;
          }
          try {
            onChange(JSON.parse(next));
            setInvalid(false);
          } catch {
            setInvalid(true);
          }
        }}
      />
      {invalid && (
        <p className="admin-console-dialog-error" role="alert">
          JSON 解析失败，请修正后再保存。
        </p>
      )}
    </div>
  );
}

/** 表单值 → 行数据（体验层转换；服务端 422 为权威）。缺字段不提交（未设置）。 */
function convert(field: DataFieldDecl, raw: unknown, problems: string[]): unknown {
  const empty = raw === '' || raw === null || raw === undefined;
  if (empty) {
    if (field.required) problems.push(`字段 ${field.id} 为必填`);
    return undefined;
  }
  if (field.type === 'number' || field.type === 'integer') {
    const num = typeof raw === 'number' ? raw : Number(raw);
    if (!Number.isFinite(num)) {
      problems.push(`字段 ${field.id} 需要数字`);
      return undefined;
    }
    if (field.minimum !== undefined && num < field.minimum) problems.push(`字段 ${field.id} 不能小于 ${field.minimum}`);
    if (field.maximum !== undefined && num > field.maximum) problems.push(`字段 ${field.id} 不能大于 ${field.maximum}`);
    return num;
  }
  if (typeof raw === 'string' && field.minLength !== undefined && raw.length < field.minLength)
    problems.push(`字段 ${field.id} 长度不能小于 ${field.minLength}`);
  if (typeof raw === 'string' && field.maxLength !== undefined && raw.length > field.maxLength)
    problems.push(`字段 ${field.id} 长度不能大于 ${field.maxLength}`);
  return raw;
}
