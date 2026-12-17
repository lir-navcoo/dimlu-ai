/**
 * active release 声明读取（P4-SPEC-CONSOLE §4.1/§5.1）：模型清单与查询声明只来自
 * 当前 active release bundle（#7/#8 既有 release 读链，resolvePublished 含 schemaHash 核对）。
 * 草稿态模型不出现（AC-CN-13）；无 active release → 如实空态，不做草稿假入口。
 * 每次进页重新拉取，无本地缓存副本（§7.4）。
 */
import { useEffect, useState } from 'react';
import { createReleaseApi } from '../../api/release';
import { ApiClientError } from '../../api/client';
import type { ConnectionsPayload, DataModelsPayload } from '../types';

export interface ReleaseDeclarations {
  dataModels: DataModelsPayload | null;
  connections: ConnectionsPayload | null;
}

export type DeclarationsState =
  | { status: 'loading' }
  | { status: 'ready'; declarations: ReleaseDeclarations }
  | { status: 'no-release'; message: string }
  | { status: 'error'; error: Error };

/** 只提取声明段；bundle 其余内容（ir/capabilities）不进 console 渲染链。 */
export function useReleaseDeclarations(appId: string): DeclarationsState {
  const [state, setState] = useState<DeclarationsState>({ status: 'loading' });
  useEffect(() => {
    let cancelled = false;
    setState({ status: 'loading' });
    const api = createReleaseApi();
    api
      .resolvePublished(appId)
      .then((published) => {
        if (cancelled) return;
        const extensions =
          (published.bundle.ir as { extensions?: Record<string, unknown> } | undefined)
            ?.extensions ?? {};
        setState({
          status: 'ready',
          declarations: {
            dataModels: (extensions['dimlu:dataModels'] as DataModelsPayload | undefined) ?? null,
            connections:
              (extensions['dimlu:connections'] as ConnectionsPayload | undefined) ?? null,
          },
        });
      })
      .catch((reason: unknown) => {
        if (cancelled) return;
        if (reason instanceof ApiClientError && reason.code === 'NOT_FOUND') {
          // jwt 模式下 pointer/release 404 = 没有 active release（草稿态模型不出现，AC-CN-13）。
          setState({ status: 'no-release', message: '当前应用还没有已发布版本，数据后台只管理已发布模型。' });
          return;
        }
        setState({
          status: 'error',
          error: reason instanceof Error ? reason : new Error(String(reason)),
        });
      });
    return () => {
      cancelled = true;
    };
  }, [appId]);
  return state;
}
