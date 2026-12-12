import { StrictMode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import App from '../src/App';
import { PROJECT_STORAGE_KEY } from '../packages/editor/project-storage';
import { serverRecordsExample } from './fixtures/server-records-example';
import { registry } from '../src/materials';
import { exampleApplication } from './fixtures/examples';
import { purchaseManagementExample } from '../src/purchase-management-example';
import { changeControl } from './ui-helpers';
import { seedLegacyProject } from './legacy-project';
import { findNode } from '../packages/editor/document';
import { ApplicationDirectory } from '../packages/editor/application-directory';
import { applicationRoutePath } from '../packages/runtime/router';
import type { ApplicationSchema } from '../packages/schema/types';
import { AppIdentityStore } from '../src/api/app-identity';
import { appRootPath, workbenchPath } from '../src/router/path';

function selectHeading() {
  fireEvent.click(screen.getByRole('button', { name: '选中 文本 purchase-heading' }));
}
const undoButton = () =>
  within(screen.getByLabelText('文档操作')).getByRole('button', {
    name: '↶ 撤销',
  });
const savedHeading = (raw: string) =>
  findNode(JSON.parse(raw).schema.pages[0], 'purchase-heading')!.node.props.value;

function jsonResponse(data: unknown, status = 200, headers: Record<string, string> = {}) {
  return {
    status,
    headers: { get: (name: string) => headers[name.toLowerCase()] ?? null },
    json: async () => data,
  } as Response;
}

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});
describe('workbench saved project recovery', () => {
  it('reads an inactive application from the local directory only on its local runtime route', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    const appKey = 'runtime-route-probe';
    const appId = '123e4567-e89b-42d3-a456-426614174000';
    const pageId = 'home';
    const localText = '仅保存在本地的编辑稿';
    const publishedText = 'Pointer 指向的发布快照';
    const schema = (value: string): ApplicationSchema => ({
      schemaVersion: '0.1.0',
      id: appKey,
      title: '运行路由验收',
      entryPageId: pageId,
      dependencies: { components: { 'ui.text': registry.components['ui.text'].version }, actions: {} },
      pages: [{
        id: pageId,
        title: '首页',
        state: [],
        children: [{ id: 'runtime-mark', component: 'ui.text', props: { value: { kind: 'literal', value } } }],
      }],
    });
    const directory = new ApplicationDirectory(localStorage, registry, purchaseManagementExample);
    directory.addApplication(schema(localText));
    directory.setActive(purchaseManagementExample.id);
    new AppIdentityStore().remember({ appKey, appId });

    const lookup = vi.spyOn(ApplicationDirectory.prototype, 'getApplication');
    const targetLookups = () => lookup.mock.calls.filter(([key]) => key === appKey);
    const releasePath = `/api/v1/apps/${appId}/releases/1`;
    const pointerPath = `/api/v1/apps/${appId}/pointer`;
    const bundlePath = `${releasePath}/bundle`;
    const responses = new Map<string, unknown>([
      [pointerPath, { releaseId: 'release-1', releaseNo: 1, version: 1, activatedAt: 'now' }],
      [releasePath, { schemaHash: 'published-hash' }],
      [bundlePath, { bundle: {
        bundleVersion: 1,
        irFormat: 'application-schema@0.1',
        ir: schema(publishedText),
        schemaHash: 'published-hash',
        compilerVersion: 'structural-0.1.0',
        diagnosticsDigest: 'diagnostics',
        diagnostics: [],
        capabilities: [],
        signature: 'fixture-signature',
      } }],
    ]);
    const requests: string[] = [];
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      requests.push(`${method} ${url}`);
      if (method !== 'GET' || !responses.has(url)) throw new Error(`Unexpected request: ${method} ${url}`);
      return jsonResponse({ code: 0, data: responses.get(url), message: 'ok', requestId: 'runtime-read' });
    }));
    const publishedReads = [pointerPath, releasePath, bundlePath].map((path) => `GET ${path}`);
    const publishedPath = workbenchPath(appKey, pageId);
    const navigate = (path: string) => {
      window.history.pushState({}, '', path);
      fireEvent(window, new PopStateEvent('popstate'));
    };

    window.history.replaceState({}, '', publishedPath);
    render(<App />);
    expect(await screen.findByText(publishedText)).toBeTruthy();
    expect(screen.queryByText(localText)).toBeNull();
    expect(requests).toEqual(publishedReads);
    expect(targetLookups()).toHaveLength(0);

    navigate(applicationRoutePath(appKey, pageId));
    expect(await screen.findByText(localText)).toBeTruthy();
    expect(screen.queryByText(publishedText)).toBeNull();
    expect(requests).toEqual(publishedReads);
    expect(targetLookups()).toEqual([[appKey]]);

    navigate(publishedPath);
    expect(await screen.findByText(publishedText)).toBeTruthy();
    expect(screen.queryByText(localText)).toBeNull();
    expect(requests).toEqual([...publishedReads, ...publishedReads]);
    expect(targetLookups()).toEqual([[appKey]]);

    navigate(appRootPath(appKey));
    expect(screen.getByRole('status').textContent).toContain(`应用 ${appKey} 已就绪`);
    expect(requests).toEqual([...publishedReads, ...publishedReads]);
    expect(targetLookups()).toEqual([[appKey]]);
  });

  it('shows a Pointer 404 without falling back to a same-key draft and loads the published snapshot on retry', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    const appKey = 'missing-pointer-probe';
    const appId = '55b42be4-1f81-4a32-99e7-41b8f3db8cc0';
    const localText = '不应出现在发布态的本地草稿';
    const publishedText = '重试后读到的已发布快照';
    const makeSchema = (value: string): ApplicationSchema => ({
      schemaVersion: '0.1.0',
      id: appKey,
      title: '发布读取异常验收',
      entryPageId: 'home',
      dependencies: { components: { 'ui.text': registry.components['ui.text'].version }, actions: {} },
      pages: [{
        id: 'home',
        title: '首页',
        state: [],
        children: [{ id: 'snapshot-text', component: 'ui.text', props: { value: { kind: 'literal', value } } }],
      }],
    });
    const directory = new ApplicationDirectory(localStorage, registry, purchaseManagementExample);
    directory.addApplication(makeSchema(localText));
    directory.setActive(purchaseManagementExample.id);
    expect(directory.activeAppId).not.toBe(appKey);
    expect(directory.getApplication(appKey)).toEqual(makeSchema(localText));
    new AppIdentityStore().remember({ appKey, appId });

    const lookup = vi.spyOn(ApplicationDirectory.prototype, 'getApplication');
    const targetLookups = () => lookup.mock.calls.filter(([key]) => key === appKey);
    const pointerPath = `/api/v1/apps/${appId}/pointer`;
    const releasePath = `/api/v1/apps/${appId}/releases/7`;
    const bundlePath = `${releasePath}/bundle`;
    const schemaHash = 'pointer-retry-schema-hash';
    const message = '当前应用没有已激活的发布版本';
    const requests: string[] = [];
    let pointerAvailable = false;
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const path = String(input);
      const method = init?.method ?? 'GET';
      requests.push(`${method} ${path}`);
      if (method !== 'GET') throw new Error(`Unexpected request: ${method} ${path}`);
      if (path === pointerPath && !pointerAvailable)
        return jsonResponse({ code: 'NOT_FOUND', data: null, message, requestId: 'missing-pointer' }, 404);
      const ok = (data: unknown) => jsonResponse({ code: 0, data, message: 'ok', requestId: 'retry-read' });
      if (path === pointerPath)
        return ok({ releaseId: 'release-7', releaseNo: 7, version: 3, activatedAt: '2026-01-01T00:00:00Z' });
      if (path === releasePath)
        return ok({ releaseId: 'release-7', releaseNo: 7, schemaHash });
      if (path === bundlePath)
        return ok({ bundle: {
          bundleVersion: 1,
          irFormat: 'application-schema@0.1',
          ir: makeSchema(publishedText),
          schemaHash,
          compilerVersion: 'structural-0.1.0',
          diagnosticsDigest: 'fixture-diagnostics',
          diagnostics: [],
          capabilities: [],
          signature: 'fixture-signature',
        } });
      throw new Error(`Unexpected request: ${method} ${path}`);
    }));

    window.history.replaceState({}, '', `/${appKey}/workbench`);
    render(<App />);
    const error = await screen.findByRole('alert');
    expect(within(error).getByRole('heading', { name: '无法打开已发布应用' })).toBeTruthy();
    expect(within(error).getByText(message)).toBeTruthy();
    expect(screen.queryByText(localText)).toBeNull();
    expect(screen.queryByText(publishedText)).toBeNull();
    expect(targetLookups()).toHaveLength(0);
    expect(requests).toEqual([`GET ${pointerPath}`]);

    pointerAvailable = true;
    fireEvent.click(within(error).getByRole('button', { name: '重试' }));
    expect(await screen.findByText(publishedText)).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByText(localText)).toBeNull();
    expect(targetLookups()).toHaveLength(0);
    expect(requests.slice(0, 2)).toEqual([`GET ${pointerPath}`, `GET ${pointerPath}`]);
    expect(requests.slice(2).sort()).toEqual([`GET ${releasePath}`, `GET ${bundlePath}`].sort());
  });

  it('shows the remote draft save action only when the server-draft flag is enabled', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '0');
    const disabled = render(<App />);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    expect(screen.queryByRole('menuitem', { name: '保存到服务端草稿' })).toBeNull();
    disabled.unmount();

    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    expect(await screen.findByRole('menuitem', { name: '保存到服务端草稿' })).toBeTruthy();
  });
  it('creates a UUID app, waits for explicit import, then saves only the latest remote draft with If-Match', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    vi.stubGlobal('crypto', {
      randomUUID: () => '123e4567-e89b-42d3-a456-426614174000',
      subtle: { digest: async () => new Uint8Array(32).buffer },
    });
    const appId = '123e4567-e89b-42d3-a456-426614174000';
    const calls: Array<{ url: string; method: string; headers: Headers; body: unknown }> = [];
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      const headers = new Headers(init?.headers);
      const body = typeof init?.body === 'string' ? JSON.parse(init.body) : null;
      calls.push({ url, method, headers, body });

      if (url.endsWith('/apps') && method === 'POST')
        return jsonResponse({ code: 0, data: { appId, appKey: purchaseManagementExample.id, title: purchaseManagementExample.title }, message: 'ok', requestId: 'create' }, 201);
      if (url.endsWith(`/apps/${appId}/draft`) && method === 'GET')
        return jsonResponse({ code: 'NOT_FOUND', data: null, message: 'not found', requestId: 'missing' }, 404);
      if (url.endsWith(`/apps/${appId}/draft/import`) && method === 'POST')
        return jsonResponse({ code: 0, data: { version: 1, documentHash: 'hash-1', resolution: 'created' }, message: 'ok', requestId: 'import' }, 201);
      if (url.endsWith(`/apps/${appId}/draft`) && method === 'PUT')
        return jsonResponse({ code: 0, data: { version: 2, documentHash: 'hash-2', updatedAt: 'now' }, message: 'ok', requestId: 'save' }, 200);
      throw new Error(`Unexpected request: ${method} ${url}`);
    }));

    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '保存到服务端草稿' }));

    await screen.findByRole('dialog', { name: '发现本地草稿' });
    expect(calls.map(({ method, url }) => `${method} ${url}`)).toEqual([
      'POST /api/v1/apps',
      `GET /api/v1/apps/${appId}/draft`,
    ]);
    expect(calls.some(({ url }) => /\/(revisions|releases|pointer)(\/|$)/i.test(url))).toBe(false);

    fireEvent.click(screen.getByRole('button', { name: '上传到服务端' }));
    await screen.findByText('服务端草稿已保存（版本 1）。');
    expect(calls.map(({ method, url }) => `${method} ${url}`)).toEqual([
      'POST /api/v1/apps',
      `GET /api/v1/apps/${appId}/draft`,
      `POST /api/v1/apps/${appId}/draft/import`,
    ]);
    const importCall = calls.find(({ method, url }) => method === 'POST' && url.endsWith('/draft/import'))!;
    expect(importCall.url).toBe(`/api/v1/apps/${appId}/draft/import`);
    expect(importCall.headers.has('idempotency-key')).toBe(true);
    expect(calls.some(({ method }) => method === 'PUT')).toBe(false);

    selectHeading();
    const heading = screen.getByRole('textbox', { name: '文本内容' });
    changeControl(heading, '最新服务端草稿');
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '保存到服务端草稿' }));

    await screen.findByText('服务端草稿已保存（版本 2）。')
    const putCall = calls.find(({ method, url }) => method === 'PUT' && url.endsWith('/draft'))!;
    expect(putCall.url).toBe(`/api/v1/apps/${appId}/draft`);
    expect(putCall.headers.get('if-match')).toBe('"v1"');
    expect(findNode((putCall.body as { schema: typeof exampleApplication }).schema.pages[0], 'purchase-heading')!.node.props.value)
      .toEqual({ kind: 'literal', value: '最新服务端草稿' });
    expect(calls.some(({ url }) => /\/(revisions|releases|pointer)(\/|$)/i.test(url))).toBe(false);
  });

  it('preserves local edits when an explicit remote draft save receives a version conflict', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    vi.stubGlobal('crypto', {
      randomUUID: () => '123e4567-e89b-42d3-a456-426614174000',
      subtle: { digest: async () => new Uint8Array(32).buffer },
    });
    const appId = '123e4567-e89b-42d3-a456-426614174000';
    const calls: Array<{ url: string; method: string; headers: Headers; body: unknown }> = [];
    localStorage.setItem('dimlu.workbench.app-identities.v1', JSON.stringify([
      { appKey: purchaseManagementExample.id, appId, title: purchaseManagementExample.title },
    ]));
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      const headers = new Headers(init?.headers);
      const body = typeof init?.body === 'string' ? JSON.parse(init.body) : null;
      calls.push({ url, method, headers, body });
      if (url.endsWith(`/apps/${appId}/draft`) && method === 'GET')
        return jsonResponse({ code: 0, data: { version: 1, documentHash: 'hash-1', updatedAt: 'now', schema: purchaseManagementExample }, message: 'ok', requestId: 'load' });
      if (url.endsWith(`/apps/${appId}/draft`) && method === 'PUT')
        return jsonResponse({ code: 'REVISION_CONFLICT', data: { currentVersion: 3, serverVersion: 4, serverHash: 'srv-hash', localHash: 'local-hash' }, message: 'conflict', requestId: 'conflict' }, 409);
      throw new Error(`Unexpected request: ${method} ${url}`);
    }));

    render(<App />);
    await waitFor(() => expect(calls.some(({ method, url }) => method === 'GET' && url.endsWith('/draft'))).toBe(true));
    selectHeading();
    const heading = screen.getByRole('textbox', { name: '文本内容' });
    changeControl(heading, '冲突后仍保留的本地编辑');
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '保存到服务端草稿' }));

    const conflictDialog = await screen.findByRole('dialog', { name: '草稿版本冲突' });
    expect(within(conflictDialog).getByText('4')).toBeTruthy();
    expect(within(conflictDialog).getByText('srv-hash')).toBeTruthy();
    expect(within(conflictDialog).getByText('local-hash')).toBeTruthy();
    expect(within(screen.getByLabelText('页面编辑画布')).getByText('冲突后仍保留的本地编辑')).toBeTruthy();
    const putCalls = calls.filter(({ method }) => method === 'PUT');
    expect(putCalls).toHaveLength(1);
    expect(putCalls[0].url).toBe(`/api/v1/apps/${appId}/draft`);
    expect(putCalls[0].headers.get('if-match')).toBe('"v1"');
    expect(findNode((putCalls[0].body as { schema: typeof purchaseManagementExample }).schema.pages[0], 'purchase-heading')!.node.props.value)
      .toEqual({ kind: 'literal', value: '冲突后仍保留的本地编辑' });
    expect(calls.some(({ url }) => /\/(revisions|releases|pointer)(\/|$)/i.test(url))).toBe(false);
  });

  it('clears the stale publish error after confirming the first local draft upload', async () => {
    vi.stubEnv('VITE_DIMLU_SERVER_DRAFT', '1');
    vi.stubGlobal('crypto', {
      randomUUID: () => '123e4567-e89b-42d3-a456-426614174000',
      subtle: { digest: async () => new Uint8Array(32).buffer },
    });
    const appId = '123e4567-e89b-42d3-a456-426614174000';
    const calls: Array<{ url: string; method: string }> = [];
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({ url, method });
      if (url.endsWith('/apps') && method === 'POST')
        return jsonResponse({ code: 0, data: { appId, appKey: purchaseManagementExample.id, title: purchaseManagementExample.title }, message: 'ok', requestId: 'create' }, 201);
      if (url.endsWith(`/apps/${appId}/draft`) && method === 'GET')
        return jsonResponse({ code: 'NOT_FOUND', data: null, message: 'not found', requestId: 'missing' }, 404);
      if (url.endsWith(`/apps/${appId}/draft/import`) && method === 'POST')
        return jsonResponse({ code: 0, data: { version: 1, documentHash: 'hash-1', resolution: 'created' }, message: 'ok', requestId: 'import' }, 201);
      throw new Error(`Unexpected request: ${method} ${url}`);
    }));

    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: '采购申请管理，当前应用菜单' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '发布应用' }));
    const dialog = await screen.findByRole('dialog', { name: '发现本地草稿' });
    expect(await screen.findByText(/服务端草稿尚未导入/)).toBeTruthy();

    fireEvent.click(within(dialog).getByRole('button', { name: '上传到服务端' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '发现本地草稿' })).toBeNull());
    expect(screen.queryByText(/服务端草稿尚未导入/)).toBeNull();
    expect(calls.some(({ url }) => /\/(revisions|releases|pointer)(\/|$)/i.test(url))).toBe(false);
  });

  it('flushes committed work immediately with Ctrl/Cmd+S but keeps Schema drafts separate', () => {
    seedLegacyProject();
    const original = localStorage.getItem(PROJECT_STORAGE_KEY)!;
    render(<App saveDelayMs={60_000} />);
    const shortcut = (target: Element, init: KeyboardEventInit = { ctrlKey: true }) => {
      const event = new KeyboardEvent('keydown', {
        key: 's',
        bubbles: true,
        cancelable: true,
        ...init,
      });
      fireEvent(target, event);
      return event.defaultPrevented;
    };
    const heading = screen.getByRole('textbox', { name: '文本内容' });
    changeControl(heading, '快捷保存的项目');
    heading.focus();
    expect(shortcut(heading)).toBe(false);
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(original);

    const schemaTab = screen.getByRole('tab', { name: 'Schema' });
    fireEvent.click(schemaTab);
    const json = screen.getByLabelText('应用定义 · JSON');
    changeControl(json, '{"unapplied":true}');
    expect(screen.getByRole('img', { name: '1 项未应用草稿' })).toBeTruthy();
    json.focus();
    expect(shortcut(json, { metaKey: true })).toBe(false);
    schemaTab.focus();
    fireEvent.compositionStart(schemaTab);
    expect(shortcut(schemaTab)).toBe(false);
    fireEvent.compositionEnd(schemaTab);
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(original);

    const canvas = screen.getByLabelText('页面编辑画布');
    canvas.focus();
    expect(shortcut(canvas, { metaKey: true })).toBe(true);
    const saved = localStorage.getItem(PROJECT_STORAGE_KEY)!;
    expect(savedHeading(saved)).toEqual({ kind: 'literal', value: '快捷保存的项目' });
    expect(saved).not.toContain('unapplied');
    expect(screen.getByLabelText('本地保存状态').textContent).toBe('已保存');
    expect(screen.getByRole('img', { name: '1 项未应用草稿' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '放弃草稿' }));
    expect(screen.queryByRole('img', { name: '1 项未应用草稿' })).toBeNull();

    const preview = screen.getByRole('button', { name: '预览模式' });
    fireEvent.click(preview);
    preview.focus();
    expect(shortcut(preview)).toBe(false);
  });

  it('persists committed edits/Undo on pagehide and rebuilds in edit mode without preview values or history', async () => {
    seedLegacyProject();
    const view = render(
      <StrictMode>
        <App saveDelayMs={10} />
      </StrictMode>,
    );
    const title = screen.getByRole('textbox', { name: '文本内容' });
    fireEvent.focus(title);
    changeControl(title, '本地项目');
    fireEvent.blur(title);
    fireEvent.focus(title);
    changeControl(title, '待撤销');
    fireEvent.blur(title);
    fireEvent.click(undoButton());
    fireEvent.click(screen.getByRole('button', { name: '预览模式' }));
    changeControl(screen.getByRole('textbox', { name: '申请名称' }), '运行时输入不保存');
    fireEvent.click(screen.getByRole('button', { name: '选中 文本输入 purchase-name' }));
    fireEvent(window, new Event('pagehide'));
    expect(screen.getByLabelText('本地保存状态').textContent).toBe('已保存');
    view.unmount();
    render(<App saveDelayMs={10} />);
    expect(screen.getByRole('button', { name: '编辑模式' }).getAttribute('aria-pressed')).toBe(
      'true',
    );
    expect(within(screen.getByLabelText('页面编辑画布')).getByText('本地项目')).toBeTruthy();
    expect((screen.getByRole('textbox', { name: '申请名称' }) as HTMLInputElement).value).toBe('');
    expect((undoButton() as HTMLButtonElement).disabled).toBe(true);
    expect(
      screen
        .getByRole('button', { name: '选中 文本输入 purchase-name' })
        .getAttribute('aria-pressed'),
    ).toBe('true');
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).not.toContain('运行时输入不保存');
  });
  it('restores a query page without entering preview or executing onEnter', () => {
    localStorage.setItem(
      PROJECT_STORAGE_KEY,
      JSON.stringify({
        storageVersion: 1,
        savedAt: 'old',
        schema: serverRecordsExample,
        selection: { pageId: 'records', nodeId: null },
      }),
    );
    localStorage.setItem('dimlu.workbench.layout.v1', 'null');
    const query = vi.spyOn(registry.transports!['demo.recordsQuery'], 'execute');
    render(<App />);
    expect(within(screen.getByLabelText('页面编辑画布')).getByText('服务端记录管理')).toBeTruthy();
    expect(screen.getByRole('button', { name: '编辑模式' }).getAttribute('aria-pressed')).toBe(
      'true',
    );
    expect(query).not.toHaveBeenCalled();
  });
  it('preserves bad raw storage through selection/layout/unmount and requires Dialog confirmation to replace', async () => {
    const raw = '{"storageVersion":88,"schema":"future"}  ';
    localStorage.setItem(PROJECT_STORAGE_KEY, raw);
    const view = render(<App saveDelayMs={1} />);
    expect(screen.getByRole('alert').textContent).toContain('本地副本已保护');
    selectHeading();
    changeControl(screen.getByRole('textbox', { name: '文本内容' }), '覆盖前内存');
    fireEvent.click(screen.getByRole('button', { name: '选中 文本输入 purchase-applicant' }));
    fireEvent.click(screen.getByRole('button', { name: '收起左侧面板' }));
    fireEvent(window, new Event('pagehide'));
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(raw);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(screen.getByRole('menuitem', { name: '用当前项目替换本地副本…' }));
    expect(await screen.findByRole('dialog', { name: '替换受保护的本地副本？' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '取消' }));
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(raw);
    view.unmount();
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(raw);
    render(<App saveDelayMs={1} />);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(screen.getByRole('menuitem', { name: '用当前项目替换本地副本…' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认替换' }));
    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: '替换受保护的本地副本？' })).toBeNull(),
    );
    expect(JSON.parse(localStorage.getItem(PROJECT_STORAGE_KEY)!).storageVersion).toBe(1);
    expect(screen.getByLabelText('本地保存状态').textContent).toBe('已保存');
  });
  it('requires explicit reset and rebuilds the document/session', async () => {
    seedLegacyProject();
    render(<App />);
    changeControl(screen.getByRole('textbox', { name: '文本内容' }), '已修改项目');
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(screen.getByRole('menuitem', { name: '重置项目…' }));
    expect(await screen.findByRole('dialog', { name: '重置本地项目？' })).toBeTruthy();
    expect(within(screen.getByLabelText('页面编辑画布')).getByText('已修改项目')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '确认重置' }));
    expect(within(screen.getByLabelText('页面编辑画布')).queryByText('已修改项目')).toBeNull();
    expect((undoButton() as HTMLButtonElement).disabled).toBe(true);
    expect(JSON.parse(localStorage.getItem(PROJECT_STORAGE_KEY)!).schema).toMatchObject({
      id: exampleApplication.id,
      title: exampleApplication.title,
      entryPageId: 'home',
      pages: [{ id: 'home', children: [] }],
    });
  });
  it('keeps write failures visible, preserves current memory and retries the latest committed Schema', async () => {
    let saved: string | null = null,
      fail = true;
    const storage = {
      getItem: () => saved,
      setItem: vi.fn((_key: string, value: string) => {
        if (fail) throw new DOMException('没有存储权限', 'SecurityError');
        saved = value;
      }),
    };
    render(<App projectStorage={storage} saveDelayMs={1} />);
    await waitFor(() => expect(screen.getByLabelText('本地保存状态').textContent).toBe('保存失败'));
    selectHeading();
    changeControl(screen.getByRole('textbox', { name: '文本内容' }), '失败后的最新定义');
    fireEvent(window, new Event('pagehide'));
    expect(
      within(screen.getByLabelText('页面编辑画布')).getByText('失败后的最新定义'),
    ).toBeTruthy();
    expect(screen.getByRole('alert').textContent).toContain('当前修改仍保留在内存');
    expect(saved).toBeNull();
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(screen.getByRole('menuitem', { name: '重试保存当前项目' }));
    expect(screen.getByLabelText('本地保存状态').textContent).toBe('已保存');
    expect(savedHeading(saved!)).toEqual({ kind: 'literal', value: '失败后的最新定义' });
  }, 15000);
  it('exports protected raw text without altering it and leaves an unapplied Schema draft out of recovery', async () => {
    const raw = '  {broken  ';
    localStorage.setItem(PROJECT_STORAGE_KEY, raw);
    const objectUrl = vi.fn((_blob: Blob) => 'blob:recovery');
    vi.stubGlobal(
      'URL',
      class extends URL {
        static createObjectURL = objectUrl;
        static revokeObjectURL = vi.fn();
      },
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    const first = render(<App />);
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    fireEvent.click(screen.getByRole('menuitem', { name: '导出恢复原文' }));
    expect(objectUrl).toHaveBeenCalledTimes(1);
    expect(click).toHaveBeenCalledTimes(1);
    const blob = objectUrl.mock.calls[0][0] as Blob;
    const exported = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result);
      reader.onerror = reject;
      reader.readAsText(blob);
    });
    expect(exported).toBe(raw);
    expect(localStorage.getItem(PROJECT_STORAGE_KEY)).toBe(raw);
    first.unmount();
    localStorage.clear();
    localStorage.setItem(
      PROJECT_STORAGE_KEY,
      JSON.stringify({ storageVersion: 1, schema: exampleApplication }),
    );
    const next = render(<App />);
    fireEvent.click(screen.getByRole('tab', { name: 'Schema' }));
    changeControl(screen.getByLabelText('应用定义 · JSON'), '{"unapplied":true}');
    fireEvent(window, new Event('pagehide'));
    next.unmount();
    render(<App />);
    expect(within(screen.getByLabelText('页面编辑画布')).getByText('创建采购申请')).toBeTruthy();
    fireEvent.click(screen.getByRole('tab', { name: 'Schema' }));
    expect((screen.getByLabelText('应用定义 · JSON') as HTMLTextAreaElement).value).not.toContain(
      'unapplied',
    );
    // Let the resource revocation use the same mocked browser URL object that created it.
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }, 15000);
});
