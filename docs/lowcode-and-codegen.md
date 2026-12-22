# 双模低代码、全栈代码生成与 AI-Coding-Kit

> [返回总览](../README.md) · [系统架构](./architecture.md) · [新增标准模块 Cookbook](./cookbook/add-new-module.md) · [构建商业行业模板 Cookbook](./cookbook/build-industry-template.md)

为了同时兼顾**“高频简单业务免发版上线”**与**“核心复杂业务零黑盒源码可控”**，BootFather 在 `bootfather-core-codegen` 中内置**双模低代码体系**，并配套 `ai-coding-kit/` 面向现代 AI Coding Agent 提效。

---

## 1. 模式一：轻量 JSON Schema 动态表单引擎（免发版上线）

适用于活动报名、IT 报修、采购申领、意见反馈等需要随时调整字段而不想重新编译发版的业务场景。

### 核心能力

- **结构化 DSL（`FormSchemaDsl`）**：支持 8 种企业级高频控件类型：`TEXT`、`TEXTAREA`、`NUMBER`、`SELECT`、`DATE`、`SWITCH`、`EMAIL`、`PHONE`，支持必填、最小/最大长度、数值范围、正则与枚举选项校验；
- **服务端强校验（`FormSubmissionValidator`）**：所有表单提交数据在入库 `bf_lc_form_submission` 前均在服务端按最新 Schema 强制校验，杜绝绕过前端提交脏数据；
- **自然语言一键生成表单（`NaturalLanguageSchemaParser`）**：输入中文或英文需求描述（如 *“创建一个设备领用申请表，包含领用人、联系电话、邮箱、资产类型、数量、领用日期和备注”*），启用真实大模型时经 `AiGatewayService` 生成标准 DSL，离线无 Key 环境自动回退至确定性中英双语词典解析器，开箱即可产出规范 Schema。

### 动态表单 REST API（`LowCodeFormController`）

| 端点 | 权限码 | 说明 |
| :--- | :--- | :--- |
| `GET / POST / PUT / DELETE /api/v1/lowcode/forms` | `lowcode:form:read` / `write` | 动态表单定义 CRUD（`bf_lc_form_schema`） |
| `POST /api/v1/lowcode/forms/ai-generate` | `lowcode:form:write` | 根据自然语言描述一键生成 `FormSchemaDsl` |
| `GET /api/v1/lowcode/forms/{id}/submissions` | `lowcode:form:read` | 分页查看已填报业务数据 |
| `POST /api/v1/lowcode/forms/{id}/submissions` | `lowcode:form:read` | 按 Schema 服务端严格校验并提交数据 |
| `DELETE /api/v1/lowcode/forms/submissions/{subId}` | `lowcode:form:write` | 逻辑删除单条提交记录 |

---

## 2. 模式二：双库逆向自省 + FreeMarker 9 文件全栈代码生成器

适用于需要长期迭代、含复杂领域规则、希望 100% 掌控可读源码且完全符合 BootFather 架构规范的标准业务模块。

### 工作流全景

1. **来源 A（活跃数据库逆向自省）**：`DatabaseTableInspector` 基于标准 JDBC `DatabaseMetaData` 实时探测当前运行的 MySQL 8 或 PostgreSQL 17 物理表与字段类型，自动映射 Java/TS 类型并智能跳过 `AuditableEntity` 已继承的基类公共列（`id`、`tenant_id`、`created_at/by`、`updated_at/by`、`deleted`、`version`）；
2. **来源 B（自然语言 AI 起草蓝图）**：调用 `POST /api/v1/codegen/blueprints/ai-draft`，直接从一段业务需求生成完整代码蓝图；
3. **多标签实时预览与 ZIP 打包下载**：基于 9 套 100% 净室原创 FreeMarker 2.3.35 模板一键生成全栈代码，所有生成的 Java 代码均已通过 JDK 21 `ToolProvider.getSystemJavaCompiler()` 真实 `javac` 零诊断错误编译门禁与 ArchUnit 规范检验！

### 生成的 9 份全栈源码清单

