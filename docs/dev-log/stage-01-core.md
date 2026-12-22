# Stage 1 开发与验收日志：核心框架底座、双库原生启动与 OpenAPI 3.1 (`v0.1.0-core`)

## 1. 本阶段核心架构与设计决策

1. **统一契约与分段错误码（100% 净室原创）**：
   - 确立 OpenAPI 3.1 统一响应体 `ApiResponse<T>(code, message, data, traceId, timestamp)` 与统一分页结构 `PageResult<T>(items, total, page, pageSize, totalPages)`。
   - 建立分段语义错误码 `ErrorCode` + `StandardErrorCode`（`0`=成功，`A`=鉴权，`B`=业务输入，`T`=多租户，`AI`=AI 治理，`S`=系统内部）。
   - `GlobalExceptionHandler` 以 `LOWEST_PRECEDENCE` 兜底注册，为 Stage 2 `core-auth` 留出高优先级异常切面空间，且绝不向外暴露内部堆栈。
2. **TraceId 防日志注入（Log Forging 防护）**：
   - `TraceIdFilter` 严格校验外部传入 `X-Trace-Id` 仅允许 `^[a-zA-Z0-9\-_]{8,64}$`，拦截恶意 CRLF 注入，统一回写响应头并在 `finally` 清理 MDC。
3. **MyBatis-Plus Boot 4 双库方言与可扩展拦截器缝隙**：
   - 抽象 `AuditableEntity`（雪花 ID + `tenantId` + `createdAt/By` + `updatedAt/By` + `deleted` + `version`）与 `OperatorContextProvider` 能力缝隙，避免 `core-framework` 反向依赖认证/多租户模块。
   - `DatabaseDialectDetector` 自动探测 MySQL / PostgreSQL (`nativePgVector=true`) / 达梦 DM8 / 人大金仓 / OceanBase / H2 方言。
   - 预留 `MyBatisPlusInterceptorCustomizer` 缝隙确保 Stage 3 多租户拦截器必然排在 `PaginationInnerInterceptor` 之前，并开启 `BlockAttackInnerInterceptor` 阻断全表误删。
4. **Redisson 4.8.0 + L1/L2 多级缓存与分布式锁**：
   - `DistributedLockService` 缝隙由 `RedissonDistributedLockService`（真实 Redis 模式）与 `LocalFallbackLockService`（无 Redis 单测降级）双向实现。
   - `MultiLevelCacheService` 采用 Caffeine L1 + Redisson L2，并使用 Jackson 3 JSON 文本序列（`StringCodec`）杜绝 JDK 反序列化漏洞。
5. **OpenAPI 3.1 + Scalar + 现代前端底座**：
   - 集成 `springdoc-openapi-starter-webmvc-scalar:3.2.1` + `-ui:3.2.1`，元信息统一读取 `BrandProperties`。
   - 前端落地 `src/utils/http.ts` 拦截器（自动解包 `ApiResponse`、透传 `Authorization` 与 `X-Tenant-Id`）与极简现代 `AdminLayout.vue`。

## 2. 验收命令与实测结果

```bash
# 1. 后端 Checkstyle + 核心框架单测 + MySQL 8 实测 + PostgreSQL 17 (pgvector) 实测 + Redis 7 实测 + ArchUnit
mvn clean test
# 结果：BUILD SUCCESS
# - bootfather-core-framework: 7/7 tests passed
# - bootfather-server: 9/9 tests passed (MysqlProfileIntegrationTest 3 + PostgresProfileIntegrationTest 1 + ArchitectureGuardTest 5)
# - Checkstyle: 0 violations

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 314ms 通过
```
