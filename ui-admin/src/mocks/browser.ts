import { setupWorker } from 'msw/browser';
import { createCoreHandlers } from './handlers';
import { resetDemoState } from './state';

/**
 * 启动 MSW v2 浏览器网络层静态演示拦截器。
 *
 * 仅在显式开启 `VITE_STATIC_DEMO=true` 时经由 `src/main.ts` 动态导入激活；
 * 常规生产构建（`pnpm build`）下该文件与整个 `msw` 依赖会被 Vite Tree-shaking 彻底剥离（0 字节残留）。
 */
export async function startStaticDemoMock(): Promise<void> {
  if (typeof window === 'undefined' || !('serviceWorker' in navigator)) {
    return;
  }

  const baseUrl = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '/');
  const worker = setupWorker(...createCoreHandlers());

  await worker.start({
    serviceWorker: {
      url: `${baseUrl}mockServiceWorker.js`,
      options: {
        scope: baseUrl,
      },
    },
    onUnhandledFrame: 'bypass',
    quiet: true,
  });
}

export { resetDemoState };
