<p align="center">
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=hero">
    <img src="./docs/assets/screenshots/ai-chat.webp" width="100%" alt="BootFather 企业级开源 AI 应用开发底座 — AI 安全脱敏对话、权限感知 RAG 知识库与多模型治理控制台实拍" />
  </a>
</p>

<div align="center">

<img src="./docs/assets/logo.png" width="76" height="76" alt="BootFather Logo" />

# BootFather

### AI 时代的企业级开源快速开发底座（Java 首发版）

**AI 应用开发底座与模板平台 · MIT 永久免费商用 · 100% 净室原创 · 默认零静默遥测 · by 程序员鱼皮**

<p>
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=badge"><img src="https://img.shields.io/badge/bootfather.com-0A84FF?style=flat-square&logoColor=white" alt="BootFather 官网" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT%20免费商用-2563eb?style=flat-square" alt="MIT License" /></a>
  <a href="https://openjdk.org/"><img src="https://img.shields.io/badge/JDK-21%20LTS%20Virtual%20Threads-f59e0b?style=flat-square" alt="JDK 21 LTS" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-16a34a?style=flat-square" alt="Spring Boot 4.2.0" /></a>
  <a href="https://spring.io/projects/spring-ai"><img src="https://img.shields.io/badge/Spring%20AI-2.1.0-0284c7?style=flat-square" alt="Spring AI 2.1.0" /></a>
  <a href="https://java2ai.com/"><img src="https://img.shields.io/badge/Spring%20AI%20Alibaba-2.1.0.1-f97316?style=flat-square" alt="Spring AI Alibaba 2.1.0.1" /></a>
  <a href="https://vuejs.org/"><img src="https://img.shields.io/badge/Vue-3.5%2B%20TS%20%7C%20Element%20Plus%20%7C%20Tailwind%20v4-42b883?style=flat-square" alt="Vue 3.5+" /></a>
  <a href="./docs/quickstart.md"><img src="https://img.shields.io/badge/Dual--DB-MySQL%208%20%2B%20PG%2017%20pgvector-336791?style=flat-square" alt="Dual DB" /></a>
  <a href="./docs/architecture.md"><img src="https://img.shields.io/badge/Telemetry-Zero%20by%20Default-111827?style=flat-square" alt="Zero Telemetry" /></a>
</p>

<p>
  <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-cta"><b>▶ 在线体验演示站</b></a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-nav">官方网站</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/docs?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-docs">免费在线文档</a> &nbsp;·&nbsp;
  <a href="https://bootfather.com/templates?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=top-templates">商业项目模板市场</a> &nbsp;·&nbsp;
  <a href="./README_EN.md">English</a> &nbsp;·&nbsp;
  <a href="./llms.txt">llms.txt</a>
</p>

</div>

**BootFather** 是面向 AI 时代打造的新一代**企业级开源快速开发平台与 AI 应用底座（Java 21 + Spring Boot 4.2 + Spring AI 2.1 + Spring AI Alibaba 2.1 + MyBatis-Plus + Sa-Token + Vue 3.5）**，核心底座与全部基础技术文档采用 **MIT 协议永久免费商用**，100% 净室原创，默认关闭一切外部遥测。

它把企业后端最刚需的 **RBAC 5 级行级数据权限、可开关 SaaS 多租户、国密 SM2/SM3/SM4、双原生 MySQL 8 / PostgreSQL 17 (`pgvector`) 与达梦 DM8 / 人大金仓信创兼容**，与生产级 AI 中台能力——**多模型主备容灾与出站 PII 脱敏网关、权限感知企业级 RAG 知识库、双向受控 MCP Server、Spring AI Alibaba Graph 断点工作流、AST 只读安全 ChatBI 问数、双模低代码与 AI 编程套件**——融为一体，并支持 5 大扩展插件一行开关或物理摘除。无论你是搭建企业内部 AI 中台、承接高毛利外包项目、孵化独立 AI SaaS 变现，还是进行高校科研与实战架构学习，都能用一套统一工程 5 分钟跑起来、直接上生产。

---

## 目录

