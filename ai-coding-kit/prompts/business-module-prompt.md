# 实战提示词模板：在 BootFather 上一键扩展完整业务模块

> 将下方提示词中 `{{...}}` 占位符替换为你的真实业务需求，直接发送给 Claude Code / Cursor / Antigravity 即可生成完全符合 BootFather 架构红线的可编译交付代码。

```text
请先阅读仓库根目录的 `AGENTS.md` 以及 `ai-coding-kit/skills/bootfather-crud-module/SKILL.md`，严格遵守 BootFather 的架构铁律（100% 净室原创、Controller 严禁依赖 Mapper、严禁直接 import Spring AI、Jackson 3 使用 `tools.jackson.databind.*`、Checkstyle 零告警、ArchUnit 5/5 全绿）。

现在请在 BootFather 中新增一个企业级业务模块：
- 业务名称：{{例如：合同履约台账}}
- 模块简称（moduleName）：{{例如：contract}}
- Java 包路径：com.bootfather.biz.{{contract}}
- 实体类名：{{ContractLedger}}
- 物理表名：bf_biz_{{contract_ledger}}
- 权限前缀：{{contract:ledger}}
- 核心业务字段：
  1. {{合同编号（contract_code / String / VARCHAR(64) / 必填 / 唯一）}}
  2. {{合同名称（contract_name / String / VARCHAR(128) / 必填 / 可检索）}}
  3. {{签约客户（customer_name / String / VARCHAR(128) / 必填 / 可检索）}}
  4. {{合同总额（total_amount / BigDecimal / DECIMAL(14,2) / 必填）}}
  5. {{签约日期（signed_date / LocalDate / DATE / 必填）}}
  6. {{履约状态（fulfillment_status / String / VARCHAR(32) / DRAFT/ACTIVE/COMPLETED/TERMINATED）}}
  7. {{是否重点项目（key_project / Boolean / TINYINT(1) vs BOOLEAN）}}
  8. {{备注说明（remark / String / VARCHAR(512) / 可选）}}

交付要求：
1. 提供 MySQL 8 与 PostgreSQL 17 两份幂等 Flyway 迁移脚本（含 `bf_iam_permission` 菜单与按钮权限种子）；
2. 编写 `Entity`（继承 `AuditableEntity`）、`Mapper`、`Service`（含唯一性校验与状态流转校验）、`Controller`（含 OpenAPI 3.1 `@Tag/@Operation` 与 `@SaCheckPermission`）；
3. 编写 Vue 3.5 `<script setup lang="ts">` 管理页面与 `@/utils/http` 强类型 API 客户端（使用 Element Plus + TailwindCSS v4 + `v-permission`）；
4. 编写 JUnit 5 + Mockito Service 单元测试，并执行 `mvn clean test` 与 `cd ui-admin && pnpm typecheck && pnpm build` 确保全部 100% 通过。
```
