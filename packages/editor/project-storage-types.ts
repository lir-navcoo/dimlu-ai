import type { EditorDocument, Selection } from './document';
import type { ApplicationSchema } from '../schema/types';
import type { RemoteDraftState } from './draft-remote';

export const PROJECT_STORAGE_KEY = 'dimlu.workbench.project.v1';
export function emptyApplicationSchema(id: string, title: string): ApplicationSchema {
  return {
    schemaVersion: '0.1.0',
    id,
    title,
    entryPageId: 'home',
    dependencies: { components: {}, actions: {} },
    pages: [{ id: 'home', title: '首页', state: [], children: [] }],
  };
}
export interface ProjectStorageAdapter {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}
export interface SavedProject {
  storageVersion: 1;
  savedAt: string;
  schema: ApplicationSchema;
  selection?: Selection;
}
export interface ProjectStorageSnapshot {
  document: EditorDocument;
  status: 'saving' | 'saved' | 'error' | 'protected';
  error: string | null;
  savedAt: string | null;
  protected: boolean;
  raw: string | null;
  session: number;
  /** 服务端草稿状态；未配置 remote 时恒为 off，localStorage 仍是权威源。 */
  remote: RemoteDraftState;
}

/** If-Match 值统一为 `"v<version>"`（P1-SPEC §4.1）。localStorage 路径不产生该值。 */
export const draftIfMatch = (version: number) => `"v${version}"`;
/** @internal 包内共享工具，不经 barrel 对外暴露。 */
export const message = (error: unknown) => (error instanceof Error ? error.message : String(error));
/** @internal 包内共享工具，不经 barrel 对外暴露。 */
export const object = (input: unknown): input is Record<string, unknown> =>
  !!input && typeof input === 'object' && !Array.isArray(input);
/** @internal 包内共享工具，不经 barrel 对外暴露。 */
export const schemaBytes = (schema: unknown) => JSON.stringify(schema, (_key, value: unknown) =>
  object(value) ? Object.fromEntries(Object.keys(value).sort().map((key) => [key, value[key]])) : value,
);
