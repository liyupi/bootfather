# Stage 3 开发与验收日志：可开关 SaaS 多租户与核心基础设施闭环 (`v0.3.0-tenant-infra`)

## 1. 本阶段核心架构与设计决策

1. **真正可开关的 SaaS 多租户隔离（`bootfather-core-tenant`）**：
   - 通过 `bootfather.tenant.enabled=true/false` 一键切换：开启时自动通过 Stage 1 预留的 `MyBatisPlusInterceptorCustomizer` 在分页拦截器之前注入 `TenantLineInnerInterceptor`；关闭时彻底不装配多租户拦截器与过滤器，实现单租户企业零感知。
   - `TenantResolutionFilter` 强制校验非平台租户账号伪造 `X-Tenant-Id` 越权攻击，直接返回 HTTP 403 `T0101`（`TENANT_ISOLATION_VIOLATION`）。
   - `TenantContext` 提供 `executeAsTenant(...)` 与 `executeIgnoringTenant(...)` 安全作用域（`finally` 自动还原），并配套 `TenantAwareStpInterface` 保障平台超级管理员切换租户视图时权限校验不误判。
2. **基础设施能力缝隙（`bootfather-core-infra`）**：
   - **对象存储 Seam**：`ObjectStorageProvider` 接口 + 默认零配置防路径穿越的 `LocalDiskStorageProvider` + 可按配置切换的 `S3CompatibleStorageProvider`（基于 MinIO 9.0.4，兼容阿里云 OSS / 腾讯云 COS / MinIO）。
   - **FastExcel 真实二进制导入导出**：`GET /api/v1/infra/params/export` 与 `POST /api/v1/infra/params/import` 实测完整 `.xlsx` 生成与上传回写。
   - **集群安全定时任务**：`JobHandlerSeam` + `DistributedLockService` 互斥执行，并持久化 `bf_infra_job_execution` 执行流水。
   - **通知通道 Seam**：`NotificationChannelSeam` 默认采用脱敏本地日志实现（恪守零静默外发铁律）。
   - **踩坑记录**：`io.minio:minio:9.0.4` 依赖 OkHttp 5.5.1 KMP 制品在 Maven 解析时需显式在父 POM `<dependencyManagement>` 声明 `com.squareup.okhttp3:okhttp-jvm:5.5.1`，已根因修复。
3. **前端 Stage 3 六大治理视图**：
   - 新增租户管理、左右分栏数据字典、系统参数（含真实 Excel 导入导出）、文件存储（拖拽上传与 SHA-256 展示）、通知公告与定时任务（含执行历史抽屉），中英双语键 100% 对齐（348 项）。

## 2. 验收命令与实测结果

```bash
# 1. 后端连续两轮全量构建与测试（含多租户开启/关闭双模式、双库 V3 迁移、ArchUnit、Checkstyle）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，40/40 tests passed（连续两轮 100% 幂等绿灯）
# - bootfather-core-framework: 7/7
# - bootfather-core-auth: 7/7
# - bootfather-core-tenant: 2/2
# - bootfather-core-infra: 2/2
# - bootfather-server: 22/22 (ArchUnit 5, Auth 7, MySQL 3, PG 1, TenantEnabled 2, TenantDisabled 1, Infra 3)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 380ms 通过
```
