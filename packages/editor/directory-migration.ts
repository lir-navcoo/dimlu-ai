import {
  asDraftConflict,
  type DraftConflictState,
  type DraftImportOutcome,
  type DraftRemoteDocument,
  type DraftRemoteSave,
} from './draft-remote';
import type { ApplicationSchema } from '../schema/types';

/**
 * 目录一次性迁移编排（P2-SPEC §5）：判定矩阵 S1–S7，逐条执行、逐条 tombstone、
 * 幂等重入、单条失败不阻塞其余条目、本地目录与项目字节全程不动。
 * 领域层只依赖端口，由 src/api 侧装配（同 draft-remote 模式），packages → src 无反向依赖。
 */

export const APP_KEY_PATTERN = /^[a-zA-Z][a-zA-Z0-9_.-]*$/;
export const DIRECTORY_MIGRATION_TOMBSTONE_PREFIX = 'dimlu.workbench.directory.imported.v1:';
/** §6.2：activeAppId 是每设备偏好，迁移完成时从旧目录 record 折算一次初值，不迁服务端。 */
export const ACTIVE_APP_PREFERENCE_KEY = 'dimlu.workbench.active-app.v1';

export const directoryMigrationTombstoneKey = (localId: string) =>
  `${DIRECTORY_MIGRATION_TOMBSTONE_PREFIX}${encodeURIComponent(localId)}`;

/** If-Match 值统一为 `"v<version>"`（§3.1；与 project-storage/draft API 的 draftIfMatch 同规则）。 */
const ifMatch = (version: number) => `"v${version}"`;

export interface RemoteAppRef {
  appId: string;
  appKey: string;
  title?: string;
  version?: number;
}

export interface DirectoryMigrationTombstone {
  appKey: string;
  appId: string;
  importedAt: string;
}

export interface DirectoryMigrationPorts {
  /** S1：GET /apps?appKey= 精确匹配；未命中返回 null。 */
  findAppByKey(appKey: string): Promise<RemoteAppRef | null>;
  /** S1 未命中：POST /apps 建身份；duplicate 冲突以 VALIDATION_FAILED 抛出，由编排器回探测自愈。 */
  createApp(input: { appKey: string; title: string }): Promise<RemoteAppRef>;
  loadDraft(appId: string): Promise<DraftRemoteDocument | null>;
  /** S3：POST /draft/import（Idempotency-Key 语义由实现保证）；409 冲突以 REVISION_CONFLICT 抛出。 */
  importDraft(
    appId: string,
    input: { idempotencyKey: string; savedAt: string; schema: ApplicationSchema },
  ): Promise<DraftImportOutcome>;
  /** S5 三选一之「用本地覆盖」：PUT /draft + If-Match（显式覆盖，绝不自动）。 */
  saveDraft(appId: string, schema: ApplicationSchema, ifMatch: string): Promise<DraftRemoteSave>;
  /** S1 采用/创建成功即 remember：appKey→UUID 映射（AppIdentityStore）。 */
  rememberIdentity(identity: { appKey: string; appId: string; title?: string }): void;
  /** S4 hash 对比：sha256(canonical(schema))，与 draft/import 上送的 localHash 同规则。 */
  hashSchema(schema: ApplicationSchema): Promise<string>;
  /** S2 脏 id 派生用 sha256(schema.id) 前 8 hex。 */
  hashText(text: string): Promise<string>;
  /** 本地项目 schema（SavedProject）；缺失返回 null（调用方判失败，本地字节不动）。 */
  localSchemaFor(localId: string): ApplicationSchema | null;
  readTombstone(localId: string): DirectoryMigrationTombstone | null;
  writeTombstone(localId: string, tombstone: DirectoryMigrationTombstone): void;
  /** 一次性导入幂等键（§5.6）：基于规范化后 schema 的 canonical hash 派生，同内容重试同键。 */
  importIdempotencyKey(localId: string, normalizedHash: string): string;
  /** §6.2：全部条目迁移完成时折叠 activeAppId 初值（服务端 UUID）。 */
  writeActivePreference(appId: string): void;
  now(): string;
}

export interface MigrationConflictContext {
  localId: string;
  appKey: string;
  appId: string;
  conflict: DraftConflictState;
}

