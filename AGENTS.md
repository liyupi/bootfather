# AGENTS.md — BootFather Core 仓库 AI 协作与工程规范

> `CLAUDE.md` 软链指向本文件。任何人类开发者或 AI Coding Agent（Claude Code / Cursor / Antigravity / Codex / TRAE）在本仓库内开发、重构或生成业务模块时，必须遵守以下铁律。

## 0. 新 AI 代理 3 分钟冷启动协议（Cold-Start Protocol）

空上下文进入本仓库执行任何改动前，**必须按顺序完成以下 4 步**：

1. **读全景架构图（90 秒）**：完整阅读 [REPO_MAP.md](./REPO_MAP.md) —— 掌握 15 模块依赖与禁区、50 张 `bf_*` 表（下个 Flyway 版本必为 `V15+` 且双库同名）、种子 ID 预留号段（权限 `440+` / 授权 `590+`）、22 个 Capability Seams 与前端结构。
2. **核对锁定版本与状态（30 秒）**：阅读 [PROJECT_STATE.md](./PROJECT_STATE.md) —— 确认已锁定精确依赖版本（Spring Boot 4.2.0 / Spring AI 2.1.0 / Spring AI Alibaba 2.1.0.1 / Redisson 4.8.0 / Vue 3.5+）及本地 Docker 端口。
3. **读目标模块本地 `AGENTS.md`（60 秒）**：按改动范围必读对应局域铁律：
   - 改 AI 网关 / 护栏 / RAG / MCP / Agent ➔ [bootfather-core-ai/AGENTS.md](./bootfather-core-ai/AGENTS.md)
   - 改 Spring AI / Alibaba 模型或图引擎适配 ➔ [bootfather-ai-adapter-springai/AGENTS.md](./bootfather-ai-adapter-springai/AGENTS.md)
   - 改启动装配 / 配置 / Flyway / ArchUnit / 集成测试 ➔ [bootfather-server/AGENTS.md](./bootfather-server/AGENTS.md)
   - 改前端管理台 ➔ [ui-admin/AGENTS.md](./ui-admin/AGENTS.md)
4. **宣称完成前必跑一键回归门禁**：
   - 开发迭代快速校验：`./scripts/verify-all.sh --quick`
   - 交付/提交前全量验收：`./scripts/verify-all.sh`（全部 6 道门禁退出码 0 方可宣称完成）

## 1. 架构铁律（CI ArchUnit 自动强制校验）

1. **AI 防腐层唯一入口**：全仓库**仅允许** `bootfather-ai-adapter-springai` 模块（包路径 `com.bootfather.ai.adapter.springai..`）导入 `org.springframework.ai..` 或 `com.alibaba.cloud.ai..`。所有核心与业务模块只能依赖 `bootfather-core-ai` 中的纯 Java 领域契约接口（Capability Seams）。
2. **严格分层**：Controller 严禁直接依赖 Mapper 绕过 Service 层。
3. **可插拔可逆装配**：任何 `bootfather-module-*` 扩展插件禁止反向依赖或横向依赖其他平级可选插件，必须通过核心契约解耦；删除插件依赖或关闭 `bootfather.<module>.enabled=false` 后，工程必须零报错编译运行。
4. **纯 Jakarta EE 11**：禁止引入任何 `javax.servlet.*` 或 `javax.persistence.*` 旧包。
5. **100% 净室原创**：严禁复制第三方国产脚手架源码、SQL 或命名（禁止 `AjaxResult`、`TableDataInfo`、`LoginBody`、`RuoYiConfig` 等）。

## 2. 安全与零遥测铁律

1. **Zero Telemetry by Default**：禁止在未经用户显式配置下向任何外部远端发送遥测、统计或环境信息。所有 AI 事件流（`Model-Visible ⟺ Logged`）必须仅落库至企业自有数据库。
2. **默认强鉴权**：所有管理接口、AI 控制台、MCP Server 端点与低代码保存接口默认要求 Sa-Token 鉴权 + 路径归一化 + Host/Origin 校验；白名单必须显式且最小化。
3. **等保安全基线**：支持登录失败锁定、强密码校验、操作/登录/AI 不可篡改审计、PII 敏感数据脱敏、国密 SM2/SM3/SM4、以及 ChatBI JSqlParser AST 只读白名单拦截。

## 3. 技术栈基线

- **后端**：JDK 21 LTS（虚拟线程）+ Spring Boot 4.2 + Spring AI 2.1 + Spring AI Alibaba 2.1 + MyBatis-Plus (boot4) + Sa-Token (boot4) + Redisson 4 + springdoc-openapi v3 / Scalar
- **数据库**：MySQL 8.x + PostgreSQL (`pgvector`) 双原生一等公民，兼容达梦 DM8 / 人大金仓
- **前端**：Vue 3.5+（全仓 `<script setup lang="ts">`，禁用 Options API）+ Vite + Pinia + Element Plus + TailwindCSS v4 + vue-i18n (zh-CN / en-US)
- **品牌配置集中化**：后端统一读取 `BrandProperties` (`bootfather.brand.*`)，前端统一读取 `ui-admin/src/config/brand.ts`

## 4. 精准按需注释规范

- 禁止逐行翻译显而易见代码的废话注释。
- 必须清晰标注：① 公开契约/SPI 职责与边界；② WHY（安全、并发、多租户豁免、熔断原因）；③ 多数据库方言/流式中断等踩坑点；④ 核心领域实体、枚举与配置项中文业务语义。

## 5. 常用验证命令

```bash
# 一键快速防回归门禁（静态净室/ACL/零遥测 + Flyway双库对齐 + i18n对齐 + Checkstyle + Core-8可逆编译 + ArchUnit + 前端构建）
./scripts/verify-all.sh --quick

# 一键全量防回归验收（含全部 15 模块 mvn clean test 120+ 用例，需本地 Docker MySQL/PG/Redis 运行中）
./scripts/verify-all.sh

# 单独后端 / 前端常用命令
mvn clean test
cd ui-admin && pnpm typecheck && pnpm build
```
