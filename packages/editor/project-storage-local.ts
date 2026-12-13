import { EditorDocument, findNode } from './document';
import type { Registry } from '../runtime/registry';
import type { ApplicationSchema } from '../schema/types';
import {
  OFFLINE_REMOTE_STATE,
  type DraftRemoteStore,
  type RemoteDraftState,
} from './draft-remote';
import {
  PROJECT_STORAGE_KEY,
  emptyApplicationSchema,
  message,
  object,
  type ProjectStorageAdapter,
  type SavedProject,
  type ProjectStorageSnapshot,
} from './project-storage-types';
import { restoreProjectDocument } from './project-storage-legacy';

/** Only committed document definitions are persisted. Runtime and editor drafts never enter this store. */
export class ProjectStorageCore {
  protected snapshot: ProjectStorageSnapshot;
  private listeners = new Set<() => void>();
  private timer?: ReturnType<typeof setTimeout>;
  private unsubscribe?: () => void;
  protected active = false;
  private generation = 0;
  protected dirty = false;
  private readonly delay: number;
  protected readonly now: () => string;
  protected readonly storageKey: string;
  protected remote?: DraftRemoteStore;
  protected appId?: string;
  protected remoteVersion: number | null = null;
  protected remoteSavedSchema: ApplicationSchema | null = null;
  protected remoteLoading = false;
  protected remoteImporting = false;
  protected remoteSaveInFlight?: Promise<boolean>;
  readonly resetToEmpty: boolean;
  // 反向调用点：schedule()/timer 回调会调用子类的远端成员；declare 仅作类型声明，不发射任何运行时代码。
  protected declare isRemoteDraftPublishable: () => boolean;
  protected declare saveRemote: () => Promise<boolean>;
  constructor(
    protected adapter: ProjectStorageAdapter,
    protected registry: Registry,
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
  protected publish(patch: Partial<ProjectStorageSnapshot>) {
    this.snapshot = Object.freeze({ ...this.snapshot, ...patch });
    this.listeners.forEach((listener) => listener());
  }
  protected cancelTimer() {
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
  protected schedule() {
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

  /** 把当前 schema 写入 localStorage 作为离线缓存/崩溃恢复副本；失败不影响内存状态。 */
  protected cacheLocal(schema: ApplicationSchema, savedAt: string) {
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
}
