import type { DraftRemoteStore } from '../../packages/editor/project-storage';
import { createDraftRemote } from './draft-remote';
import { createDraftApi } from './draft';
import { ApiClient } from './client';

/** 草稿服务端权威开关：默认关闭，联调时设 VITE_DIMLU_SERVER_DRAFT=1 打开。 */
export function serverDraftEnabled(): boolean {
  const flag = import.meta.env?.['VITE_DIMLU_SERVER_DRAFT'];
  return flag === '1' || flag === 'true';
}

/** 稳定的一次性导入幂等键：同一 app 重试复用，写入 tombstone 语义由服务端保证。 */
export function importKeyFor(appId: string): string {
  const key = `dimlu.workbench.imported.v1:${appId}`;
  try {
    const existing = window.localStorage.getItem(key);
    if (existing) return existing;
    const fresh = globalThis.crypto?.randomUUID?.() ?? `import-${Date.now().toString(36)}`;
    window.localStorage.setItem(key, fresh);
    return fresh;
  } catch {
    return `import-${appId}-${Date.now().toString(36)}`;
  }
}

/** 用当前 origin 的 /api/v1 构造草稿远程适配器；联调后端同域部署时无需额外配置。 */
export function createServerDraftRemote(baseUrl?: string): DraftRemoteStore {
  const client = new ApiClient(baseUrl ? { baseUrl } : {});
  return createDraftRemote(client, { api: createDraftApi(client) });
}
