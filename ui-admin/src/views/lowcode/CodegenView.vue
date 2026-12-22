<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  ArrowDown,
  ArrowUp,
  Braces,
  Check,
  CheckCircle2,
  Code2,
  Copy,
  Database,
  Download,
  Eye,
  FileCode2,
  Layers,
  Package,
  Pencil,
  Plus,
  RefreshCw,
  Save,
  Search,
  Sparkles,
  Table2,
  Terminal,
  Trash2,
  WandSparkles,
} from '@lucide/vue';
import { lowcodeApi } from '@/api/lowcode';
import { BRAND_CONFIG } from '@/config/brand';
import {
  CODEGEN_FORM_COMPONENTS,
  CODEGEN_JAVA_TYPES,
  CODEGEN_TEMPLATE_TYPES,
  LOWCODE_STATUSES,
  inferSqlTypesForJavaType,
  normalizeCodegenColumn,
  parseBlueprintColumns,
  snakeToCamel,
  snakeToPascal,
  type CodegenBlueprint,
  type CodegenBlueprintDraft,
  type CodegenBlueprintPayload,
  type CodegenColumnSpec,
  type CodegenTemplateType,
  type DbTableSummary,
  type GeneratedCodeFile,
} from '@/types/lowcode';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'CodegenView' });

const { t, te } = useI18n();

// ============================================================================
// Clipboard Helper
// ============================================================================
const copiedMarker = ref<string | null>(null);

async function copyText(text: string, marker: string, customToast?: string): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    copiedMarker.value = marker;
    ElMessage.success(customToast || t('common.copySuccess'));
    window.setTimeout(() => {
      if (copiedMarker.value === marker) {
        copiedMarker.value = null;
      }
    }, 1800);
  } catch {
    // 非安全上下文忽略剪贴板权限拒绝
  }
}

// ============================================================================
// Blueprints List & KPI Metrics
// ============================================================================
const loading = ref(false);
const blueprints = ref<CodegenBlueprint[]>([]);
const searchKeyword = ref('');
const statusFilter = ref('');
const downloadingId = ref<number | null>(null);
const syncingId = ref<number | null>(null);

const filteredBlueprints = computed(() => {
  const kw = searchKeyword.value.trim().toLowerCase();
  return blueprints.value.filter((item) => {
    if (statusFilter.value && (item.status || '').toUpperCase() !== statusFilter.value) {
      return false;
    }
    if (!kw) return true;
    return (
      item.blueprintCode.toLowerCase().includes(kw) ||
      item.entityName.toLowerCase().includes(kw) ||
      item.tableName.toLowerCase().includes(kw) ||
      item.businessTitle.toLowerCase().includes(kw) ||
      item.moduleName.toLowerCase().includes(kw) ||
      item.packageName.toLowerCase().includes(kw) ||
      item.permissionPrefix.toLowerCase().includes(kw)
    );
  });
});

const activeBlueprintCount = computed(
  () => blueprints.value.filter((b) => (b.status || '').toUpperCase() === 'ACTIVE').length,
);

const totalModeledColumns = computed(() =>
  blueprints.value.reduce((sum, bp) => sum + parseBlueprintColumns(bp).length, 0),
);

function blueprintStatusTagType(status?: string | null): 'success' | 'warning' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'ACTIVE':
      return 'success';
    case 'DRAFT':
      return 'warning';
    default:
      return 'info';
  }
}

function blueprintStatusLabel(status?: string | null): string {
  const upper = (status || 'ACTIVE').toUpperCase();
  const key = `lowcodeCodegen.statuses.${upper}`;
  return te(key) ? t(key) : upper;
}

function countColumns(bp: CodegenBlueprint): number {
  return parseBlueprintColumns(bp).length;
}

async function fetchBlueprints(): Promise<void> {
  loading.value = true;
  try {
    blueprints.value = await lowcodeApi.listBlueprints();
  } finally {
    loading.value = false;
  }
}

async function handleDownloadZip(bp: CodegenBlueprint): Promise<void> {
  if (downloadingId.value !== null) return;
  downloadingId.value = bp.id;
  try {
    const fallbackName = `${bp.blueprintCode || bp.entityName || 'bootfather-codegen'}.zip`;
    const result = await lowcodeApi.downloadBlueprintZip(bp.id, fallbackName);
    ElMessage.success(
      t('lowcodeCodegen.downloadSuccess', { filename: result.filename || fallbackName }),
    );
  } finally {
    downloadingId.value = null;
  }
}

