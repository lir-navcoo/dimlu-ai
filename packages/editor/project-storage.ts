import { EditorDocument, findNode, type Selection } from './document';
import type { Registry } from '../runtime/registry';
import type { ApplicationSchema, NodeSchema, Value } from '../schema/types';
import {
  asDraftConflict,
  OFFLINE_REMOTE_STATE,
  type ConflictChoice,
  type DraftRemoteStore,
  type RemoteDraftState,
} from './draft-remote';
export {
  asDraftConflict,
  type ConflictChoice,
  type DraftConflictState,
  type DraftRemoteStore,
  type RemoteDraftState,
} from './draft-remote';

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
const message = (error: unknown) => (error instanceof Error ? error.message : String(error));
const object = (input: unknown): input is Record<string, unknown> =>
  !!input && typeof input === 'object' && !Array.isArray(input);
const schemaBytes = (schema: unknown) => JSON.stringify(schema, (_key, value: unknown) =>
  object(value) ? Object.fromEntries(Object.keys(value).sort().map((key) => [key, value[key]])) : value,
);

/** Upgrade known legacy titles when reading local projects, without changing the stored bytes. */
export function restoreProjectDocument(input: unknown, registry: Registry): EditorDocument {
  if (
    registry.components['ui.heading'] ||
    !registry.components['ui.text'] ||
    !object(input) ||
    input.schemaVersion !== '0.1.0' ||
    !object(input.dependencies) ||
    !object(input.dependencies.components) ||
    input.dependencies.components['ui.heading'] !== '1.0.0'
  )
    return new EditorDocument(input, registry);

  const schema = structuredClone(input) as unknown as ApplicationSchema;
  const textVersion = registry.components['ui.text'].version;
  if (
    !Array.isArray(schema.pages) ||
    (Object.hasOwn(schema.dependencies.components, 'ui.text') &&
      schema.dependencies.components['ui.text'] !== textVersion)
  )
    return new EditorDocument(input, registry);

  const literal = (value: string | number): Value => ({ kind: 'literal', value });
  for (const page of schema.pages) {
    const ids = new Set<string>();
    const gather = (nodes: NodeSchema[]) => {
      for (const node of nodes) {
        ids.add(node.id);
        if (node.children) gather(node.children);
        for (const slot of Object.values(node.slots ?? {})) gather(slot.children);
      }
    };
    const migrate = (nodes: NodeSchema[]): NodeSchema[] =>
      nodes.flatMap((node) => {
        if (node.children) node.children = migrate(node.children);
        for (const slot of Object.values(node.slots ?? {})) slot.children = migrate(slot.children);
        if (node.component !== 'ui.heading') return [node];
        if (
          !object(node.props) ||
          !Object.hasOwn(node.props, 'title') ||
          Object.keys(node.props).some((key) => key !== 'title' && key !== 'description') ||
          node.children !== undefined ||
          node.slots !== undefined ||
          node.field !== undefined ||
          node.formId !== undefined
        )
          throw new Error(`无法迁移旧标题组件 ${node.id}`);
        const { title, description } = node.props;
        const heading: NodeSchema = {
          ...node,
          component: 'ui.text',
          props: { value: title },
          style: { fontSize: literal(23), fontWeight: literal(600), ...node.style },
        };
        if (description === undefined || (description?.kind === 'literal' && description.value === ''))
          return [heading];
        const base = `${node.id}-note`;
        let noteId = base;
        for (let i = 2; ids.has(noteId); i++) noteId = `${base}-${i}`;
        ids.add(noteId);
        return [
          heading,
          {
            id: noteId,
            component: 'ui.text',
            props: { value: description, tone: literal('muted') },
            ...(node.when !== undefined && { when: node.when }),
            ...(node.repeat !== undefined && { repeat: node.repeat }),
            ...(node.hidden !== undefined && { hidden: node.hidden }),
            ...(node.lock !== undefined && { lock: node.lock }),
          },
        ];
      });
    gather(page.children);
    page.children = migrate(page.children);
  }
  delete schema.dependencies.components['ui.heading'];
  schema.dependencies.components['ui.text'] = textVersion;
  return new EditorDocument(schema, registry);
}

