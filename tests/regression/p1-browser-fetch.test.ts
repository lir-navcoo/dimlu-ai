import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiClient } from '../../src/api/client';

afterEach(() => vi.unstubAllGlobals());

// P1 §11.2, observed in Chrome on 2026-12-01 during first publish.
describe('P1 browser API transport', () => {
  it('uses the default browser fetch with its required global receiver', async () => {
    vi.stubGlobal('fetch', function (this: unknown) {
      if (this !== globalThis) throw new TypeError('Illegal invocation');
      return Promise.resolve(
        new Response(JSON.stringify({ code: 0, data: { version: 1 }, message: '', requestId: 'qa' })),
      );
    });

    await expect(new ApiClient().request('/apps/demo/draft')).resolves.toMatchObject({
      data: { version: 1 },
    });
  });
});