| # | FreeMarker 模板 | 生成产物说明 | 架构合规亮点 |
| :-: | :--- | :--- | :--- |
| 1 | `Entity.java.ftl` | MyBatis-Plus 实体类 | 继承 `AuditableEntity`，自动配置 `@TableName` |
| 2 | `Mapper.java.ftl` | MyBatis-Plus Mapper 接口 | 继承 `BaseMapper<T>`，纯净数据访问层 |
| 3 | `Service.java.ftl` | 领域业务编排 Service | 承载分页、CRUD、参数与冲突校验 |
| 4 | `Controller.java.ftl` | REST API 控制器 | 标注 `@SaCheckPermission`、OpenAPI 3.1 `@Tag`/`@Operation`、统一 `ApiResponse<T>`，**严禁直引 Mapper** |
| 5 | `ServiceTest.java.ftl` | JUnit 5 单元测试 | 预置 CRUD 基础行为与断言骨架 |
| 6 | `MigrationMysql.sql.ftl` | MySQL 8.x Flyway 迁移脚本 | 幂等建表 + 菜单/按钮权限种子 |
| 7 | `MigrationPostgres.sql.ftl` | PostgreSQL 17 Flyway 迁移脚本 | 与 MySQL 同构的幂等建表 + 权限种子 |
| 8 | `ApiClient.ts.ftl` | TypeScript API 客户端 | 强类型接口定义，复用 `src/utils/http.ts` |
| 9 | `AdminView.vue.ftl` | Vue 3.5 管理台视图 | 全量 `<script setup lang="ts">` + Element Plus + TailwindCSS v4 + `v-permission` 按钮鉴权 |

### 代码生成器 REST API（`CodegenController`）

| 端点 | 权限码 | 说明 |
| :--- | :--- | :--- |
| `GET /api/v1/codegen/tables` | `codegen:manage:read` | 列出当前活跃数据库的所有业务物理表 |
| `GET /api/v1/codegen/tables/{tableName}/columns` | `codegen:manage:read` | 自省指定物理表业务列（自动过滤基类列） |
| `GET / POST / PUT / DELETE /api/v1/codegen/blueprints` | `codegen:manage:read` / `write` | 管理代码生成蓝图（`bf_codegen_blueprint`） |
| `POST /api/v1/codegen/blueprints/ai-draft` | `codegen:manage:write` | 根据自然语言需求一键起草代码蓝图 |
| `GET /api/v1/codegen/blueprints/{id}/preview` | `codegen:manage:read` | 实时预览 9 份生成文件完整源码 |
| `GET /api/v1/codegen/blueprints/{id}/download` | `codegen:manage:read` | 打包下载 `.zip` 完整全栈代码压缩包 |

---

## 3. AI-Coding-Kit 使用指南（`ai-coding-kit/`）

BootFather 是 **AI-Coding-First** 仓库，仓库根目录内置 `AGENTS.md`（`CLAUDE.md` 软链指向它），并在 [`ai-coding-kit/`](../ai-coding-kit/README.md) 提供了可直接复用到业务子项目的 AI 代理套件：

```text
ai-coding-kit/
├── README.md                                  # 套件接入与协作流程说明
├── .cursorrules                               # Cursor / Windsurf / TRAE 规则文件
├── skills/
│   ├── bootfather-crud-module/SKILL.md        # 技能：按架构红线新建全栈 CRUD 模块
│   ├── bootfather-dynamic-form/SKILL.md       # 技能：设计 JSON Schema 动态表单与校验
│   └── bootfather-mcp-tool/SKILL.md           # 技能：用 @BootFatherMcpTool 暴露受控工具
└── prompts/
    ├── business-module-prompt.md              # 实战提示词：需求描述 -> 合规业务模块
    └── rag-knowledge-app-prompt.md            # 实战提示词：快速搭建部门权限感知 RAG 应用
```

### 推荐“代码生成器 + AI Agent”黄金协作流

1. 在管理台 **「低代码与研发提效 ➔ 代码生成器」** 用自然语言起草或逆向表生成 9 件套规范初始骨架，下载 ZIP 解压到目标模块；
2. 将 `ai-coding-kit/.cursorrules` 与 `ai-coding-kit/skills/*` 加载到你的 AI IDE（Cursor / Claude Code / Antigravity / Codex / TRAE）；
3. 使用 `ai-coding-kit/prompts/business-module-prompt.md` 指导 AI 在既定骨架上补充复杂领域状态机、权限规则与端到端测试；
4. 运行双门禁验收确保 0 违规、0 编译错误：

```bash
mvn clean test
cd ui-admin && pnpm typecheck && pnpm build
```
