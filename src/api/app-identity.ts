import type { ProjectStorageAdapter } from '../../packages/editor/project-storage';

export interface AppIdentity {
  appKey: string;
  appId: string;
  title?: string;
}

const STORAGE_KEY = 'dimlu.workbench.app-identities.v1';

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

function readIdentities(adapter: ProjectStorageAdapter): AppIdentity[] {
  const raw = adapter.getItem(STORAGE_KEY);
  if (!raw) return [];
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (item): item is AppIdentity =>
        isRecord(item) &&
        typeof item.appKey === 'string' &&
        item.appKey.length > 0 &&
        typeof item.appId === 'string' &&
        isUuid(item.appId) &&
        (item.title === undefined || typeof item.title === 'string'),
    );
  } catch {
    return [];
  }
}

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

export function isUuid(value: string): boolean {
  return UUID_PATTERN.test(value);
}

export class AppIdentityMissingError extends Error {
  readonly appKey: string;

  constructor(appKey: string) {
    super(`应用 ${appKey} 尚未建立服务端身份映射，请先创建或恢复应用`);
    this.name = 'AppIdentityMissingError';
    this.appKey = appKey;
  }
}

/** URL 使用 appKey；此存储只保存服务端创建返回的 appKey→UUID 映射。 */
export class AppIdentityStore {
  constructor(private readonly adapter: ProjectStorageAdapter = browserStorage()) {}

  remember(identity: AppIdentity): AppIdentity {
    if (!identity.appKey || !isUuid(identity.appId))
      throw new Error('服务端应用身份无效，未保存本地映射');
    const identities = readIdentities(this.adapter).filter(
      (item) => item.appKey !== identity.appKey && item.appId !== identity.appId,
    );
    const next = [...identities, { ...identity }];
    this.adapter.setItem(STORAGE_KEY, JSON.stringify(next));
    if (!readIdentities(this.adapter).some((item) => item.appKey === identity.appKey && item.appId === identity.appId))
      throw new Error('应用映射未能保存在当前浏览器；刷新后无法从 appKey 恢复');
    return { ...identity };
  }

  get(appKey: string): AppIdentity | null {
    return readIdentities(this.adapter).find((item) => item.appKey === appKey) ?? null;
  }

  resolve(appKey: string): string {
    const identity = this.get(appKey);
    if (!identity) throw new AppIdentityMissingError(appKey);
    return identity.appId;
  }

  remove(appKey: string): void {
    const next = readIdentities(this.adapter).filter((item) => item.appKey !== appKey);
    this.adapter.setItem(STORAGE_KEY, JSON.stringify(next));
  }
}

function browserStorage(): ProjectStorageAdapter {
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
        // 映射无法持久化时，调用方仍收到明确的服务端身份错误。
      }
    },
  };
}

export const defaultAppIdentityStore = new AppIdentityStore();
