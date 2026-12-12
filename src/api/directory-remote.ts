import { defaultApiClient, type ApiClient } from './client';
import { createAppApi } from './app';
import { canonicalJson, sha256Hex } from './draft-remote';
import { createDraftRemote, type HashFn } from './draft-remote';
import { defaultAppIdentityStore, AppIdentityStore } from './app-identity';
import type { ProjectStorageAdapter } from '../../packages/editor/project-storage';
import {
  applicationProjectStorageKey,
  type ApplicationDirectory,
} from '../../packages/editor/application-directory';
import {
  ACTIVE_APP_PREFERENCE_KEY,
  directoryMigrationTombstoneKey,
  migrateApplicationDirectory,
  pendingMigrationLocalIds,
  type DirectoryMigrationOptions,
  type DirectoryMigrationPorts,
  type DirectoryMigrationTombstone,
  type MigrationSummary,
} from '../../packages/editor/directory-migration';
import type { ApplicationSchema } from '../../packages/schema/types';

/**
 * 目录数据源切换 + 一次性迁移装配（P2-SPEC §5/§6）：
 * 开关关闭即完全回退本地现状，本地字节零改动；迁移编排器端口在此绑定真实 API。
 */

/** 目录远程开关：默认关闭；联调设 VITE_DIMLU_DIRECTORY_REMOTE=1（同 serverDraft 注入模式）。 */
export function directoryRemoteEnabled(): boolean {
  const flag = import.meta.env?.['VITE_DIMLU_DIRECTORY_REMOTE'];
  return flag === '1' || flag === 'true';
}

/** 安全本地存储：拒绝访问时读 null/写忽略，迁移本地态保持可重试。 */
export function safeBrowserStorage(): ProjectStorageAdapter {
  return {
    getItem(key) {
      try {
        return window.localStorage.getItem(key);
      } catch {
        return null;
      }
    },
    setItem(key, value) {
      try {
        window.localStorage.setItem(key, value);
      } catch {
        // 写失败不阻塞迁移；tombstone 缺失时条目会重走幂等状态机，不会产生重复副作用。
      }
    },
  };
}

export function readMigrationTombstone(
  adapter: ProjectStorageAdapter,
  localId: string,
): DirectoryMigrationTombstone | null {
  const raw = adapter.getItem(directoryMigrationTombstoneKey(localId));
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (
      !!parsed &&
      typeof parsed === 'object' &&
      !Array.isArray(parsed) &&
      typeof (parsed as Record<string, unknown>)['appKey'] === 'string' &&
      typeof (parsed as Record<string, unknown>)['appId'] === 'string' &&
      typeof (parsed as Record<string, unknown>)['importedAt'] === 'string'
    )
      return parsed as DirectoryMigrationTombstone;
  } catch {
    // 格式损坏视为未迁移，重走状态机自愈。
  }
  return null;
}

export function writeMigrationTombstone(
  adapter: ProjectStorageAdapter,
  localId: string,
  tombstone: DirectoryMigrationTombstone,
): void {
  adapter.setItem(directoryMigrationTombstoneKey(localId), JSON.stringify(tombstone));
}

/** 一次性导入幂等键（§5.6）：基于规范化后 schema 的 canonical hash 派生——同内容重试同键，内容变更换新键，无本地存储。 */
export function directoryImportIdempotencyKey(localId: string, normalizedHash: string): string {
  void localId;
  return `import-${normalizedHash}`;
}

/** 遗留脏 id 条目兜底（§5.6）：本地编译（ajv shape）失败时读原始 SavedProject 字节，供内存规范化。 */
export function rawSavedSchema(
  adapter: ProjectStorageAdapter,
  localId: string,
): ApplicationSchema | null {
  const raw = adapter.getItem(applicationProjectStorageKey(localId));
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (
      !!parsed &&
      typeof parsed === 'object' &&
      !Array.isArray(parsed) &&
      (parsed as Record<string, unknown>)['storageVersion'] === 1
    ) {
      const schema = (parsed as Record<string, unknown>)['schema'];
      if (
        !!schema &&
        typeof schema === 'object' &&
        !Array.isArray(schema) &&
        typeof (schema as Record<string, unknown>)['id'] === 'string'
      )
        return schema as ApplicationSchema;
    }
  } catch {
    // 字节损坏视为本地数据缺失，条目按 S7 保持本地态可重试。
  }
  return null;
}

