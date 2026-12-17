import type { ApplicationSchema } from '../schema/types';
import {
  asDraftConflict,
  type ConflictChoice,
  type DraftRemoteStore,
} from './draft-remote';
import { draftIfMatch, message, object, schemaBytes } from './project-storage-types';
import { restoreProjectDocument } from './project-storage-legacy';
import { ProjectStorageCore } from './project-storage-local';

export class ProjectStorage extends ProjectStorageCore {
  // ---- 服务端草稿权威路径（仅在配置 remote + appId 时启用）----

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
      remote: {
        ...this.snapshot.remote,
        status: 'conflict',
        conflict: conflict ? { ...conflict, origin: 'load' } : conflict,
      },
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
          // 共编 PUT 的 409（§8.3）：标记 save 来源，前端走「覆盖/让步」二选一弹层。
          remote: {
            ...this.snapshot.remote,
            status: 'conflict',
            conflict: { ...conflict, origin: 'save' },
          },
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
