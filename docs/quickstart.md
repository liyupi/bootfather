# 快速开始与环境配置（Quick Start）

> [返回总览](../README.md) · [系统架构](./architecture.md) · [AI 网关与 RAG](./ai-gateway-and-rag.md) · [MCP 与 Agent Graph](./mcp-and-agent-graph.md)

本指南帮助你在 **5 分钟内** 在本地完成 BootFather 的双原生数据库（MySQL 8.0 或 PostgreSQL 17 `pgvector`）后端与 Vue 3.5+ 管理台启动。无需配置任何大模型 API Key，即可通过内置的离线确定性 Mock 通道完整体验 AI 对话、权限感知 RAG、双向受控 MCP、双模低代码与 5 大可插拔插件。

---

## 1. 环境前置条件

| 组件 | 最低要求 | 实测推荐版本 | 说明 |
| :--- | :--- | :--- | :--- |
| JDK | JDK 21 LTS | Amazon Corretto `21.0.6 LTS` | 默认启用 `spring.threads.virtual.enabled=true` |
| Maven | 3.9+ | 3.9.x | 编译、Checkstyle 与 ArchUnit 门禁 |
| Docker | Engine 24+ / Compose v2 | Docker Desktop | 一键拉起 MySQL 8 / PG 17 `pgvector` / Redis 7 |
| Node.js & pnpm | Node 20+ / pnpm 9+ | Node 22 / pnpm 9+ | 运行 `ui-admin` 前端管理台 |

检查本地环境版本：

```bash
java -version
mvn -version
docker compose version
node -v && pnpm -v
```

---

## 2. 本地端口约定与环境变量（`.env.example`）

为避免与本机已有的 `3306` / `5432` / `6379` 数据库和缓存实例冲突，BootFather 的 Docker Compose 模板统一采用偏移端口：

| 服务 | 默认端口 | 环境变量 | 默认账号 / 密码 |
| :--- | :---: | :--- | :--- |
| 后端 API (`bootfather-server`) | `8080` | `SERVER_PORT` | — |
| 前端开发服务 (`ui-admin`) | `5173` | — | 自动代理 `/api` 至 `8080` |
| Docker MySQL 8.0 | `13306` | `BF_MYSQL_PORT` | `root` / `bootfather123`（库 `bootfather`） |
| Docker PostgreSQL 17 (`pgvector`) | `15432` | `BF_PG_PORT` | `bootfather` / `bootfather123`（库 `bootfather`） |
| Docker Redis 7 | `16379` | `BF_REDIS_PORT` | 密码 `bootfather123` |

复制环境变量示例文件（**切勿将含真实生产密钥的 `.env` 提交至 Git**）：

```bash
cp .env.example .env
```

`.env.example` 核心配置项说明：

```dotenv
# 服务端口与品牌集中配置（可选覆盖）
SERVER_PORT=8080
BF_BRAND_NAME=BootFather
BF_BRAND_SUBTITLE=AI 应用开发底座与模板平台
BF_BRAND_HOMEPAGE=https://bootfather.com

# 本地 Docker 基础设施偏移端口
BF_MYSQL_PORT=13306
BF_PG_PORT=15432
BF_REDIS_PORT=16379
BF_DB_NAME=bootfather
BF_DB_USER=bootfather
BF_DB_PASSWORD=bootfather123
BF_REDIS_PASSWORD=bootfather123

# 可选模型 API Key（全部留空即可使用内置 offline-mock 确定性模式）
DEEPSEEK_API_KEY=
DASHSCOPE_API_KEY=
OPENAI_API_KEY=
OLLAMA_BASE_URL=http://127.0.0.1:11434
```

常用扩展运行开关（均可在环境变量或 `application.yml` 中覆写）：

