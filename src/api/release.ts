import { ApiClient, defaultApiClient, type ApiResult } from './client';
import type { ApplicationSchema } from '../../packages/schema/types';

/** CompiledBundle（P1-SPEC §6.4）。P1 的 ir 直通 ApplicationSchema。 */
export interface CompiledBundle {
  bundleVersion: number;
  irFormat: string;
  ir: ApplicationSchema;
  schemaHash: string;
  compilerVersion: string;
  diagnosticsDigest: string;
  diagnostics: unknown[];
  capabilities: unknown[];
  signature: string;
}

export interface RevisionCreated {
  revisionId: string;
  revisionNo: number;
  schemaHash: string;
  gateResult: string;
}
export interface ReleaseCreated {
  releaseId: string;
  releaseNo: number;
  bundleKey: string;
  irFormat: string;
  compilerVersion: string;
}
export interface ReleaseInfo {
  releaseId: string;
  releaseNo: number;
  revisionNo: number;
  bundleKey: string;
  schemaHash: string;
  irFormat: string;
  diagnosticsDigest: string;
  capabilities: unknown[];
  activated: boolean;
}
export interface BundleResponse {
  bundle: CompiledBundle;
}
export interface PointerState {
  releaseId: string;
  releaseNo: number;
  version: number;
  activatedAt: string;
}

/** workbench 数据源：Pointer 指向的不可变 bundle（§6.4 读取链）。 */
export interface PublishedBundle {
  pointer: PointerState;
  bundle: CompiledBundle;
  requestId: string;
}

export function createReleaseApi(client: ApiClient = defaultApiClient) {
  const base = (appId: string) => `/apps/${encodeURIComponent(appId)}`;
  return {
    createRevision(appId: string, draftVersion: number, requestId?: string) {
      return client.request<RevisionCreated>(`${base(appId)}/revisions`, {
        method: 'POST',
        body: { draftVersion },
        requestId,
      });
    },
    createRelease(
      appId: string,
      input: { idempotencyKey: string; revisionId: string },
      requestId?: string,
    ) {
      return client.request<ReleaseCreated>(`${base(appId)}/releases`, {
        method: 'POST',
        body: { revisionId: input.revisionId },
        headers: { 'Idempotency-Key': input.idempotencyKey },
        requestId,
      });
    },
    getRelease(appId: string, releaseNo: number, requestId?: string) {
      return client.request<ReleaseInfo>(`${base(appId)}/releases/${releaseNo}`, { requestId });
    },
    getBundle(appId: string, releaseNo: number, requestId?: string) {
      return client.request<BundleResponse>(`${base(appId)}/releases/${releaseNo}/bundle`, {
        requestId,
      });
    },
    getPointer(appId: string, requestId?: string) {
      return client.request<PointerState>(`${base(appId)}/pointer`, { requestId });
    },
    setPointer(
      appId: string,
      input: { releaseId: string; expectedVersion: number },
      requestId?: string,
    ) {
      return client.request<PointerState>(`${base(appId)}/pointer`, {
        method: 'POST',
        body: input,
        requestId,
      });
    },

    /**
     * 依次 GET pointer → releaseNo → bundle，并核对 bundle.schemaHash 与 release 行一致（§6.4）。
     * workbench 只从 Pointer 读，不提供版本回放；签名不符由服务端 422 拦截，不在浏览器重放。
     */
    async resolvePublished(appId: string, requestId?: string): Promise<PublishedBundle> {
      const pointer = await client.request<PointerState>(`${base(appId)}/pointer`, { requestId });
      const [release, bundle] = await Promise.all([
        client.request<ReleaseInfo>(`${base(appId)}/releases/${pointer.data.releaseNo}`, {
          requestId: pointer.requestId,
        }),
        client.request<BundleResponse>(
          `${base(appId)}/releases/${pointer.data.releaseNo}/bundle`,
          { requestId: pointer.requestId },
        ),
      ]);
      if (bundle.data.bundle.schemaHash !== release.data.schemaHash)
        throw new Error('bundle schemaHash 与 release 记录不一致，拒绝渲染');
      return {
        pointer: pointer.data,
        bundle: bundle.data.bundle,
        requestId: bundle.requestId,
      };
    },
  };
}

export type ReleaseApi = ReturnType<typeof createReleaseApi>;

/** 供 runtime loader 注入的 bundle 提供者签名；便于测试替换，不依赖真实后端。 */
export type BundleLoader = (appId: string) => Promise<PublishedBundle>;

/** 生产 bundle loader：走 Pointer → Release → bundle；后端联调时由 App 注入。 */
export function defaultBundleLoader(client: ApiClient = defaultApiClient): BundleLoader {
  const api = createReleaseApi(client);
  return (appId: string) => api.resolvePublished(appId);
}
