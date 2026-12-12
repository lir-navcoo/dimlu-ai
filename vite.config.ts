import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath } from 'node:url';
import { monacoPurifyResolver } from './scripts/monaco-purify.ts';

const createMonacoPurifyResolver = () => monacoPurifyResolver(fileURLToPath(new URL('.', import.meta.url)));

const proxyEnabled = process.env.DIMLU_DEV_API_PROXY === '1';
const proxyTarget = process.env.DIMLU_DEV_API_TARGET;
if (proxyEnabled) {
  const target = proxyTarget ? new URL(proxyTarget) : null;
  if (!target || target.protocol !== 'http:' || target.hostname !== '127.0.0.1' || !target.port || target.port === '8080')
    throw new Error('启用 API dev proxy 时必须设置 DIMLU_DEV_API_TARGET=http://127.0.0.1:<隔离端口>，且不可使用 8080');
}

export default defineConfig({
  plugins: [createMonacoPurifyResolver(), react(), tailwindcss()],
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
