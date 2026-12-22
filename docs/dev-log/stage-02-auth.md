# Stage 2 开发与验收日志：Sa-Token RBAC、等保三级基线与 IAM 系统闭环 (`v0.2.0-auth`)

## 1. 本阶段核心架构与设计决策

1. **认证内核与身份目录解耦（Capability Seam）**：
   - `bootfather-core-auth` 仅依赖 `IdentityDirectorySeam` 契约，不反向耦合 `bootfather-core-system` 的数据表结构，便于企业后续无缝对接外部 LDAP / OIDC / IAM 目录。
   - `SaTokenOperatorContextProvider` 自动将当前登录人、租户与部门注入 `core-framework` 的审计填充链。
2. **等保三级安全基线与 CVE-2026-82533 路径防绕过加固**：
   - `PathNormalizationSecurityFilter` 位于 Sa-Token 之前，直接阻断 `..`、`//`、`;`、`%2e`、`%2f`、`%5c`、`%00` 等路由鉴权绕过载荷，并对写请求的跨站 `Origin` 执行白名单校验与安全响应头注入。
   - `LoginAttemptGuard`（连续 5 次失败锁 15 分钟，HTTP 423）、`PasswordPolicyValidator`（强口令与弱口令黑名单）、`SmCryptoToolkit`（BouncyCastle 1.87 原生 SM2/SM3/SM4-CBC）全量落地。
   - 种子账号口令在首次启动时由 `IamBootstrapInitializer` 动态生成独立随机盐 SM3 哈希，避免在 SQL 脚本中硬编码固定密文。
3. **RBAC + 行级数据权限 + 前端动态路由与按钮级指令**：
   - 后端支持 `ALL / DEPT_AND_CHILDREN / DEPT_ONLY / SELF_ONLY` 行级数据权限（利用部门物化路径 `ancestors` 高效展开子部门，MySQL/PG 通用）。
   - 前端提供极简登录页、`auth` Pinia 状态、`v-permission` 按钮级权限指令、动态菜单树及用户/角色/菜单/部门/安全审计 5 大管理台。

## 2. 验收命令与实测结果

```bash
# 1. 后端 Checkstyle + 全量单测 + 双库集成测试 + ArchUnit（并复跑验证幂等性）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，30/30 tests passed
# - bootfather-core-framework: 7/7
# - bootfather-core-auth: 7/7 (SmCryptoToolkitTest 3 + SecurityHardeningTest 4)
# - bootfather-server: 16/16 (AuthAndRbacIntegrationTest 7 + MysqlProfileIntegrationTest 3 + PostgresProfileIntegrationTest 1 + ArchitectureGuardTest 5)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 365ms 通过
```
