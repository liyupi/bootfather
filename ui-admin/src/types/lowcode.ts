/**
 * Stage 7 零代码动态表单引擎与双模代码生成器契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 DTO（100% 净室原创领域模型）。
 */

// ============================================================================
// Low-Code Dynamic Forms (/api/v1/lowcode/forms)
// ============================================================================

export type FormFieldType =
  | 'TEXT'
  | 'TEXTAREA'
  | 'NUMBER'
  | 'SELECT'
  | 'DATE'
  | 'SWITCH'
  | 'EMAIL'
  | 'PHONE';

export const FORM_FIELD_TYPES: readonly FormFieldType[] = [
  'TEXT',
  'TEXTAREA',
  'NUMBER',
  'SELECT',
  'DATE',
  'SWITCH',
  'EMAIL',
  'PHONE',
] as const;

export type LowCodeStatus = 'ACTIVE' | 'DRAFT' | 'DISABLED';

export const LOWCODE_STATUSES: readonly LowCodeStatus[] = [
  'ACTIVE',
  'DRAFT',
  'DISABLED',
] as const;

/**
 * 动态表单单字段 Schema 规范。
 */
export interface FormFieldSpec {
  fieldKey: string;
  label: string;
  fieldType: FormFieldType;
  required: boolean;
  placeholder?: string;
  defaultValue?: string | number | boolean | null;
  options?: string[];
  minLength?: number;
  maxLength?: number;
  min?: number;
  max?: number;
  /** 可选正则表达式校验约束（支持全字段类型全串匹配） */
  pattern?: string;
}

/**
 * AI 自然语言生成与 Schema 序列化使用的标准化表单 DSL。
 */
export interface FormSchemaDsl {
  formCode: string;
  formName: string;
  description?: string | null;
  workflowProcessCode?: string | null;
  fields: FormFieldSpec[];
  schemaJson?: string | null;
}

/**
 * 动态表单定义记录（对应 `GET /lowcode/forms`）。
 */
export interface LowCodeFormSchema {
  id: number;
  formCode: string;
  formName: string;
  description?: string | null;
  schemaJson: string;
  fields?: FormFieldSpec[] | null;
  workflowProcessCode?: string | null;
  status: LowCodeStatus | string;
  submissionCount: number;
  updatedAt?: string | null;
  createdAt?: string | null;
}

/**
 * 新增或更新动态表单定义请求体（对应 `POST /lowcode/forms` 与 `PUT /lowcode/forms/{id}`）。
 */
export interface LowCodeFormPayload {
  formCode: string;
  formName: string;
  description?: string;
  schemaJson: string;
  workflowProcessCode?: string | null;
  status?: LowCodeStatus | string;
}

/**
 * AI 自然语言生成表单 Schema 请求体（对应 `POST /lowcode/forms/ai-generate`）。
 */
export interface AiGenerateFormRequest {
  requirement: string;
  providerCode?: string;
  modelName?: string;
}

/**
 * 动态表单提交记录（对应 `GET /lowcode/forms/{id}/submissions` 与 `POST /lowcode/forms/{id}/submissions`）。
 */
export interface FormSubmissionItem {
  id: number;
  formId: number;
  formCode: string;
  dataJson: string;
  data?: Record<string, unknown> | null;
  workflowInstanceNo?: string | null;
  submitterId?: number | null;
  submitterName?: string | null;
  createdAt?: string | null;
}

/**
 * 提交动态表单数据请求体。
 */
export interface CreateFormSubmissionRequest {
  data: Record<string, unknown>;
}

// ============================================================================
// Dual-Mode Code Generator (/api/v1/codegen)
// ============================================================================

export const CODEGEN_JAVA_TYPES = [
  'String',
  'Long',
  'Integer',
  'BigDecimal',
  'Boolean',
  'LocalDateTime',
  'LocalDate',
] as const;

export const CODEGEN_FORM_COMPONENTS = [
  'INPUT',
  'TEXTAREA',
  'NUMBER',
  'SELECT',
  'DATE',
  'DATETIME',
  'SWITCH',
] as const;