export interface DirectoryRemoteOptions {
  client?: ApiClient;
  identityStore?: AppIdentityStore;
  adapter?: ProjectStorageAdapter;
  hash?: HashFn;
  hashText?: (text: string) => Promise<string>;
}

/** 把 GET/POST /apps、draft 远端与身份存储绑定为迁移编排端口；测试可全部注入。 */
export function createDirectoryMigrationPorts(
  directory: Pick<ApplicationDirectory, 'getApplication' | 'activeAppId'>,
  options: DirectoryRemoteOptions = {},
): DirectoryMigrationPorts {
  const client = options.client ?? defaultApiClient;
  const appApi = createAppApi(client);
  const draftRemote = createDraftRemote(client);
  const identityStore = options.identityStore ?? defaultAppIdentityStore;
  const adapter = options.adapter ?? safeBrowserStorage();
  const hashFn: HashFn = options.hash ?? ((schema) => sha256Hex(canonicalJson(schema)));
  const hashSchema = async (schema: Parameters<HashFn>[0]) => hashFn(schema);
  const hashText = options.hashText ?? ((text) => sha256Hex(text));
  return {
    async findAppByKey(appKey) {
      const result = await appApi.list({ appKey });
      const item = result.data.items[0];
      return item
        ? { appId: item.appId, appKey: item.appKey, title: item.title, version: item.version }
        : null;
    },
    async createApp(input) {
      const result = await appApi.create(input);
      return { appId: result.data.appId, appKey: result.data.appKey, title: result.data.title };
    },
    loadDraft: (appId) => draftRemote.load(appId),
    importDraft: (appId, input) => draftRemote.import(appId, input),
    saveDraft: (appId, schema, ifMatch) => draftRemote.save(appId, schema, ifMatch),
    rememberIdentity: (identity) => void identityStore.remember(identity),
    hashSchema,
    hashText,
    localSchemaFor(localId) {
      try {
        return directory.getApplication(localId);
      } catch {
        // 遗留脏 id 条目本地编译失败（ajv shape §5.6）：读原始字节供内存规范化，原文不跨 API 边界。
        return rawSavedSchema(adapter, localId);
      }
    },
    readTombstone: (localId) => readMigrationTombstone(adapter, localId),
    writeTombstone: (localId, tombstone) => writeMigrationTombstone(adapter, localId, tombstone),
    importIdempotencyKey: (localId, normalizedHash) =>
      directoryImportIdempotencyKey(localId, normalizedHash),
    writeActivePreference(appId: string) {
      adapter.setItem(ACTIVE_APP_PREFERENCE_KEY, JSON.stringify({ activeAppId: appId }));
    },
    now: () => new Date().toISOString(),
  };
}

export type DirectoryMigrationRunnerOptions = DirectoryRemoteOptions & DirectoryMigrationOptions;

/** 迁移入口：枚举本地目录条目并批量编排；返回汇总，不抛出（单条失败已隔离）。 */
export async function runDirectoryMigration(
  directory: Pick<
    ApplicationDirectory,
    'getApplication' | 'activeAppId' | 'getStorageIds'
  >,
  options: DirectoryMigrationRunnerOptions = {},
): Promise<MigrationSummary> {
  const localIds = directory.getStorageIds();
  const ports = createDirectoryMigrationPorts(directory, options);
  return migrateApplicationDirectory(localIds, ports, {
    resolveConflict: options.resolveConflict,
    activeLocalId: options.activeLocalId ?? directory.activeAppId,
  });
}

/** 目录页引导统计：尚未迁移（无 tombstone）的本地条目数。 */
export function pendingDirectoryMigrationCount(
  directory: Pick<ApplicationDirectory, 'getStorageIds'>,
  adapter: ProjectStorageAdapter = safeBrowserStorage(),
): number {
  return pendingMigrationLocalIds(directory.getStorageIds(), (localId) =>
    readMigrationTombstone(adapter, localId),
  ).length;
}

/** 迁移是否全部完成（供后续 Contract 阶段与 UI 判定）；本地字节不动。 */
export function directoryMigrationComplete(
  directory: Pick<ApplicationDirectory, 'getStorageIds'>,
  adapter: ProjectStorageAdapter = safeBrowserStorage(),
): boolean {
  const ids = directory.getStorageIds();
  return ids.length > 0 && ids.every((localId) => readMigrationTombstone(adapter, localId));
}
