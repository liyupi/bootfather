# BootFather AI Coding Kit

> **AI-Coding-First 工程开发套件**：让 Claude Code、Cursor、Antigravity、Codex、TRAE 等任意 AI 编程代理与团队工程师，开箱即用地按照 BootFather 架构红线、安全基线与双原生数据库规范，高质量扩展业务模块、动态表单、权限感知 RAG 应用与受控 MCP 工具。

## 目录结构

```text
ai-coding-kit/
├── README.md                                  # 套件使用指南与协作工作流
├── .cursorrules                               # Cursor / IDE 级最高架构与编码纪律（同步对齐根 AGENTS.md）
├── skills/
│   ├── bootfather-crud-module/SKILL.md        # 技能：按 BootFather 规范新建标准全栈 CRUD 业务模块
│   ├── bootfather-dynamic-form/SKILL.md       # 技能：设计 JSON Schema 动态表单与自定义校验规则
│   └── bootfather-mcp-tool/SKILL.md           # 技能：通过 @BootFatherMcpTool 暴露受控企业级 MCP 工具
└── prompts/
    ├── business-module-prompt.md              # 实战提示词模板：从需求描述一键生成合规业务模块
    └── rag-knowledge-app-prompt.md            # 实战提示词模板：搭建部门权限感知 RAG 知识问答应用
```

## 快速接入方式

### 1. 在 Cursor / Windsurf / TRAE 中启用规则
将 `ai-coding-kit/.cursorrules` 复制到业务子项目根目录（或与仓库根目录 `AGENTS.md` / `CLAUDE.md` 联动使用），即可自动约束 AI 生成代码遵循：
- **AI 防腐层隔离**：禁止业务模块直接 `import org.springframework.ai.*` 或 `com.alibaba.cloud.ai.*`；
- **严格分层**：Controller 严禁直接依赖 Mapper，必须经由 Service 编排；
- **纯 Jakarta EE 11 + Jackson 3**：Spring Boot 4.2 下统一使用 `jakarta.*` 与 `tools.jackson.databind.*`；
- **双原生数据库**：同步产出 MySQL 8 与 PostgreSQL 17 幂等 Flyway 迁移脚本；
- **现代前端标准**：Vue 3.5 `<script setup lang="ts">` + Element Plus + TailwindCSS v4 + `v-permission`。

### 2. 在 Antigravity / Claude Code / Codex 中加载 Skills
直接将 `ai-coding-kit/skills/*` 链接或复制到你的 `.agents/skills/`（或 `.claude/skills/`）目录，AI 代理将在开发 CRUD 模块、动态表单或 MCP 工具时自动按步骤读取并执行验收门禁。

### 3. 配合 BootFather 内置双模代码生成器（推荐组合工作流）
1. 在管理台 **「低代码与研发提效 ➔ 代码生成器」** 通过自然语言起草蓝图或自省现有 MySQL/PostgreSQL 物理表；
2. 点击 **预览 / 下载 ZIP** 获取已通过 JDK 21 编译与 Checkstyle 规范的 9 件套初始源码；
3. 将源码解压至目标模块后，结合 `ai-coding-kit/prompts/*.md` 让 AI 代理补充复杂领域规则、状态机、跨模块事件与端到端集成测试；
4. 执行标准双门禁验收：

```bash
# 后端 Checkstyle + 编译 + 单元测试 + ArchUnit 5 条架构红线 + 双库集成测试
mvn clean test

# 前端 TypeScript 类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
```

## 合规与安全基线提醒
- **100% 净室原创**：严禁从第三方脚手架复制代码、SQL 或命名（禁止出现任何竞品特征类名与表名）。
- **默认零遥测**：所有 AI 事件流仅记录在企业自有数据库的 `bf_ai_event_log`，禁止未经显式授权的外部上报。
- **默认强鉴权**：所有新建 REST 接口必须标注 `@SaCheckPermission`，所有高危 MCP 工具必须标注风险等级与细粒度权限码。
