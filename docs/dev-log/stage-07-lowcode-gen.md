# Stage 7 开发与验收日志：双模低代码表单引擎、AI 代码生成器与 AI-Coding-Kit (`v0.7.0-lowcode-gen`)

## 1. 本阶段核心架构与设计决策

1. **模式一：轻量 JSON Schema 动态表单引擎（免发版上线）**：
   - `bootfather-core-codegen` 实现 `FormSchemaDsl`（8 种控件类型：`TEXT`/`TEXTAREA`/`NUMBER`/`SELECT`/`DATE`/`SWITCH`/`EMAIL`/`PHONE`）、服务端强校验器 `FormSubmissionValidator` 与表单提交落库（`bf_lc_form_schema` / `bf_lc_form_submission`）。
   - `NaturalLanguageSchemaParser` 支持自然语言一键生成表单 Schema 与代码蓝图（启用真实大模型时经由 `AiGatewayService` 生成，离线模式自动回退至确定性中英双语词典解析器）。
   - **踩坑修复**：排查出 `Map.copyOf(LinkedHashMap)` 会在不同 JVM 启动间随机化迭代顺序，改为 `Collections.unmodifiableMap(linkedMap)` 锁定 100% 确定性词法映射。
2. **模式二：双库逆向探查 + FreeMarker 全栈代码生成器**：
   - `DatabaseTableInspector` 基于标准 JDBC `DatabaseMetaData` 同时支持 MySQL 8 与 PostgreSQL 17 实时读取表与字段，自动剔除 `AuditableEntity` 继承基类字段。
   - 9 套 100% 净室原创 FreeMarker 模板一键输出：`Entity`、`Mapper`、`Service`、`Controller`（含 `@SaCheckPermission` 与 OpenAPI 3.1，不直引 Mapper）、`ServiceTest`、MySQL/PG 双库 DDL + 权限种子 SQL、Vue 3.5 `<script setup lang="ts">` 页面与 TS API 客户端，支持多标签预览与 `.zip` 打包下载。
   - **真编译门禁**：单测直接调用 JDK 21 `ToolProvider.getSystemJavaCompiler()` 对生成的 5 份 Java 源码进行真实 `javac` 编译校验，0 报错通过。
3. **AI-Coding-Kit 交付**：
   - 在 `ai-coding-kit/` 沉淀 `.cursorrules`、3 个核心 Skill（`bootfather-crud-module`、`bootfather-dynamic-form`、`bootfather-mcp-tool`）与业务二开提示词模板，供人类与 AI 代理开箱复用。

## 2. 验收命令与实测结果

```bash
# 1. 后端连续两轮全量构建与测试（含真实 javac 编译生成代码 + MySQL/PG 双库 V7 迁移 + ArchUnit 5/5）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，68/68 tests passed（连续两轮 100% 幂等绿灯）
# - bootfather-core-codegen: 2/2 (含真 javac 编译生成 5 份 Java 文件 0 诊断错误)
# - bootfather-server: 28/28 (含 LowCodeAndCodegenIntegrationTest + PostgresProfileIntegrationTest V7 + ArchUnit 5/5)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 543ms 通过（1176 项中英双语键 100% 对齐）
```
