import { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import { ArrowLeft } from 'lucide-react';
import type { ApplicationPlan } from '../packages/runtime/engine';
import { compileApplication, PageRuntime as Runtime } from '../packages/runtime/engine';
import { RuntimeRenderer } from '../packages/react-runtime/Renderer';
import { CodePageCanvas } from './code/CodePage';
import { materials, registry } from './materials';
import { MaterialEffects } from './materials/feedback';
import { Button, TipProvider } from './ui/primitives';
import {
  applicationRoutePath,
  resolveApplicationRoute,
  type ApplicationRoute,
} from '../packages/runtime/router';
import { editorPagePath, workbenchPath } from './router/path';
import { resolveRoute } from './router';
import type { BundleLoader } from './api/release';
import './application-runtime.css';

/** workbench 运行态从 canonical `/:appId/workbench/:pageId` 读页；本地预览仍用旧 router。 */
export interface RuntimeRouteBase {
  kind: 'workbench';
  appId: string;
}

function readRoute(
  plan: ApplicationPlan,
  previewPageId?: string,
  routeBase?: RuntimeRouteBase,
): ApplicationRoute {
  if (previewPageId !== undefined) {
    const pageId = new URLSearchParams(window.location.search).get('page') || previewPageId;
    return plan.pages.has(pageId)
      ? { kind: 'page', appId: plan.schema.id, pageId }
      : { kind: 'invalid', reason: 'unknown-page' };
  }
  if (routeBase) {
    const match = resolveRoute(window.location);
    if (match.id === 'error.notFound') return { kind: 'invalid', reason: 'malformed' };
    const appId = match.params['appId'];
    if (appId && appId !== routeBase.appId) return { kind: 'invalid', reason: 'unknown-application' };
    const pageId = match.params['pageId'] ?? plan.schema.entryPageId;
    return plan.pages.has(pageId)
      ? { kind: 'page', appId: routeBase.appId, pageId }
      : { kind: 'invalid', reason: 'unknown-page' };
  }
  return resolveApplicationRoute(window.location, plan);
}

function RuntimePage({
  plan,
  pageId,
  onNavigate,
}: {
  plan: ApplicationPlan;
  pageId: string;
  onNavigate: (pageId: string, replace: boolean) => void;
}) {
  const [runtime, setRuntime] = useState(() => new Runtime(plan, pageId));
  if (runtime.plan !== plan) setRuntime(new Runtime(plan, pageId));
  const navigateRef = useRef(onNavigate);
  navigateRef.current = onNavigate;
  useEffect(() => {
    if (runtime.disposed) {
      setRuntime(new Runtime(plan, pageId));
      return;
    }
    const unsubscribe = runtime.subscribeEffects((effect) => {
      if (effect.type === 'app.navigate' && typeof effect.data.pageId === 'string')
        navigateRef.current(effect.data.pageId, effect.data.replace === true);
    });
    let lifecycle: 'pending' | 'entered' | 'cancelled' = 'pending';
    // 等通知视口订阅完成。StrictMode 的首次清理也会在进入动作前取消这次启动。
    queueMicrotask(() => {
      if (lifecycle !== 'pending') return;
      lifecycle = 'entered';
      void runtime.enter();
    });
    return () => {
      unsubscribe();
      // 离开动作需要运行时仍可用。没有离开动作时立即销毁，以保留焦点间隙行为。
      if (lifecycle === 'entered' && runtime.willRunLeaveActions())
        void runtime.leave().finally(() => runtime.dispose());
      else runtime.dispose();
      lifecycle = 'cancelled';
    };
  }, [runtime, plan, pageId]);
  const page = runtime.page.schema;
  return (
    <TipProvider key={runtime.instanceId} delay={350}>
      <MaterialEffects runtime={runtime} />
      <RuntimeRenderer runtime={runtime} materials={materials}>
        {page.code?.enabled ? (
          <CodePageCanvas code={page.code} runtime={runtime} mode="preview" />
        ) : undefined}
      </RuntimeRenderer>
    </TipProvider>
  );
}

export function ApplicationRuntimeHost({
  plan,
  onEditApplication,
  previewPageId,
  routeBase,
}: {
  plan: ApplicationPlan;
  onEditApplication?: (appId: string, pageId: string) => void;
  previewPageId?: string;
  routeBase?: RuntimeRouteBase;
}) {
  const isMobilePreview = previewPageId !== undefined;
  const [, updateRoute] = useReducer((revision: number) => revision + 1, 0);
  const route = readRoute(plan, previewPageId, routeBase);
  useEffect(() => {
    window.addEventListener('popstate', updateRoute);
    return () => window.removeEventListener('popstate', updateRoute);
  }, []);
  const navigate = useCallback(
    (pageId: string, replace = false) => {
      if (!plan.pages.has(pageId)) return;
      const method = replace ? 'replaceState' : 'pushState';
      let path = routeBase
        ? workbenchPath(routeBase.appId, pageId)
        : applicationRoutePath(plan.schema.id, pageId);
      if (isMobilePreview) {
        const url = new URL(window.location.href);
        url.searchParams.set('page', pageId);
        path = `${url.pathname}${url.search}${url.hash}`;
      }
      window.history[method]({}, '', path);
      updateRoute();
    },
    [plan, isMobilePreview, routeBase],
  );
  if (route.kind !== 'page')
    return (
      <main className="application-runtime-error" role="alert">
        <h1>无法打开应用页面</h1>
        <p>
          {route.kind === 'outside'
            ? '当前地址不是应用运行页面。'
            : route.reason === 'unknown-application'
              ? '应用不存在或当前尚未加载该应用。'
              : route.reason === 'unknown-page'
                ? '页面不存在或已被删除。'
                : '应用页面地址格式无效。'}
        </p>
        {isMobilePreview ? (
          <Button onClick={() => navigate(previewPageId, true)}>返回预览起始页</Button>
        ) : (
          <Button onClick={() => window.location.assign('/editor')}>返回搭建工作台</Button>
        )}
      </main>
    );
  const title = plan.schema.title;
  const pages = plan.schema.pages;
  return (
    <main className="application-runtime">
      <header className="application-runtime-header">
        <strong>{title}</strong>
        <label>
          <span className="sr-only">切换应用页面</span>
          <select value={route.pageId} onChange={(event) => navigate(event.target.value)}>
            {pages.map((page) => (
              <option key={page.id} value={page.id}>
                {page.title}
              </option>
            ))}
          </select>
        </label>
        {!isMobilePreview && (
          <Button
            variant="ghost"
            onClick={() =>
              onEditApplication
                ? onEditApplication(plan.schema.id, route.pageId)
                : window.location.assign('/editor')
            }
          >
            <ArrowLeft size={15} />
            编辑应用
          </Button>
        )}
      </header>
      <section className="application-runtime-page" key={`${route.appId}/${route.pageId}`}>
        <RuntimePage plan={plan} pageId={route.pageId} onNavigate={navigate} />
      </section>
    </main>
  );
}

type PublishedState =
  | { status: 'loading' }
  | { status: 'ready'; plan: ApplicationPlan }
  | { status: 'error'; reason: string };

/**
 * workbench 数据源入口：Pointer → Release → bundle（§6.4）。
 * bundle.ir 就是 ApplicationSchema，compileApplication 后交给同一个运行时渲染器，
 * 不复制渲染逻辑，也不提供版本回放路径。
 */
export function PublishedRuntimeHost({
  appId,
  loader,
  onEditApplication,
}: {
  appId: string;
  loader: BundleLoader;
  onEditApplication?: (appId: string, pageId: string) => void;
}) {
  const [state, setState] = useState<PublishedState>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setState({ status: 'loading' });
    void loader(appId)
      .then((published) => {
        if (cancelled) return;
        try {
          const plan = compileApplication(published.bundle.ir, registry);
          setState({ status: 'ready', plan });
        } catch (error) {
          setState({
            status: 'error',
            reason: error instanceof Error ? error.message : '已发布版本内容无法解析',
          });
        }
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        setState({
          status: 'error',
          reason: error instanceof Error ? error.message : '读取已发布版本失败',
        });
      });
    return () => {
      cancelled = true;
    };
  }, [appId, loader, attempt]);

  const routeBase: RuntimeRouteBase = { kind: 'workbench', appId };
  if (state.status === 'loading')
    return (
      <main className="application-runtime" role="status" aria-busy="true">
        <p>正在读取已发布版本…</p>
      </main>
    );
  if (state.status === 'error')
    return (
      <main className="application-runtime-error" role="alert">
        <h1>无法打开已发布应用</h1>
        <p>{state.reason}</p>
        <Button onClick={() => setAttempt((value) => value + 1)}>重试</Button>
        <Button variant="ghost" onClick={() => window.location.assign(editorPagePath(appId, 'home'))}>
          返回编辑
        </Button>
      </main>
    );
  return (
    <ApplicationRuntimeHost
      plan={state.plan}
      routeBase={routeBase}
      onEditApplication={
        onEditApplication ??
        ((id, pageId) => window.location.assign(editorPagePath(id, pageId)))
      }
    />
  );
}