/** 三选一（§5.2 S5）：绝不自动覆盖；defer 表示该条挂起可重入，不写 tombstone。 */
export type MigrationConflictChoice = 'use-local' | 'keep-server' | 'defer';

export interface DirectoryMigrationOptions {
  resolveConflict?(context: MigrationConflictContext): Promise<MigrationConflictChoice>;
  /** §6.2：旧目录 record 的 activeAppId（本地存储 id），全部完成后折叠初值。 */
  activeLocalId?: string;
}

export type MigrationEntryDetail = 'created' | 'adopted' | 'noop' | 'use-local' | 'keep-server';
export interface MigrationEntryOutcome {
  localId: string;
  appKey: string;
  appId?: string;
  status: 'skipped' | 'imported' | 'conflict' | 'failed';
  detail?: MigrationEntryDetail;
  error?: string;
}

export interface MigrationSummary {
  total: number;
  migrated: number;
  skipped: number;
  conflicted: number;
  failed: number;
  outcomes: MigrationEntryOutcome[];
}

const message = (reason: unknown) => (reason instanceof Error ? reason.message : String(reason));

/** S2：干净 id 直接作 appKey；遗留脏 id 确定性派生 `app-<sha256 前 8 hex>`，重试/并发同 key 可自愈采用。 */
export async function deriveAppKey(schemaId: string, hashText: (text: string) => Promise<string>) {
  if (APP_KEY_PATTERN.test(schemaId)) return schemaId;
  const digest = await hashText(schemaId);
  return `app-${digest.slice(0, 8)}`;
}

/**
 * §5.6 规范化（方案 A）：脏 id 条目在内存中重写请求文档顶层 `schema.id` 为派生合法值，
 * 与 appKey 同源同值（迁移后恒有 schema.id ≡ appKey）。
 * 重写面仅此一字段——pages/nodes/actions 的 id 一律不动；干净 id 恒等返回原 schema。
 */
export function normalizeMigrationSchema(
  schema: ApplicationSchema,
  appKey: string,
): ApplicationSchema {
  if (APP_KEY_PATTERN.test(schema.id)) return schema;
  return { ...schema, id: appKey };
}

/** 重入：已 tombstone 的条目不再迁移（供 UI 统计「待上传 N 个」）。 */
export function pendingMigrationLocalIds(
  localIds: readonly string[],
  readTombstone: (localId: string) => DirectoryMigrationTombstone | null,
): string[] {
  return localIds.filter((localId) => readTombstone(localId) === null);
}

function finish(
  localId: string,
  appKey: string,
  ref: RemoteAppRef,
  ports: DirectoryMigrationPorts,
): MigrationEntryOutcome {
  ports.writeTombstone(localId, { appKey, appId: ref.appId, importedAt: ports.now() });
  return { localId, appKey, appId: ref.appId, status: 'imported' };
}

/**
 * S1 命中即采用（另一设备已迁移过）；未命中 POST /apps；
 * duplicate（VALIDATION_FAILED）→ 回探测采用，并发竞争自愈（§5.4）。
 */
async function adoptOrCreate(
  appKey: string,
  title: string,
  ports: DirectoryMigrationPorts,
): Promise<{ ref: RemoteAppRef; detail: 'created' | 'adopted' }> {
  const existing = await ports.findAppByKey(appKey);
  if (existing) {
    ports.rememberIdentity({ appKey, appId: existing.appId, title: existing.title ?? title });
    return { ref: existing, detail: 'adopted' };
  }
  try {
    const created = await ports.createApp({ appKey, title });
    ports.rememberIdentity({ appKey, appId: created.appId, title });
    return { ref: created, detail: 'created' };
  } catch (reason) {
    const raced =
      !!reason &&
      typeof reason === 'object' &&
      (reason as { code?: unknown })['code'] === 'VALIDATION_FAILED'
        ? await ports.findAppByKey(appKey)
        : null;
    if (!raced) throw reason;
    ports.rememberIdentity({ appKey, appId: raced.appId, title: raced.title ?? title });
    return { ref: raced, detail: 'adopted' };
  }
}

