import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { PublishedRuntimeHost } from '../src/ApplicationRuntimeHost';
import type { BundleLoader, PublishedBundle } from '../src/api/release';
import type { ApplicationSchema } from '../packages/schema/types';
import { registry } from '../src/materials';
import { workbenchPath } from '../src/router/path';

const literal = (value: string) => ({ kind: 'literal' as const, value });
const schema = (): ApplicationSchema => ({
  schemaVersion: '0.1.0',
  id: 'pub-demo',
  title: '已发布应用',
  entryPageId: 'home',
  dependencies: {
    components: { 'ui.text': registry.components['ui.text'].version },
    actions: {},
  },
  pages: [
    {
      id: 'home',
      title: '首页',
      state: [],
      children: [
        { id: 'mark', component: 'ui.text', props: { value: literal('发布时的那一版') } },
      ],
    },
    { id: 'second', title: '第二页', state: [], children: [] },
  ],
});

function published(overrides: Partial<PublishedBundle> = {}): PublishedBundle {
  return {
    pointer: { releaseId: 'r1', releaseNo: 1, version: 1, activatedAt: 't' },
    bundle: {
      bundleVersion: 1,
      irFormat: 'application-schema@0.1',
      ir: schema(),
      schemaHash: 'h',
      compilerVersion: 'structural-0.1.0',
      diagnosticsDigest: 'd',
      diagnostics: [],
      capabilities: [],
      signature: 's',
    },
    requestId: 'req-1',
    ...overrides,
  };
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  window.history.replaceState({}, '', '/editor');
});

// AC-15：workbench 数据源加载已发布 bundle 并渲染发布时快照。
describe('AC-15 PublishedRuntimeHost (workbench data source)', () => {
  it('loads Pointer → bundle and renders the published plan', async () => {
    window.history.replaceState({}, '', workbenchPath('pub-demo'));
    const loader: BundleLoader = vi.fn(async () => published());
    render(<PublishedRuntimeHost appId="pub-demo" loader={loader} />);
    expect(await screen.findByText('发布时的那一版')).toBeTruthy();
    expect(loader).toHaveBeenCalledWith('pub-demo');
    expect(screen.getByText('已发布应用')).toBeTruthy();
  });

  it('reads the page id from a canonical workbench deep link', async () => {
    window.history.replaceState({}, '', workbenchPath('pub-demo', 'second'));
    const loader: BundleLoader = vi.fn(async () => published());
    render(<PublishedRuntimeHost appId="pub-demo" loader={loader} />);
    await waitFor(() =>
      expect((screen.getByRole('combobox', { name: '切换应用页面' }) as HTMLSelectElement).value).toBe(
        'second',
      ),
    );
  });

  it('shows an error with retry when the loader fails', async () => {
    const loader = vi.fn<BundleLoader>()
      .mockRejectedValueOnce(new Error('指针不存在'))
      .mockResolvedValueOnce(published());
    render(<PublishedRuntimeHost appId="pub-demo" loader={loader} />);
    expect(await screen.findByText('指针不存在')).toBeTruthy();
    screen.getByRole('button', { name: '重试' }).click();
    expect(await screen.findByText('发布时的那一版')).toBeTruthy();
    expect(loader).toHaveBeenCalledTimes(2);
  });
});
