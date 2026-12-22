import { fileURLToPath, URL } from 'node:url';
import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const apiProxyTarget = process.env.VITE_API_PROXY_TARGET || env.VITE_API_PROXY_TARGET || 'http://127.0.0.1:8080';
  const rawPort = Number(process.env.VITE_PORT || env.VITE_PORT || 5173);
  const port = Number.isFinite(rawPort) && rawPort > 0 ? rawPort : 5173;

  return {
    plugins: [vue(), tailwindcss()],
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