/** 单条迁移状态机（S1–S7）；本地数据零写入，失败/冲突保持本地态可重入。 */
export async function migrateDirectoryEntry(
  localId: string,
  ports: DirectoryMigrationPorts,
  options: DirectoryMigrationOptions = {},
): Promise<MigrationEntryOutcome> {
  const tombstone = ports.readTombstone(localId);
  if (tombstone)
    return {
      localId,
      appKey: tombstone.appKey,
      appId: tombstone.appId,
      status: 'skipped',
    };
  const schema = ports.localSchemaFor(localId);
  if (!schema)
    return { localId, appKey: '', status: 'failed', error: `本地项目数据缺失：${localId}` };
  const appKey = await deriveAppKey(schema.id, (text) => ports.hashText(text));
  // §5.6：脏 id 条目在内存中规范化请求文档（仅顶层 schema.id），原文不跨 API 边界；
  // 全部 hash 对比与幂等键一律基于规范化后 schema 的 canonical hash。
  const normalized = normalizeMigrationSchema(schema, appKey);
  const localHash = await ports.hashSchema(normalized);
  try {
    const { ref, detail: identityDetail } = await adoptOrCreate(appKey, schema.title, ports);
    const draft = await ports.loadDraft(ref.appId);
    if (draft) {
      if (localHash === draft.documentHash) return finish(localId, appKey, ref, ports); // S4 noop
      const conflict: DraftConflictState = {
        code: 'REVISION_CONFLICT',
        serverVersion: draft.version,
        serverHash: draft.documentHash,
        localHash,
      };
      const choice = options.resolveConflict
        ? await options.resolveConflict({ localId, appKey, appId: ref.appId, conflict })
        : 'defer';
      if (choice === 'defer')
        return {
          localId,
          appKey,
          appId: ref.appId,
          status: 'conflict',
          detail: identityDetail,
        };
      if (choice === 'keep-server') {
        const outcome = finish(localId, appKey, ref, ports);
        return { ...outcome, detail: 'keep-server' };
      }
      if (conflict.serverVersion === undefined)
        throw new Error('本地覆盖需要服务端版本号，冲突响应缺少 serverVersion');
      await ports.saveDraft(ref.appId, normalized, ifMatch(conflict.serverVersion));
      const outcome = finish(localId, appKey, ref, ports);
      return { ...outcome, detail: 'use-local' };
    }
    await ports.importDraft(ref.appId, {
      idempotencyKey: ports.importIdempotencyKey(localId, localHash),
      savedAt: ports.now(),
      schema: normalized,
    });
    const outcome = finish(localId, appKey, ref, ports);
    return { ...outcome, detail: identityDetail };
  } catch (reason) {
    if (asDraftConflict(reason))
      return { localId, appKey, status: 'conflict', error: message(reason) };
    return { localId, appKey, status: 'failed', error: message(reason) };
  }
}

/**
 * 批量编排：逐条独立执行（S7 失败不阻塞），全部完成后按 §6.2 折叠 activeAppId 初值；
 * 存在未完成条目时不折叠，保持旧目录权威可回退。
 */
export async function migrateApplicationDirectory(
  localIds: readonly string[],
  ports: DirectoryMigrationPorts,
  options: DirectoryMigrationOptions = {},
): Promise<MigrationSummary> {
  const outcomes: MigrationEntryOutcome[] = [];
  for (const localId of localIds)
    outcomes.push(await migrateDirectoryEntry(localId, ports, options));
  const allMigrated =
    localIds.length > 0 &&
    outcomes.every((outcome) => outcome.status === 'skipped' || outcome.status === 'imported');
  if (allMigrated && options.activeLocalId) {
    const tombstone = ports.readTombstone(options.activeLocalId);
    if (tombstone) ports.writeActivePreference(tombstone.appId);
  }
  const migrated = outcomes.filter((outcome) => outcome.status === 'imported').length;
  return {
    total: outcomes.length,
    migrated,
    skipped: outcomes.filter((outcome) => outcome.status === 'skipped').length,
    conflicted: outcomes.filter((outcome) => outcome.status === 'conflict').length,
    failed: outcomes.filter((outcome) => outcome.status === 'failed').length,
    outcomes,
  };
}
