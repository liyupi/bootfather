---
name: bootfather-crud-module
description: Create a 100% clean-room, dual-DB, RBAC-protected full-stack CRUD business module following BootFather architecture, Checkstyle, and ArchUnit redlines.
---

# BootFather 标准全栈 CRUD 业务模块开发技能

当需要在 BootFather 底座中新增一个独立业务实体或业务子模块时，严格按以下 6 步执行，确保零 ArchUnit 违例、零 Checkstyle 告警、MySQL 8 与 PostgreSQL 17 双库原生可跑。

## Step 1：确定领域命名与权限契约（Clean-Room）
- 模块包路径：`com.bootfather.biz.<module>`（或独立扩展模块 `com.bootfather.module.<module>`）
- 物理表名：统一 `bf_biz_<snake_name>`（禁止使用竞品特征表名前缀）
- REST 路由前缀：`/api/v1/<module>/<kebab-name>`
- 权限码规范：`<module>:<resource>:read`（查询）与 `<module>:<resource>:write`（新增/修改/删除）
- 也可先调用 `POST /api/v1/codegen/blueprints/ai-draft` 或 `GET /api/v1/codegen/blueprints/{id}/download` 生成 9 件套骨架再做二次精修。

## Step 2：编写双原生 Flyway 迁移脚本
同时新增两个文件（保持幂等）：
1. `bootfather-server/src/main/resources/db/migration/mysql/V<N>__init_<module>.sql`
   - 必填公共列：`id BIGINT NOT NULL PRIMARY KEY`, `tenant_id BIGINT NOT NULL DEFAULT 0`, `created_at DATETIME`, `created_by VARCHAR(64)`, `updated_at DATETIME`, `updated_by VARCHAR(64)`, `deleted TINYINT NOT NULL DEFAULT 0`, `version INT NOT NULL DEFAULT 0`
   - 使用 `INSERT IGNORE INTO bf_iam_permission (...)` 写入菜单与按钮权限
2. `bootfather-server/src/main/resources/db/migration/postgresql/V<N>__init_<module>.sql`
   - 类型映射：`DATETIME -> TIMESTAMP`、`TINYINT -> SMALLINT`、`MEDIUMTEXT -> TEXT`、`DECIMAL -> NUMERIC`
   - 使用 `CREATE INDEX IF NOT EXISTS ...` 与 `INSERT INTO bf_iam_permission (...) ON CONFLICT DO NOTHING`

## Step 3：编写后端四层代码（严守 ArchUnit 分层）
1. **Domain (`..domain.<Entity>Entity`)**：
   - 继承 `com.bootfather.core.framework.persistence.AuditableEntity`
   - 标注 `@TableName("bf_biz_<snake_name>")`
   - 仅定义业务列，不重复声明基类 8 个审计/租户字段
2. **Mapper (`..mapper.<Entity>Mapper`)**：
   - 标注 `@Mapper`，继承 `BaseMapper<<Entity>Entity>`
3. **Service (`..service.<Entity>Service`)**：
   - 构造器注入 Mapper，使用 `LambdaQueryWrapper`、`Page`、`PageQuery`、`PageResult.from(...)`
   - 写操作标注 `@Transactional(rollbackFor = Exception.class)`
   - 资源不存在抛出 `new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, ...)`
   - 唯一键冲突抛出 `new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, ...)`
4. **Controller (`..web.<Entity>Controller`)**：
   - **严禁注入或导入任何 Mapper**
   - 标注 `@Tag`、`@Operation`、`@RestController`、`@RequestMapping("/api/v1/...")`
   - 每个接口标注 `@SaCheckPermission("...")` 并返回 `ApiResponse<...>`
   - 入参使用 Java `record` + `jakarta.validation.constraints.*`（`@Valid`、`@NotBlank`、`@NotNull`）

## Step 4：编写 Vue 3.5 前端 API 与管理视图
1. `ui-admin/src/api/<kebab-name>.ts`：基于 `import { http, type PageResult } from '@/utils/http'` 封装类型安全的 `list / getById / create / update / remove`。
2. `ui-admin/src/views/<module>/<Entity>View.vue`：
   - 强制使用 `<script setup lang="ts">`，禁止 Options API
   - 使用 Element Plus + TailwindCSS v4（`bf-page-header`、`bf-card`）+ `v-permission="'<module>:<resource>:write'"`

## Step 5：编写自动化单元测试与集成测试
- Service 单测：使用 JUnit 5 + Mockito (`@ExtendWith(MockitoExtension.class)`) 覆盖新增、查询、不存在抛 `RESOURCE_NOT_FOUND`、更新、删除。
- 集成测试：在 `bootfather-server` 中使用 `@SpringBootTest` + `@AutoConfigureMockMvc` 验证真实鉴权、参数校验 `B0101` 与 CRUD 闭环。

## Step 6：执行验收门禁
```bash
mvn clean test
cd ui-admin && pnpm typecheck && pnpm build
```