/**
 * 实时数据库表摘要（对应 `GET /codegen/tables`）。
 */
export interface DbTableSummary {
  tableName: string;
  tableComment?: string | null;
  schemaName?: string | null;
  databaseVendor?: string | null;
}

/**
 * 代码生成器单列映射契约（对应 `GET /codegen/tables/{tableName}/columns` 及蓝图 `columnsJson`）。
 */
export interface CodegenColumnSpec {
  columnName: string;
  fieldName: string;
  javaType: string;
  sqlTypeMysql: string;
  sqlTypePg: string;
  label: string;
  required: boolean;
  searchable: boolean;
  listVisible: boolean;
  formComponent: string;
  /** 可选系统数据字典编码（非空时生成前端 `<DictTag>` / `<DictSelect>`） */
  dictType?: string | null;
  /** 可选静态下拉选项列表（`SELECT` 且未绑定字典时生成静态选项） */
  options?: string[];
}

export type CodegenTemplateType = 'CRUD' | 'TREE' | 'MASTER_DETAIL';

export const CODEGEN_TEMPLATE_TYPES: readonly CodegenTemplateType[] = [
  'CRUD',
  'TREE',
  'MASTER_DETAIL',
] as const;

/**
 * 代码生成蓝图定义（对应 `GET /codegen/blueprints`）。
 */
export interface CodegenBlueprint {
  id: number;
  blueprintCode: string;
  moduleName: string;
  packageName: string;
  entityName: string;
  tableName: string;
  businessTitle: string;
  permissionPrefix: string;
  author?: string | null;
  columnsJson: string;
  columns?: CodegenColumnSpec[] | null;
  status: LowCodeStatus | string;
  templateType?: CodegenTemplateType | string | null;
  parentMenuId?: number | string | null;
  updatedAt?: string | null;
  createdAt?: string | null;
}

/**
 * 新增或更新代码生成蓝图请求体（对应 `POST /codegen/blueprints` 与 `PUT /codegen/blueprints/{id}`）。
 */
export interface CodegenBlueprintPayload {
  blueprintCode: string;
  moduleName: string;
  packageName: string;
  entityName: string;
  tableName: string;
  businessTitle: string;
  permissionPrefix: string;
  author?: string;
  columnsJson: string;
  status?: LowCodeStatus | string;
  templateType?: CodegenTemplateType | string;
  parentMenuId?: number | string | null;
}

/**
 * AI 自然语言起草蓝图请求体（对应 `POST /codegen/blueprints/ai-draft`）。
 */
export interface AiDraftBlueprintRequest {
  requirement: string;
  moduleName?: string;
  packageName?: string;
}

/**
 * AI 起草蓝图响应体（兼容直接返回 `columns` 数组或序列化 `columnsJson`）。
 */
export interface CodegenBlueprintDraft {
  blueprintCode: string;
  moduleName: string;
  packageName: string;
  entityName: string;
  tableName: string;
  businessTitle: string;
  permissionPrefix: string;
  author?: string | null;
  columns?: CodegenColumnSpec[] | null;
  columnsJson?: string | null;
  status?: LowCodeStatus | string | null;
  templateType?: CodegenTemplateType | string | null;
  parentMenuId?: number | string | null;
}

/**
 * 预览生成的单个源码制品（对应 `GET /codegen/blueprints/{id}/preview`）。
 */
export interface GeneratedCodeFile {
  path: string;
  fileName: string;
  language: string;
  content: string;
}

// ============================================================================
// Pure Schema & Naming Helpers
// ============================================================================

function asRecord(value: unknown): Record<string, unknown> | null {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return null;
}

function toFiniteNumber(value: unknown): number | undefined {
  if (value === null || value === undefined || value === '') {
    return undefined;
  }
  const num = Number(value);
  return Number.isFinite(num) ? num : undefined;
}

/**
 * 规整单个表单字段定义，防止外部或手工编辑 JSON 缺少可选属性导致渲染异常。
 */
