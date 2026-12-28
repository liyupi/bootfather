# PROJECT_STATE.md — BootFather Core 研发状态跟踪单

> 本文件已随 Stage 0 ➔ Stage 9 及 `v1.1.0`–`v1.2.x` 企业级持续加固同步更新。

## 当前进度

- **当前已完成阶段**：**Stage 9 + v1.2.x 企业级深度红队加固完成**
- **发布版本**：`1.2.0`（`v1.2.8+` 持续加固版：全 15 个 Maven 模块 + `ui-admin` Vue 3.5+ 前端与 MSW v2 离线静态演示及生产零残留门禁 + `ai-coding-kit` + 双库 `V1..V14` 50 张核心与插件表；已完整支撑 20 套商业与实战模板零分叉扩展落地）
- **Git 仓库地址**：[github.com/liyupi/bootfather](https://github.com/liyupi/bootfather)（MIT 永久开源免费商用）
- **历史 GA 基线验收报告**：[DELIVERY_REPORT.md](./DELIVERY_REPORT.md)（`v1.0.0-ga` 首发里程碑快照，后续持续加固见本页与 Git Tag）

## 已真实验证锁定的依赖精确版本

| 组件 | Maven / npm 坐标 | 已验证实测版本 | 备注 |
| :--- | :--- | :--- | :--- |
| JDK | Amazon Corretto | `21.0.6 LTS` | 实测 `spring.threads.virtual.enabled=true`（200 并发压测 100% 虚拟线程） |
| Spring Boot | `org.springframework.boot:spring-boot-starter-parent` | `4.2.0` | Spring Framework 7.1 + Jakarta EE 11 + Jackson 3 |
| Spring AI | `org.springframework.ai:spring-ai-bom` | `2.1.0` | 仅允许在 `bootfather-ai-adapter-springai` 导入（ArchUnit 强制校验） |
| Spring AI Alibaba | `com.alibaba.cloud.ai:spring-ai-alibaba-bom` + `dashscope` + `graph-core` | `2.1.0.1` | 纯模型 SDK + 真实 `StateGraph` Checkpoint 引擎 |
| MyBatis-Plus | `com.baomidou:mybatis-plus-spring-boot4-starter` | `3.5.19` | Boot 4 原生 Starter + 双库/信创方言分页 |
| Sa-Token | `cn.dev33:sa-token-spring-boot4-starter` | `1.46.0` | 内置 `sa-token-jackson3` 适配 Boot 4 |
| Redisson | `org.redisson:redisson` | `4.8.0` | 父 POM 强制锁定 4.8.0 防止传递降级 |
| OpenAPI / Scalar | `org.springdoc:springdoc-openapi-starter-webmvc-scalar` / `-ui` | `3.2.1` | OpenAPI 3.1.0（173 个实时契约路径）+ `/scalar` |
| 国密密码学 | `org.bouncycastle:bcprov-jdk18on` | `1.87` | SM2 / SM3 / SM4-CBC 原生实现 |
| FastExcel / PDFBox / JSqlParser / FreeMarker | `fastexcel` / `pdfbox` / `jsqlparser` / `freemarker` | `1.3.0` / `3.0.8` / `5.4` / `2.3.35` | Excel 导入导出、PDF 抽取、ChatBI AST 门禁、代码生成 |
| ArchUnit / WireMock | `archunit-junit5` / `wiremock-standalone` | `1.5.1` / `3.13.2` | 架构红线门禁与离线确定性 HTTP/SSE 回放 |
| Vue / Vite / TS | `vue` / `vite` / `typescript` / `vue-tsc` | `3.5.46` / `8.4.1` / `5.9.3` / `3.3.14` | 44/44 Vue 文件 100% `<script setup lang="ts">` |
| UI / CSS / i18n | `element-plus` / `tailwindcss` / `vue-i18n` / `@lucide/vue` / `echarts` | `2.14.9` / `4.3.5` / `11.4.25` / `1.85.0` / `6.1.0` | 现代极简暗黑/浅色 Design Tokens + 2046 项中英双语键 |

## 本地开发环境约定端口

- Backend Server：`8080`
- Frontend Vite Dev：`5173`
- Docker MySQL 8.0：`13306`（`root` / `bootfather123`，库 `bootfather`）
- Docker PostgreSQL 17 (`pgvector`)：`15432`（`bootfather` / `bootfather123`，库 `bootfather`）
- Docker Redis 7：`16379`（密码 `bootfather123`）

## 10 阶段里程碑总览（全部完成）

| Stage | Tag | 状态 | 实测摘要 |
| :---: | :--- | :---: | :--- |
| Stage 0 | `v0.0.1-spec` | ✅ 已通过 | 多模块骨架、BOM 核验、ArchUnit、前端壳、双库 Docker（7/7 测试） |
| Stage 1 | `v0.1.0-core` | ✅ 已通过 | 统一契约、双库原生启动、Redisson 4 多级缓存与锁、OpenAPI 3.1/Scalar（16/16 测试） |
| Stage 2 | `v0.2.0-auth` | ✅ 已通过 | Sa-Token RBAC、行级数据权限、路径防绕过、SM2/3/4、5 大 IAM 前端页（30/30 测试） |
| Stage 3 | `v0.3.0-tenant-infra` | ✅ 已通过 | 可开关多租户（ON/OFF 实测）、字典/参数/FastExcel/OSS/任务/公告与 6 页（40/40 测试） |
| Stage 4 | `v0.4.0-ai-gateway` | ✅ 已通过 | AI 防腐层、Spring AI 2.1 多模型/SSE/Fallback、PII/注入/配额护栏与 WireMock 回放（54/54 测试） |
| Stage 5 | `v0.5.0-ai-rag` | ✅ 已通过 | 权限感知 RAG（PG 原生 `pgvector` + MySQL 向量双路径、跨部门防越权实测、PDF 解析）（62/62 测试） |
| Stage 6 | `v0.6.0-ai-mcp-agent` | ✅ 已通过 | 双向受控 MCP（鉴权/越权阻断/步数熔断/远程发现）+ Spring AI Alibaba 2.1 `StateGraph` 断点续传（65/65 测试） |
| Stage 7 | `v0.7.0-lowcode-gen` | ✅ 已通过 | 动态表单 DSL + 自然语言生成 + FreeMarker 双库代码生成器（真 `javac` 编译通过）+ `ai-coding-kit`（68/68 测试） |
| Stage 8 | `v0.8.0-biz-plugins` | ✅ 已通过 | 5 大可插拔扩展模块（AI Bridge / ChatBI AST / Pay / Social SSO / Workflow HITL）与可逆卸载验收（115/115 测试） |
| Stage 9 | `v1.0.0-ga` → `v1.2.8+` | ✅ 已通过 | 双库 `V1..V14`（50 表）+ DM8/金仓全量脚本、200 并发虚拟线程压测（零 Carrier 钉扎死锁）、SSE 异常内容协商与 `NoticeSseHub` 滑动淘汰加固、前端 MSW v2 离线静态演示与生产零残留门禁、6 重防回归门禁（279+ 项测试）、CI/Renovate、独立合规终审、全链路视觉回归，并零拷贝支撑全部 20 套商业与实战模板通过 MySQL 8 & PG 17 双库及四端响应式验证 |
