import { useState } from 'react';
import { CloudUpload, RefreshCw } from 'lucide-react';
import { Button } from '../ui/primitives';
import {
  directoryRemoteEnabled,
  pendingDirectoryMigrationCount,
  runDirectoryMigration,
  safeBrowserStorage,
} from '../api/directory-remote';
import type { ApplicationDirectory } from '../../packages/editor/application-directory';
import type { MigrationSummary } from '../../packages/editor/directory-migration';

/**
 * 目录一次性迁移引导（P2-SPEC §5.3）：开关开启且存在未迁移条目时提示
 * 「上传本地 N 个应用到服务端」，用户确认后执行；失败/冲突本地数据零丢失、可重入。
 */
export function DirectoryMigrationNotice({ directory }: { directory: ApplicationDirectory }) {
  const [status, setStatus] = useState<'idle' | 'running' | 'error'>('idle');
  const [pending, setPending] = useState(() =>
    directoryRemoteEnabled() ? pendingDirectoryMigrationCount(directory) : 0,
  );
  const [summary, setSummary] = useState<MigrationSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  if (!directoryRemoteEnabled()) return null;
  const migrate = () => {
    if (status === 'running') return;
    setStatus('running');
    setError(null);
    runDirectoryMigration(directory, { adapter: safeBrowserStorage() })
      .then((result) => {
        setSummary(result);
        setPending(pendingDirectoryMigrationCount(directory));
        setStatus('idle');
      })
      .catch((reason: unknown) => {
        setError(reason instanceof Error ? reason.message : String(reason));
        setStatus('error');
      });
  };
  if (pending === 0 && status !== 'error')
    return summary ? (
      <div className="project-storage-notice" role="status">
        {summary.migrated > 0 ? `已上传 ${summary.migrated} 个应用到服务端。` : '本地应用均已上传。'}
        {summary.conflicted > 0
          ? `${summary.conflicted} 个应用在服务端存在不同草稿，已保留本地数据未覆盖，可稍后处理。`
          : ''}
        {summary.failed > 0
          ? `${summary.failed} 个应用上传失败，本地数据未改动，可重试。`
          : ''}
      </div>
    ) : null;
  return (
    <div className="project-storage-notice" role="status">
      {error ? (
        <>服务端迁移失败：{error}。本地数据未改动，稍后可重试。</>
      ) : (
        <>检测到 {pending} 个本地应用尚未上传到服务端。迁移过程不会修改本地数据。</>
      )}{' '}
      {summary && summary.conflicted > 0 && (
        <>其中 {summary.conflicted} 个因服务端已有不同草稿暂缓，未做任何覆盖。</>
      )}
      <Button variant="primary" onClick={migrate} disabled={status === 'running'}>
        {status === 'running' ? (
          <>
            <RefreshCw size={13} aria-hidden="true" />
            <span>上传中…</span>
          </>
        ) : (
          <>
            <CloudUpload size={13} aria-hidden="true" />
            <span>上传本地应用到服务端</span>
          </>
        )}
      </Button>
    </div>
  );
}