/** Access localStorage lazily, so denied browser access is handled by the same recovery path. */
export const browserProjectStorage = (): ProjectStorageAdapter => ({
  getItem: (key) => window.localStorage.getItem(key),
  setItem: (key, value) => window.localStorage.setItem(key, value),
});

/** Only committed document definitions are persisted. Runtime and editor drafts never enter this store. */
export class ProjectStorage {
  private snapshot: ProjectStorageSnapshot;
  private listeners = new Set<() => void>();
  private timer?: ReturnType<typeof setTimeout>;
  private unsubscribe?: () => void;
  private active = false;
  private generation = 0;
  private dirty = false;
  private readonly delay: number;
  private readonly now: () => string;
  private readonly storageKey: string;
  private remote?: DraftRemoteStore;
  private appId?: string;
  private remoteVersion: number | null = null;
  private remoteSavedSchema: ApplicationSchema | null = null;
  private remoteLoading = false;
  private remoteImporting = false;
  private remoteSaveInFlight?: Promise<boolean>;
  readonly resetToEmpty: boolean;
  constructor(
    private adapter: ProjectStorageAdapter,
    private registry: Registry,
    private fallback: ApplicationSchema,
    options: {
      debounceMs?: number;
      now?: () => string;
      storageKey?: string;
      resetToEmpty?: boolean;
      /** 配置后服务端草稿成为权威源；localStorage 降为离线缓存与崩溃恢复副本。 */
      remote?: DraftRemoteStore;
      appId?: string;
    } = {},
  ) {
    this.resetToEmpty = options.resetToEmpty ?? false;
    this.delay = options.debounceMs ?? 350;
    this.now = options.now ?? (() => new Date().toISOString());
    this.storageKey = options.storageKey ?? PROJECT_STORAGE_KEY;
    this.remote = options.remote;
    this.appId = options.appId;
    let document = new EditorDocument(fallback, registry);
    let raw: string | null = null,
      error: string | null = null,
      savedAt: string | null = null;
    let restored = false;
    try {
      raw = adapter.getItem(this.storageKey);
      if (raw !== null) {
        const saved: unknown = JSON.parse(raw);
        if (!object(saved) || saved.storageVersion !== 1)
          throw new Error('不支持的本地项目存储版本');
        // Construct only after full Schema/dependency validation; failures leave the fallback untouched.
        const candidate = restoreProjectDocument(saved.schema, registry);
        this.restoreSelection(candidate, saved.selection);
        document = candidate;
        savedAt = typeof saved.savedAt === 'string' ? saved.savedAt : null;
        restored = true;
      }
    } catch (reason) {
      error = `本地项目恢复失败：${message(reason)}`;
    }
    this.dirty = !restored && !error;
    const initialRemote: RemoteDraftState = this.remote
      ? { ...OFFLINE_REMOTE_STATE, status: 'idle' }
      : OFFLINE_REMOTE_STATE;
    this.snapshot = Object.freeze({
      document,
      status: error ? 'protected' : restored ? 'saved' : 'saving',
      error,
      savedAt,
      protected: error !== null,
      raw: error ? raw : null,
      session: 0,
      remote: initialRemote,
    });
  }
  private restoreSelection(document: EditorDocument, input: unknown) {
    if (!object(input) || typeof input.pageId !== 'string') return;
    const page = document.getSnapshot().plan.pages.get(input.pageId);
    if (!page) return;
    const nodeId =
      typeof input.nodeId === 'string' && findNode(page.schema, input.nodeId) ? input.nodeId : null;
    document.select(input.pageId, nodeId);
  }
  getSnapshot = () => this.snapshot;
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };
  private publish(patch: Partial<ProjectStorageSnapshot>) {
    this.snapshot = Object.freeze({ ...this.snapshot, ...patch });
    this.listeners.forEach((listener) => listener());
  }
  private cancelTimer() {
    this.generation++;
    if (this.timer !== undefined) clearTimeout(this.timer);
    this.timer = undefined;
  }
  private observe() {
    this.unsubscribe = this.snapshot.document.subscribe(() => {
      this.dirty = true;
      this.schedule();
    });
  }
  start = () => {
    if (this.active) return;
    this.active = true;
    this.observe();
    if (this.dirty) this.schedule();
  };
  stop = () => {
    if (!this.active) return;
    this.flush();
    this.active = false;
    this.cancelTimer();
    this.unsubscribe?.();
    this.unsubscribe = undefined;
  };
  private schedule() {
    this.cancelTimer();
    if (!this.active || this.snapshot.protected) return;
    if (this.remote && this.appId && this.snapshot.remote.status === 'conflict') {
      // Keep local work recoverable while conflict blocks all implicit remote writes.
      const { plan } = this.snapshot.document.getSnapshot();
      this.cacheLocal(plan.schema, this.now());
      this.publish({ status: 'saved', error: null });
      return;
    }
    if (this.remote && this.appId && (this.remoteVersion === null || this.remoteLoading || this.remoteImporting)) return;
    this.publish({ status: 'saving', error: null });
    if (this.remote && this.appId && !this.isRemoteDraftPublishable()) {
      this.publish({
        remote: { ...this.snapshot.remote, status: 'saving', error: null },
      });
    }
    const current = this.generation;
    this.timer = setTimeout(() => {
      if (this.active && current === this.generation) {
        // 配置服务端草稿时，自动保存走权威写；localStorage 仅作缓存副本（下文 cacheLocal）。
        if (this.remote && this.appId && !this.isRemoteDraftPublishable()) void this.saveRemote();
        else this.flush();
      }
    }, this.delay);
  }
  /** Flush reads the latest committed snapshot, never a revision captured when a timer was scheduled. */
  flush = () => {
    if (!this.remote || !this.appId) this.cancelTimer();
    if (!this.dirty) return true;
    if (this.remote && this.appId && this.snapshot.remote.status === 'conflict') {
      const { plan } = this.snapshot.document.getSnapshot();
      this.cacheLocal(plan.schema, this.now());
      return true;
    }
    if (!this.active || this.snapshot.protected) return false;
    try {
      const { plan, selection } = this.snapshot.document.getSnapshot();
      const savedAt = this.now();
      const saved: SavedProject = {
        storageVersion: 1,
        savedAt,
        schema: plan.schema,
        selection: { pageId: selection.pageId, nodeId: selection.nodeId },
      };
      this.adapter.setItem(this.storageKey, JSON.stringify(saved));
      this.dirty = false;
      this.publish({ status: 'saved', error: null, savedAt, raw: null });
      return true;
    } catch (reason) {
      this.publish({ status: 'error', error: `本地保存失败：${message(reason)}` });
      return false;
    }
  };
  retry = () => {
    this.dirty = true;
    this.flush();
  };
  /** Rebind on HMR without letting an old document subscription or timer overwrite the new definition. */
  bindDocument = (
    document: EditorDocument,
    registry = this.registry,
    patch: Partial<ProjectStorageSnapshot> = {},
  ) => {
    if (this.snapshot.document === document) return;
    this.registry = registry;
    this.cancelTimer();
    this.unsubscribe?.();
    this.publish({ ...patch, document });
    this.dirty = true;
    if (this.active) {
      this.observe();
      this.schedule();
    }
  };
  /** UI must obtain explicit confirmation before calling this for a protected stored project. */
  confirmReplacement = () => {
    this.publish({ protected: false, error: null });
    this.dirty = true;
    this.flush();
  };
  /** Confirmed reset uses a new document/session, with no Undo history or unsaved editor drafts. */
  reset = () => {
    const { id, title } = this.snapshot.document.getSnapshot().plan.schema;
    const schema = this.resetToEmpty ? emptyApplicationSchema(id, title) : this.fallback;
    const document = new EditorDocument(schema, this.registry);
    this.bindDocument(document, this.registry, {
      protected: false,
      error: null,
      session: this.snapshot.session + 1,
    });
    this.flush();
  };

  // ---- 服务端草稿权威路径（仅在配置 remote + appId 时启用）----

  /** 把当前 schema 写入 localStorage 作为离线缓存/崩溃恢复副本；失败不影响内存状态。 */
  private cacheLocal(schema: ApplicationSchema, savedAt: string) {
    try {
      const saved: SavedProject = {
        storageVersion: 1,
        savedAt,
        schema,
        selection: {
          pageId: this.snapshot.document.getSnapshot().selection.pageId,
          nodeId: this.snapshot.document.getSnapshot().selection.nodeId,
        },
      };
      this.adapter.setItem(this.storageKey, JSON.stringify(saved));
    } catch {
      // 缓存写入失败不阻塞权威写；刷新后可从服务端草稿恢复。
    }
  }

  /**
   * 引导：GET /draft → 有则绑定为权威文档并记下 version；
   * 无（404）且本地有缓存 → 走一次性 POST /draft/import（created|noop）。
   * 冲突 409 不自动覆盖：记入快照冲突态，交 UI 三选一。
   */
  hydrateFromRemote = async (
    idempotencyKey: string,
    options: { promptImport?: boolean; retryImport?: boolean } = {},
  ): Promise<boolean> => {
    if (!this.remote || !this.appId || this.remoteLoading || this.remoteImporting || this.remoteSaveInFlight || this.snapshot.remote.conflict) return false;
    const appId = this.appId;
    const initialSchema = this.snapshot.document.getSnapshot().plan.schema;
    this.remoteLoading = true;
    this.remoteSavedSchema = null;
    this.publish({ remote: { ...this.snapshot.remote, status: 'idle', error: null } });
    try {
      const loaded = await this.remote.load(appId);
      if (loaded) {
        const localSchema = this.snapshot.document.getSnapshot().plan.schema;
        if (initialSchema !== localSchema || (options.retryImport && schemaBytes(localSchema) !== schemaBytes(loaded.schema))) {
          return this.recordConflict({ code: 'REVISION_CONFLICT', details: { serverVersion: loaded.version, serverHash: loaded.documentHash } });
        }
      }
      if (loaded) {
        this.remoteVersion = loaded.version;
        const document = restoreProjectDocument(loaded.schema, this.registry);
        const schema = document.getSnapshot().plan.schema;
        const synced = schemaBytes(schema) === schemaBytes(loaded.schema);
        this.remoteSavedSchema = synced ? schema : null;
        const savedAt = this.now();
        this.bindDocument(document, this.registry, {
          ...(this.snapshot.protected ? {} : { status: synced ? 'saved' : 'saving', error: null, savedAt }),
          remote: { status: synced ? 'saved' : 'saving', version: loaded.version, documentHash: loaded.documentHash, conflict: null, error: null },
        });
        this.dirty = !synced;
        if (!this.snapshot.protected) this.cacheLocal(schema, savedAt);
        return synced;
      }
      // A missing draft is imported explicitly; never use v1 to overwrite an unseen first save.
      this.remoteVersion = null;
      if (options.retryImport) {
        // An explicit save can reopen the prompt for the current in-memory draft after a skip.
        this.publish({ remote: { ...this.snapshot.remote, status: 'import-pending' } });
        return false;
      }
      const raw = this.adapter.getItem(this.storageKey);
      if (raw === null) {
        this.publish({ remote: { status: 'idle', version: null, documentHash: null, conflict: null, error: null } });
        return false;
      }
      const saved: unknown = JSON.parse(raw);
      if (!object(saved) || saved.storageVersion !== 1 || !object(saved.schema))
        throw new Error('本地缓存格式无效，无法导入');
      // UI 提示模式：停在待确认态，由 LocalImportDialog 决定是否 POST /draft/import。
      if (options.promptImport) {
        this.publish({ remote: { ...this.snapshot.remote, status: 'import-pending' } });
        return false;
      }
      return this.commitImport(appId, idempotencyKey, saved);
    } catch (reason) {
      if (asDraftConflict(reason)) return this.recordConflict(reason);
      this.publish({
        remote: { ...this.snapshot.remote, status: 'error', error: message(reason) },
      });
      return false;
    } finally {
      this.remoteLoading = false;
    }
  };

  private recordConflict(reason: unknown): boolean {
    const conflict = asDraftConflict(reason);
    this.publish({
      status: this.snapshot.remote.status === 'import-pending' ? this.snapshot.status : 'error',
      remote: { ...this.snapshot.remote, status: 'conflict', conflict },
    });
    return false;
  }

  private async commitImport(
    appId: string,
    idempotencyKey: string,
    saved: Record<string, unknown>,
  ): Promise<boolean> {
    if (!this.remote || this.remoteImporting || this.snapshot.protected || this.snapshot.remote.conflict) return false;
    this.remoteImporting = true;
    try {
      const outcome = await this.remote.import(appId, {
        idempotencyKey,
        savedAt: typeof saved.savedAt === 'string' ? saved.savedAt : this.now(),
        schema: saved.schema as unknown as ApplicationSchema,
      });
      const importedSchema = saved.schema as unknown as ApplicationSchema;
      if (outcome.resolution === 'noop') {
        const loaded = await this.remote.load(appId);
        if (!loaded || schemaBytes(loaded.schema) !== schemaBytes(importedSchema)) {
          if (!loaded) throw new Error('服务端没有可确认的草稿，请重新加载后再试');
          return this.recordConflict({ code: 'REVISION_CONFLICT', details: { serverVersion: loaded.version, serverHash: loaded.documentHash } });
        }
        outcome.version = loaded.version;
        outcome.documentHash = loaded.documentHash;
      }
      this.remoteVersion = outcome.version;
      const currentSchema = this.snapshot.document.getSnapshot().plan.schema;
      const isCurrent = schemaBytes(currentSchema) === schemaBytes(importedSchema);
      this.remoteSavedSchema = isCurrent ? currentSchema : null;
      this.dirty = !isCurrent;
      this.publish({
        status: isCurrent ? 'saved' : 'saving', error: null, savedAt: this.now(),
        remote: { status: isCurrent ? 'saved' : 'saving', version: outcome.version, documentHash: outcome.documentHash, conflict: null, error: null },
      });
      return isCurrent;
    } catch (reason) {
      if (asDraftConflict(reason)) return this.recordConflict(reason);
      this.publish({
        remote: { ...this.snapshot.remote, status: 'error', error: message(reason) },
      });
      return false;
    } finally {
      this.remoteImporting = false;
      if (this.active && this.snapshot.remote.status === 'saving') this.schedule();
    }
  }

  /** 用户确认上传本地草稿：POST /draft/import；409 冲突落 conflict 态，不自动覆盖。 */
  confirmImport = async (idempotencyKey: string): Promise<boolean> => {
    if (!this.remote || !this.appId || this.remoteLoading || this.remoteVersion !== null) return false;
    return this.commitImport(this.appId, idempotencyKey, {
      schema: this.snapshot.document.getSnapshot().plan.schema,
      savedAt: this.now(),
    });
  };

  /** 用户选择暂不上传：写 tombstone 键跳过本次导入，服务端草稿仍保持权威。 */
  skipImport = () => {
    if (!this.appId || this.remoteImporting || this.snapshot.remote.conflict) return;
    try {
      this.adapter.setItem(`dimlu.workbench.imported.v1:${this.appId}`, this.now());
    } catch {
      // tombstone 仅用于跳过提示，写入失败不影响权威数据源。
    }
    this.publish({ remote: { ...this.snapshot.remote, status: 'idle', conflict: null } });
  };

  /** 权威写：PUT /draft + If-Match；成功后写本地缓存副本并更新 version。 */
  saveRemote = (): Promise<boolean> => {
    if (this.remoteSaveInFlight) return this.remoteSaveInFlight;
    const operation = this.performRemoteSave();
    const tracked = operation.finally(() => {
      if (this.remoteSaveInFlight === tracked) this.remoteSaveInFlight = undefined;
      if (
        this.active &&
        this.dirty &&
        this.snapshot.remote.status !== 'conflict' &&
        this.snapshot.remote.status !== 'error'
      )
        this.schedule();
    });
    this.remoteSaveInFlight = tracked;
    return tracked;
  };

  private async performRemoteSave(): Promise<boolean> {
    if (!this.remote || !this.appId) return false;
    if (this.snapshot.protected || this.remoteLoading || this.remoteImporting || this.snapshot.remote.conflict) return false;
    this.cancelTimer();
    if (this.remoteVersion === null) {
      this.publish({ remote: { ...this.snapshot.remote, status: 'error', error: '尚未从服务端引导草稿版本' } });
      return false;
    }
    const document = this.snapshot.document;
    const schema = document.getSnapshot().plan.schema;
    const appId = this.appId;
    this.publish({ remote: { ...this.snapshot.remote, status: 'saving', error: null } });
    try {
      const saved = await this.remote.save(appId, schema, draftIfMatch(this.remoteVersion));
      this.remoteVersion = saved.version;
      const savedAt = this.now();
      if (this.snapshot.document.getSnapshot().plan.schema !== schema) {
        // The response only confirms its captured schema. Keep newer edits dirty and unpublishable.
        this.remoteSavedSchema = null;
        this.dirty = true;
        const currentSchema = this.snapshot.document.getSnapshot().plan.schema;
        this.cacheLocal(currentSchema, savedAt);
        this.publish({
          status: 'saving',
          error: null,
          savedAt,
          remote: { status: 'saving', version: saved.version, documentHash: saved.documentHash, conflict: null, error: null },
        });
        return false;
      }
      this.remoteSavedSchema = schema;
      this.cacheLocal(schema, savedAt);
      this.dirty = false;
      this.publish({
        status: 'saved',
        error: null,
        savedAt,
        remote: { status: 'saved', version: saved.version, documentHash: saved.documentHash, conflict: null, error: null },
      });
      return true;
    } catch (reason) {
      const conflict = asDraftConflict(reason);
      if (conflict) {
        this.remoteSavedSchema = null;
        this.publish({
          status: 'error',
          error: '服务端版本冲突，未覆盖任何草稿',
          remote: { ...this.snapshot.remote, status: 'conflict', conflict },
        });
        return false;
      }
      this.remoteSavedSchema = null;
      this.publish({
        status: 'error',
        error: `服务端保存失败：${message(reason)}`,
        remote: { ...this.snapshot.remote, status: 'error', error: message(reason) },
      });
      return false;
    }
  }

  /** 使用服务端创建返回的 UUID 启用权威草稿；URL key 不得直接进入 REST 边界。 */
  attachRemote = async (remote: DraftRemoteStore, appId: string, importKey: string): Promise<boolean> => {
    if (this.appId || this.snapshot.protected) return false;
    this.remote = remote;
    this.appId = appId;
    const schema = this.snapshot.document.getSnapshot().plan.schema;
    this.cacheLocal(schema, this.now());
    this.remoteVersion = null;
    this.remoteSavedSchema = null;
    this.publish({
      remote: { status: 'idle', version: null, documentHash: null, conflict: null, error: null },
    });
    return this.hydrateFromRemote(importKey, { promptImport: true });
  };

  /** 只有服务端确认的是当前不可变 schema 时才允许发布。 */
  isRemoteDraftPublishable = (): boolean => {
    const remote = this.snapshot.remote;
    return !!(
      this.remote &&
      this.appId &&
      !this.snapshot.protected &&
      remote.status === 'saved' &&
      Number.isSafeInteger(remote.version) && remote.version! > 0 &&
      typeof remote.documentHash === 'string' && remote.documentHash &&
      this.remoteSavedSchema === this.snapshot.document.getSnapshot().plan.schema
    );
  };

  getRemoteAppId = () => this.appId ?? null;

  /**
   * 冲突三选一（§8.1）：
   * - use-local：用服务端版本重发 PUT（显式覆盖，仍带 If-Match）；
   * - keep-server：重新 GET 服务端草稿并绑定，丢弃本地改动；
   * - new-app：不在此改数据，返回 false 由调用方另建应用。
   */
  resolveRemoteConflict = async (choice: ConflictChoice): Promise<boolean> => {
    const conflict = this.snapshot.remote.conflict;
    if (!conflict || !this.remote) return false;
    if (choice === 'new-app') return false;
    if (choice === 'keep-server') {
      this.publish({ remote: { ...this.snapshot.remote, status: 'idle', conflict: null, error: null } });
      const recovered = await this.hydrateFromRemote(`import-${this.now()}`, { promptImport: true });
      if (!recovered && this.snapshot.remote.status !== 'conflict') {
        this.publish({ remote: { ...this.snapshot.remote, status: 'conflict', conflict, error: this.snapshot.remote.error } });
      }
      return recovered;
    }
    const version = conflict.serverVersion ?? conflict.currentVersion;
    if (version === undefined) return false;
    this.remoteVersion = version;
    this.publish({ remote: { ...this.snapshot.remote, status: 'saving', conflict: null, error: null } });
    return this.saveRemote();
  };
}