export function normalizeFormField(raw: unknown, index = 0): FormFieldSpec {
  const rec = asRecord(raw) ?? {};
  const rawType = typeof rec.fieldType === 'string' ? rec.fieldType.trim().toUpperCase() : 'TEXT';
  const fieldType: FormFieldType = (FORM_FIELD_TYPES as readonly string[]).includes(rawType)
    ? (rawType as FormFieldType)
    : 'TEXT';

  const fieldKey =
    typeof rec.fieldKey === 'string' && rec.fieldKey.trim().length > 0
      ? rec.fieldKey.trim()
      : `field_${index + 1}`;
  const label =
    typeof rec.label === 'string' && rec.label.trim().length > 0 ? rec.label.trim() : fieldKey;

  const options = Array.isArray(rec.options)
    ? rec.options
        .map((item) => String(item ?? '').trim())
        .filter((item) => item.length > 0)
    : undefined;

  const defaultValue =
    rec.defaultValue === undefined || rec.defaultValue === null
      ? undefined
      : typeof rec.defaultValue === 'boolean' ||
          typeof rec.defaultValue === 'number' ||
          typeof rec.defaultValue === 'string'
        ? rec.defaultValue
        : String(rec.defaultValue);

  return {
    fieldKey,
    label,
    fieldType,
    required: Boolean(rec.required),
    placeholder: typeof rec.placeholder === 'string' ? rec.placeholder : undefined,
    defaultValue,
    options: fieldType === 'SELECT' ? (options && options.length > 0 ? options : []) : options,
    minLength: toFiniteNumber(rec.minLength),
    maxLength: toFiniteNumber(rec.maxLength),
    min: toFiniteNumber(rec.min),
    max: toFiniteNumber(rec.max),
    pattern:
      typeof rec.pattern === 'string' && rec.pattern.trim().length > 0
        ? rec.pattern.trim()
        : undefined,
  };
}

/**
 * 从 `LowCodeFormSchema` 或原始 `schemaJson` 安全解析 `FormFieldSpec[]`。
 * 同时兼容 `{ formCode, formName, description, fields: [...] }` 对象结构与顶层字段数组 `[...]`。
 */
export function parseFormFields(
  source?: Pick<LowCodeFormSchema, 'schemaJson' | 'fields'> | string | null,
): FormFieldSpec[] {
  if (!source) {
    return [];
  }

  if (typeof source !== 'string') {
    if (Array.isArray(source.fields) && source.fields.length > 0) {
      return source.fields.map((field, idx) => normalizeFormField(field, idx));
    }
    return parseFormFields(source.schemaJson);
  }

  const trimmed = source.trim();
  if (!trimmed) {
    return [];
  }

  try {
    const parsed: unknown = JSON.parse(trimmed);
    if (Array.isArray(parsed)) {
      return parsed.map((field, idx) => normalizeFormField(field, idx));
    }
    const obj = asRecord(parsed);
    if (obj && Array.isArray(obj.fields)) {
      return obj.fields.map((field, idx) => normalizeFormField(field, idx));
    }
  } catch {
    return [];
  }
  return [];
}

/**
 * 将可视化设计器中的表单元信息与字段数组序列化为标准 `FormSchemaDsl` JSON 字符串。
 */
