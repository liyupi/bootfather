# BootFather 前端离线静态演示层（MSW v2 + Zero Production Residue）

本目录基于 **MSW（Mock Service Worker）** 在浏览器 Service Worker 网络层拦截 `/api/v1/*` 请求，实现**零后端、零业务代码侵入、支持 SSE 流式输出模拟**的前端独立开发与静态演示能力。

## 为什么采用 MSW 而不是传统 Mock.js

1. **零业务代码侵入**：应用层 Axios、原生 Fetch、路由守卫与状态管理代码一行不改，杜绝业务文件里散落 `if (isMock)` 分支；
2. **原生支持 AI SSE 流式响应**：通过标准 Web `ReadableStream` 返回 `text/event-stream`，完整复现大模型逐字打字机、推理思考过程与 PII 自动脱敏效果；
3. **生产包 0 字节残留**：仅当显式传入 `VITE_STATIC_DEMO=true` 时才通过动态 `import()` 激活，常规 `pnpm build` 不会把任何仿真代码或 `mockServiceWorker.js` 打进生产产物 `dist/`。

## 常用命令

```bash
# 1. 免启动 Java/MySQL/Redis，1 秒启动带完整仿真数据的本地前端开发
pnpm dev:demo

# 2. 打包零后端纯静态交互演示包（可直接部署至 Nginx / EdgeOne Pages / Cloudflare Pages）
pnpm build:demo

# 3. 打包子路径静态演示包（例如托管在 /t/demo/ 下）
VITE_BASE_PATH=/t/demo/ pnpm build:demo

# 4. 常规生产构建（0 字节 Mock 残留，无 mockServiceWorker.js）
pnpm build
```
