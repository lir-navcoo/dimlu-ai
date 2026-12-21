import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath } from 'node:url';
import { monacoPurifyResolver } from './scripts/monaco-purify.ts';
import { flowSchemaSync } from './scripts/vite-plugin-flow-schema.ts';

const createMonacoPurifyResolver = () => monacoPurifyResolver(fileURLToPath(new URL('.', import.meta.url)));

const proxyEnabled = process.env.DIMLU_DEV_API_PROXY === '1';
const proxyTarget = process.env.DIMLU_DEV_API_TARGET;
if (proxyEnabled) {
  const target = proxyTarget ? new URL(proxyTarget) : null;
  if (!target || target.protocol !== 'http:' || target.hostname !== '127.0.0.1' || !target.port || target.port === '8080')
    throw new Error('启用 API dev proxy 时必须设置 DIMLU_DEV_API_TARGET=http://127.0.0.1:<隔离端口>，且不可使用 8080');
}

export default defineConfig({
  plugins: [flowSchemaSync(), createMonacoPurifyResolver(), react(), tailwindcss()],
  optimizeDeps: { rolldownOptions: { plugins: [createMonacoPurifyResolver()] } },
  worker: { plugins: () => [createMonacoPurifyResolver()] },
  ...(proxyEnabled
    ? { server: { proxy: { '/api/v1': { target: proxyTarget, changeOrigin: false } } } }
    : {}),
  build: {
    rolldownOptions: {
      input: {
        main: fileURLToPath(new URL('./index.html', import.meta.url)),
        runtime: fileURLToPath(new URL('./canvas-runtime.html', import.meta.url)),
      },
      output: {
        // 流程图编辑器独立 chunk（AC-OR-22）：src/flow-editor + @xyflow/react 一个 chunk，
        // 预算 ≤250KB(gz) 由 scripts/check-flow-editor-budget.mjs 在 build 链断言；
        // 不进运行时首屏 180KB(gz) 预算，工作台渲染链零感知。
        advancedChunks: {
          // F-02 修复（全局评审）：不递归吸纳依赖，避免 main 已在用的共享模块
          // （@base-ui/ajv/src/ui/CodeEditor/flow-types）被吸进 flow-editor chunk，
          // 导致入口静态 import 该 chunk、懒加载失效。设 false 后 flow-editor 独立 chunk
          // 从 175KB→46.6KB、首屏 572.9→494KB，两个入口块不再静态引用重 chunk。
          // 独立预算门禁（check-flow-editor/admin-console-budget）仍守住；180KB 口径另行裁决。
          includeDependenciesRecursively: false,
          groups: [
            {
              name: 'flow-editor',
              test: /src[\\/]flow-editor[\\/]|node_modules[\\/]@xyflow[\\/]/,
            },
            // C6 数据后台独立 chunk（P4-SPEC-CONSOLE §7.2 / AC-CN-02）：
            // src/admin-console 一个 chunk，预算 ≤250KB(gz) 由
            // scripts/check-admin-console-budget.mjs 在 build 链断言；
            // 不进运行时首屏 180KB(gz) 预算，编辑器 shell 零感知。
            {
              name: 'admin-console',
              test: /src[\\/]admin-console[\\/]/,
            },
          ],
        },
      },
    },
  },
  test: {
    environment: 'jsdom',
    // vmThreads: the default forks pool fails module resolution in this
    // environment ("Vitest failed to find the runner" from setup files);
    // vmThreads loads worker modules through the same runner as the CLI.
    pool: 'vmThreads',
    // Workbench interaction suites are CPU-heavy; bound concurrency to avoid timer starvation.
    maxWorkers: 4,
    // Heavy App-render suites take 6-8s when dev servers and MCP hosts share the machine;
    // keep the default above 5s so CPU contention does not flip them into false failures.
    testTimeout: 15000,
    setupFiles: ['tests/setup.ts'],
    include: ['tests/**/*.test.{ts,tsx}'],
  },
});