export function serializeFormSchemaJson(meta: {
  formCode: string;
  formName: string;
  description?: string | null;
  fields: FormFieldSpec[];
}): string {
  const cleanedFields: FormFieldSpec[] = meta.fields.map((field, idx) => {
    const normalized = normalizeFormField(field, idx);
    const cleaned: FormFieldSpec = {
      fieldKey: normalized.fieldKey,
      label: normalized.label,
      fieldType: normalized.fieldType,
      required: normalized.required,
    };
    if (normalized.placeholder && normalized.placeholder.trim()) {
      cleaned.placeholder = normalized.placeholder.trim();
    }
    if (
      normalized.defaultValue !== undefined &&
      normalized.defaultValue !== null &&
      normalized.defaultValue !== ''
    ) {
      cleaned.defaultValue = normalized.defaultValue;
    }
    if (normalized.fieldType === 'SELECT') {
      cleaned.options = (normalized.options ?? [])
        .map((opt) => opt.trim())
        .filter((opt) => opt.length > 0);
    }
    if (normalized.fieldType === 'TEXT' || normalized.fieldType === 'TEXTAREA') {
      if (normalized.minLength !== undefined) cleaned.minLength = normalized.minLength;
      if (normalized.maxLength !== undefined) cleaned.maxLength = normalized.maxLength;
    }
    if (normalized.pattern && normalized.pattern.trim()) {
      cleaned.pattern = normalized.pattern.trim();
    }
    if (normalized.fieldType === 'NUMBER') {
      if (normalized.min !== undefined) cleaned.min = normalized.min;
      if (normalized.max !== undefined) cleaned.max = normalized.max;
    }
    return cleaned;
  });

  return JSON.stringify(
    {
      formCode: meta.formCode.trim(),
      formName: meta.formName.trim(),
      description: meta.description?.trim() || '',
      fields: cleanedFields,
    },
    null,
    2,
  );
}

/**
 * 解析表单提交记录中的数据字典，优先使用后端已反序列化的 `data` 对象，回退解析 `dataJson`。
 */
export function parseSubmissionData(item?: FormSubmissionItem | null): Record<string, unknown> {
  if (!item) {
    return {};
  }
  if (item.data && typeof item.data === 'object' && !Array.isArray(item.data)) {
    return item.data;
  }
  if (!item.dataJson || !item.dataJson.trim()) {
    return {};
  }
  try {
    const parsed = JSON.parse(item.dataJson);
    return asRecord(parsed) ?? {};
  } catch {
    return {};
  }
}

/**
 * 规整代码生成器单列配置，保障表导入、AI 起草与手工编辑三种入口产生一致结构。
 * 严格保留 `dictType` 与 `options`，避免字典联动与静态下拉选项在保存/回显时丢失。
 */
export function normalizeCodegenColumn(raw: unknown, index = 0): CodegenColumnSpec {
  const rec = asRecord(raw) ?? {};
  const columnName =
    typeof rec.columnName === 'string' && rec.columnName.trim()
      ? rec.columnName.trim()
      : `col_${index + 1}`;
  const fieldName =
    typeof rec.fieldName === 'string' && rec.fieldName.trim()
      ? rec.fieldName.trim()
      : snakeToCamel(columnName);
  const javaType =
    typeof rec.javaType === 'string' && rec.javaType.trim() ? rec.javaType.trim() : 'String';
  const inferred = inferSqlTypesForJavaType(javaType);

  const dictType =
    typeof rec.dictType === 'string' && rec.dictType.trim().length > 0
      ? rec.dictType.trim()
      : undefined;

  let options: string[] | undefined;
  if (Array.isArray(rec.options)) {
    const cleaned = rec.options
      .map((item) => String(item ?? '').trim())
      .filter((item) => item.length > 0);
    if (cleaned.length > 0) {
      options = cleaned;
    }
  } else if (typeof rec.options === 'string' && rec.options.trim().length > 0) {
    const cleaned = rec.options
      .split(/[,，\n]+/)
      .map((item) => item.trim())
      .filter((item) => item.length > 0);
    if (cleaned.length > 0) {
      options = cleaned;
    }
  }

  return {
    columnName,
    fieldName,
    javaType,
    sqlTypeMysql:
      typeof rec.sqlTypeMysql === 'string' && rec.sqlTypeMysql.trim()
        ? rec.sqlTypeMysql.trim()
        : inferred.mysql,
    sqlTypePg:
      typeof rec.sqlTypePg === 'string' && rec.sqlTypePg.trim()
        ? rec.sqlTypePg.trim()
        : inferred.pg,
    label:
      typeof rec.label === 'string' && rec.label.trim() ? rec.label.trim() : fieldName,
    required: Boolean(rec.required),
    searchable: Boolean(rec.searchable),
    listVisible: rec.listVisible === undefined ? true : Boolean(rec.listVisible),
    formComponent:
      typeof rec.formComponent === 'string' && rec.formComponent.trim()
        ? rec.formComponent.trim().toUpperCase()
        : inferred.component,
    ...(dictType ? { dictType } : {}),
    ...(options ? { options } : {}),
  };
}

