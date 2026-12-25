import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, URL } from 'node:url';
import { defineConfig, loadEnv, type Plugin } from 'vite';
import vue from '@vitejs/plugin-vue';
import tailwindcss from '@tailwindcss/vite';

/**
 * 零生产残留 MSW Service Worker 挂载插件：
 * 仅当显式开启 `VITE_STATIC_DEMO=true` 时才在开发服务器提供或向 `dist/` 输出 `mockServiceWorker.js`；
 * 常规生产构建（`pnpm build`）下 0 字节、0 文件残留。
 */
function staticDemoServiceWorkerPlugin(enabled: boolean, basePath: string): Plugin {
  const swSource = fileURLToPath(new URL('./src/mocks/mockServiceWorker.js', import.meta.url));
  const normalizedBase = basePath.replace(/\/+$/, '/');
  let outDirAbs = fileURLToPath(new URL('./dist', import.meta.url));

  return {
    name: 'bootfather-static-demo-sw',
    configResolved(config) {
      outDirAbs = path.resolve(config.root, config.build.outDir);
    },
    configureServer(server) {
      if (!enabled) return;
      server.middlewares.use((req, res, next) => {
        const reqPath = (req.url || '').split('?')[0];
        if (reqPath === `${normalizedBase}mockServiceWorker.js` || reqPath === '/mockServiceWorker.js') {
          if (fs.existsSync(swSource)) {
            res.statusCode = 200;
            res.setHeader('Content-Type', 'application/javascript; charset=utf-8');
            res.setHeader('Cache-Control', 'no-cache');
            res.end(fs.readFileSync(swSource));
            return;
          }
        }
        next();
      });
    },
    closeBundle() {
      if (!enabled || !fs.existsSync(swSource) || !fs.existsSync(outDirAbs)) return;
      fs.copyFileSync(swSource, path.join(outDirAbs, 'mockServiceWorker.js'));
    },
  };
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const apiProxyTarget = process.env.VITE_API_PROXY_TARGET || env.VITE_API_PROXY_TARGET || 'http://127.0.0.1:8080';
  const rawPort = Number(process.env.VITE_PORT || env.VITE_PORT || 5173);
  const port = Number.isFinite(rawPort) && rawPort > 0 ? rawPort : 5173;
  const base = process.env.VITE_BASE_PATH || env.VITE_BASE_PATH || '/';
  const staticDemo = (process.env.VITE_STATIC_DEMO || env.VITE_STATIC_DEMO) === 'true';

  return {
    base,
    plugins: [vue(), tailwindcss(), staticDemoServiceWorkerPlugin(staticDemo, base)],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    server: {
      port,
      proxy: {
        '/api': {
          target: apiProxyTarget,
          changeOrigin: true,
        },
        '/actuator': {
          target: apiProxyTarget,
          changeOrigin: true,
        },
        '/scalar': {
          target: apiProxyTarget,
          // 本地开发保留原始 Host (127.0.0.1:5173)，避免 springdoc Scalar 渲染跨端口的 /v3/api-docs URL
          changeOrigin: Boolean(process.env.VITE_API_PROXY_TARGET || env.VITE_API_PROXY_TARGET),
        },
        '/v3': {
          target: apiProxyTarget,
          changeOrigin: Boolean(process.env.VITE_API_PROXY_TARGET || env.VITE_API_PROXY_TARGET),
        },
      },
    },
  };
});
