# Stage 0 开发与验收日志：工程规范、BOM 核验与骨架落地 (`v0.0.1-spec`)

## 1. 本阶段核心架构决策

1. **真实依赖坐标先核验（防幻觉）**：
   - 通过 Maven Central 实测核验 `spring-boot-starter-parent:4.2.0`、`spring-ai-bom:2.1.0`、`spring-ai-alibaba-bom:2.1.0.1`、`mybatis-plus-spring-boot4-starter:3.5.19`、`sa-token-spring-boot4-starter:1.46.0`、`redisson-spring-boot-starter:4.8.0`、`springdoc-openapi-starter-webmvc-scalar:3.2.1` 全部真实可用且互相兼容。
   - **踩坑与根因修复**：
     - 发现 `spring-ai-alibaba-starter-dashscope:2.1.0.1` 会强制触发 `DashScopeAudioSpeechAutoConfiguration`，在未配置 `DASHSCOPE_API_KEY` 的本地裸跑环境下直接导致应用启动失败；改用纯模型库 `spring-ai-alibaba-dashscope:2.1.0.1`，既保留全部通义百炼 SDK 能力，又确保无密钥零门槛本地启动与后续动态多模型路由可控。
     - 发现 `spring-ai-alibaba-graph-core:2.1.0.1` 传递引入 `redisson:3.52.0`，在父 POM `<dependencyManagement>` 显式锁定 `redisson:4.8.0` 并在适配器模块中排除旧传递依赖，防止版本冲突。
     - 前端 `lucide-vue-next@1.0.0` 已标记弃用，切换至官方新包 `@lucide/vue@1.85.0`；补充 `@types/node` 解决 `vite.config.ts` 类型检查报错。
2. **集中化品牌与零静默遥测**：
   - 后端收敛至 `BrandProperties`（`bootfather.brand.*`），前端收敛至 `ui-admin/src/config/brand.ts`，杜绝品牌硬编码散落。
   - 默认显式声明 `bootfather.telemetry.enabled=false`。
3. **5 条 ArchUnit 架构红线落地**：
   - 仅允许 `..adapter.springai..` 导入 `org.springframework.ai..` 与 `com.alibaba.cloud.ai..`；
   - 严禁 Controller 直接依赖 Mapper；
   - 严禁历史 `javax.servlet..` / `javax.persistence..`；
   - 严禁竞品特征命名；
   - 严禁平级可选插件模块之间横向耦合。

## 2. 本阶段核心产物

- 父子 Maven 工程：`pom.xml`、`bootfather-core-framework`、`bootfather-ai-adapter-springai`、`bootfather-server`
- 工程质量门禁：`config/checkstyle/checkstyle.xml`、`ArchitectureGuardTest`
- Vue 3.5+ 前端底座：`ui-admin/`（`<script setup lang="ts">` + Element Plus + TailwindCSS v4 + 暗黑模式 + 中英双语 i18n）
- 双库 Docker Compose：`deploy/docker-compose.mysql.yml`、`deploy/docker-compose.pg.yml`、`deploy/docker-compose.all.yml`
- 仓库治理：`AGENTS.md`、`CLAUDE.md -> AGENTS.md`、`LICENSE`（MIT）、`THIRD_PARTY_NOTICES.md`、`README.md`、`README_EN.md`、`.env.example`

## 3. 验收命令与实测结果

```bash
# 1. 后端 Checkstyle + 编译 + 单元测试 + ArchUnit 门禁
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，7/7 tests passed (Smoke 2 + ArchUnit 5)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 322ms 通过

# 3. 双库与 Redis Docker 环境一键拉起验证
docker compose -f deploy/docker-compose.all.yml up -d
# 验证 MySQL 8.0 (13306)、PostgreSQL 17 + pgvector (15432)、Redis 7 (16379) 全部 healthy
```