async function handleDeleteBlueprint(bp: CodegenBlueprint): Promise<void> {
  await lowcodeApi.deleteBlueprint(bp.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchBlueprints();
}

async function handleSyncDb(bp: CodegenBlueprint): Promise<void> {
  if (syncingId.value !== null) return;
  syncingId.value = bp.id;
  try {
    const synced = await lowcodeApi.syncBlueprintFromDb(bp.id);
    ElMessage.success(
      t('lowcodeCodegen.syncDbSuccess', {
        table: synced.tableName,
        count: parseBlueprintColumns(synced).length,
      }),
    );
    await fetchBlueprints();
  } finally {
    syncingId.value = null;
  }
}

function templateTypeLabel(type?: string | null): string {
  const upper = (type || 'CRUD').toUpperCase();
  const key = `lowcodeCodegen.templateTypes.${upper}`;
  return te(key) ? t(key) : upper;
}

// ============================================================================
// Blueprint & Column Mapping Editor Dialog
// ============================================================================
const editorVisible = ref(false);
const editingBlueprintId = ref<number | null>(null);
const editorSaving = ref(false);
const editorFormRef = ref<FormInstance>();
const showRawColumnsJson = ref(false);
const rawColumnsJsonText = ref('');
const rawColumnsJsonError = ref<string | null>(null);

const editorForm = reactive({
  blueprintCode: '',
  businessTitle: '',
  moduleName: 'bootfather-biz-demo',
  packageName: 'com.bootfather.biz.demo',
  entityName: '',
  tableName: '',
  permissionPrefix: '',
  author: BRAND_CONFIG.name,
  status: 'ACTIVE',
  templateType: 'CRUD' as CodegenTemplateType | string,
  parentMenuId: '0',
});

interface EditableCodegenColumn extends CodegenColumnSpec {
  _autoDerivedFieldName?: string;
  _prevJavaType?: string;
}

const editorColumns = ref<EditableCodegenColumn[]>([]);

function attachColumnTracking(col: CodegenColumnSpec): EditableCodegenColumn {
  return {
    ...col,
    options: col.options ? [...col.options] : undefined,
    _autoDerivedFieldName: snakeToCamel(col.columnName),
    _prevJavaType: col.javaType,
  };
}

function getColumnOptionsText(col: EditableCodegenColumn): string {
  return Array.isArray(col.options) ? col.options.join(', ') : '';
}

function setColumnOptionsText(col: EditableCodegenColumn, raw: string): void {
  const tokens = raw
    .split(/[,，\n]+/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
  col.options = tokens.length > 0 ? tokens : undefined;
  syncRawColumnsJson();
}

const isEditBlueprint = computed(() => editingBlueprintId.value !== null);

const editorRules = computed<FormRules>(() => ({
  blueprintCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  businessTitle: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  moduleName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  packageName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  entityName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  tableName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  permissionPrefix: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function buildDefaultColumns(): CodegenColumnSpec[] {
  return [
    {
      columnName: 'record_code',
      fieldName: 'recordCode',
      javaType: 'String',
      sqlTypeMysql: 'VARCHAR(64)',
      sqlTypePg: 'VARCHAR(64)',
      label: 'Code',
      required: true,
      searchable: true,
      listVisible: true,
      formComponent: 'INPUT',
    },
    {
      columnName: 'record_name',
      fieldName: 'recordName',
      javaType: 'String',
      sqlTypeMysql: 'VARCHAR(128)',
      sqlTypePg: 'VARCHAR(128)',
      label: 'Name',
      required: true,
      searchable: true,
      listVisible: true,
      formComponent: 'INPUT',
    },
    {
      columnName: 'status',
      fieldName: 'status',
      javaType: 'String',
      sqlTypeMysql: 'VARCHAR(32)',
      sqlTypePg: 'VARCHAR(32)',
      label: 'Status',
      required: true,
      searchable: true,
      listVisible: true,
      formComponent: 'SELECT',
      dictType: 'common_status',
    },
    {
      columnName: 'remark',
      fieldName: 'remark',
      javaType: 'String',
      sqlTypeMysql: 'VARCHAR(500)',
      sqlTypePg: 'VARCHAR(500)',
      label: 'Remark',
      required: false,
      searchable: false,
      listVisible: false,
      formComponent: 'TEXTAREA',
    },
  ];
}

function syncRawColumnsJson(): void {
  const cleaned = editorColumns.value.map((col, idx) => normalizeCodegenColumn(col, idx));
  rawColumnsJsonText.value = JSON.stringify(cleaned, null, 2);
  rawColumnsJsonError.value = null;
}

function openCreateBlueprintDialog(): void {
  editingBlueprintId.value = null;
  editorForm.blueprintCode = '';
  editorForm.businessTitle = '';
  editorForm.moduleName = 'bootfather-biz-demo';
  editorForm.packageName = 'com.bootfather.biz.demo';
  editorForm.entityName = '';
  editorForm.tableName = '';
  editorForm.permissionPrefix = '';
  editorForm.author = BRAND_CONFIG.name;
  editorForm.status = 'ACTIVE';
  editorForm.templateType = 'CRUD';
  editorForm.parentMenuId = '0';
  editorColumns.value = buildDefaultColumns().map(attachColumnTracking);
  showRawColumnsJson.value = false;
  syncRawColumnsJson();
  editorVisible.value = true;
}

function openEditBlueprintDialog(bp: CodegenBlueprint): void {
  editingBlueprintId.value = bp.id;
  editorForm.blueprintCode = bp.blueprintCode;
  editorForm.businessTitle = bp.businessTitle;
  editorForm.moduleName = bp.moduleName;
  editorForm.packageName = bp.packageName;
  editorForm.entityName = bp.entityName;
  editorForm.tableName = bp.tableName;
  editorForm.permissionPrefix = bp.permissionPrefix;
  editorForm.author = bp.author || BRAND_CONFIG.name;
  editorForm.status = bp.status || 'ACTIVE';
  editorForm.templateType = bp.templateType || 'CRUD';
  editorForm.parentMenuId =
    bp.parentMenuId !== null && bp.parentMenuId !== undefined && /^\d+$/.test(String(bp.parentMenuId))
      ? String(bp.parentMenuId)
      : '0';
  editorColumns.value = parseBlueprintColumns(bp).map(attachColumnTracking);
  showRawColumnsJson.value = false;
  syncRawColumnsJson();
  editorVisible.value = true;
}

function populateEditorFromDraft(draft: {
  blueprintCode: string;
  businessTitle: string;
  moduleName: string;
  packageName: string;
  entityName: string;
  tableName: string;
  permissionPrefix: string;
  author?: string | null;
  status?: string | null;
  templateType?: string | null;
  parentMenuId?: number | string | null;
  columns: CodegenColumnSpec[];
}): void {
  editingBlueprintId.value = null;
  editorForm.blueprintCode = draft.blueprintCode;
  editorForm.businessTitle = draft.businessTitle;
  editorForm.moduleName = draft.moduleName;
  editorForm.packageName = draft.packageName;
  editorForm.entityName = draft.entityName;
  editorForm.tableName = draft.tableName;
  editorForm.permissionPrefix = draft.permissionPrefix;
  editorForm.author = draft.author || BRAND_CONFIG.name;
  editorForm.status = draft.status || 'ACTIVE';
  editorForm.templateType = draft.templateType || 'CRUD';
  editorForm.parentMenuId =
    draft.parentMenuId !== null &&
    draft.parentMenuId !== undefined &&
    /^\d+$/.test(String(draft.parentMenuId))
      ? String(draft.parentMenuId)
      : '0';
  editorColumns.value = draft.columns.map((col, idx) =>
    attachColumnTracking(normalizeCodegenColumn(col, idx)),
  );
  showRawColumnsJson.value = false;
  syncRawColumnsJson();
  editorVisible.value = true;
}

function autoDeriveConventions(): void {
  const rawTable = editorForm.tableName.trim();
  const rawEntity = editorForm.entityName.trim();

  if (!rawTable && !rawEntity) return;

  let entity = rawEntity;
  let table = rawTable;

  if (!entity && table) {
    entity = snakeToPascal(table, true) || 'CustomRecord';
    editorForm.entityName = entity;
  }
  if (!table && entity) {
    const snake = entity
      .replace(/([a-z0-9])([A-Z])/g, '$1_$2')
      .replace(/[-\s]+/g, '_')
      .toLowerCase();
    table = `bf_biz_${snake}`;
    editorForm.tableName = table;
  }

  const slug = (table || entity)
    .replace(/^(bf_|t_|biz_|sys_)+/i, '')
    .replace(/([a-z0-9])([A-Z])/g, '$1_$2')
    .replace(/[^a-zA-Z0-9_]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .toLowerCase();
  const shortDomain = slug.split('_')[0] || 'demo';

  if (!editorForm.blueprintCode.trim()) {
    editorForm.blueprintCode = slug || 'custom_blueprint';
  }
  if (!editorForm.businessTitle.trim()) {
    editorForm.businessTitle = entity || slug;
  }
  if (!editorForm.moduleName.trim() || editorForm.moduleName === 'bootfather-biz-demo') {
    editorForm.moduleName = `bootfather-biz-${shortDomain}`;
  }
  if (!editorForm.packageName.trim() || editorForm.packageName === 'com.bootfather.biz.demo') {
    editorForm.packageName = `com.bootfather.biz.${shortDomain}`;
  }
  if (!editorForm.permissionPrefix.trim()) {
    editorForm.permissionPrefix = `biz:${slug.replace(/_/g, '-')}`;
  }
}

function addEditorColumn(): void {
  const idx = editorColumns.value.length + 1;
  editorColumns.value.push(
    attachColumnTracking({
      columnName: `field_${idx}`,
      fieldName: `field${idx}`,
      javaType: 'String',
      sqlTypeMysql: 'VARCHAR(128)',
      sqlTypePg: 'VARCHAR(128)',
      label: t('lowcodeForms.designer.defaultFieldLabel', { index: idx }),
      required: false,
      searchable: false,
      listVisible: true,
      formComponent: 'INPUT',
    }),
  );
  syncRawColumnsJson();
}

function handleColumnNameInput(col: EditableCodegenColumn): void {
  const derived = snakeToCamel(col.columnName);
  // 仅当 fieldName 尚未被用户手动定制（为空或仍等于上次自动推导值）时联动更新
  const isUnmodified =
    !col.fieldName.trim() || col.fieldName.trim() === (col._autoDerivedFieldName || '');
  if (derived && isUnmodified) {
    col.fieldName = derived;
  }
  col._autoDerivedFieldName = derived;
  syncRawColumnsJson();
}

function handleColumnJavaTypeChange(col: EditableCodegenColumn): void {
  const prevInferred = inferSqlTypesForJavaType(col._prevJavaType || 'String');
  const nextInferred = inferSqlTypesForJavaType(col.javaType);
  if (!col.sqlTypeMysql.trim() || col.sqlTypeMysql.trim() === prevInferred.mysql) {
    col.sqlTypeMysql = nextInferred.mysql;
  }
  if (!col.sqlTypePg.trim() || col.sqlTypePg.trim() === prevInferred.pg) {
    col.sqlTypePg = nextInferred.pg;
  }
  if (!col.formComponent.trim() || col.formComponent.trim() === prevInferred.component) {
    col.formComponent = nextInferred.component;
  }
  col._prevJavaType = col.javaType;
  syncRawColumnsJson();
}

function moveEditorColumn(index: number, delta: -1 | 1): void {
  const target = index + delta;
  if (target < 0 || target >= editorColumns.value.length) return;
  const list = [...editorColumns.value];
  const current = list[index];
  const swap = list[target];
  if (!current || !swap) return;
  list[index] = swap;
  list[target] = current;
  editorColumns.value = list;
  syncRawColumnsJson();
}

function removeEditorColumn(index: number): void {
  editorColumns.value.splice(index, 1);
  syncRawColumnsJson();
}

function applyRawColumnsJson(): void {
  try {
    const parsed: unknown = JSON.parse(rawColumnsJsonText.value);
    if (!Array.isArray(parsed)) {
      rawColumnsJsonError.value = t('lowcodeCodegen.editor.rawJsonInvalid', {
        error: t('lowcodeCodegen.editor.rawJsonExpectedArray'),
      });
      return;
    }
    editorColumns.value = parsed.map((item, idx) =>
      attachColumnTracking(normalizeCodegenColumn(item, idx)),
    );
    rawColumnsJsonError.value = null;
    syncRawColumnsJson();
    ElMessage.success(
      t('lowcodeCodegen.editor.rawJsonApplied', { count: editorColumns.value.length }),
    );
  } catch (err) {
    rawColumnsJsonError.value = t('lowcodeCodegen.editor.rawJsonInvalid', {
      error: err instanceof Error ? err.message : String(err),
    });
  }
}

async function handleSaveBlueprint(openPreviewAfter = false): Promise<void> {
  if (!editorFormRef.value || editorSaving.value) return;
  const valid = await editorFormRef.value.validate().catch(() => false);
  if (!valid) return;

  if (editorColumns.value.length === 0) {
    ElMessage.warning(t('lowcodeCodegen.editor.validationEmptyColumns'));
    return;
  }
  for (let i = 0; i < editorColumns.value.length; i += 1) {
    const col = editorColumns.value[i];
    if (!col || !col.columnName.trim() || !col.fieldName.trim()) {
      ElMessage.warning(t('lowcodeCodegen.editor.validationColumnIncomplete', { index: i + 1 }));
      return;
    }
  }

  editorSaving.value = true;
  try {
    const normalizedCols = editorColumns.value.map((col, idx) => normalizeCodegenColumn(col, idx));
    const payload: CodegenBlueprintPayload = {
      blueprintCode: editorForm.blueprintCode.trim(),
      businessTitle: editorForm.businessTitle.trim(),
      moduleName: editorForm.moduleName.trim(),
      packageName: editorForm.packageName.trim(),
      entityName: editorForm.entityName.trim(),
      tableName: editorForm.tableName.trim(),
      permissionPrefix: editorForm.permissionPrefix.trim(),
      author: editorForm.author.trim() || BRAND_CONFIG.name,
      columnsJson: JSON.stringify(normalizedCols, null, 2),
      status: editorForm.status || 'ACTIVE',
      templateType: editorForm.templateType || 'CRUD',
      parentMenuId: /^\d+$/.test(editorForm.parentMenuId.trim())
        ? editorForm.parentMenuId.trim()
        : '0',
    };

    let saved: CodegenBlueprint;
    if (isEditBlueprint.value && editingBlueprintId.value !== null) {
      saved = await lowcodeApi.updateBlueprint(editingBlueprintId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      saved = await lowcodeApi.createBlueprint(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    editorVisible.value = false;
    await fetchBlueprints();
    if (openPreviewAfter) {
      await openPreviewDrawer(saved);
    }
  } finally {
    editorSaving.value = false;
  }
}

// ============================================================================
// Modal 2: Import Active DB Table Introspector
// ============================================================================
const importDbVisible = ref(false);
const dbTablesLoading = ref(false);
const dbColumnsLoading = ref(false);
const quickCreatingFromTable = ref(false);
const dbTables = ref<DbTableSummary[]>([]);
const dbTableKeyword = ref('');
const selectedDbTable = ref<DbTableSummary | null>(null);
const introspectedColumns = ref<CodegenColumnSpec[]>([]);

const filteredDbTables = computed(() => {
  const kw = dbTableKeyword.value.trim().toLowerCase();
  if (!kw) return dbTables.value;
  return dbTables.value.filter(
    (tbl) =>
      tbl.tableName.toLowerCase().includes(kw) ||
      (tbl.tableComment || '').toLowerCase().includes(kw),
  );
});

async function openImportDbDialog(): Promise<void> {
  importDbVisible.value = true;
  dbTableKeyword.value = '';
  selectedDbTable.value = null;
  introspectedColumns.value = [];
  await fetchDbTables();
}

async function fetchDbTables(): Promise<void> {
  dbTablesLoading.value = true;
  try {
    const tables = await lowcodeApi.listDbTables();
    dbTables.value = tables;
    if (tables.length > 0 && tables[0] && !selectedDbTable.value) {
      await selectDbTable(tables[0]);
    }
  } finally {
    dbTablesLoading.value = false;
  }
}

let dbColumnsSeq = 0;

async function selectDbTable(tbl: DbTableSummary): Promise<void> {
  selectedDbTable.value = tbl;
  const seq = ++dbColumnsSeq;
  dbColumnsLoading.value = true;
  try {
    const cols = await lowcodeApi.listTableColumns(tbl.tableName);
    if (seq !== dbColumnsSeq) return;
    introspectedColumns.value = cols.map((col, idx) => normalizeCodegenColumn(col, idx));
  } finally {
    if (seq === dbColumnsSeq) {
      dbColumnsLoading.value = false;
    }
  }
}

function buildBlueprintDraftFromTable(
  tbl: DbTableSummary,
  cols: CodegenColumnSpec[],
): {
  blueprintCode: string;
  businessTitle: string;
  moduleName: string;
  packageName: string;
  entityName: string;
  tableName: string;
  permissionPrefix: string;
  author: string;
  status: string;
  columns: CodegenColumnSpec[];
} {
  const stripped = tbl.tableName
    .trim()
    .toLowerCase()
    .replace(/^(bf_|t_|sys_|biz_)+/, '');
  const slug = stripped || tbl.tableName.trim().toLowerCase();
  const domain = slug.split('_')[0] || 'biz';
  const entityName = snakeToPascal(tbl.tableName, true) || 'GeneratedEntity';
  const cleanTitle = (tbl.tableComment || '').trim() || entityName;

  return {
    blueprintCode: slug,
    businessTitle: cleanTitle,
    moduleName: `bootfather-biz-${domain}`,
    packageName: `com.bootfather.biz.${domain}`,
    entityName,
    tableName: tbl.tableName,
    permissionPrefix: `biz:${slug.replace(/_/g, '-')}`,
    author: BRAND_CONFIG.name,
    status: 'ACTIVE',
    columns: cols,
  };
}

function loadIntrospectedTableIntoEditor(): void {
  if (!selectedDbTable.value) return;
  const draft = buildBlueprintDraftFromTable(selectedDbTable.value, introspectedColumns.value);
  importDbVisible.value = false;
  populateEditorFromDraft(draft);
}

async function quickCreateBlueprintFromTable(): Promise<void> {
  if (!selectedDbTable.value || quickCreatingFromTable.value) return;
  if (introspectedColumns.value.length === 0) {
    ElMessage.warning(t('lowcodeCodegen.editor.validationEmptyColumns'));
    return;
  }

  quickCreatingFromTable.value = true;
  try {
    const draft = buildBlueprintDraftFromTable(selectedDbTable.value, introspectedColumns.value);
    const created = await lowcodeApi.createBlueprint({
      blueprintCode: draft.blueprintCode,
      businessTitle: draft.businessTitle,
      moduleName: draft.moduleName,
      packageName: draft.packageName,
      entityName: draft.entityName,
      tableName: draft.tableName,
      permissionPrefix: draft.permissionPrefix,
      author: draft.author,
      columnsJson: JSON.stringify(draft.columns, null, 2),
      status: draft.status,
    });
    ElMessage.success(
      t('lowcodeCodegen.importDb.quickCreateSuccess', {
        table: selectedDbTable.value.tableName,
        code: created.blueprintCode,
      }),
    );
    importDbVisible.value = false;
    await fetchBlueprints();
    await openPreviewDrawer(created);
  } finally {
    quickCreatingFromTable.value = false;
  }
}

// ============================================================================
// Modal 3: AI Natural Language Blueprint Draft
// ============================================================================
const aiDraftVisible = ref(false);
const aiDrafting = ref(false);
const aiDraftSaving = ref(false);
const aiDraftForm = reactive({
  requirement: '',
  moduleName: '',
  packageName: '',
});
const aiDraftResult = ref<CodegenBlueprintDraft | null>(null);
const aiDraftColumns = computed<CodegenColumnSpec[]>(() =>
  parseBlueprintColumns(aiDraftResult.value),
);

const aiDraftStarterChips = computed(() => [
  {
    key: 'contract',
    title: t('lowcodeCodegen.aiDraftModal.chips.contractTitle'),
    prompt: t('lowcodeCodegen.aiDraftModal.chips.contractPrompt'),
    moduleName: 'bootfather-biz-contract',
    packageName: 'com.bootfather.biz.contract',
  },
  {
    key: 'asset',
    title: t('lowcodeCodegen.aiDraftModal.chips.assetTitle'),
    prompt: t('lowcodeCodegen.aiDraftModal.chips.assetPrompt'),
    moduleName: 'bootfather-biz-asset',
    packageName: 'com.bootfather.biz.asset',
  },
  {
    key: 'purchase',
    title: t('lowcodeCodegen.aiDraftModal.chips.purchaseTitle'),
    prompt: t('lowcodeCodegen.aiDraftModal.chips.purchasePrompt'),
    moduleName: 'bootfather-biz-procurement',
    packageName: 'com.bootfather.biz.procurement',
  },
  {
    key: 'webhook',
    title: t('lowcodeCodegen.aiDraftModal.chips.webhookTitle'),
    prompt: t('lowcodeCodegen.aiDraftModal.chips.webhookPrompt'),
    moduleName: 'bootfather-biz-webhook',
    packageName: 'com.bootfather.biz.webhook',
  },
]);

function openAiDraftDialog(): void {
  aiDraftForm.requirement = '';
  aiDraftForm.moduleName = '';
  aiDraftForm.packageName = '';
  aiDraftResult.value = null;
  aiDraftVisible.value = true;
}

function applyAiDraftChip(chip: {
  prompt: string;
  moduleName: string;
  packageName: string;
}): void {
  aiDraftForm.requirement = chip.prompt;
  aiDraftForm.moduleName = chip.moduleName;
  aiDraftForm.packageName = chip.packageName;
}

async function handleRunAiDraft(): Promise<void> {
  const requirement = aiDraftForm.requirement.trim();
  if (!requirement) {
    ElMessage.warning(t('lowcodeCodegen.aiDraftModal.requirementRequired'));
    return;
  }
  if (aiDrafting.value) return;

  aiDrafting.value = true;
  try {
    const draft = await lowcodeApi.aiDraftBlueprint({
      requirement,
      moduleName: aiDraftForm.moduleName.trim() || undefined,
      packageName: aiDraftForm.packageName.trim() || undefined,
    });
    const cols = parseBlueprintColumns(draft);
    aiDraftResult.value = {
      ...draft,
      author: draft.author || BRAND_CONFIG.name,
      columns: cols,
      columnsJson: JSON.stringify(cols, null, 2),
    };
    ElMessage.success(
      t('lowcodeCodegen.aiDraftModal.generateSuccess', {
        entity: draft.entityName || draft.blueprintCode,
        count: cols.length,
      }),
    );
  } finally {
    aiDrafting.value = false;
  }
}

function refineAiDraftInEditor(): void {
  if (!aiDraftResult.value) return;
  const draft = aiDraftResult.value;
  aiDraftVisible.value = false;
  populateEditorFromDraft({
    blueprintCode: draft.blueprintCode,
    businessTitle: draft.businessTitle,
    moduleName: draft.moduleName,
    packageName: draft.packageName,
    entityName: draft.entityName,
    tableName: draft.tableName,
    permissionPrefix: draft.permissionPrefix,
    author: draft.author || BRAND_CONFIG.name,
    status: draft.status || 'ACTIVE',
    templateType: draft.templateType || 'CRUD',
    parentMenuId: draft.parentMenuId ?? 0,
    columns: aiDraftColumns.value,
  });
}

async function saveAiDraftAndPreview(): Promise<void> {
  if (!aiDraftResult.value || aiDraftSaving.value) return;
  const draft = aiDraftResult.value;
  const cols = aiDraftColumns.value;
  if (cols.length === 0) {
    ElMessage.warning(t('lowcodeCodegen.editor.validationEmptyColumns'));
    return;
  }

  aiDraftSaving.value = true;
  try {
    const created = await lowcodeApi.createBlueprint({
      blueprintCode: draft.blueprintCode.trim(),
      businessTitle: draft.businessTitle.trim(),
      moduleName: draft.moduleName.trim(),
      packageName: draft.packageName.trim(),
      entityName: draft.entityName.trim(),
      tableName: draft.tableName.trim(),
      permissionPrefix: draft.permissionPrefix.trim(),
      author: (draft.author || BRAND_CONFIG.name).trim(),
      columnsJson: JSON.stringify(cols, null, 2),
      status: draft.status || 'ACTIVE',
      templateType: draft.templateType || 'CRUD',
      parentMenuId: draft.parentMenuId ?? 0,
    });
    ElMessage.success(t('common.createSuccess'));
    aiDraftVisible.value = false;
    await fetchBlueprints();
    await openPreviewDrawer(created);
  } finally {
    aiDraftSaving.value = false;
  }
}

// ============================================================================
// Multi-Tab Code Preview Drawer
// ============================================================================
const previewDrawerVisible = ref(false);
const previewLoading = ref(false);
const previewBlueprint = ref<CodegenBlueprint | null>(null);
const previewFiles = ref<GeneratedCodeFile[]>([]);
const activePreviewPath = ref('');
const previewWrapLines = ref(false);

const activePreviewFile = computed<GeneratedCodeFile | null>(() => {
  if (previewFiles.value.length === 0) return null;
  return (
    previewFiles.value.find((f) => f.path === activePreviewPath.value) ??
    previewFiles.value[0] ??
    null
  );
});

const activePreviewLines = computed<string[]>(() => {
  const content = activePreviewFile.value?.content ?? '';
  return content.split(/\r?\n/);
});

function languageTagType(lang?: string | null): 'primary' | 'success' | 'warning' | 'info' | 'danger' {
  switch ((lang || '').toLowerCase()) {
    case 'java':
      return 'warning';
    case 'sql':
      return 'primary';
    case 'vue':
      return 'success';
    case 'ts':
    case 'typescript':
      return 'danger';
    default:
      return 'info';
  }
}

function getPreviewTabLabel(file: GeneratedCodeFile): string {
  if (file.fileName && file.fileName.trim()) {
    // 若存在同名 mysql / postgres SQL 文件，附加父目录关键词以便快速区分
    const lowerPath = file.path.toLowerCase();
    const lowerName = file.fileName.toLowerCase();
    if (lowerName.endsWith('.sql')) {
      if (lowerPath.includes('mysql') && !lowerName.includes('mysql')) {
        return `MySQL · ${file.fileName}`;
      }
      if (
        (lowerPath.includes('postgres') || lowerPath.includes('pg')) &&
        !lowerName.includes('postgres') &&
        !lowerName.includes('pg')
      ) {
        return `PG · ${file.fileName}`;
      }
    }
    return file.fileName;
  }
  const segments = file.path.split('/');
  return segments[segments.length - 1] || file.path;
}

let previewRequestSeq = 0;

async function openPreviewDrawer(bp: CodegenBlueprint): Promise<void> {
  const seq = ++previewRequestSeq;
  previewBlueprint.value = bp;
  previewFiles.value = [];
  activePreviewPath.value = '';
  previewDrawerVisible.value = true;
  previewLoading.value = true;
  try {
    const files = await lowcodeApi.previewBlueprint(bp.id);
    if (seq !== previewRequestSeq || !previewDrawerVisible.value) {
      return;
    }
    previewFiles.value = files;
    if (files.length > 0 && files[0]) {
      activePreviewPath.value = files[0].path;
    }
  } finally {
    if (seq === previewRequestSeq) {
      previewLoading.value = false;
    }
  }
}

onMounted(() => {
  void fetchBlueprints();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header & Top Action Bar -->
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Code2 class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('lowcodeCodegen.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('lowcodeCodegen.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <el-button :loading="loading" @click="fetchBlueprints">
          <RefreshCw class="w-4 h-4 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
        <el-button
          v-permission="'codegen:manage:write'"
          @click="openImportDbDialog"
        >
          <Database class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.importDbTable') }}
        </el-button>
        <el-button
          v-permission="'codegen:manage:write'"
          type="primary"
          plain
          @click="openAiDraftDialog"
        >
          <Sparkles class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.aiDraft') }}
        </el-button>
        <el-button
          v-permission="'codegen:manage:write'"
          type="primary"
          @click="openCreateBlueprintDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.newBlueprint') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Metrics Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeCodegen.kpiBlueprints') }}</span>
          <FileCode2 class="w-4 h-4" style="color: var(--bf-accent);" />
        </div>
        <div class="text-2xl font-bold tracking-tight">{{ blueprints.length }}</div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{
            t('lowcodeCodegen.kpiBlueprintsSub', {
              active: activeBlueprintCount,
              total: blueprints.length,
            })
          }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeCodegen.kpiColumns') }}</span>
          <Table2 class="w-4 h-4 text-emerald-500" />
        </div>
        <div class="text-2xl font-bold tracking-tight">{{ totalModeledColumns }}</div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{ t('lowcodeCodegen.kpiColumnsSub') }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeCodegen.kpiArtifacts') }}</span>
          <Package class="w-4 h-4 text-amber-500" />
        </div>
        <div class="text-lg font-bold tracking-tight truncate">
          {{ t('lowcodeCodegen.kpiArtifactsValue') }}
        </div>
        <div class="text-xs truncate" style="color: var(--bf-text-muted);">
          {{ t('lowcodeCodegen.kpiArtifactsSub') }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeCodegen.kpiBaseline') }}</span>
          <Layers class="w-4 h-4" style="color: var(--bf-accent);" />
        </div>
        <div class="text-lg font-bold tracking-tight truncate">
          {{ t('lowcodeCodegen.kpiBaselineValue') }}
        </div>
        <div class="text-xs truncate" style="color: var(--bf-text-muted);">
          {{ t('lowcodeCodegen.kpiBaselineSub') }}
        </div>
      </div>
    </section>

    <!-- Blueprints Management Card -->
    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex flex-wrap items-center gap-2.5 flex-1 min-w-[260px]">
          <el-input
            v-model="searchKeyword"
            :placeholder="t('lowcodeCodegen.searchPlaceholder')"
            clearable
            class="max-w-md"
          >
            <template #prefix>
              <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
            </template>
          </el-input>

          <el-select
            v-model="statusFilter"
            clearable
            :placeholder="t('lowcodeCodegen.filterStatusAll')"
            class="!w-36"
          >
            <el-option :label="t('lowcodeCodegen.filterStatusAll')" value="" />
            <el-option
              v-for="st in LOWCODE_STATUSES"
              :key="st"
              :label="blueprintStatusLabel(st)"
              :value="st"
            />
          </el-select>
        </div>

        <span class="bf-mono-pill">{{ filteredBlueprints.length }} / {{ blueprints.length }}</span>
      </div>

      <el-table
        v-loading="loading"
        :data="filteredBlueprints"
        border
        stripe
        class="w-full"
        :empty-text="t('lowcodeCodegen.emptyBlueprints')"
      >
        <el-table-column
          :label="t('lowcodeCodegen.columns.businessTitle')"
          min-width="145"
        >
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <div class="font-semibold text-sm leading-snug truncate">{{ row.businessTitle }}</div>
              <span class="bf-mono-pill !text-[10px]">{{ row.blueprintCode }}</span>
              <div class="text-[10px] font-mono truncate" style="color: var(--bf-text-muted);">
                {{ row.author || BRAND_CONFIG.name }} · {{ formatDateTime(row.updatedAt) }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column
          :label="t('lowcodeCodegen.columns.entityTable')"
          min-width="140"
        >
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <div class="font-mono text-xs font-semibold truncate" style="color: var(--bf-accent);">
                {{ row.entityName }}
              </div>
              <div class="font-mono text-[11px] truncate" style="color: var(--bf-text-secondary);">
                {{ row.tableName }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column
          :label="t('lowcodeCodegen.columns.modulePackage')"
          min-width="155"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <div class="text-xs font-medium truncate">{{ row.moduleName }}</div>
              <div class="font-mono text-[11px] truncate" style="color: var(--bf-text-muted);">
                {{ row.packageName }}
              </div>
              <span v-if="row.permissionPrefix" class="bf-mono-pill !text-[10px]">
                {{ row.permissionPrefix }}
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column
          :label="t('lowcodeCodegen.columns.templateType')"
          width="136"
          align="center"
        >
          <template #default="{ row }">
            <el-tag size="small" type="primary" effect="plain">
              {{ templateTypeLabel(row.templateType) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column
          :label="t('lowcodeCodegen.columns.columnCount')"
          width="76"
          align="center"
        >
          <template #default="{ row }">
            <span class="bf-mono-pill !text-[11px]">
              {{ t('lowcodeCodegen.columnCountBadge', { count: countColumns(row) }) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.status')" width="84" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="blueprintStatusTagType(row.status)" effect="plain">
              {{ blueprintStatusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="206">
          <template #default="{ row }">
            <div class="flex items-center gap-x-2 gap-y-1 flex-wrap">
              <el-button type="primary" link size="small" @click="openPreviewDrawer(row)">
                <Eye class="w-3.5 h-3.5 mr-1" />
                {{ t('lowcodeCodegen.previewCode') }}
              </el-button>
              <el-button
                link
                size="small"
                :loading="downloadingId === row.id"
                @click="handleDownloadZip(row)"
              >
                <Download v-if="downloadingId !== row.id" class="w-3.5 h-3.5 mr-1" />
                {{
                  downloadingId === row.id
                    ? t('lowcodeCodegen.downloading')
                    : t('lowcodeCodegen.downloadZip')
                }}
              </el-button>
              <el-button
                v-permission="'codegen:manage:write'"
                link
                type="success"
                size="small"
                :loading="syncingId === row.id"
                :title="t('lowcodeCodegen.syncDbBtn')"
                @click="handleSyncDb(row)"
              >
                <RefreshCw v-if="syncingId !== row.id" class="w-3.5 h-3.5 mr-1" />
                {{ t('lowcodeCodegen.syncDbBtn') }}
              </el-button>
              <el-button
                v-permission="'codegen:manage:write'"
                link
                size="small"
                :title="t('common.edit')"
                @click="openEditBlueprintDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5" />
              </el-button>
              <span v-permission="'codegen:manage:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('lowcodeCodegen.deleteConfirm', { name: row.businessTitle })"
                  :confirm-button-text="t('common.delete')"
                  :cancel-button-text="t('common.cancel')"
                  width="240"
                  @confirm="handleDeleteBlueprint(row)"
                >
                  <template #reference>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      :title="t('common.delete')"
                    >
                      <Trash2 class="w-3.5 h-3.5" />
                    </el-button>
                  </template>
                </el-popconfirm>
              </span>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <!-- ================================================================== -->
    <!-- Dialog 1: Blueprint & Column Mapping Editor                        -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="editorVisible"
      :title="
        isEditBlueprint
          ? t('lowcodeCodegen.editor.editTitle')
          : t('lowcodeCodegen.editor.createTitle')
      "
      width="1120px"
      top="4vh"
      destroy-on-close
    >
      <div class="space-y-5 max-h-[74vh] overflow-y-auto pr-1">
        <!-- Metadata Form -->
        <div
          class="rounded-xl border p-4 space-y-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="text-xs font-semibold uppercase tracking-wide" style="color: var(--bf-text-secondary);">
              {{ t('lowcodeCodegen.editor.metaSection') }}
            </span>
            <el-button size="small" @click="autoDeriveConventions">
              <WandSparkles class="w-3.5 h-3.5 mr-1" />
              {{ t('lowcodeCodegen.editor.autoFillConventions') }}
            </el-button>
          </div>

          <el-form
            ref="editorFormRef"
            :model="editorForm"
            :rules="editorRules"
            label-position="top"
            size="small"
            class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-x-4"
          >
            <el-form-item :label="t('lowcodeCodegen.editor.blueprintCode')" prop="blueprintCode">
              <el-input
                v-model="editorForm.blueprintCode"
                :disabled="isEditBlueprint"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.blueprintCodePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.businessTitle')" prop="businessTitle">
              <el-input
                v-model="editorForm.businessTitle"
                :placeholder="t('lowcodeCodegen.editor.businessTitlePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.status')" prop="status">
              <el-select v-model="editorForm.status" class="w-full">
                <el-option
                  v-for="st in LOWCODE_STATUSES"
                  :key="st"
                  :label="blueprintStatusLabel(st)"
                  :value="st"
                />
              </el-select>
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.entityName')" prop="entityName">
              <el-input
                v-model="editorForm.entityName"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.entityNamePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.tableName')" prop="tableName">
              <el-input
                v-model="editorForm.tableName"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.tableNamePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.permissionPrefix')" prop="permissionPrefix">
              <el-input
                v-model="editorForm.permissionPrefix"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.permissionPrefixPlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.moduleName')" prop="moduleName">
              <el-input
                v-model="editorForm.moduleName"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.moduleNamePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.packageName')" prop="packageName">
              <el-input
                v-model="editorForm.packageName"
                class="font-mono"
                :placeholder="t('lowcodeCodegen.editor.packageNamePlaceholder')"
              />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.author')">
              <el-input v-model="editorForm.author" />
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.templateType')">
              <el-select v-model="editorForm.templateType" class="w-full">
                <el-option
                  v-for="tpl in CODEGEN_TEMPLATE_TYPES"
                  :key="tpl"
                  :label="templateTypeLabel(tpl)"
                  :value="tpl"
                />
              </el-select>
            </el-form-item>

            <el-form-item :label="t('lowcodeCodegen.editor.parentMenuId')">
              <el-input
                v-model="editorForm.parentMenuId"
                class="font-mono"
                placeholder="0"
              />
            </el-form-item>
          </el-form>
        </div>

        <!-- Column Mapping Table -->
        <div class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <span class="text-sm font-semibold">
                {{ t('lowcodeCodegen.editor.columnsSection') }}
              </span>
              <span class="bf-mono-pill">
                {{ t('lowcodeCodegen.columnCountBadge', { count: editorColumns.length }) }}
              </span>
            </div>

            <div class="flex items-center gap-2">
              <el-button size="small" @click="showRawColumnsJson = !showRawColumnsJson">
                <Braces class="w-3.5 h-3.5 mr-1" />
                {{
                  showRawColumnsJson
                    ? t('lowcodeCodegen.editor.hideRawJson')
                    : t('lowcodeCodegen.editor.toggleRawJson')
                }}
              </el-button>
              <el-button size="small" type="primary" plain @click="addEditorColumn">
                <Plus class="w-3.5 h-3.5 mr-1" />
                {{ t('lowcodeCodegen.editor.addColumn') }}
              </el-button>
            </div>
          </div>

          <el-table
            :data="editorColumns"
            border
            size="small"
            class="w-full"
            :empty-text="t('lowcodeCodegen.editor.emptyColumns')"
          >
            <el-table-column :label="t('lowcodeCodegen.editor.colColumnName')" min-width="115">
              <template #default="{ row }">
                <el-input
                  v-model="row.columnName"
                  size="small"
                  class="font-mono"
                  @input="handleColumnNameInput(row)"
                />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colFieldName')" min-width="105">
              <template #default="{ row }">
                <el-input
                  v-model="row.fieldName"
                  size="small"
                  class="font-mono"
                  @input="syncRawColumnsJson"
                />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colLabel')" min-width="95">
              <template #default="{ row }">
                <el-input v-model="row.label" size="small" @input="syncRawColumnsJson" />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colJavaType')" width="112">
              <template #default="{ row }">
                <el-select
                  v-model="row.javaType"
                  size="small"
                  filterable
                  allow-create
                  class="w-full"
                  @change="handleColumnJavaTypeChange(row)"
                >
                  <el-option
                    v-for="jt in CODEGEN_JAVA_TYPES"
                    :key="jt"
                    :label="jt"
                    :value="jt"
                  />
                </el-select>
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colMysqlType')" width="112">
              <template #default="{ row }">
                <el-input
                  v-model="row.sqlTypeMysql"
                  size="small"
                  class="font-mono"
                  @input="syncRawColumnsJson"
                />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colPgType')" width="112">
              <template #default="{ row }">
                <el-input
                  v-model="row.sqlTypePg"
                  size="small"
                  class="font-mono"
                  @input="syncRawColumnsJson"
                />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colComponent')" width="108">
              <template #default="{ row }">
                <el-select
                  v-model="row.formComponent"
                  size="small"
                  filterable
                  allow-create
                  class="w-full"
                  @change="syncRawColumnsJson"
                >
                  <el-option
                    v-for="comp in CODEGEN_FORM_COMPONENTS"
                    :key="comp"
                    :label="comp"
                    :value="comp"
                  />
                </el-select>
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colDictType')" min-width="116">
              <template #default="{ row }">
                <el-input
                  v-model="row.dictType"
                  size="small"
                  clearable
                  class="font-mono"
                  :placeholder="t('lowcodeCodegen.editor.colDictTypePlaceholder')"
                  @input="syncRawColumnsJson"
                />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colStaticOptions')" min-width="130">
              <template #default="{ row }">
                <el-input
                  v-if="row.formComponent === 'SELECT'"
                  :model-value="getColumnOptionsText(row)"
                  size="small"
                  clearable
                  :placeholder="t('lowcodeCodegen.editor.colStaticOptionsPlaceholder')"
                  @update:model-value="(val: string) => setColumnOptionsText(row, val)"
                />
                <span v-else class="text-xs" style="color: var(--bf-text-muted);">-</span>
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colRequired')" width="54" align="center">
              <template #default="{ row }">
                <el-checkbox v-model="row.required" @change="syncRawColumnsJson" />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colSearchable')" width="54" align="center">
              <template #default="{ row }">
                <el-checkbox v-model="row.searchable" @change="syncRawColumnsJson" />
              </template>
            </el-table-column>

            <el-table-column :label="t('lowcodeCodegen.editor.colListVisible')" width="54" align="center">
              <template #default="{ row }">
                <el-checkbox v-model="row.listVisible" @change="syncRawColumnsJson" />
              </template>
            </el-table-column>

            <el-table-column :label="t('common.actions')" width="96" align="center">
              <template #default="{ $index }">
                <div class="flex items-center justify-center gap-1">
                  <el-button
                    text
                    size="small"
                    :disabled="$index === 0"
                    @click="moveEditorColumn($index, -1)"
                  >
                    <ArrowUp class="w-3.5 h-3.5" />
                  </el-button>
                  <el-button
                    text
                    size="small"
                    :disabled="$index === editorColumns.length - 1"
                    @click="moveEditorColumn($index, 1)"
                  >
                    <ArrowDown class="w-3.5 h-3.5" />
                  </el-button>
                  <el-button
                    text
                    type="danger"
                    size="small"
                    @click="removeEditorColumn($index)"
                  >
                    <Trash2 class="w-3.5 h-3.5" />
                  </el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <!-- Optional Raw columnsJson Editor -->
          <div
            v-if="showRawColumnsJson"
            class="rounded-xl border p-3.5 space-y-2.5"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
          >
            <div class="flex items-center justify-between gap-2">
              <span class="text-xs font-mono font-semibold">columnsJson</span>
              <div class="flex items-center gap-1.5">
                <el-button
                  size="small"
                  @click="copyText(rawColumnsJsonText, 'codegen-columns-json')"
                >
                  <Check
                    v-if="copiedMarker === 'codegen-columns-json'"
                    class="w-3.5 h-3.5 mr-1 text-emerald-500"
                  />
                  <Copy v-else class="w-3.5 h-3.5 mr-1" />
                  {{ t('common.copy') }}
                </el-button>
                <el-button size="small" type="primary" plain @click="applyRawColumnsJson">
                  {{ t('lowcodeCodegen.editor.rawJsonApply') }}
                </el-button>
              </div>
            </div>
            <el-alert
              v-if="rawColumnsJsonError"
              type="error"
              :closable="false"
              show-icon
              :title="rawColumnsJsonError"
            />
            <el-input
              v-model="rawColumnsJsonText"
              type="textarea"
              :rows="8"
              class="font-mono text-xs"
            />
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="editorVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button :loading="editorSaving" @click="handleSaveBlueprint(false)">
          <Save class="w-4 h-4 mr-1.5" />
          {{ t('common.save') }}
        </el-button>
        <el-button type="primary" :loading="editorSaving" @click="handleSaveBlueprint(true)">
          <Eye class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.editor.saveAndPreview') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 2: Import Active DB Table Introspector                      -->
    <!-- ================================================================== -->
    <el-dialog v-model="importDbVisible" width="960px" top="6vh" destroy-on-close>
      <template #header>
        <div class="space-y-1">
          <div class="flex items-center gap-2 text-base font-bold">
            <Database class="w-4 h-4" style="color: var(--bf-accent);" />
            <span>{{ t('lowcodeCodegen.importDb.title') }}</span>
          </div>
          <p class="text-xs font-normal" style="color: var(--bf-text-secondary);">
            {{ t('lowcodeCodegen.importDb.subtitle') }}
          </p>
        </div>
      </template>

      <div class="grid grid-cols-1 lg:grid-cols-12 gap-4 items-start">
        <!-- Left: Active DB Tables -->
        <div class="lg:col-span-4 space-y-3">
          <div class="flex items-center gap-2">
            <el-input
              v-model="dbTableKeyword"
              size="small"
              clearable
              :placeholder="t('lowcodeCodegen.importDb.searchPlaceholder')"
            >
              <template #prefix>
                <Search class="w-3.5 h-3.5" style="color: var(--bf-text-muted);" />
              </template>
            </el-input>
            <el-button size="small" :loading="dbTablesLoading" @click="fetchDbTables">
              <RefreshCw class="w-3.5 h-3.5" />
            </el-button>
          </div>

          <div class="text-[11px]" style="color: var(--bf-text-muted);">
            {{ t('lowcodeCodegen.importDb.tablesCount', { count: filteredDbTables.length }) }}
          </div>

          <div
            v-loading="dbTablesLoading"
            class="space-y-1.5 max-h-[420px] overflow-y-auto pr-0.5"
          >
            <div
              v-for="tbl in filteredDbTables"
              :key="tbl.tableName"
              class="rounded-lg border px-3 py-2.5 cursor-pointer transition-all"
              :style="
                selectedDbTable?.tableName === tbl.tableName
                  ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                  : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
              "
              @click="selectDbTable(tbl)"
            >
              <div class="font-mono text-xs font-semibold truncate">{{ tbl.tableName }}</div>
              <div
                class="text-[11px] truncate mt-0.5"
                style="color: var(--bf-text-secondary);"
              >
                {{ tbl.tableComment || t('lowcodeCodegen.importDb.noComment') }}
              </div>
            </div>

            <div
              v-if="!dbTablesLoading && filteredDbTables.length === 0"
              class="rounded-lg border border-dashed p-6 text-center text-xs"
              style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
            >
              {{ t('lowcodeCodegen.importDb.emptyTables') }}
            </div>
          </div>
        </div>

        <!-- Right: Introspected Column Specifications -->
        <div class="lg:col-span-8 space-y-3">
          <div
            v-if="!selectedDbTable"
            class="rounded-xl border border-dashed py-16 text-center text-xs"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            {{ t('lowcodeCodegen.importDb.selectTablePrompt') }}
          </div>

          <template v-else>
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="flex items-center gap-2">
                <span class="text-sm font-semibold">
                  {{
                    t('lowcodeCodegen.importDb.columnsPreviewTitle', {
                      table: selectedDbTable.tableName,
                    })
                  }}
                </span>
                <el-tag
                  v-if="selectedDbTable.databaseVendor"
                  size="small"
                  type="info"
                  effect="plain"
                >
                  {{ selectedDbTable.databaseVendor }}
                </el-tag>
              </div>
              <span class="bf-mono-pill">
                {{
                  t('lowcodeCodegen.importDb.columnsLoadedBadge', {
                    count: introspectedColumns.length,
                  })
                }}
              </span>
            </div>

            <el-table
              v-loading="dbColumnsLoading"
              :data="introspectedColumns"
              border
              size="small"
              max-height="390"
            >
              <el-table-column prop="columnName" :label="t('lowcodeCodegen.editor.colColumnName')" min-width="120">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.columnName }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="fieldName" :label="t('lowcodeCodegen.editor.colFieldName')" min-width="110">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-accent);">
                    {{ row.fieldName }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column prop="javaType" :label="t('lowcodeCodegen.editor.colJavaType')" width="105" />
              <el-table-column prop="sqlTypeMysql" :label="t('lowcodeCodegen.editor.colMysqlType')" width="115">
                <template #default="{ row }">
                  <span class="font-mono text-[11px]">{{ row.sqlTypeMysql }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="sqlTypePg" :label="t('lowcodeCodegen.editor.colPgType')" width="115">
                <template #default="{ row }">
                  <span class="font-mono text-[11px]">{{ row.sqlTypePg }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="label" :label="t('lowcodeCodegen.editor.colLabel')" min-width="100" show-overflow-tooltip />
              <el-table-column prop="formComponent" :label="t('lowcodeCodegen.editor.colComponent')" width="95">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain">{{ row.formComponent }}</el-tag>
                </template>
              </el-table-column>
            </el-table>
          </template>
        </div>
      </div>

      <template #footer>
        <el-button @click="importDbVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          :disabled="!selectedDbTable || dbColumnsLoading"
          @click="loadIntrospectedTableIntoEditor"
        >
          <Pencil class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.importDb.loadIntoEditor') }}
        </el-button>
        <el-button
          type="primary"
          :disabled="!selectedDbTable || dbColumnsLoading || introspectedColumns.length === 0"
          :loading="quickCreatingFromTable"
          @click="quickCreateBlueprintFromTable"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{
            quickCreatingFromTable
              ? t('lowcodeCodegen.importDb.creating')
              : t('lowcodeCodegen.importDb.quickCreate')
          }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 3: AI Natural Language Blueprint Draft                      -->
    <!-- ================================================================== -->
    <el-dialog v-model="aiDraftVisible" width="840px" top="5vh" destroy-on-close>
      <template #header>
        <div class="space-y-1">
          <div class="flex items-center gap-2 text-base font-bold">
            <Sparkles class="w-4 h-4" style="color: var(--bf-accent);" />
            <span>{{ t('lowcodeCodegen.aiDraftModal.title') }}</span>
          </div>
          <p class="text-xs font-normal" style="color: var(--bf-text-secondary);">
            {{ t('lowcodeCodegen.aiDraftModal.subtitle') }}
          </p>
        </div>
      </template>

      <div class="space-y-4">
        <!-- 1-Click Starter Entity Chips -->
        <div class="space-y-2">
          <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
            {{ t('lowcodeCodegen.aiDraftModal.starterChipsLabel') }}
          </div>
          <div class="flex flex-wrap gap-2">
            <button
              v-for="chip in aiDraftStarterChips"
              :key="chip.key"
              type="button"
              class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border cursor-pointer transition-all hover:opacity-90"
              style="
                background: var(--bf-accent-soft);
                border-color: color-mix(in srgb, var(--bf-accent) 35%, var(--bf-border-subtle));
                color: var(--bf-accent);
              "
              @click="applyAiDraftChip(chip)"
            >
              <WandSparkles class="w-3.5 h-3.5" />
              {{ chip.title }}
            </button>
          </div>
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-semibold block">
            {{ t('lowcodeCodegen.aiDraftModal.requirementLabel') }}
          </label>
          <el-input
            v-model="aiDraftForm.requirement"
            type="textarea"
            :rows="4"
            :placeholder="t('lowcodeCodegen.aiDraftModal.requirementPlaceholder')"
          />
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div class="space-y-1">
            <label class="text-xs block" style="color: var(--bf-text-secondary);">
              {{ t('lowcodeCodegen.aiDraftModal.moduleNameLabel') }}
            </label>
            <el-input
              v-model="aiDraftForm.moduleName"
              class="font-mono"
              :placeholder="t('lowcodeCodegen.aiDraftModal.moduleNamePlaceholder')"
            />
          </div>
          <div class="space-y-1">
            <label class="text-xs block" style="color: var(--bf-text-secondary);">
              {{ t('lowcodeCodegen.aiDraftModal.packageNameLabel') }}
            </label>
            <el-input
              v-model="aiDraftForm.packageName"
              class="font-mono"
              :placeholder="t('lowcodeCodegen.aiDraftModal.packageNamePlaceholder')"
            />
          </div>
        </div>

        <div class="flex justify-end">
          <el-button type="primary" :loading="aiDrafting" @click="handleRunAiDraft">
            <Sparkles class="w-4 h-4 mr-1.5" />
            {{
              aiDrafting
                ? t('lowcodeCodegen.aiDraftModal.generating')
                : t('lowcodeCodegen.aiDraftModal.generateBtn')
            }}
          </el-button>
        </div>

        <!-- AI Blueprint Draft Preview -->
        <div
          v-if="aiDraftResult"
          class="rounded-xl border p-4 space-y-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-accent);"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2 text-sm font-semibold">
              <CheckCircle2 class="w-4 h-4 text-emerald-500" />
              {{ t('lowcodeCodegen.aiDraftModal.draftPreviewTitle') }}
            </div>
            <div class="flex items-center gap-1.5">
              <span class="bf-mono-pill">{{ aiDraftResult.entityName }}</span>
              <span class="bf-mono-pill">{{ aiDraftResult.tableName }}</span>
              <span class="bf-mono-pill">
                {{ t('lowcodeCodegen.columnCountBadge', { count: aiDraftColumns.length }) }}
              </span>
            </div>
          </div>

          <div
            class="grid grid-cols-1 sm:grid-cols-3 gap-2 text-xs rounded-lg border p-2.5"
            style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
          >
            <div>
              <span style="color: var(--bf-text-muted);">{{ t('lowcodeCodegen.editor.businessTitle') }}: </span>
              <strong>{{ aiDraftResult.businessTitle }}</strong>
            </div>
            <div class="font-mono truncate">
              <span style="color: var(--bf-text-muted);">{{ t('lowcodeCodegen.editor.packageName') }}: </span>
              {{ aiDraftResult.packageName }}
            </div>
            <div class="font-mono truncate">
              <span style="color: var(--bf-text-muted);">{{ t('lowcodeCodegen.editor.permissionPrefix') }}: </span>
              {{ aiDraftResult.permissionPrefix }}
            </div>
          </div>

          <el-table :data="aiDraftColumns" border size="small" max-height="240">
            <el-table-column prop="columnName" :label="t('lowcodeCodegen.editor.colColumnName')" min-width="115">
              <template #default="{ row }">
                <span class="font-mono text-xs">{{ row.columnName }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="fieldName" :label="t('lowcodeCodegen.editor.colFieldName')" min-width="110">
              <template #default="{ row }">
                <span class="font-mono text-xs" style="color: var(--bf-accent);">
                  {{ row.fieldName }}
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="javaType" :label="t('lowcodeCodegen.editor.colJavaType')" width="102" />
            <el-table-column prop="sqlTypeMysql" :label="t('lowcodeCodegen.editor.colMysqlType')" width="115">
              <template #default="{ row }">
                <span class="font-mono text-[11px]">{{ row.sqlTypeMysql }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="sqlTypePg" :label="t('lowcodeCodegen.editor.colPgType')" width="115">
              <template #default="{ row }">
                <span class="font-mono text-[11px]">{{ row.sqlTypePg }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="label" :label="t('lowcodeCodegen.editor.colLabel')" min-width="100" show-overflow-tooltip />
            <el-table-column prop="formComponent" :label="t('lowcodeCodegen.editor.colComponent')" width="96">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ row.formComponent }}</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>

      <template #footer>
        <el-button @click="aiDraftVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button v-if="aiDraftResult" @click="refineAiDraftInEditor">
          <Pencil class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeCodegen.aiDraftModal.refineInEditor') }}
        </el-button>
        <el-button
          v-if="aiDraftResult"
          type="primary"
          :loading="aiDraftSaving"
          @click="saveAiDraftAndPreview"
        >
          <Eye class="w-4 h-4 mr-1.5" />
          {{
            aiDraftSaving
              ? t('lowcodeCodegen.aiDraftModal.saving')
              : t('lowcodeCodegen.aiDraftModal.saveAndPreview')
          }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Multi-Tab Generated Code Preview Drawer                            -->
    <!-- ================================================================== -->
    <el-drawer
      v-model="previewDrawerVisible"
      size="78%"
      destroy-on-close
    >
      <template #header>
        <div class="flex flex-wrap items-center justify-between gap-3 w-full pr-4">
          <div class="min-w-0 space-y-1">
            <div class="flex flex-wrap items-center gap-2">
              <FileCode2 class="w-5 h-5" style="color: var(--bf-accent);" />
              <span class="text-base font-bold">{{ t('lowcodeCodegen.preview.drawerTitle') }}</span>
              <span v-if="previewBlueprint" class="bf-mono-pill">
                {{ previewBlueprint.entityName }}
              </span>
              <span v-if="previewBlueprint" class="bf-mono-pill">
                {{ previewBlueprint.tableName }}
              </span>
              <el-tag v-if="previewFiles.length > 0" size="small" type="success" effect="plain">
                {{ t('lowcodeCodegen.preview.filesCountBadge', { count: previewFiles.length }) }}
              </el-tag>
            </div>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <el-button
              v-if="activePreviewFile"
              size="small"
              @click="copyText(activePreviewFile.content, `code-${activePreviewFile.path}`)"
            >
              <Check
                v-if="copiedMarker === `code-${activePreviewFile.path}`"
                class="w-3.5 h-3.5 mr-1 text-emerald-500"
              />
              <Copy v-else class="w-3.5 h-3.5 mr-1" />
              {{ t('lowcodeCodegen.preview.copyCurrent') }}
            </el-button>
            <el-button
              v-if="previewBlueprint"
              type="primary"
              size="small"
              :loading="downloadingId === previewBlueprint.id"
              @click="handleDownloadZip(previewBlueprint)"
            >
              <Download v-if="downloadingId !== previewBlueprint.id" class="w-3.5 h-3.5 mr-1.5" />
              {{
                downloadingId === previewBlueprint.id
                  ? t('lowcodeCodegen.downloading')
                  : t('lowcodeCodegen.preview.downloadZip')
              }}
            </el-button>
          </div>
        </div>
      </template>

      <div v-loading="previewLoading" class="h-full flex flex-col gap-3">
        <div
          v-if="!previewLoading && previewFiles.length === 0"
          class="rounded-xl border border-dashed py-16 text-center text-sm"
          style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
        >
          {{ t('lowcodeCodegen.preview.emptyFiles') }}
        </div>

        <template v-else-if="previewFiles.length > 0">
          <!-- Multi-Tab Generated Artifact Switcher -->
          <el-tabs v-model="activePreviewPath" type="card" class="bf-codegen-tabs">
            <el-tab-pane
              v-for="file in previewFiles"
              :key="file.path"
              :name="file.path"
            >
              <template #label>
                <span class="inline-flex items-center gap-1.5">
                  <span class="font-mono text-xs">{{ getPreviewTabLabel(file) }}</span>
                  <el-tag
                    size="small"
                    :type="languageTagType(file.language)"
                    effect="plain"
                    class="!h-4 !px-1.5 !text-[10px] uppercase"
                  >
                    {{ file.language || 'text' }}
                  </el-tag>
                </span>
              </template>
            </el-tab-pane>
          </el-tabs>

          <!-- Active File Code Viewer -->
          <div
            v-if="activePreviewFile"
            class="flex-1 min-h-0 flex flex-col rounded-xl border overflow-hidden"
            style="border-color: var(--bf-border-subtle); background: var(--bf-bg-canvas);"
          >
            <!-- File Path & Metadata Bar -->
            <div
              class="px-4 py-2.5 border-b flex flex-wrap items-center justify-between gap-2 text-xs"
              style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center gap-2 min-w-0">
                <Terminal class="w-3.5 h-3.5 shrink-0" style="color: var(--bf-accent);" />
                <button
                  type="button"
                  class="font-mono truncate cursor-pointer hover:underline text-left"
                  style="color: var(--bf-text-primary);"
                  :title="activePreviewFile.path"
                  @click="
                    copyText(
                      activePreviewFile.path,
                      `path-${activePreviewFile.path}`,
                      t('lowcodeCodegen.preview.filePathCopied'),
                    )
                  "
                >
                  {{ activePreviewFile.path }}
                </button>
              </div>

              <div class="flex items-center gap-3 shrink-0">
                <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('lowcodeCodegen.preview.linesCount', { count: activePreviewLines.length }) }}
                </span>
                <label class="inline-flex items-center gap-1.5 cursor-pointer text-[11px]" style="color: var(--bf-text-secondary);">
                  <el-switch v-model="previewWrapLines" size="small" />
                  <span>{{ t('lowcodeCodegen.preview.wrapLines') }}</span>
                </label>
                <el-button
                  size="small"
                  text
                  @click="copyText(activePreviewFile.content, `inline-${activePreviewFile.path}`)"
                >
                  <Check
                    v-if="copiedMarker === `inline-${activePreviewFile.path}`"
                    class="w-3.5 h-3.5 mr-1 text-emerald-500"
                  />
                  <Copy v-else class="w-3.5 h-3.5 mr-1" />
                  {{ t('common.copy') }}
                </el-button>
              </div>
            </div>

            <!-- Line-Numbered Source Canvas -->
            <div class="flex-1 overflow-auto p-3 font-mono text-[12.5px] leading-6">
              <div
                v-for="(line, lineIdx) in activePreviewLines"
                :key="lineIdx"
                class="flex items-start hover:bg-[var(--bf-accent-soft)] rounded px-1"
              >
                <span
                  class="select-none text-right pr-4 w-12 shrink-0 text-[11px]"
                  style="color: var(--bf-text-muted);"
                >
                  {{ lineIdx + 1 }}
                </span>
                <span
                  :class="
                    previewWrapLines
                      ? 'whitespace-pre-wrap break-all flex-1'
                      : 'whitespace-pre flex-1'
                  "
                  style="color: var(--bf-text-primary);"
                >{{ line || ' ' }}</span>
              </div>
            </div>
          </div>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.bf-codegen-tabs :deep(.el-tabs__header) {
  margin-bottom: 0;
}
</style>
