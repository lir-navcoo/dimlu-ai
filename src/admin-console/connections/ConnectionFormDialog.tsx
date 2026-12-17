/**
 * 连接新建/编辑表单（P4-SPEC-CONSOLE §6.2）：凭据二选一（env 名 or 明文），
 * 明文输入旁固定文案「保存后不可查看，忘却只能重录」（写后不可读回语义的前端落法）；
 * 两者同现互斥 422 issues 就地标注（AC-CN-09）。
 */
import { useEffect, useState } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { Button, Input, Select } from '../../ui/primitives';
import { IssuesList } from '../shared/Notice';
import type { ConnectionView } from '../types';

type CredentialMode = 'env' | 'plaintext';

export function ConnectionFormDialog({
  open,
  editing,
  busy,
  issues,
  error,
  onDismiss,
  onSubmit,
}: {
  open: boolean;
  /** 编辑态传既有连接（凭据不可回显，只显示来源徽标）；新建态传 null。 */
  editing: ConnectionView | null;
  busy: boolean;
  issues: { path: string; code: string; message: string }[];
  error: string | null;
  onDismiss: () => void;
  onSubmit: (input: {
    name: string;
    kind: string;
    endpoint: string;
    credentialEnv?: string;
    credential?: string;
  }) => void;
}) {
  const [name, setName] = useState('');
  const [kind, setKind] = useState('postgres');
  const [endpoint, setEndpoint] = useState('');
  const [credentialMode, setCredentialMode] = useState<CredentialMode>('env');
  const [credentialEnv, setCredentialEnv] = useState('');
  const [credential, setCredential] = useState('');

  useEffect(() => {
    if (!open) return;
    setName(editing?.name ?? '');
    setKind(editing?.kind ?? 'postgres');
    setEndpoint(editing?.endpoint ?? '');
    // 编辑态默认保持现有模式不变（#40：都不出现 = 不轮换）；新建默认 env 引用。
    setCredentialMode(editing ? 'env' : 'env');
    setCredentialEnv('');
    setCredential('');
  }, [open, editing]);

  const submit = () => {
    const input: {
      name: string;
      kind: string;
      endpoint: string;
      credentialEnv?: string;
      credential?: string;
    } = { name: name.trim(), kind, endpoint: endpoint.trim() };
    const touched = credentialEnv !== '' || credential !== '';
    if (touched) {
      if (credentialMode === 'env') input.credentialEnv = credentialEnv.trim();
      else input.credential = credential;
    }
    onSubmit(input);
  };

  return (
    <Dialog.Root open={open} onOpenChange={(next) => !next && onDismiss()}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup
          className="material-modal admin-console-dialog admin-console-conn-form"
          aria-label={editing ? `编辑连接 ${editing.name}` : '新建连接'}
        >
          <header>
            <Dialog.Title>{editing ? `编辑连接 ${editing.name}` : '新建连接'}</Dialog.Title>
            {editing && (
              <p className="admin-console-note">
                凭据来源：{sourceLabel(editing.credentialSource)} · 保存后凭据不可查看，忘却只能重录。
              </p>
            )}
          </header>
          <div className="material-modal-body">
            <label className="admin-console-field">
              <span>名称</span>
              <Input value={name} onChange={(event) => setName(event.target.value)} aria-label="连接名称" />
            </label>
            <label className="admin-console-field">
              <span>类型</span>
              <Select value={kind} onValueChange={setKind} aria-label="连接类型">
                <option value="postgres">postgres</option>
                <option value="http">http</option>
              </Select>
            </label>
            <label className="admin-console-field">
              <span>Endpoint</span>
              <Input value={endpoint} onChange={(event) => setEndpoint(event.target.value)} aria-label="连接 endpoint" />
            </label>
            <fieldset className="admin-console-fieldset">
              <legend>凭据{editing ? '（留空 = 保持现有凭据不变）' : '（二选一）'}</legend>
              <label className="admin-console-field">
                <span>凭据方式</span>
                <Select
                  value={credentialMode}
                  onValueChange={(next) => setCredentialMode(next as CredentialMode)}
                  aria-label="凭据方式"
                >
                  <option value="env">环境变量引用（env 名）</option>
                  <option value="plaintext">明文录入（服务端加密保管）</option>
                </Select>
              </label>
              {credentialMode === 'env' ? (
                <label className="admin-console-field">
                  <span>env 名（DIMLU_C2_ 前缀）</span>
                  <Input
                    value={credentialEnv}
                    onChange={(event) => setCredentialEnv(event.target.value)}
                    aria-label="凭据环境变量名"
                    placeholder="DIMLU_C2_..."
                  />
                </label>
              ) : (
                <label className="admin-console-field">
                  <span>明文凭据</span>
                  <Input
                    type="password"
                    value={credential}
                    onChange={(event) => setCredential(event.target.value)}
                    aria-label="明文凭据"
                  />
                  <small className="admin-console-note">保存后不可查看，忘却只能重录。</small>
                </label>
              )}
            </fieldset>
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
            <Button variant="ghost" disabled={busy} onClick={onDismiss} aria-label="取消编辑连接">
              取消
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

/** credentialSource 徽标文案：区分来源但不泄露任何凭据信息（§6.2）。 */
export function sourceLabel(source: ConnectionView['credentialSource']): string {
  if (source === 'env') return 'env 引用';
  if (source === 'encrypted') return '加密保管';
  return '未知来源';
}