- [实拍界面画廊](#实拍界面画廊)
- [为什么选择 BootFather（横向对比）](#为什么选择-bootfather横向对比)
- [5 分钟极速启动（零 API Key 开箱体验）](#5-分钟极速启动零-api-key-开箱体验)
- [AI 编程工具开箱即用（Cursor / Claude Code / Codex / Antigravity）](#ai-编程工具开箱即用cursor--claude-code--codex--antigravity)
- [总体架构与核心亮点](#总体架构与核心亮点)
- [15 模块全景矩阵](#15-模块全景矩阵)
- [10 行代码暴露受控企业级 MCP 工具](#10-行代码暴露受控企业级-mcp-工具)
- [文档导航与查表式开发手册](#文档导航与查表式开发手册)
- [常见问题（FAQ）](#常见问题faq)
- [透明 Open-Core 生态与 8 套官方商业模板矩阵](#透明-open-core-生态与-8-套官方商业模板矩阵)
- [作者与开源生态矩阵](#作者与开源生态矩阵)

---

## 实拍界面画廊

全站前端基于 **Vue 3.5（44/44 文件 100% `<script setup lang="ts">`）+ Vite 8 + Element Plus + TailwindCSS v4 + ECharts 6** 打造，原生支持**暗黑/浅色模式、2046 项中英双语键 100% 对齐、多标签页 KeepAlive 保活、`Cmd/Ctrl+K` 快捷检索与手机/平板多端响应式**。[立即打开在线演示站 →](https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=gallery)

<table>
  <tr>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-chat"><img src="./docs/assets/screenshots/ai-chat.webp" width="100%" alt="AI 安全脱敏对话工作台" /></a><br/>
      <b>AI 脱敏对话与推理工作台</b><br/>
      <sub>出站前自动脱敏手机号/身份证/邮箱，支持深度思考链合规拦截与 SSE 流式吐字。</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-rag"><img src="./docs/assets/screenshots/rag.webp" width="100%" alt="权限感知 RAG 企业知识库" /></a><br/>
      <b>权限感知 RAG 企业知识库</b><br/>
      <sub>向量检索前按租户/部门/角色硬隔离，带可点击原文切片溯源，PG pgvector / MySQL 双路径。</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-chatbi"><img src="./docs/assets/screenshots/chatbi.webp" width="100%" alt="ChatBI 安全问数与可视化" /></a><br/>
      <b>AST 安全问数 ChatBI</b><br/>
      <sub>JSqlParser 5.4 只读白名单拦截写操作与敏感列，强制多租户注入并自动推荐 ECharts 图表。</sub>
    </td>
  </tr>
  <tr>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-models"><img src="./docs/assets/screenshots/ai-models.webp" width="100%" alt="多模型主备容灾路由网关" /></a><br/>
      <b>多模型主备容灾网关</b><br/>
      <sub>统一纳管 DeepSeek / 通义百炼 / 火山方舟 / 智谱 / Kimi / Ollama，主备秒级自动降级。</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-mcp"><img src="./docs/assets/screenshots/mcp-tools.webp" width="100%" alt="双向受控 MCP 工具中枢" /></a><br/>
      <b>双向受控 MCP 与 HITL 审批</b><br/>
      <sub>鉴权 JSON-RPC 2.0 MCP Server + 逐工具 RBAC + 步数熔断 + 高危人工审批暂停续传。</sub>
    </td>
    <td width="33%" valign="top">
      <a href="https://demo.bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=shot-overview"><img src="./docs/assets/screenshots/overview.webp" width="100%" alt="企业管理控制台与运维驾驶舱" /></a><br/>
      <b>企业管理台与性能驾驶舱</b><br/>
      <sub>5 级行级数据权限、可开关多租户套餐、慢接口/慢 SQL 监控、虚拟线程与多级缓存观测。</sub>
    </td>
  </tr>
</table>

---

## 为什么选择 BootFather（横向对比）

| 核心维度 | 传统 Java 快速开发脚手架 | Dify / RAGFlow 等独立 AI 编排平台 | **BootFather（本仓库）** |
| :--- | :--- | :--- | :--- |
| **企业后台底座** | 成熟的权限/菜单/CRUD，但多为传统架构或重耦合模块 | 偏重单点 AI 编排，缺少企业级 RBAC、多租户与支付/审批闭环 | **15 模块清晰分层 + 22 个 Capability Seams + 5 插件可物理拔除** |
| **大模型治理与防腐** | 多数无原生 AI 能力，或业务代码直接强耦合第三方 SDK | 依赖独立运行时，难与自有 Java 业务深度事务协同 | **唯一 AI 防腐层（ArchUnit 强校验）+ 主备容灾 + PII 脱敏 + 部门配额 + 不可篡改审计** |
| **知识库防越权** | 无，或仅做简单文件上传 | 难以直接复用企业自有部门树、角色与行级数据权限 | **SQL 前置裁剪 + 领域复核双层防越权，支持 PG `pgvector` 与 MySQL 双原生** |
| **纳管已有 AI 资产** | 不支持 | 仅限自身生态 | **内置 `module-ai-bridge`，5 分钟收编已有 Dify / RAGFlow / 百炼应用并套上企业审计** |
| **数据库与信创兼容** | 多偏单库 MySQL，信创改造需手工改大量 SQL | 强依赖 PostgreSQL + 外部向量库运维复杂 | **MySQL 8 + PG 17 (`pgvector`) 双原生 + 达梦 DM8 / 人大金仓 50 表全量幂等脚本** |
| **开源透明度与遥测** | 部分锁基础文档或含商业暗桩 | 部分社区版存在默认遥测或高级功能限制 | **MIT 永久免费商用 + 12 篇保姆级文档 100% 免费 + 默认零静默遥测 + 100% 净室原创** |

---

## 5 分钟极速启动（零 API Key 开箱体验）

内置确定性离线演示通道 `offline-mock` 与双库自动建表种子，**无需准备任何大模型 API Key** 即可完整体验全站 AI 脱敏对话、权限 RAG 越权拦截、MCP 审批与 ChatBI 问数。

**环境要求**：JDK 21 LTS（默认启用虚拟线程）、Maven 3.9+、Docker、Node.js 20+ 与 pnpm 9+。

```bash
# 1. 克隆仓库并准备本地环境变量（国内高速镜像可将 github.com 替换为 gitee.com）
git clone https://github.com/liyupi/bootfather.git
cd bootfather && cp .env.example .env

# 2. 启动 MySQL 8 (13306) + Redis 7 (16379)
#    如需 PostgreSQL 17 + pgvector，将 mysql 替换为 pg（端口 15432）
docker compose -f deploy/docker-compose.mysql.yml up -d

# 3. 安装本地多模块并启动后端（自动执行 Flyway V1–V14 全部 50 张表与演示种子）
#    PostgreSQL 模式追加：-Dspring-boot.run.profiles=pg
mvn -q install -DskipTests && mvn -pl bootfather-server spring-boot:run

# 4. 新开终端启动前端管理台
cd ui-admin && pnpm install && pnpm dev
```

> 运行完整双库与 6 道防回归门禁（静态净室/ACL/零遥测 + Flyway 双库对齐 + i18n 编译 + Checkstyle + Core-8 可逆编译 + 279+ 项单元/ArchUnit/WireMock/双库/200 并发虚拟线程压测 + 前端构建）：
> `docker compose -f deploy/docker-compose.all.yml up -d && ./scripts/verify-all.sh`
>
> **交互式脚手架 CLI**：官方按需裁剪脚手架 `create-bootfather`（支持交互式选择数据库、多租户开关、品牌名与物理拔除可选插件）即将正式发布至 npm，敬请关注 [bootfather.com](https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=cli-note)。

### 本地访问入口与内置演示账号

- **管理台前端**：`http://localhost:5173`
- **Scalar 现代 API 文档（OpenAPI 3.1 · 173 条接口契约）**：`http://localhost:8080/scalar`
- **Swagger UI**：`http://localhost:8080/swagger-ui.html`
- **健康探针与平台元数据**：`http://localhost:8080/actuator/health` · `http://localhost:8080/api/v1/public/meta`

首次启动由 `IamBootstrapInitializer` 为 3 个内置角色动态生成独立随机盐 SM3 哈希（零 SQL 硬编码密文），可直接验证动态菜单、5 级行级数据权限与跨部门 RAG 防越权：

| 账号 | 初始密码 | 角色 | 行级数据权限 | 所属部门 |
| :--- | :--- | :--- | :--- | :--- |
| `admin` | `Admin@2026!` | `SUPER_ADMIN`（超级管理员） | `ALL`（全平台） | `HQ`（总部） |
| `eng_lead` | `Lead@2026!` | `DEPT_MANAGER`（部门主管） | `DEPT_AND_CHILDREN` | `ENG`（研发工程中心） |
| `fin_staff` | `Staff@2026!` | `STAFF_MEMBER`（普通成员） | `SELF_ONLY` | `FIN`（财务合规中心） |

---

## AI 编程工具开箱即用（Cursor / Claude Code / Codex / Antigravity）

BootFather 从第 1 行代码起按 **AI-Coding-First（Harness Engineering）** 治理，让 AI 写出来的业务模块**自动遵守架构红线、零破坏回归**：

- **3 分钟冷启动地图**：根目录 [AGENTS.md](./AGENTS.md)（`CLAUDE.md` 软链同源）+ [REPO_MAP.md](./REPO_MAP.md)（15 模块拓扑、50 表 Flyway 注册表、种子 ID 预留号段、22 个 Capability Seams）+ 核心子模块局域 `AGENTS.md`。
- **现成套件 `ai-coding-kit/`**：内置 `.cursorrules`、3 套标准化 Agent Skills（新增业务模块 / 暴露 MCP 工具 / 扩展 AI 模型适配）与结构化二开 Prompt 模板。
- **自动兜底门禁**：AI 改完代码只需执行 `./scripts/verify-all.sh --quick`（迭代）或 `./scripts/verify-all.sh`（交付），6 道门禁 + 5 条 ArchUnit 红线自动拦截一切越界导入、竞品命名、双语漏键或 Flyway 偏移。

---

## 总体架构与核心亮点

```mermaid
flowchart TB
    UI["Vue 3.5+ 管理台 ui-admin\nElement Plus | TailwindCSS v4 | Pinia | i18n"]
    KIT["AI-Coding-Kit & CLI\nAGENTS.md | .cursorrules | Agent Skills | npx bootfather"]

    subgraph SERVER["bootfather-server (Spring Boot 4.2 + JDK 21 Virtual Threads)"]
        direction TB
        subgraph CORE["Core 领域底座与 22 个 Capability Seams"]
            FW["core-framework\n契约 / 双库方言 / 多级缓存 / 分布式锁 / Scalar"]
            AUTH["core-auth & core-system\nSa-Token / 路径加固 / SM2-3-4 / 5 级行级数据权限"]
            TENANT["core-tenant & core-infra\n可开关多租户套餐 / 字典 / FastExcel / 动态 OSS / 站内信 / DFA 敏感词"]
            AI["core-ai (0 Spring AI 依赖)\nGuard 护栏瀑布流 / 权限感知 RAG / 双向受控 MCP / Agent Seam"]
            CODEGEN["core-codegen\nJSON Schema 动态表单 / 双库自省 / FreeMarker 9 文件生成"]
        end

        subgraph ACL["唯一 AI 防腐层 (ArchUnit 硬门禁守护)"]
            ADAPTER["bootfather-ai-adapter-springai\nSpring AI 2.1.0 + Spring AI Alibaba 2.1.0.1 StateGraph"]
        end

        subgraph PLUGINS["5 大可逆业务插件 (可开关 / 可物理摘除 / 零横向耦合)"]
            P1["module-ai-bridge\nDify / RAGFlow / 百炼"]
            P2["module-chatbi\nJSqlParser AST 问数"]
            P3["module-pay\n微信 / 支付宝 / Stripe"]
            P4["module-social-sso\n企微 / 钉钉 / 飞书"]
            P5["module-workflow\n审批流 + MCP HITL"]
        end
    end

    subgraph DATA["双原生持久化与外部生态"]
        MYSQL["MySQL 8.x\n默认主力 + JDBC 余弦检索"]
        PG["PostgreSQL 17 + pgvector\nHNSW 原生向量检索一等公民"]
        XC["达梦 DM8 / 人大金仓\n信创 50 表 SQL 与方言适配"]
        REDIS["Redis 7 + Redisson 4.8\n分布式锁 + L2 缓存 + 会话"]
        LLM["DeepSeek / 百炼 / 火山方舟 / 智谱 / Kimi / Ollama / Offline Mock"]
    end

    UI --> SERVER
    KIT -.-> SERVER
    AI --> ADAPTER
    PLUGINS --> CORE
    ADAPTER --> LLM
    SERVER --> MYSQL
    SERVER --> PG
    SERVER -.-> XC
    SERVER --> REDIS
```

| 差异化能力 | 核心工程落点 | 深度文档 |
| :--- | :--- | :--- |
| **唯一 AI 防腐层 + ArchUnit** | 全仓仅 `bootfather-ai-adapter-springai` 允许导入 `org.springframework.ai.*` / `com.alibaba.cloud.ai.*`；5 条 ArchUnit 红线自动拦截违规依赖、Controller 直引 Mapper、旧 `javax.*`、竞品特征命名与插件横向耦合。 | [架构设计](./docs/architecture.md) |
| **护栏瀑布流 & 不可篡改审计** | 强制串联 `PromptInjectionGuard`（`AI0100`）→ `PiiRedactionGuard`（身份证/银行卡/手机/邮箱出站脱敏）→ `TokenQuotaGuard`（部门配额 `AI0101`）→ `OutputCompliancePostGuard`（DFA 敏感词流式滑窗合规拦截）；遵循 `Model-Visible ⟺ Logged` 落库企业自有 `bf_ai_event_log`。 | [AI 网关与 RAG](./docs/ai-gateway-and-rag.md) |
| **权限感知企业级 RAG** | 四级可见范围（`PUBLIC` / `DEPARTMENT` / `ROLE_RESTRICTED` / `PRIVATE`）+ 多租户隔离；SQL 预过滤 + `RagAccessEvaluator` 纵深复核双保险，跨部门机密切片绝不进入模型上下文；PG 原生 `pgvector` 与 MySQL 余弦自动路由。 | [AI 网关与 RAG](./docs/ai-gateway-and-rag.md) |
| **双向受控 MCP & Graph 断点** | 注解化暴露鉴权 JSON-RPC 2.0 `/api/v1/mcp/rpc`，逐工具 RBAC 校验与 `maxSteps` 步数熔断（`AI0201`）；基于 Spring AI Alibaba 2.1 `StateGraph` 支持人工审批暂停与断点续传。 | [MCP 与 Agent Graph](./docs/mcp-and-agent-graph.md) |
| **双模低代码 & 全栈代码生成** | 免发版 JSON Schema 动态表单（自然语言一键起草 + 联动审批流）+ 双库实时表自省与 9 文件全栈代码生成器（经 JDK 21 `javac` 编译门禁验证）。 | [低代码与代码生成](./docs/lowcode-and-codegen.md) |
| **可逆插件 & 信创双库** | 5 大 `bootfather-module-*` 插件支持配置热关闭或物理摘除零报错；`module-chatbi` 基于 JSqlParser 5.4 AST 拦截全部写操作与越权访问；全量提供 MySQL / PG / DM8 / 人大金仓 50 表幂等脚本。 | [扩展插件与信创部署](./docs/plugins-and-xinchuang.md) |

---

## 15 模块全景矩阵

| 分层 | # | 模块名称 | 核心职责与定位 | 可插拔 |
| :--- | :---: | :--- | :--- | :---: |
| **Core 底座 (9)** | 1 | `bootfather-parent` | 统一父 POM、依赖版本 BOM（Boot 4.2 + AI 2.1 + Boot4 生态）与 Checkstyle 门禁 | 核心 |
| | 2 | `bootfather-core-framework` | 统一 `ApiResponse<T>` / `PageResult<T>`、语义错误码、双库方言、Redisson 4 锁与多级缓存、OpenAPI 3.1 / Scalar | 核心 |
| | 3 | `bootfather-core-auth` | Sa-Token 1.46 鉴权、`IdentityDirectorySeam`、路径归一化防绕过、图形验证码热开关、登录防爆破、国密 SM2/3/4 | 核心 |
| | 4 | `bootfather-core-tenant` | 可开关 SaaS 多租户（`bootfather.tenant.enabled`）、租户套餐与菜单边界、`X-Tenant-Id` 防伪造校验 | 核心 |
| | 5 | `bootfather-core-system` | IAM 用户/角色/部门/岗位/菜单管理、5 级行级数据权限（含 `CUSTOM`）、FastExcel 用户导入导出、不可篡改审计 | 核心 |
| | 6 | `bootfather-core-infra` | 字典/参数、动态多源对象存储（Local/S3/OSS/COS/MinIO）、Cron 定时任务、SSE 实时公告与站内信、DFA 敏感词、运维监控 | 核心 |
| | 7 | `bootfather-core-ai` | 纯净 AI 领域契约（0 Spring AI 导入）、多模型网关与降级、Guard 护栏、权限感知 RAG、双向受控 MCP、Agent Checkpoint | 核心 |
| | 8 | `bootfather-ai-adapter-springai` | **唯一 AI 防腐适配器**：封装 Spring AI 2.1（DeepSeek / OpenAI 兼容 / Ollama）与 Spring AI Alibaba 2.1（DashScope / `StateGraph`） | 核心 |
| | 9 | `bootfather-core-codegen` | JSON Schema 动态表单引擎、自然语言解析器、双库 `DatabaseMetaData` 自省与 FreeMarker 9 文件全栈代码生成器 | 核心 |
| **可逆插件 (5)** | 10 | `bootfather-module-ai-bridge` | 纳管外部 Dify Workflow / RAGFlow / 阿里云百炼应用，转发前强制 PII 脱敏并写入本地 AI 审计流 | ✅ 可逆 |
| | 11 | `bootfather-module-chatbi` | 自然语言问数 + JSqlParser 5.4 AST 只读白名单安全门禁 + 自动 ECharts 图表推荐 | ✅ 可逆 |
| | 12 | `bootfather-module-pay` | 微信支付 APIv3 / 支付宝 RSA2 / Stripe 统一收银 Seam、防重放验签、分布式锁幂等回调、退款与对账 | ✅ 可逆 |
| | 13 | `bootfather-module-social-sso` | 微信 / 企业微信 / 钉钉 / 飞书第三方 OAuth2 SSO 登录与 Markdown 审批机器人推送 | ✅ 可逆 |
| | 14 | `bootfather-module-workflow` | 轻量会签/或签/转办/退回多步审批流，通过 `@Primary` 实现 `HighRiskToolApprovalSeam` 打通高危 MCP 人工审批 | ✅ 可逆 |
| **运行装配 (1)** | 15 | `bootfather-server` | Spring Boot 4.2 可执行装配入口、Flyway 双库 `V1–V14`（50 表）、ArchUnit 5 红线与全链路双库集成测试 | 入口 |

---

## 10 行代码暴露受控企业级 MCP 工具

无需手写协议胶水代码，加上 `@BootFatherMcpTool` 即可将任意 Spring Bean 暴露为受 Sa-Token 鉴权、RBAC 细粒度权限控制、步数熔断与高危人工审批（HITL）保护的企业级 MCP 工具：

```java
@Component
public class OrderMcpTools {

    @BootFatherMcpTool(
        name = "biz.order.refund_preview",
        description = "查询订单退款资格（仅返回脱敏摘要，高危操作强制触发主管审批）",
        requiredPermission = "biz:order:refund",
        highRisk = true
    )
    public Map<String, Object> previewRefund(String orderNo) {
        return Map.of("orderNo", orderNo, "eligible", true, "approvalRequired", true);
    }
}
```

---

## 文档导航与查表式开发手册

> **100% 免费公开，绝不锁基础文档**：全部 12 篇保姆级使用手册与技术参考均随仓库开放，亦可在 [bootfather.com/docs](https://bootfather.com/docs?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=docs-section) 在线阅读。

- **新手与实战指南（12 篇）**：[官方文档总览](./docs/guide/00-index.md) · [5 分钟快速启动](./docs/guide/01-quick-start.md) · [首次登录 10 分钟导览](./docs/guide/02-first-tour.md) · [RBAC 权限与安全基线](./docs/guide/03-iam-and-security.md) · [多租户与基础设施](./docs/guide/04-tenant-and-infra.md) · [多模型网关与脱敏护栏](./docs/guide/05-ai-chat-and-models.md) · [权限感知 RAG 知识库](./docs/guide/06-rag-knowledge-base.md) · [受控 MCP 与 Agent 工作流](./docs/guide/07-mcp-and-agent-workflow.md) · [低代码与代码生成器](./docs/guide/08-lowcode-and-codegen.md) · [五大插件实战](./docs/guide/09-plugins-guide.md) · [生产部署与信创手册](./docs/guide/10-production-deploy.md) · [高频报错排障急救](./docs/guide/11-faq.md)
- **查表式开发 Cookbook**：[新增标准业务模块](./docs/cookbook/add-new-module.md) · [10 行暴露受控 MCP 工具](./docs/cookbook/add-mcp-tool.md) · [扩展大模型 Provider 与 WireMock 测试](./docs/cookbook/add-ai-model-provider.md) · [构建零分叉行业商业模板](./docs/cookbook/build-industry-template.md)

---

## 常见问题（FAQ）

<details>
<summary><b>1. BootFather 开源底座真的可以免费用于商业项目吗？收费部分是什么？</b></summary>

可以。本仓库（`BootFather Core`）全部 15 个核心与参考插件模块、`ui-admin` 前端管理台以及 12 篇官方使用文档均采用 **MIT License** 永久开源，个人与企业均可免费商用、闭源二开与私有化部署。商业化部分仅聚焦于 **8 套现成垂直行业无加密完整源码成品**（覆盖 AI 智能客服 RAG、AI SaaS 订阅计费、ChatBI 经营驾驶舱、知识中台与合规审批、纯金融零 AI 多渠道支付对账及 3 套入门科研实战模板）、生产部署避坑手册、信创合规增强插件及企业正式商用授权服务。
</details>

<details>
<summary><b>2. 为什么强制使用 JDK 21 与 Spring Boot 4.2？企业老项目能兼容吗？</b></summary>

Spring Boot 3.5 已于 2026 年停止免费社区安全补丁，面向 2027–2029 的新企业项目首选 Spring Boot 4 + JDK 21 LTS。开启虚拟线程（`spring.threads.virtual.enabled=true`）后，LLM 流式输出、RAG 检索与多步 MCP 工具调用等高 I/O 等待场景可轻松支撑高并发，本仓库已内置 200 并发虚拟线程压测门禁（0 载体线程钉扎死锁）。
</details>

<details>
<summary><b>3. 我只有 MySQL 8，没有 PostgreSQL 或 Milvus，能跑权限感知 RAG 知识库吗？</b></summary>

可以。BootFather 内置 `RoutingVectorStoreSeam` 自动方言路由：使用 PostgreSQL 17 时自动启用原生 `pgvector` HNSW 向量索引；使用 MySQL 8、达梦 DM8 或人大金仓时自动切换为零外部运维的 `JDBC_COSINE` 检索引擎，且同样享受 SQL 前置租户/部门/角色硬隔离。
</details>

<details>
<summary><b>4. 底座会不会偷偷向外部服务器上传数据？企业内网离线环境能用吗？</b></summary>

绝对不会。`bootfather.telemetry.enabled=false` 为强制默认值（由 CI 门禁守护），所有 AI 对话、RAG 溯源与 MCP 工具调用日志仅写入企业自有数据库。搭配内网 Ollama / vLLM 及达梦 DM8 / 人大金仓脚本，可在纯物理隔离内网稳定运行。
</details>

<details>
<summary><b>5. 我们已经部署了 Dify 或 RAGFlow，需要推倒重来吗？</b></summary>

不需要。启用 `bootfather-module-ai-bridge` 插件后，5 分钟即可把现有的 Dify Workflow、RAGFlow 或阿里云百炼应用挂载进 BootFather 管理台，统一套上企业 RBAC 权限、多租户、出站 PII 脱敏与部门 Token 审计账单。
</details>

---

## 透明 Open-Core 生态与 8 套官方商业模板矩阵

- **`BootFather Core`（本仓库）**：采用 **[MIT License](./LICENSE)** 永久开源免费商用，上游依赖与许可证清单详见 [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)。
- **官方网站与免费文档**：[https://bootfather.com](https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-home) · [免费在线文档](https://bootfather.com/docs?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-docs)
- **行业项目模板市场（8 套现货，100% 无加密完整源码）**：[https://bootfather.com/templates](https://bootfather.com/templates?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-templates)（全部基于本底座零分叉扩展，按场景精准裁剪模块，均通过 MySQL 8 & PG 17 双库 E2E、ArchUnit 与多端响应式实测）
- **企业级服务与授权核验**：[https://bootfather.com/enterprise](https://bootfather.com/enterprise?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-enterprise) · [正版授权核验](https://bootfather.com/pricing/verify?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=footer-verify)

| # | 官方无加密商业与实战模板 | 底座装配模式（按需裁剪） | 核心业务闭环 | 详情 |
| :-: | :--- | :--- | :--- | :---: |
| **1** | **企业级 AI 智能客服与权限感知 RAG 工单系统** | 多租户旗舰 + `workflow` | 坐席三栏协同 + 免登录嵌入式组件 + PII 脱敏 + 大额退款 HITL 审批 | [查看](https://bootfather.com/templates/ai-customer-service-rag?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-1) |
| **2** | **全栈 AI SaaS 订阅计费与多租户变现模板** | 多租户旗舰 + `pay` | 团队空间隔离 + 套餐订阅/积分钱包 + AI Studio 计量 + 微信/支付宝/Stripe 回调幂等 | [查看](https://bootfather.com/templates/ai-saas-billing-multitenant?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-2) |
| **3** | **企业安全问数 ChatBI 与经营分析驾驶舱** | 多租户旗舰 + `chatbi` | 自然语言转只读 SQL + JSqlParser AST `AI0301` 拦截 + 经营宽表 ECharts + FastExcel | [查看](https://bootfather.com/templates/chatbi-executive-cockpit?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-3) |
| **4** | **企业知识中台与合规审批工作流系统** | 多租户旗舰 + `workflow` + `social-sso` | 制度库四级隔离 + AI 合规预审标红 + Checkpoint 断点审批 + SoD 校验 + SM3 印章 | [查看](https://bootfather.com/templates/enterprise-knowledge-approval?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-4) |
| **5** | **多渠道微信/支付宝/Stripe 商业收银与对账系统** | **零 Spring AI 纯金融内核** + `pay` | 无 AI 依赖轻量底座 + SM4 商户私钥托管 + HMAC 防重放 + T+1 自动对账 + SoD 退款复核 | [查看](https://bootfather.com/templates/unified-payment-reconciliation?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-5) |
| **6** | **AI 智能文档问答与笔记助手实战模板** | 单租户极简（可热切多租户） | 双栏 Markdown 实时向量化 + PDF/MD 知识库 + `[1]` 溯源问答 + 一键 5 题自测 | [查看](https://bootfather.com/templates/ai-doc-qa-notes-starter?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-6) |
| **7** | **AI 动态表单与智能工单流转实战模板** | 单租户轻量 + `core-codegen` | 自然语言生成 JSON Schema + 免登录公开门户 `/f/:code` + AI 智能分诊 + 9 文件代码生成 | [查看](https://bootfather.com/templates/ai-dynamic-form-ticket-starter?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-7) |
| **8** | **校园科研知识检索与智能助教参考模板** | 单租户轻量 + 课题组 RBAC 隔离 | 课题组文献 SQL 级零泄露隔离 + 苏格拉底/精读双模式助教 + 难点热力图 + 多文献对比矩阵 | [查看](https://bootfather.com/templates/campus-research-rag-assistant?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=tpl-8) |

---

## 作者与开源生态矩阵

由 **程序员鱼皮** 与 **上海鱼鸢网络技术有限公司** 团队原创打造，持续深耕编程教育、AI 编程工具与企业级开源基础设施：

| 项目 / 平台 | 简介 | 链接 |
| :--- | :--- | :--- |
| **BootFather** | AI 时代企业级开源开发底座与行业项目模板平台 | [bootfather.com](https://bootfather.com/?utm_source=github&utm_medium=readme&utm_campaign=bootfather&utm_content=ecosystem) |
| **鱼皮 AI 导航 (`ai-guide`)** | 23K+ Star 的 AI 资源大全、大模型玩法与 Vibe Coding 零基础教程 | [GitHub](https://github.com/liyupi/ai-guide) · [ai.codefather.cn](https://ai.codefather.cn) |
| **编程导航 (`codefather`)** | 程序员一站式编程学习路线、企业级实战项目与技术社区 | [GitHub](https://github.com/liyupi/codefather) · [codefather.cn](https://www.codefather.cn) |
| **面试鸭 (`mianshiya`)** | 1 万+ 企业高频面试真题与 AI 模拟面试平台（面多多） | [GitHub](https://github.com/liyupi/mianshiya) · [mianshiya.com](https://www.mianshiya.com) |
| **VibeFather** | 650+ 原创 Vibe Coding 网站模板库、Agent Skill 与远程 MCP 服务 | [GitHub](https://github.com/liyupi/vibefather) · [vibefather.ai](https://vibefather.ai) |

<p align="center">
  <b>如果 BootFather 帮你省下了数周的企业级 AI 底座研发时间，欢迎点一颗 ⭐ Star 支持开源持续演进！</b>
</p>
