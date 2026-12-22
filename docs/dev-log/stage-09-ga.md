# Stage 9 开发与验收日志：v1.0.0 GA 开源正式版收口、信创兼容、虚拟线程压测与终审 (`v1.0.0-ga`)

## 1. 本阶段核心收口内容

1. **信创数据库兼容脚本与方言单测（达梦 DM8 / 人大金仓 KingbaseES / OceanBase）**：
   - 输出 4 套完整初始化 SQL：`docs/sql/mysql/bootfather-mysql-full.sql`、`docs/sql/postgresql/bootfather-pg-full.sql`、`docs/sql/dm8/bootfather-dm8-init.sql`、`docs/sql/kingbase/bootfather-kingbase-init.sql`（100% 覆盖全部 **42 张 `bf_*` 表**），并在真实 MySQL 8、PostgreSQL 17 (`pgvector`) 与无 `pgvector` 环境完成连续两次幂等执行验证。
   - 新增 `application-dm8.yml`、`application-kingbase.yml` 与 `XinchuangDialectCompatibilityTest`（实测 `DatabaseDialectDetector`、MyBatis-Plus DM/KingbaseES 分页 SQL 改写、42 表结构完整性与零 MySQL 专有语法校验）。
2. **JDK 21 虚拟线程高并发压测验证（`VirtualThreadConcurrencyTest`）**：
   - 在真实嵌入式 Tomcat（`spring.threads.virtual.enabled=true`）+ MySQL 8 + Redis 7 下发起 200 并发虚拟线程混合请求（公开元信息 + 鉴权 `/auth/me` + AI 对话），实测 **200/200 HTTP 200（100% 成功）**、`virtualThreadActive=true`、**0 次跨线程 TraceId MDC 串扰**，吞吐 **155.68 req/s**、平均延迟 **616.26 ms**、P95 **1,149.05 ms**。
3. **CI/CD、Renovate 分层自动升级与 AI 自愈 PR 工作流**：
   - 交付 `.github/workflows/ci.yml`（双库 + Redis 集成门禁 + 核心 8 模块可逆编译 + 前端构建 + 净室/零遥测静态扫描）、`.github/workflows/ai-self-heal-upgrade.yml`（限定仅修复唯一防腐适配器 `bootfather-ai-adapter-springai`）与 `renovate.json`。
4. **完整中英文文档、查表式 Cookbook 与全量合规终审**：
   - 打磨高颜值 `README.md` / `README_EN.md`、6 篇完整 `docs/*.md` 技术手册、4 篇 `docs/cookbook/*.md` 速查指南与覆盖全部 34 项直接 Maven 依赖 + 17 项直接 npm 依赖的 `THIRD_PARTY_NOTICES.md`。
   - **独立审计复核与修复**：独立合规审计子代理检查 `archunit-1.5.1.jar` 字节码后发现 `ArchitectureGuardTest.forbidCompetitorSignatureClassNames` 中 `.should(A).andShould(B)` 语义为 `NEVER(A AND B)`，立即修复为独立规则叠加大小写不敏感全量校验；同步加固 `.github/workflows/ci.yml` 扫描词表并重命名测试局部变量。
5. **1.0.0 GA 升版与实机 JAR 双库 Live 冒烟**：
   - 全 15 个 Maven POM 升版至 `1.0.0`，生成可执行包 `bootfather-server/target/bootfather-server-1.0.0.jar`（205 MB），分别启动 `--spring.profiles.active=mysql`（18081）与 `--spring.profiles.active=pg`（18082），实测 OpenAPI 3.1（114 个路径）、Scalar 200、登录、RBAC 动态菜单、AI PII 脱敏、RAG（`JDBC_COSINE` 与 `PGVECTOR_NATIVE`）、MCP JSON-RPC 与 ChatBI 全部返回 200。

## 2. 验收命令与实测结果

```bash
# 1. 全 15 模块 GA 构建、Checkstyle、单测、ArchUnit、双库集成、信创校验与 200 并发虚拟线程压测
mvn clean package
# 结果：BUILD SUCCESS — 15/15 modules，0 Checkstyle violations，120/120 tests passed

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 619ms 通过（28/28 <script setup lang="ts">，1550/1550 中英双语键）

# 3. 实机可执行 JAR 双库 Live 冒烟
java -jar bootfather-server/target/bootfather-server-1.0.0.jar --spring.profiles.active=mysql
java -jar bootfather-server/target/bootfather-server-1.0.0.jar --spring.profiles.active=pg
# 结果：MySQL 8 与 PostgreSQL 17 pgvector 双路径核心接口全部 HTTP 200 通过
```