/**
 * 从蓝图对象、AI 草稿或原始 `columnsJson` 安全解析 `CodegenColumnSpec[]`。
 */
export function parseBlueprintColumns(
  source?:
    | Pick<CodegenBlueprint, 'columnsJson' | 'columns'>
    | Pick<CodegenBlueprintDraft, 'columnsJson' | 'columns'>
    | string
    | null,
): CodegenColumnSpec[] {
  if (!source) {
    return [];
  }
  if (typeof source !== 'string') {
    if (Array.isArray(source.columns) && source.columns.length > 0) {
      return source.columns.map((col, idx) => normalizeCodegenColumn(col, idx));
    }
    return parseBlueprintColumns(source.columnsJson);
  }
  const trimmed = source.trim();
  if (!trimmed) {
    return [];
  }
  try {
    const parsed: unknown = JSON.parse(trimmed);
    if (Array.isArray(parsed)) {
      return parsed.map((col, idx) => normalizeCodegenColumn(col, idx));
    }
    const obj = asRecord(parsed);
    if (obj && Array.isArray(obj.columns)) {
      return obj.columns.map((col, idx) => normalizeCodegenColumn(col, idx));
    }
  } catch {
    return [];
  }
  return [];
}

/**
 * 下划线命名转小驼峰（如 `order_amount` -> `orderAmount`）。
 */
export function snakeToCamel(input: string): string {
  const cleaned = input.trim().replace(/^_+/, '').toLowerCase();
  return cleaned.replace(/_+([a-z0-9])/g, (_, ch: string) => ch.toUpperCase());
}

/**
 * 下划线命名转大驼峰（如 `bf_biz_order_record` -> `OrderRecord`，自动去除常见前缀）。
 */
export function snakeToPascal(input: string, stripCommonPrefix = false): string {
  let target = input.trim().toLowerCase();
  if (stripCommonPrefix) {
    target = target.replace(/^(bf_|t_|biz_|sys_|app_)+/, '');
  }
  const camel = snakeToCamel(target);
  if (!camel) {
    return '';
  }
  return camel.charAt(0).toUpperCase() + camel.slice(1);
}

/**
 * 根据 Java 类型推导 MySQL 8 / PostgreSQL 双原生 DDL 类型及推荐前端表单组件。
 */
export function inferSqlTypesForJavaType(javaType: string): {
  mysql: string;
  pg: string;
  component: string;
} {
  switch (javaType.trim()) {
    case 'Long':
      return { mysql: 'BIGINT', pg: 'BIGINT', component: 'NUMBER' };
    case 'Integer':
      return { mysql: 'INT', pg: 'INTEGER', component: 'NUMBER' };
    case 'BigDecimal':
      return { mysql: 'DECIMAL(18,2)', pg: 'NUMERIC(18,2)', component: 'NUMBER' };
    case 'Boolean':
      return { mysql: 'TINYINT(1)', pg: 'BOOLEAN', component: 'SWITCH' };
    case 'LocalDate':
      return { mysql: 'DATE', pg: 'DATE', component: 'DATE' };
    case 'LocalDateTime':
      return { mysql: 'DATETIME', pg: 'TIMESTAMP', component: 'DATETIME' };
    default:
      return { mysql: 'VARCHAR(128)', pg: 'VARCHAR(128)', component: 'INPUT' };
  }
}

/**
 * 安全美化打印 JSON 字符串或对象。
 */
export function prettyJson(value: unknown): string {
  if (value === null || value === undefined) {
    return '';
  }
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (!trimmed) return '';
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return value;
    }
  }
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}