| 环境变量 | 对应配置键 | 默认值 | 用途 |
| :--- | :--- | :---: | :--- |
| `BF_REDIS_ENABLED` | `bootfather.redis.enabled` | `true` | 开启/关闭 Redisson 4 分布式锁与 L2 缓存 |
| `BF_TENANT_ENABLED` | `bootfather.tenant.enabled` | `true` | 一键开关 SaaS 多租户隔离拦截器 |
| `BF_STORAGE_PROVIDER` | `bootfather.storage.provider` | `local` | 对象存储实现（`local` 或 `s3`） |
| `BF_PLUGIN_AI_BRIDGE_ENABLED` | `bootfather.plugins.ai-bridge.enabled` | `true` | 外部 AI 编排桥接插件开关 |
| `BF_PLUGIN_CHATBI_ENABLED` | `bootfather.plugins.chatbi.enabled` | `true` | AST 安全问数 ChatBI 插件开关 |
| `BF_PLUGIN_PAY_ENABLED` | `bootfather.plugins.pay.enabled` | `true` | 多渠道统一支付插件开关 |
| `BF_PLUGIN_SOCIAL_SSO_ENABLED` | `bootfather.plugins.social-sso.enabled` | `true` | 微信/企微/钉钉/飞书 SSO 插件开关 |
| `BF_PLUGIN_WORKFLOW_ENABLED` | `bootfather.plugins.workflow.enabled` | `true` | 审批流与高危 MCP HITL 开关 |

---

## 3. 启动后端服务（MySQL 8 / PostgreSQL 17 任选其一）

### 路径 A：MySQL 8.0（默认零门槛路径）

```bash
# 1. 启动 MySQL 8.0 (13306) + Redis 7 (16379)
docker compose -f deploy/docker-compose.mysql.yml up -d

# 2. 等待容器健康就绪后，启动后端（默认激活 spring.profiles.default=mysql）
mvn -pl bootfather-server spring-boot:run
```

启动过程中 Flyway 会自动按顺序执行 `classpath:db/migration/mysql/V1` 至 `V8` 幂等迁移脚本，自动建表并初始化演示数据。RAG 向量检索自动路由至零运维 `JDBC_COSINE` 引擎。

### 路径 B：PostgreSQL 17 + `pgvector`（AI 向量检索一等公民）

```bash
# 1. 启动内置 pgvector 扩展的 PostgreSQL 17 (15432) + Redis 7 (16379)
docker compose -f deploy/docker-compose.pg.yml up -d

# 2. 激活 pg profile 启动后端
mvn -pl bootfather-server spring-boot:run -Dspring-boot.run.profiles=pg
```

启动后 Flyway 自动执行 `classpath:db/migration/postgresql/V1` 至 `V8` 迁移脚本，启用 `CREATE EXTENSION IF NOT EXISTS vector`，为 `bf_rag_chunk` 创建 `vector(256)` 列与 HNSW `vector_cosine_ops` 索引，并将 RAG 向量检索自动切换至 `PGVECTOR_NATIVE` 引擎。

### 一键运行全量测试（含双库集成测试与 ArchUnit）

```bash
# 同时拉起 MySQL 8 + PostgreSQL 17 pgvector + Redis 7
docker compose -f deploy/docker-compose.all.yml up -d

# 运行 Checkstyle、全模块单测、WireMock、ArchUnit 5 红线与双库集成测试
mvn clean test
```

---

## 4. 启动前端管理台（`ui-admin`）

```bash
cd ui-admin
pnpm install
pnpm dev
```

生产构建与严格 TypeScript 类型检查：

```bash
cd ui-admin
pnpm typecheck && pnpm build
```

---

## 5. 访问入口与内置 RBAC 演示账号

后端与前端启动完成后，可直接访问以下入口：

