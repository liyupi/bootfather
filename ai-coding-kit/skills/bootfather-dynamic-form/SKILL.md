---
name: bootfather-dynamic-form
description: Design, generate, validate, and embed BootFather lightweight JSON Schema dynamic forms via Mode A low-code APIs without heavy drag-and-drop boilerplate.
---

# BootFather 轻量化 JSON Schema 动态表单设计技能

适用于快速落地审批单、领用申请、反馈登记、巡检记录等高频表单业务，免建物理表即可获得严格后端校验、租户隔离持久化与前端动态渲染能力。

## 1. 标准 `FormSchemaDsl` JSON 契约

支持 8 种原生字段类型：`TEXT`、`TEXTAREA`、`NUMBER`、`SELECT`、`DATE`、`SWITCH`、`EMAIL`、`PHONE`。

```json
{
  "formCode": "expense-claim",
  "formName": "差旅费用报销申请表",
  "description": "部门差旅与办公费用报销登记单",
  "fields": [
    {
      "fieldKey": "applicantName",
      "label": "报销人姓名",
      "fieldType": "TEXT",
      "required": true,
      "placeholder": "请输入真实姓名",
      "minLength": 2,
      "maxLength": 64
    },
    {
      "fieldKey": "expenseAmount",
      "label": "报销金额（元）",
      "fieldType": "NUMBER",
      "required": true,
      "min": 1,
      "max": 50000
    },
    {
      "fieldKey": "department",
      "label": "成本归属部门",
      "fieldType": "SELECT",
      "required": true,
      "defaultValue": "研发工程中心",
      "options": ["研发工程中心", "财务合规中心", "产品运营中心"]
    },
    {
      "fieldKey": "contactPhone",
      "label": "联系电话",
      "fieldType": "PHONE",
      "required": true
    },
    {
      "fieldKey": "contactEmail",
      "label": "通知邮箱",
      "fieldType": "EMAIL",
      "required": false
    },
    {
      "fieldKey": "expenseDate",
      "label": "费用发生日期",
      "fieldType": "DATE",
      "required": true
    },
    {
      "fieldKey": "urgent",
      "label": "是否加急打款",
      "fieldType": "SWITCH",
      "required": false,
      "defaultValue": false
    },
    {
      "fieldKey": "remark",
      "label": "报销事由说明",
      "fieldType": "TEXTAREA",
      "required": false,
      "maxLength": 500
    }
  ]
}
```

## 2. 推荐开发与验证流程
1. **自然语言起草 DSL**：调用 `POST /api/v1/lowcode/forms/ai-generate`（需 `lowcode:form:write` 权限），传入中文或英文需求文本；当配置真实 LLM 时经由 `AiGatewayService` 生成，零密钥环境自动降级为确定性双语规则解析器。
2. **保存与发布表单**：调用 `POST /api/v1/lowcode/forms` 持久化至 `bf_lc_form_schema`，`status` 设为 `ACTIVE`。
3. **填报与严格后端校验**：
   - 普通员工（拥有 `lowcode:form:read`）即可通过 `POST /api/v1/lowcode/forms/{id}/submissions` 提交数据；
   - `FormSubmissionValidator` 强制执行必填校验、长度校验、数值范围校验、下拉枚举白名单校验、手机号/邮箱正则校验与日期格式校验；
   - 任何不合法数据将返回 HTTP 400 + 错误码 `B0101`（`VALIDATION_FAILED`），拒绝脏数据入库。
4. **查询提交明细**：通过 `GET /api/v1/lowcode/forms/{id}/submissions?page=1&pageSize=20` 分页检索，每条记录自动附带 `submitterId`、`submitterName` 与结构化 `data` 对象。

## 3. 设计避坑指南
- `fieldKey` 必须以英文字母开头，仅含字母/数字/下划线，同一表单内不可重复；
- `SELECT` 字段务必提供非空 `options` 数组，后端提交校验会严格限制枚举取值；
- 若业务需要关联复杂多表事务或高性能索引统计，请切换至 Mode B（代码生成器）落地独立物理表模块。
