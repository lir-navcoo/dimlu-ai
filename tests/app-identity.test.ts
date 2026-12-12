import { describe, expect, it } from 'vitest';
import { AppIdentityMissingError, AppIdentityStore, isUuid } from '../src/api/app-identity';
import type { ProjectStorageAdapter } from '../packages/editor/project-storage';

function memory(): ProjectStorageAdapter {
  const data = new Map<string, string>();
  return {
    getItem: (key) => data.get(key) ?? null,
    setItem: (key, value) => void data.set(key, value),
  };
}

describe('appKey to REST UUID identity boundary', () => {
  it('accepts only UUID server identities', () => {
    expect(isUuid('6ba7b810-9dad-11d1-80b4-00c04fd430c8')).toBe(true);
    expect(isUuid('purchase-management')).toBe(false);
  });

  it('does not resolve a missing appKey mapping', () => {
    const store = new AppIdentityStore(memory());
    expect(() => store.resolve('purchase-management')).toThrow(AppIdentityMissingError);
  });

  it('persists and resolves the server-created mapping', () => {
    const store = new AppIdentityStore(memory());
    store.remember({ appKey: 'purchase-management', appId: '6ba7b810-9dad-11d1-80b4-00c04fd430c8' });
    expect(store.resolve('purchase-management')).toBe('6ba7b810-9dad-11d1-80b4-00c04fd430c8');
  });
});
