import {
  ApiClientError,
  defaultApiClient,
  type ApiClient,
} from './client';
import { createDraftApi, type DraftApi } from './draft';
import type { ApplicationSchema } from '../../packages/schema/types';
import type {
  DraftImportInput,
  DraftImportOutcome,
  DraftRemoteDocument,
  DraftRemoteSave,
  DraftRemoteStore,
} from '../../packages/editor/project-storage';

/**
 * canonical JSON（P1-SPEC §1.4/§6.4）：key 按 Unicode code point 升序、UTF-8、无空白、数字最短表示。
 * 与服务端 CanonicalJson 是同一规则；golden fixture 对拍由后端侧负责。
 */
export function canonicalJson(value: unknown): string {
  if (value === null || typeof value !== 'object') return JSON.stringify(value);
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(',')}]`;
  const record = value as Record<string, unknown>;
  const keys = Object.keys(record).sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  return `{${keys.map((key) => `${JSON.stringify(key)}:${canonicalJson(record[key])}`).join(',')}}`;
}

/** 默认 hash：浏览器 crypto.subtle。jsdom/Node 老环境可注入同步实现。 */
export async function sha256Hex(text: string): Promise<string> {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) throw new Error('当前环境不支持 crypto.subtle，请注入 hash 实现');
  const bytes = new TextEncoder().encode(text);
  const digest = await subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}

export type HashFn = (schema: ApplicationSchema) => string | Promise<string>;

export interface DraftRemoteOptions {
  api?: DraftApi;
  hash?: HashFn;
}

/** 把 typed Draft API 适配成领域层 DraftRemoteStore；错误码直接透传供 asDraftConflict 识别。 */
export function createDraftRemote(
  client: ApiClient = defaultApiClient,
  options: DraftRemoteOptions = {},
): DraftRemoteStore {
  const api = options.api ?? createDraftApi(client);
  const hash: HashFn =
    options.hash ?? ((schema) => sha256Hex(canonicalJson(schema)));

  return {
    async load(appId: string): Promise<DraftRemoteDocument | null> {
      try {
        const result = await api.get(appId);
        return {
          version: result.data.version,
          schema: result.data.schema,
          documentHash: result.data.documentHash,
        };
      } catch (error) {
        if (error instanceof ApiClientError && error.code === 'NOT_FOUND') return null;
        throw error;
      }
    },

    async save(appId: string, schema: ApplicationSchema, ifMatch: string): Promise<DraftRemoteSave> {
      const result = await api.put(appId, { schema, ifMatch });
      return { version: result.data.version, documentHash: result.data.documentHash };
    },

    async import(appId: string, input: DraftImportInput): Promise<DraftImportOutcome> {
      const localHash = await hash(input.schema);
      const result = await api.import(appId, {
        idempotencyKey: input.idempotencyKey,
        savedAt: input.savedAt,
        schema: input.schema,
        localHash,
      });
      return {
        version: result.data.version,
        documentHash: result.data.documentHash,
        resolution: result.data.resolution,
      };
    },
  };
}