| 入口 | 默认地址 | 说明 |
| :--- | :--- | :--- |
| 前端管理台 | `http://localhost:5173` | Vue 3.5+ 管理台，支持暗黑模式与中英双语即时切换 |
| Scalar API 文档（推荐） | `http://localhost:8080/scalar` | OpenAPI 3.1 现代交互式接口文档与在线调试 |
| Swagger UI | `http://localhost:8080/swagger-ui.html` | 经典 Swagger UI 接口文档 |
| OpenAPI 3.1 契约 JSON | `http://localhost:8080/v3/api-docs` | 契约驱动多语言 SDK 生成源 |
| 平台元数据 | `http://localhost:8080/api/v1/public/meta` | 返回品牌信息、活跃数据库方言、多租户与零遥测状态 |
| 健康检查 | `http://localhost:8080/actuator/health` | Spring Boot Actuator 健康端点 |

### 内置 3 级权限演示账号

首次启动时，`IamBootstrapInitializer` 监听 `ApplicationReadyEvent`，为种子账号动态生成独立随机盐 **国密 SM3** 口令哈希并写回 `bf_iam_user`（杜绝 SQL 中硬编码固定密文）：

| 用户名 | 密码 | 角色代码 | 行级数据权限 | 部门 | 推荐体验场景 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `admin` | `Admin@2026!` | `SUPER_ADMIN` | `ALL` | `HQ`（BootFather 总部） | 全平台治理、AI 路由、代码生成、5 大插件全量管理 |
| `eng_lead` | `Lead@2026!` | `DEPT_MANAGER` | `DEPT_AND_CHILDREN` | `ENG`（研发工程中心） | 仅见研发部门成员、研发专属 RAG 知识库与部门配额视图 |
| `fin_staff` | `Staff@2026!` | `STAFF_MEMBER` | `SELF_ONLY` | `FIN`（财务合规中心） | 仅见本人档案、验证跨部门 RAG 防越权与高危 MCP 工具鉴权拦截 |

> 生产环境上线前，请务必通过管理台重置或禁用演示账号，并在 `application.yml` / 环境变量中替换默认数据库、Redis 与支付 Webhook 密钥。

---

## 6. 常见问题排错（Troubleshooting）

### Q1：启动时提示端口 `13306` / `15432` / `16379` / `8080` 被占用
- 通过 `.env` 修改 `BF_MYSQL_PORT`、`BF_PG_PORT`、`BF_REDIS_PORT` 或 `SERVER_PORT` 后重新执行 `docker compose up -d`。

### Q2：未配置 `DEEPSEEK_API_KEY` / `DASHSCOPE_API_KEY` 能否启动与体验 AI 功能？
- **可以**。BootFather 在 `bootfather-ai-adapter-springai` 中采用按需构建模型客户端策略，不依赖静态启动期强校验 Starter；且 `bootfather-core-ai` 内置 `offline-mock` 确定性通道与 256 维中英文 N-Gram 确定性 Embedding，零密钥即可完整体验同步对话、SSE 流式输出、PII 脱敏、权限感知 RAG 与 MCP 工具调用。

### Q3：切换 MySQL 与 PostgreSQL 后 Flyway 报错或测试数据残留
- 两个数据库拥有独立的 Docker 容器与数据卷；如需彻底重置本地库重新执行 `V1–V8` 迁移，执行：
  ```bash
  docker compose -f deploy/docker-compose.all.yml down -v
  docker compose -f deploy/docker-compose.all.yml up -d
  ```

### Q4：登录失败多次提示 HTTP `423`（`A0102`）
- 这是等保安全基线 `LoginAttemptGuard` 触发的防暴力破解保护（连续 5 次失败自动锁定 15 分钟）。本地测试可等待解锁，或清理 Redis 中对应锁定键后重试。

### Q5：关闭 Redis 后如何单机运行？
- 启动时传入 `-DBF_REDIS_ENABLED=false`（或设置环境变量 `BF_REDIS_ENABLED=false`），`DistributedLockService` 与多级缓存会自动平滑回退至本地内存实现（`LocalFallbackLockService` + Caffeine L1），适合纯单元测试与极简本地体验。
