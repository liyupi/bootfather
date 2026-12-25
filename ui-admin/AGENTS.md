# ui-admin/AGENTS.md — Vue 3.5+ 管理后台前端局域铁律

> 本文件遵循 DeepSeek Harness 模块局域守则模式，适用于对 `ui-admin/` 的一切页面开发、组件重构、文案补充与样式调整。

## 1. 强制 Vue 3.5+ `<script setup lang="ts">`（严禁 Options API）

- 全仓 100% `.vue` 单文件组件（当前 41/41）**必须使用 `<script setup lang="ts">`**（平滑面向 Vue 3.6 Vapor Mode）。
- **严禁出现** Options API（`export default { data() {}, methods: {} }`）、无类型 `<script>` 或 `any` 滥用。
- 所有请求入参与响应模型必须在 `src/types/*.ts` 中定义严格 TypeScript 接口，与后端 OpenAPI 3.1 契约一致。

## 2. 品牌配置集中化铁律（`BRAND_CONFIG`）

- 品牌名称、副标题、官网链接、规格版本与版权信息**统一从 `src/config/brand.ts` 的 `BRAND_CONFIG` 读取**。
- 严禁在页面模板、标题、页脚或登录页中散落硬编码品牌名或写死外部 URL，确保企业客户仅改环境变量 `VITE_BRAND_*` 或单个文件即可完成白标替换。

## 3. 细粒度权限与统一 HTTP 拦截铁律

- **按钮级 RBAC**：所有写操作、敏感管理、导出与插件运维按钮必须绑定自定义指令 `v-permission`（实现于 `src/directives/permission.ts`），支持单权限码字符串或权限码数组（例如 `v-permission="'iam:user:write'"`）。
- **统一请求客户端**：所有接口调用必须归口在 `src/api/*.ts` 并使用 `src/utils/http.ts` 导出的 `http`（自动附加 `Authorization: Bearer`、`X-Tenant-Id`，统一解包 `ApiResponse<T>` / `code === '0'`，处理 401 踢出与二进制 `download()`）。严禁在视图组件中直接 `axios.create(...)` 或手写裸 `fetch` 绕过租户/鉴权头（SSE 流式请求须复用 `getStoredToken()` 与 `getStoredTenantId()`）。
- **防开放重定向**：任何登录回跳路径必须经过 `src/router/index.ts` 的 `sanitizeRedirectPath()` 清洗，禁止跳向外部域。

## 4. 100% 中英双语 `i18n` 键对齐铁律

- `src/i18n/locales/zh-CN.ts` 与 `src/i18n/locales/en-US.ts` 的全部叶子键集合**必须 100% 精确一致**（当前 2015 项，零缺失、零孤立键，由 `../scripts/verify-all.sh` 自动强制校验）。
- 严禁在 `.vue` 模板中硬编码可见中文或英文 UI 文本，新增任何字段、按钮、弹窗提示或路由 `meta.titleKey` 时，必须同时在 `zh-CN.ts` 和 `en-US.ts` 中成对补齐。

## 5. XSS 安全 Markdown 渲染铁律

- 所有 AI 模型输出、知识库切片预览、ChatBI 解释说明等 Markdown 内容，**必须通过 `src/utils/markdown.ts` 的 `renderSafeMarkdown()` 渲染**（内置原始 HTML 标签转义 + `http/https/mailto` URL 协议白名单，彻底阻断 `javascript:` / `data:` / `<script>` XSS）。
- **严禁**将后端或用户输入未经 `renderSafeMarkdown()` 直接塞入 `v-html`。

## 6. 离线静态演示层铁律（MSW v2 + 零生产残留）

- 所有离线演示与前端独立开发仿真处理器统一收口在 `src/mocks/` 下（基于 MSW v2 网络层拦截 + 标准 Web `ReadableStream` SSE 仿真），**严禁在业务组件或 `src/api/*.ts` 中编写 `if (isMock)` 分支或引入旧式 `Mock.js`**。
- 仅在显式开启 `VITE_STATIC_DEMO=true`（`pnpm dev:demo` / `pnpm build:demo`）时通过动态 `import('./mocks/browser')` 与 Vite 插件挂载 `mockServiceWorker.js`；常规生产构建 `pnpm build` 产出 `dist/` 中严禁包含任何 `mockServiceWorker.js` 或仿真代码（由 `../scripts/verify-all.sh` Gate 6 自动硬阻断）。

## 7. 视觉风格与必跑验证命令

- 延续现代极简企业级设计语言（TailwindCSS v4 + Element Plus + `src/styles/main.css` Design Tokens，支持浅色/暗黑切换，拒绝廉价花哨动效）。
- 任何前端改动完成后，**必须运行并通过**：

```bash
cd ui-admin
pnpm typecheck && pnpm build
```

或直接从 `scaffold/` 根目录运行 `./scripts/verify-all.sh --quick`（同步校验 i18n 键对齐、100% `<script setup lang="ts">`、类型检查与生产构建）。
