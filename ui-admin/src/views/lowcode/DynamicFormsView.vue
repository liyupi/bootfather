<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, ElMessageBox, type FormInstance, type FormItemRule, type FormRules } from 'element-plus';
import {
  AlertCircle,
  ArrowDown,
  ArrowUp,
  Braces,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Copy,
  Download,
  Eye,
  FormInput,
  GitBranch,
  Layers,
  ListChecks,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  RotateCcw,
  Save,
  Search,
  Send,
  SlidersHorizontal,
  Sparkles,
  Table2,
  Trash2,
  WandSparkles,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { lowcodeApi } from '@/api/lowcode';
import { pluginsApi } from '@/api/plugins';
import { useAuthStore } from '@/stores/auth';
import type { AiModelOption } from '@/types/ai';
import type { WorkflowDefinition } from '@/types/plugins';
import {
  FORM_FIELD_TYPES,
  LOWCODE_STATUSES,
  normalizeFormField,
  parseFormFields,
  parseSubmissionData,
  prettyJson,
  serializeFormSchemaJson,
  type FormFieldSpec,
  type FormSchemaDsl,
  type FormSubmissionItem,
  type LowCodeFormPayload,
  type LowCodeFormSchema,
} from '@/types/lowcode';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'DynamicFormsView' });

type WorkbenchTab = 'renderer' | 'designer' | 'submissions';
type StarterPresetKey = 'blank' | 'incident' | 'onboarding' | 'feedback';

const { t, te } = useI18n();
const authStore = useAuthStore();
const canWriteForms = computed(() => authStore.hasPermission('lowcode:form:write'));
const exportingSubmissions = ref(false);

async function handleExportSubmissions(): Promise<void> {
  if (!selectedForm.value || exportingSubmissions.value) return;
  exportingSubmissions.value = true;
  try {
    const fallbackName = `${selectedForm.value.formCode}-submissions.xlsx`;
    await lowcodeApi.exportSubmissions(selectedForm.value.id, fallbackName);
    ElMessage.success(t('lowcodeForms.submissions.exportSuccess'));
  } finally {
    exportingSubmissions.value = false;
  }
}

const FIELD_KEY_PATTERN = /^[a-zA-Z][a-zA-Z0-9_]{0,63}$/;
const EMAIL_PATTERN = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/;
const PHONE_PATTERN = /^(?:1[3-9]\d{9}|\+[1-9]\d{7,14}|0\d{2,3}-?\d{7,8})$/;

// ============================================================================
// Built-in Starter Presets for Quick Blank/Template Creation
// ============================================================================
const STARTER_FIELD_PRESETS: Record<StarterPresetKey, FormFieldSpec[]> = {
  // 后端 Schema 校验要求至少包含 1 个合法字段，最小起步模板预置 title 字段并引导进入设计器
  blank: [
    {
      fieldKey: 'title',
      label: 'Title',
      fieldType: 'TEXT',
      required: true,
      placeholder: 'Enter title',
      maxLength: 128,
    },
  ],
  incident: [
    {
      fieldKey: 'reporterName',
      label: 'Reporter Name',
      fieldType: 'TEXT',
      required: true,
      placeholder: 'Enter reporter full name',
      maxLength: 64,
    },
    {
      fieldKey: 'contactEmail',
      label: 'Contact Email',
      fieldType: 'EMAIL',
      required: true,
      placeholder: 'name@company.com',
    },
    {
      fieldKey: 'contactPhone',
      label: 'Contact Phone',
      fieldType: 'PHONE',
      required: false,
      placeholder: '13800138000',
    },
    {
      fieldKey: 'severity',
      label: 'Severity',
      fieldType: 'SELECT',
      required: true,
      options: ['P1 - Critical', 'P2 - High', 'P3 - Normal'],
      defaultValue: 'P2 - High',
    },
    {
      fieldKey: 'targetDate',
      label: 'Target Resolution Date',
      fieldType: 'DATE',
      required: false,
    },
    {
      fieldKey: 'issueSummary',
      label: 'Issue Description',
      fieldType: 'TEXTAREA',
      required: true,
      placeholder: 'Describe impact scope and reproduction steps...',
      minLength: 10,
      maxLength: 1000,
    },
  ],
  onboarding: [
    {
      fieldKey: 'employeeName',
      label: 'Employee Name',
      fieldType: 'TEXT',
      required: true,
      maxLength: 64,
    },
    {
      fieldKey: 'workEmail',
      label: 'Work Email',
      fieldType: 'EMAIL',
      required: true,
    },
    {
      fieldKey: 'mobilePhone',
      label: 'Mobile Phone',
      fieldType: 'PHONE',
      required: true,
    },
    {
      fieldKey: 'department',
      label: 'Department',
      fieldType: 'SELECT',
      required: true,
      options: ['Engineering', 'Product', 'Operations', 'Finance'],
    },
    {
      fieldKey: 'startDate',
      label: 'Start Date',
      fieldType: 'DATE',
      required: true,
    },
    {
      fieldKey: 'needLaptop',
      label: 'Provision Developer Workstation',
      fieldType: 'SWITCH',
      required: false,
      defaultValue: true,
    },
  ],
  feedback: [
    {
      fieldKey: 'customerName',
      label: 'Customer Name',
      fieldType: 'TEXT',
      required: true,
    },
    {
      fieldKey: 'email',
      label: 'Email',
      fieldType: 'EMAIL',
      required: true,
    },
    {
      fieldKey: 'category',
      label: 'Feedback Category',
      fieldType: 'SELECT',
      required: true,
      options: ['Feature Request', 'Performance', 'Documentation', 'Bug Report'],
    },
    {
      fieldKey: 'satisfactionScore',
      label: 'Satisfaction Score (1-10)',
      fieldType: 'NUMBER',
      required: true,
      min: 1,
      max: 10,
      defaultValue: 9,
    },
    {
      fieldKey: 'details',
      label: 'Detailed Feedback',
      fieldType: 'TEXTAREA',
      required: true,
      maxLength: 1000,
    },
  ],
};

// ============================================================================
// Clipboard Helper
// ============================================================================
const copiedMarker = ref<string | null>(null);

async function copyText(text: string, marker: string): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    copiedMarker.value = marker;
    ElMessage.success(t('common.copySuccess'));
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
// Left Pane: Form Schemas List & KPI Metrics
// ============================================================================
const formsLoading = ref(false);
const forms = ref<LowCodeFormSchema[]>([]);
const formKeyword = ref('');
const selectedFormId = ref<number | null>(null);
const activeTab = ref<WorkbenchTab>('renderer');

const availableModels = ref<AiModelOption[]>([]);
const workflowDefinitions = ref<WorkflowDefinition[]>([]);

const filteredForms = computed(() => {
  const kw = formKeyword.value.trim().toLowerCase();
  if (!kw) return forms.value;
  return forms.value.filter(
    (item) =>
      item.formCode.toLowerCase().includes(kw) ||
      item.formName.toLowerCase().includes(kw) ||
      (item.description || '').toLowerCase().includes(kw),
  );
});

const selectedForm = computed<LowCodeFormSchema | null>(() => {
  if (selectedFormId.value !== null) {
    const found = forms.value.find((item) => item.id === selectedFormId.value);
    if (found) return found;
  }
  return forms.value[0] ?? null;
});

const selectedFormFields = computed<FormFieldSpec[]>(() => parseFormFields(selectedForm.value));

const isSelectedFormActive = computed(
  () => (selectedForm.value?.status || '').toUpperCase() === 'ACTIVE',
);

const activeSchemaCount = computed(
  () => forms.value.filter((f) => (f.status || '').toUpperCase() === 'ACTIVE').length,
);

const totalSubmissionCount = computed(() =>
  forms.value.reduce((sum, item) => sum + (Number(item.submissionCount) || 0), 0),
);

const selectedRequiredFieldCount = computed(
  () => selectedFormFields.value.filter((f) => f.required).length,
);

function formStatusTagType(status?: string | null): 'success' | 'warning' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'ACTIVE':
      return 'success';
    case 'DRAFT':
      return 'warning';
    default:
      return 'info';
  }
}

function formStatusLabel(status?: string | null): string {
  const upper = (status || 'ACTIVE').toUpperCase();
  const key = `lowcodeForms.statuses.${upper}`;
  return te(key) ? t(key) : upper;
}

function fieldTypeLabel(fieldType: string): string {
  const key = `lowcodeForms.fieldTypes.${fieldType}`;
  return te(key) ? t(key) : fieldType;
}

function fieldTypeTagColor(fieldType: string): 'primary' | 'success' | 'warning' | 'info' | 'danger' {
  switch (fieldType) {
    case 'SELECT':
    case 'DATE':
      return 'primary';
    case 'SWITCH':
      return 'success';
    case 'NUMBER':
      return 'warning';
    case 'EMAIL':
    case 'PHONE':
      return 'danger';
    default:
      return 'info';
  }
}

function countFieldsForForm(form: LowCodeFormSchema): number {
  return parseFormFields(form).length;
}

// 记录上次已同步至工作台的表单指纹，避免仅刷新提交计数时静默清空未保存的设计器或填报状态
let lastSyncedFormId: number | null = null;
let lastSyncedSchemaFingerprint = '';

function computeSchemaFingerprint(form: LowCodeFormSchema | null): string {
  if (!form) return '';
  return `${form.id}|${form.schemaJson || ''}|${form.workflowProcessCode || ''}|${form.status || ''}`;
}

async function fetchForms(
  preferredId?: number | null,
  options?: { preserveWorkbench?: boolean },
): Promise<void> {
  formsLoading.value = true;
  try {
    const list = await lowcodeApi.listForms();
    forms.value = list;
    const targetId = preferredId !== undefined ? preferredId : selectedFormId.value;
    const matched = targetId ? list.find((item) => item.id === targetId) : list[0];
    if (options?.preserveWorkbench && matched && matched.id === lastSyncedFormId) {
      // 保留当前设计器与渲染器输入状态，更新指纹防止 watch 误重置
      lastSyncedSchemaFingerprint = computeSchemaFingerprint(matched);
    }
    selectedFormId.value = matched ? matched.id : null;
  } finally {
    formsLoading.value = false;
  }
}

async function fetchModelsSilently(): Promise<void> {
  try {
    availableModels.value = await aiApi.listModels(true);
  } catch {
    availableModels.value = [];
  }
}

async function fetchWorkflowDefinitionsSilently(): Promise<void> {
  if (!authStore.hasPermission('plugin:workflow:read')) {
    workflowDefinitions.value = [];
    return;
  }
  try {
    workflowDefinitions.value = await pluginsApi.listWorkflowDefinitions(true);
  } catch {
    workflowDefinitions.value = [];
  }
}

async function selectForm(form: LowCodeFormSchema): Promise<void> {
  if (form.id === selectedFormId.value) return;
  if (designerDirty.value) {
    try {
      await ElMessageBox.confirm(
        t('lowcodeForms.designer.unsavedSwitchConfirm'),
        t('common.confirm'),
        {
          type: 'warning',
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
        },
      );
    } catch {
      return;
    }
  }
  selectedFormId.value = form.id;
}

async function handleRefreshForms(): Promise<void> {
  if (designerDirty.value) {
    try {
      await ElMessageBox.confirm(
        t('lowcodeForms.designer.unsavedSwitchConfirm'),
        t('common.confirm'),
        {
          type: 'warning',
          confirmButtonText: t('common.confirm'),
          cancelButtonText: t('common.cancel'),
        },
      );
    } catch {
      return;
    }
  }
  await fetchForms();
}

async function handleDeleteForm(form: LowCodeFormSchema): Promise<void> {
  await lowcodeApi.deleteForm(form.id);
  ElMessage.success(t('common.deleteSuccess'));
  const nextPreferred = selectedFormId.value === form.id ? null : selectedFormId.value;
  await fetchForms(nextPreferred);
}

// ============================================================================
// Tab 1: Live Dynamic Form Renderer
// ============================================================================
const rendererFormRef = ref<FormInstance>();
const rendererSubmitting = ref(false);
const rendererServerError = ref<string | null>(null);
const lastReceipt = ref<FormSubmissionItem | null>(null);
const rendererModel = reactive<Record<string, unknown>>({});

function getStringFieldValue(fieldKey: string): string {
  const val = rendererModel[fieldKey];
  if (val === null || val === undefined) return '';
  return String(val);
}

function getNumberFieldValue(fieldKey: string): number | undefined {
  const val = rendererModel[fieldKey];
  if (val === null || val === undefined || val === '') return undefined;
  const num = Number(val);
  return Number.isFinite(num) ? num : undefined;
}

function getBooleanFieldValue(fieldKey: string): boolean {
  return Boolean(rendererModel[fieldKey]);
}

function setFieldValue(fieldKey: string, value: unknown): void {
  rendererModel[fieldKey] = value;
}

function resetRendererModelFromFields(fields: FormFieldSpec[]): void {
  for (const existingKey of Object.keys(rendererModel)) {
    delete rendererModel[existingKey];
  }
  for (const field of fields) {
    if (field.fieldType === 'SWITCH') {
      rendererModel[field.fieldKey] =
        field.defaultValue === true || field.defaultValue === 'true';
    } else if (field.fieldType === 'NUMBER') {
      const parsed =
        field.defaultValue !== undefined &&
        field.defaultValue !== null &&
        field.defaultValue !== ''
          ? Number(field.defaultValue)
          : undefined;
      rendererModel[field.fieldKey] =
        parsed !== undefined && Number.isFinite(parsed) ? parsed : undefined;
    } else {
      rendererModel[field.fieldKey] =
        field.defaultValue !== undefined && field.defaultValue !== null
          ? String(field.defaultValue)
          : '';
    }
  }
  rendererServerError.value = null;
  rendererFormRef.value?.clearValidate();
}

function buildFieldConstraintHint(field: FormFieldSpec): string {
  const hints: string[] = [];
  if (field.fieldType === 'TEXT' || field.fieldType === 'TEXTAREA') {
    if (field.minLength !== undefined && field.maxLength !== undefined) {
      hints.push(
        t('lowcodeForms.renderer.constraintLength', {
          min: field.minLength,
          max: field.maxLength,
        }),
      );
    } else if (field.minLength !== undefined) {
      hints.push(t('lowcodeForms.renderer.constraintMinLength', { min: field.minLength }));
    } else if (field.maxLength !== undefined) {
      hints.push(t('lowcodeForms.renderer.constraintMaxLength', { max: field.maxLength }));
    }
  }
  if (field.fieldType === 'NUMBER') {
    if (field.min !== undefined && field.max !== undefined) {
      hints.push(t('lowcodeForms.renderer.constraintRange', { min: field.min, max: field.max }));
    } else if (field.min !== undefined) {
      hints.push(t('lowcodeForms.renderer.constraintMin', { min: field.min }));
    } else if (field.max !== undefined) {
      hints.push(t('lowcodeForms.renderer.constraintMax', { max: field.max }));
    }
  }
  if (field.pattern && field.pattern.trim()) {
    hints.push(t('lowcodeForms.renderer.constraintPattern', { pattern: field.pattern.trim() }));
  }
  return hints.join(' · ');
}

const rendererRules = computed<FormRules>(() => {
  const rules: FormRules = {};
  for (const field of selectedFormFields.value) {
    const fieldRules: FormItemRule[] = [];

    if (field.required) {
      if (field.fieldType === 'NUMBER') {
        fieldRules.push({
          required: true,
          type: 'number',
          message: t('common.requiredField'),
          trigger: ['blur', 'change'],
        });
      } else if (field.fieldType === 'SWITCH') {
        // 布尔开关始终拥有合法 true/false 值，避免将“关闭”误判为空值导致无法提交
        fieldRules.push({
          validator: (_rule, value, callback) => {
            if (typeof value === 'boolean') {
              callback();
            } else {
              callback(new Error(t('common.requiredField')));
            }
          },
          trigger: 'change',
        });
      } else {
        fieldRules.push({
          required: true,
          message: t('common.requiredField'),
          trigger: field.fieldType === 'SELECT' || field.fieldType === 'DATE' ? 'change' : 'blur',
        });
      }
    }

    if (field.fieldType === 'EMAIL') {
      fieldRules.push({
        validator: (_rule, value, callback) => {
          const str = typeof value === 'string' ? value.trim() : '';
          if (!str || EMAIL_PATTERN.test(str)) {
            callback();
          } else {
            callback(new Error(t('lowcodeForms.renderer.invalidEmail')));
          }
        },
        trigger: 'blur',
      });
    }

    if (field.fieldType === 'PHONE') {
      fieldRules.push({
        validator: (_rule, value, callback) => {
          const str = typeof value === 'string' ? value.trim() : '';
          if (!str || PHONE_PATTERN.test(str)) {
            callback();
          } else {
            callback(new Error(t('lowcodeForms.renderer.invalidPhone')));
          }
        },
        trigger: 'blur',
      });
    }

    if (
      (field.fieldType === 'TEXT' || field.fieldType === 'TEXTAREA') &&
      (field.minLength !== undefined || field.maxLength !== undefined)
    ) {
      fieldRules.push({
        validator: (_rule, value, callback) => {
          const str = typeof value === 'string' ? value.trim() : '';
          if (!str) {
            callback();
            return;
          }
          if (field.minLength !== undefined && str.length < field.minLength) {
            callback(new Error(t('lowcodeForms.renderer.invalidLength', { label: field.label })));
            return;
          }
          if (field.maxLength !== undefined && str.length > field.maxLength) {
            callback(new Error(t('lowcodeForms.renderer.invalidLength', { label: field.label })));
            return;
          }
          callback();
        },
        trigger: 'blur',
      });
    }

    if (field.pattern && field.pattern.trim()) {
      const patternText = field.pattern.trim();
      fieldRules.push({
        validator: (_rule, value, callback) => {
          if (value === undefined || value === null || value === '') {
            callback();
            return;
          }
          const str = String(value).trim();
          if (!str) {
            callback();
            return;
          }
          try {
            // 与后端 Java Pattern.matches() 全串匹配语义保持一致
            const regex = new RegExp(`^(?:${patternText})$`);
            if (regex.test(str)) {
              callback();
            } else {
              callback(new Error(t('lowcodeForms.renderer.invalidPattern', { label: field.label })));
            }
          } catch {
            // 非法正则不在前端阻断提交，由服务端兜底校验
            callback();
          }
        },
        trigger: field.fieldType === 'SELECT' || field.fieldType === 'DATE' ? 'change' : 'blur',
      });
    }

    if (field.fieldType === 'NUMBER' && (field.min !== undefined || field.max !== undefined)) {
      fieldRules.push({
        validator: (_rule, value, callback) => {
          if (value === undefined || value === null || value === '') {
            callback();
            return;
          }
          const num = Number(value);
          if (!Number.isFinite(num)) {
            callback(new Error(t('lowcodeForms.renderer.invalidRange', { label: field.label })));
            return;
          }
          if (field.min !== undefined && num < field.min) {
            callback(new Error(t('lowcodeForms.renderer.invalidRange', { label: field.label })));
            return;
          }
          if (field.max !== undefined && num > field.max) {
            callback(new Error(t('lowcodeForms.renderer.invalidRange', { label: field.label })));
            return;
          }
          callback();
        },
        trigger: ['blur', 'change'],
      });
    }

    if (fieldRules.length > 0) {
      rules[field.fieldKey] = fieldRules;
    }
  }
  return rules;
});

async function handleSubmitDynamicForm(): Promise<void> {
  if (
    !selectedForm.value ||
    !isSelectedFormActive.value ||
    !rendererFormRef.value ||
    rendererSubmitting.value
  ) {
    return;
  }
  rendererServerError.value = null;

  const valid = await rendererFormRef.value.validate().catch(() => false);
  if (!valid) return;

  rendererSubmitting.value = true;
  try {
    const payloadData: Record<string, unknown> = {};
    for (const field of selectedFormFields.value) {
      const val = rendererModel[field.fieldKey];
      if (field.fieldType === 'SWITCH') {
        payloadData[field.fieldKey] = Boolean(val);
      } else if (field.fieldType === 'NUMBER') {
        if (val !== undefined && val !== null && val !== '') {
          payloadData[field.fieldKey] = Number(val);
        }
      } else {
        const str = typeof val === 'string' ? val.trim() : val;
        if (str !== undefined && str !== null && str !== '') {
          payloadData[field.fieldKey] = str;
        }
      }
    }

    const created = await lowcodeApi.createSubmission(selectedForm.value.id, {
      data: payloadData,
    });
    lastReceipt.value = created;
    ElMessage.success(t('lowcodeForms.renderer.submitSuccess', { id: created.id }));
    resetRendererModelFromFields(selectedFormFields.value);
    await fetchForms(selectedForm.value.id, { preserveWorkbench: true });
    if (submissionsLoadedForFormId.value === selectedForm.value.id) {
      await fetchSubmissions(selectedForm.value.id, 1);
    }
  } catch (err) {
    rendererServerError.value = err instanceof Error ? err.message : String(err);
  } finally {
    rendererSubmitting.value = false;
  }
}

// ============================================================================
// Tab 2: Visual Schema Designer & Raw JSON Sync
// ============================================================================
interface DesignerFieldItem extends FormFieldSpec {
  _uid: string;
}

let nextDesignerFieldUid = 1;
function createDesignerFieldUid(): string {
  nextDesignerFieldUid += 1;
  return `fld_${nextDesignerFieldUid}`;
}

function toDesignerFieldItem(field: FormFieldSpec): DesignerFieldItem {
  return {
    ...field,
    options: field.options ? [...field.options] : undefined,
    _uid: createDesignerFieldUid(),
  };
}

const designerFields = ref<DesignerFieldItem[]>([]);
const designerWorkflowProcessCode = ref<string>('');
const designerDirty = ref(false);
const designerSaving = ref(false);
const showRawSchemaJson = ref(false);
const rawSchemaJsonText = ref('');
const rawSchemaJsonError = ref<string | null>(null);
const expandedFieldIds = ref<Set<string>>(new Set());
const optionDraftInputs = reactive<Record<string, string>>({});

function clearOptionDraftInputs(): void {
  for (const k of Object.keys(optionDraftInputs)) {
    delete optionDraftInputs[k];
  }
}

function syncRawJsonFromDesigner(): void {
  if (!selectedForm.value) {
    rawSchemaJsonText.value = '';
    return;
  }
  rawSchemaJsonText.value = serializeFormSchemaJson({
    formCode: selectedForm.value.formCode,
    formName: selectedForm.value.formName,
    description: selectedForm.value.description,
    fields: designerFields.value,
  });
  rawSchemaJsonError.value = null;
}

function hydrateDesignerFromSelectedForm(form: LowCodeFormSchema | null): void {
  if (!form) {
    designerFields.value = [];
    designerWorkflowProcessCode.value = '';
    rawSchemaJsonText.value = '';
    designerDirty.value = false;
    expandedFieldIds.value = new Set();
    clearOptionDraftInputs();
    return;
  }
  designerFields.value = parseFormFields(form).map((f) => toDesignerFieldItem(f));
  designerWorkflowProcessCode.value = form.workflowProcessCode || '';
  designerDirty.value = false;
  expandedFieldIds.value = new Set();
  clearOptionDraftInputs();
  syncRawJsonFromDesigner();
}

function markDesignerMutated(): void {
  if (!canWriteForms.value) return;
  designerDirty.value = true;
  syncRawJsonFromDesigner();
}

function toggleFieldAdvanced(uid: string): void {
  const next = new Set(expandedFieldIds.value);
  if (next.has(uid)) {
    next.delete(uid);
  } else {
    next.add(uid);
  }
  expandedFieldIds.value = next;
}

function generateUniqueFieldKey(): string {
  const used = new Set(designerFields.value.map((f) => f.fieldKey.trim().toLowerCase()));
  let seq = designerFields.value.length + 1;
  while (used.has(`field_${seq}`)) {
    seq += 1;
  }
  return `field_${seq}`;
}

function addDesignerField(): void {
  if (!canWriteForms.value) return;
  const fieldKey = generateUniqueFieldKey();
  const nextIndex = designerFields.value.length;
  designerFields.value.push({
    _uid: createDesignerFieldUid(),
    fieldKey,
    label: t('lowcodeForms.designer.defaultFieldLabel', { index: nextIndex + 1 }),
    fieldType: 'TEXT',
    required: false,
    placeholder: '',
  });
  markDesignerMutated();
}

function handleFieldTypeChange(field: DesignerFieldItem): void {
  if (!canWriteForms.value) return;
  if (field.fieldType === 'SELECT' && (!field.options || field.options.length === 0)) {
    field.options = [
      t('lowcodeForms.designer.defaultOptionA'),
      t('lowcodeForms.designer.defaultOptionB'),
    ];
  }
  markDesignerMutated();
}

function moveDesignerField(index: number, delta: -1 | 1): void {
  if (!canWriteForms.value) return;
  const target = index + delta;
  if (target < 0 || target >= designerFields.value.length) return;
  const list = [...designerFields.value];
  const current = list[index];
  const swap = list[target];
  if (!current || !swap) return;
  list[index] = swap;
  list[target] = current;
  designerFields.value = list;
  markDesignerMutated();
}

function removeDesignerField(index: number): void {
  if (!canWriteForms.value) return;
  const removed = designerFields.value[index];
  designerFields.value.splice(index, 1);
  if (removed) {
    const nextExpanded = new Set(expandedFieldIds.value);
    nextExpanded.delete(removed._uid);
    expandedFieldIds.value = nextExpanded;
    delete optionDraftInputs[removed._uid];
  }
  markDesignerMutated();
}

function addSelectOptions(uid: string): void {
  if (!canWriteForms.value) return;
  const field = designerFields.value.find((f) => f._uid === uid);
  if (!field) return;
  const raw = (optionDraftInputs[uid] || '').trim();
  if (!raw) return;
  const tokens = raw
    .split(/[,，\n]/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
  if (tokens.length === 0) return;

  const existing = field.options ?? [];
  const merged = [...existing];
  for (const token of tokens) {
    if (!merged.includes(token)) {
      merged.push(token);
    }
  }
  field.options = merged;
  optionDraftInputs[uid] = '';
  markDesignerMutated();
}

function removeSelectOption(uid: string, optionIndex: number): void {
  if (!canWriteForms.value) return;
  const field = designerFields.value.find((f) => f._uid === uid);
  if (!field?.options) return;
  field.options.splice(optionIndex, 1);
  markDesignerMutated();
}

function formatRawSchemaJson(): void {
  try {
    rawSchemaJsonText.value = JSON.stringify(JSON.parse(rawSchemaJsonText.value), null, 2);
    rawSchemaJsonError.value = null;
  } catch (err) {
    rawSchemaJsonError.value = t('lowcodeForms.designer.jsonInvalid', {
      error: err instanceof Error ? err.message : String(err),
    });
  }
}

function applyRawJsonToDesigner(): void {
  if (!canWriteForms.value) return;
  try {
    const parsed: unknown = JSON.parse(rawSchemaJsonText.value);
    let rawFields: unknown[] | null = null;
    if (Array.isArray(parsed)) {
      rawFields = parsed;
    } else if (
      parsed &&
      typeof parsed === 'object' &&
      Array.isArray((parsed as { fields?: unknown[] }).fields)
    ) {
      rawFields = (parsed as { fields: unknown[] }).fields;
    }
    if (!rawFields) {
      rawSchemaJsonError.value = t('lowcodeForms.designer.jsonInvalid', {
        error: t('lowcodeForms.designer.jsonExpectedFields'),
      });
      return;
    }
    designerFields.value = rawFields.map((item, idx) =>
      toDesignerFieldItem(normalizeFormField(item, idx)),
    );
    expandedFieldIds.value = new Set();
    clearOptionDraftInputs();
    rawSchemaJsonError.value = null;
    designerDirty.value = true;
    syncRawJsonFromDesigner();
    ElMessage.success(
      t('lowcodeForms.designer.jsonSyncSuccess', { count: designerFields.value.length }),
    );
  } catch (err) {
    rawSchemaJsonError.value = t('lowcodeForms.designer.jsonInvalid', {
      error: err instanceof Error ? err.message : String(err),
    });
  }
}

function validateDesignerFields(fields: FormFieldSpec[]): string | null {
  if (fields.length === 0) {
    return t('lowcodeForms.designer.validationAtLeastOneField');
  }
  const seenKeys = new Set<string>();
  for (let i = 0; i < fields.length; i += 1) {
    const field = fields[i];
    if (!field) continue;
    const key = field.fieldKey.trim();
    if (!key) {
      return t('lowcodeForms.designer.validationEmptyKey', { index: i + 1 });
    }
    if (!FIELD_KEY_PATTERN.test(key)) {
      return t('lowcodeForms.designer.validationInvalidKey', { key });
    }
    if (seenKeys.has(key)) {
      return t('lowcodeForms.designer.validationDuplicateKey', { key });
    }
    seenKeys.add(key);
    if (!field.label.trim()) {
      return t('lowcodeForms.designer.validationEmptyLabel', { key });
    }
    if (
      field.fieldType === 'SELECT' &&
      (!field.options || field.options.filter((o) => o.trim().length > 0).length === 0)
    ) {
      return t('lowcodeForms.designer.validationEmptyOptions', { key });
    }
    if (
      field.minLength != null &&
      field.maxLength != null &&
      field.minLength > field.maxLength
    ) {
      return t('lowcodeForms.designer.validationRangeBounds', { key });
    }
    if (field.min != null && field.max != null && field.min > field.max) {
      return t('lowcodeForms.designer.validationRangeBounds', { key });
    }
    if (field.pattern && field.pattern.trim()) {
      try {
        new RegExp(`^(?:${field.pattern.trim()})$`);
      } catch {
        return t('lowcodeForms.designer.validationInvalidPattern', { key });
      }
    }
  }
  return null;
}

async function handleSaveDesignerSchema(): Promise<void> {
  if (!selectedForm.value || !canWriteForms.value || designerSaving.value) return;

  const validationError = validateDesignerFields(designerFields.value);
  if (validationError) {
    ElMessage.warning(validationError);
    return;
  }

  designerSaving.value = true;
  try {
    const schemaJson = serializeFormSchemaJson({
      formCode: selectedForm.value.formCode,
      formName: selectedForm.value.formName,
      description: selectedForm.value.description,
      fields: designerFields.value,
    });

    const payload: LowCodeFormPayload = {
      formCode: selectedForm.value.formCode,
      formName: selectedForm.value.formName,
      description: (selectedForm.value.description ?? '').trim(),
      schemaJson,
      workflowProcessCode: designerWorkflowProcessCode.value.trim() || '',
      status: selectedForm.value.status || 'ACTIVE',
    };

    const updated = await lowcodeApi.updateForm(selectedForm.value.id, payload);
    const idx = forms.value.findIndex((item) => item.id === updated.id);
    if (idx !== -1) {
      forms.value[idx] = updated;
    } else {
      await fetchForms(updated.id);
    }
    lastSyncedFormId = updated.id;
    lastSyncedSchemaFingerprint = computeSchemaFingerprint(updated);
    designerDirty.value = false;
    hydrateDesignerFromSelectedForm(updated);
    resetRendererModelFromFields(parseFormFields(updated));
    ElMessage.success(t('lowcodeForms.designer.saveSuccess'));
  } finally {
    designerSaving.value = false;
  }
}

// ============================================================================
// Tab 3: Submissions Table & Detail Modal
// ============================================================================
const submissionsLoading = ref(false);
const submissions = ref<FormSubmissionItem[]>([]);
const submissionsTotal = ref(0);
const submissionsPage = ref(1);
const submissionsPageSize = ref(20);
const submissionsLoadedForFormId = ref<number | null>(null);

const submissionDetailVisible = ref(false);
const inspectedSubmission = ref<FormSubmissionItem | null>(null);

const inspectedSubmissionData = computed(() => parseSubmissionData(inspectedSubmission.value));

let submissionsSeq = 0;

async function fetchSubmissions(formId: number, page = submissionsPage.value): Promise<void> {
  const seq = ++submissionsSeq;
  submissionsLoading.value = true;
  try {
    const res = await lowcodeApi.listSubmissions(formId, {
      page,
      pageSize: submissionsPageSize.value,
    });
    if (seq !== submissionsSeq) return;
    submissions.value = res.items ?? [];
    submissionsTotal.value = res.total ?? 0;
    submissionsPage.value = res.page ?? page;
    submissionsLoadedForFormId.value = formId;
  } finally {
    if (seq === submissionsSeq) {
      submissionsLoading.value = false;
    }
  }
}

function getSubmissionCellValue(row: FormSubmissionItem, fieldKey: string): unknown {
  return parseSubmissionData(row)[fieldKey];
}

function formatSubmissionCellText(value: unknown): string {
  if (value === null || value === undefined || value === '') {
    return '-';
  }
  if (typeof value === 'boolean') {
    return value ? t('common.yes') : t('common.no');
  }
  if (typeof value === 'object') {
    return JSON.stringify(value);
  }
  return String(value);
}

function openSubmissionDetail(row: FormSubmissionItem): void {
  inspectedSubmission.value = row;
  submissionDetailVisible.value = true;
}

async function handleDeleteSubmission(row: FormSubmissionItem): Promise<void> {
  if (!selectedForm.value) return;
  await lowcodeApi.deleteSubmission(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (submissions.value.length === 1 && submissionsPage.value > 1) {
    submissionsPage.value -= 1;
  }
  await Promise.all([
    fetchSubmissions(selectedForm.value.id, submissionsPage.value),
    fetchForms(selectedForm.value.id, { preserveWorkbench: true }),
  ]);
}

function handleTabChange(tabName: string | number): void {
  if (tabName === 'submissions' && selectedForm.value) {
    void fetchSubmissions(selectedForm.value.id, 1);
  }
}

function jumpToSubmissionsTab(): void {
  activeTab.value = 'submissions';
  if (selectedForm.value) {
    void fetchSubmissions(selectedForm.value.id, 1);
  }
}

// ============================================================================
// Create / Edit Form Metadata Modal
// ============================================================================
const formDialogVisible = ref(false);
const editingFormId = ref<number | null>(null);
const formDialogSaving = ref(false);
const metaFormRef = ref<FormInstance>();
const metaForm = reactive<{
  formCode: string;
  formName: string;
  description: string;
  workflowProcessCode: string;
  status: string;
  starterPreset: StarterPresetKey;
}>({
  formCode: '',
  formName: '',
  description: '',
  workflowProcessCode: '',
  status: 'ACTIVE',
  starterPreset: 'incident',
});

const isEditFormMeta = computed(() => editingFormId.value !== null);

const metaFormRules = computed<FormRules>(() => ({
  formCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  formName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function openCreateFormDialog(): void {
  editingFormId.value = null;
  metaForm.formCode = '';
  metaForm.formName = '';
  metaForm.description = '';
  metaForm.workflowProcessCode = '';
  metaForm.status = 'ACTIVE';
  metaForm.starterPreset = 'incident';
  formDialogVisible.value = true;
}

function openEditFormMetaDialog(form: LowCodeFormSchema): void {
  editingFormId.value = form.id;
  metaForm.formCode = form.formCode;
  metaForm.formName = form.formName;
  metaForm.description = form.description || '';
  metaForm.workflowProcessCode = form.workflowProcessCode || '';
  metaForm.status = form.status || 'ACTIVE';
  metaForm.starterPreset = 'blank';
  formDialogVisible.value = true;
}

async function handleSaveFormMeta(): Promise<void> {
  if (!metaFormRef.value || formDialogSaving.value) return;
  const valid = await metaFormRef.value.validate().catch(() => false);
  if (!valid) return;

  formDialogSaving.value = true;
  try {
    if (isEditFormMeta.value && editingFormId.value !== null) {
      const existing = forms.value.find((f) => f.id === editingFormId.value);
      const currentFields = existing ? parseFormFields(existing) : [];
      const schemaJson = serializeFormSchemaJson({
        formCode: metaForm.formCode,
        formName: metaForm.formName,
        description: metaForm.description,
        fields: currentFields,
      });
      const updated = await lowcodeApi.updateForm(editingFormId.value, {
        formCode: metaForm.formCode.trim(),
        formName: metaForm.formName.trim(),
        description: metaForm.description.trim(),
        schemaJson,
        workflowProcessCode: metaForm.workflowProcessCode.trim() || '',
        status: metaForm.status,
      });
      ElMessage.success(t('common.updateSuccess'));
      formDialogVisible.value = false;
      await fetchForms(updated.id);
    } else {
      const initialFields = STARTER_FIELD_PRESETS[metaForm.starterPreset] ?? [];
      const schemaJson = serializeFormSchemaJson({
        formCode: metaForm.formCode,
        formName: metaForm.formName,
        description: metaForm.description,
        fields: initialFields,
      });
      const created = await lowcodeApi.createForm({
        formCode: metaForm.formCode.trim(),
        formName: metaForm.formName.trim(),
        description: metaForm.description.trim(),
        schemaJson,
        workflowProcessCode: metaForm.workflowProcessCode.trim() || undefined,
        status: metaForm.status,
      });
      ElMessage.success(t('common.createSuccess'));
      formDialogVisible.value = false;
      await fetchForms(created.id);
      activeTab.value = metaForm.starterPreset === 'blank' ? 'designer' : 'renderer';
    }
  } finally {
    formDialogSaving.value = false;
  }
}

// ============================================================================
// AI Natural Language Form Generator Modal
// ============================================================================
const aiDialogVisible = ref(false);
const aiGenerating = ref(false);
const aiSaving = ref(false);
const showAiAdvancedRouting = ref(false);

const aiPromptForm = reactive({
  requirement: '',
  providerCode: '',
  modelName: '',
});

const aiDraftPreview = ref<FormSchemaDsl | null>(null);

const aiStarterChips = computed(() => [
  {
    key: 'itTicket',
    title: t('lowcodeForms.aiDialog.chips.itTicketTitle'),
    prompt: t('lowcodeForms.aiDialog.chips.itTicketPrompt'),
  },
  {
    key: 'expense',
    title: t('lowcodeForms.aiDialog.chips.expenseTitle'),
    prompt: t('lowcodeForms.aiDialog.chips.expensePrompt'),
  },
  {
    key: 'saasTrial',
    title: t('lowcodeForms.aiDialog.chips.saasTrialTitle'),
    prompt: t('lowcodeForms.aiDialog.chips.saasTrialPrompt'),
  },
  {
    key: 'supplierAudit',
    title: t('lowcodeForms.aiDialog.chips.supplierAuditTitle'),
    prompt: t('lowcodeForms.aiDialog.chips.supplierAuditPrompt'),
  },
]);

function openAiGenerateDialog(): void {
  aiPromptForm.requirement = '';
  aiPromptForm.providerCode = '';
  aiPromptForm.modelName = '';
  aiDraftPreview.value = null;
  showAiAdvancedRouting.value = false;
  aiDialogVisible.value = true;
}

function applyAiStarterChip(prompt: string): void {
  aiPromptForm.requirement = prompt;
}

async function handleRunAiGenerate(): Promise<void> {
  const requirement = aiPromptForm.requirement.trim();
  if (!requirement) {
    ElMessage.warning(t('lowcodeForms.aiDialog.requirementRequired'));
    return;
  }
  if (aiGenerating.value) return;

  aiGenerating.value = true;
  try {
    const dsl = await lowcodeApi.aiGenerateForm({
      requirement,
      providerCode: aiPromptForm.providerCode.trim() || undefined,
      modelName: aiPromptForm.modelName.trim() || undefined,
    });
    const normalizedFields = (dsl.fields ?? []).map((f, idx) => normalizeFormField(f, idx));
    aiDraftPreview.value = {
      formCode: dsl.formCode?.trim() || `ai_form_${Date.now().toString().slice(-4)}`,
      formName: dsl.formName?.trim() || t('lowcodeForms.aiDialog.defaultFormName'),
      description: dsl.description?.trim() || '',
      workflowProcessCode: dsl.workflowProcessCode?.trim() || '',
      fields: normalizedFields,
    };
    ElMessage.success(
      t('lowcodeForms.aiDialog.generateSuccess', {
        name: aiDraftPreview.value.formName,
        count: normalizedFields.length,
      }),
    );
  } finally {
    aiGenerating.value = false;
  }
}

function removeAiPreviewField(index: number): void {
  aiDraftPreview.value?.fields.splice(index, 1);
}

async function handleSaveAiGeneratedForm(): Promise<void> {
  if (!aiDraftPreview.value || aiSaving.value) return;
  const draft = aiDraftPreview.value;
  if (!draft.formCode.trim() || !draft.formName.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  const validationError = validateDesignerFields(draft.fields);
  if (validationError) {
    ElMessage.warning(validationError);
    return;
  }

  aiSaving.value = true;
  try {
    const schemaJson = serializeFormSchemaJson({
      formCode: draft.formCode,
      formName: draft.formName,
      description: draft.description,
      fields: draft.fields,
    });
    const created = await lowcodeApi.createForm({
      formCode: draft.formCode.trim(),
      formName: draft.formName.trim(),
      description: (draft.description ?? '').trim(),
      schemaJson,
      workflowProcessCode: draft.workflowProcessCode?.trim() || undefined,
      status: 'ACTIVE',
    });
    ElMessage.success(t('lowcodeForms.aiDialog.saveSuccess'));
    aiDialogVisible.value = false;
    await fetchForms(created.id);
    activeTab.value = 'renderer';
  } finally {
    aiSaving.value = false;
  }
}

// ============================================================================
// Sync Workbench on Selected Form Change
// ============================================================================
watch(
  selectedForm,
  (nextForm) => {
    const nextId = nextForm?.id ?? null;
    const nextFingerprint = computeSchemaFingerprint(nextForm);
    const changedId = nextId !== lastSyncedFormId;
    const changedSchema = nextFingerprint !== lastSyncedSchemaFingerprint;

    if (changedId) {
      lastSyncedFormId = nextId;
      lastSyncedSchemaFingerprint = nextFingerprint;
      hydrateDesignerFromSelectedForm(nextForm);
      resetRendererModelFromFields(parseFormFields(nextForm));
      lastReceipt.value = null;
      submissions.value = [];
      submissionsTotal.value = 0;
      submissionsPage.value = 1;
      submissionsLoadedForFormId.value = null;
      if (nextForm && activeTab.value === 'submissions') {
        void fetchSubmissions(nextForm.id, 1);
      }
      return;
    }

    if (changedSchema) {
      lastSyncedSchemaFingerprint = nextFingerprint;
      if (!designerDirty.value) {
        hydrateDesignerFromSelectedForm(nextForm);
      }
      resetRendererModelFromFields(parseFormFields(nextForm));
    }
  },
  { immediate: true },
);

onMounted(() => {
  void fetchForms();
  void fetchModelsSilently();
  void fetchWorkflowDefinitionsSilently();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header -->
    <section class="bf-page-header">
      <div class="min-w-0 flex-1">
        <div class="flex items-center gap-2.5 flex-wrap">
          <FormInput class="w-5 h-5 shrink-0" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('lowcodeForms.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('lowcodeForms.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2 shrink-0 [&_.el-button+.el-button]:!ml-0">
        <el-button :loading="formsLoading" @click="handleRefreshForms">
          <RefreshCw class="w-4 h-4 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
        <el-button
          v-permission="'lowcode:form:write'"
          type="primary"
          plain
          @click="openAiGenerateDialog"
        >
          <Sparkles class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeForms.aiGenerate') }}
        </el-button>
        <el-button
          v-permission="'lowcode:form:write'"
          type="primary"
          @click="openCreateFormDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('lowcodeForms.newForm') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Metrics Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeForms.kpiSchemas') }}</span>
          <Layers class="w-4 h-4" style="color: var(--bf-accent);" />
        </div>
        <div class="text-2xl font-bold tracking-tight">{{ forms.length }}</div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{ t('lowcodeForms.kpiSchemasSub', { active: activeSchemaCount, total: forms.length }) }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeForms.kpiSubmissions') }}</span>
          <Table2 class="w-4 h-4 text-emerald-500" />
        </div>
        <div class="text-2xl font-bold tracking-tight">{{ totalSubmissionCount }}</div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{ t('lowcodeForms.kpiSubmissionsSub') }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeForms.kpiActiveFields') }}</span>
          <ListChecks class="w-4 h-4 text-amber-500" />
        </div>
        <div class="text-2xl font-bold tracking-tight">{{ selectedFormFields.length }}</div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{
            t('lowcodeForms.kpiActiveFieldsSub', {
              required: selectedRequiredFieldCount,
              optional: Math.max(0, selectedFormFields.length - selectedRequiredFieldCount),
            })
          }}
        </div>
      </div>

      <div class="bf-card p-4 space-y-1.5">
        <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-secondary);">
          <span>{{ t('lowcodeForms.kpiEngine') }}</span>
          <WandSparkles class="w-4 h-4" style="color: var(--bf-accent);" />
        </div>
        <div class="text-lg font-bold tracking-tight truncate">
          {{ t('lowcodeForms.kpiEngineValue') }}
        </div>
        <div class="text-xs" style="color: var(--bf-text-muted);">
          {{ t('lowcodeForms.kpiEngineSub') }}
        </div>
      </div>
    </section>

    <!-- Main Master-Detail Split Workspace -->
    <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
      <!-- Left Pane: Form Schemas List -->
      <section class="bf-card p-5 lg:col-span-4 min-w-0 space-y-4">
        <div class="flex items-center justify-between gap-2">
          <h2 class="text-sm font-semibold tracking-tight">{{ t('lowcodeForms.listTitle') }}</h2>
          <span class="bf-mono-pill">{{ filteredForms.length }}</span>
        </div>

        <el-input
          v-model="formKeyword"
          :placeholder="t('lowcodeForms.searchPlaceholder')"
          clearable
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <div v-loading="formsLoading" class="space-y-2.5 max-h-[640px] overflow-y-auto pr-0.5">
          <div
            v-for="item in filteredForms"
            :key="item.id"
            class="rounded-xl border p-3.5 cursor-pointer transition-all"
            :style="
              selectedForm?.id === item.id
                ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
            "
            @click="selectForm(item)"
          >
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0 flex-1 space-y-1">
                <div class="flex items-center gap-1.5 flex-wrap">
                  <span class="font-semibold text-sm truncate max-w-full">{{ item.formName }}</span>
                  <el-tag
                    size="small"
                    :type="formStatusTagType(item.status)"
                    effect="plain"
                    class="shrink-0 whitespace-nowrap"
                  >
                    {{ formStatusLabel(item.status) }}
                  </el-tag>
                </div>
                <div class="bf-mono-pill text-[11px] max-w-full truncate">{{ item.formCode }}</div>
              </div>

              <div class="flex items-center gap-0.5 shrink-0 [&_.el-button+.el-button]:!ml-0" @click.stop>
                <el-button
                  v-permission="'lowcode:form:write'"
                  text
                  size="small"
                  :title="t('lowcodeForms.editMeta')"
                  @click="openEditFormMetaDialog(item)"
                >
                  <Pencil class="w-3.5 h-3.5" />
                </el-button>
                <span v-permission="'lowcode:form:write'" class="inline-flex">
                  <el-popconfirm
                    :title="t('lowcodeForms.deleteFormConfirm', { name: item.formName })"
                    :confirm-button-text="t('common.delete')"
                    :cancel-button-text="t('common.cancel')"
                    width="240"
                    @confirm="handleDeleteForm(item)"
                  >
                    <template #reference>
                      <el-button
                        text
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
            </div>

            <p
              v-if="item.description"
              class="text-xs mt-2 line-clamp-2"
              style="color: var(--bf-text-secondary);"
            >
              {{ item.description }}
            </p>

            <div
              class="flex items-center justify-between gap-2 mt-2.5 pt-2 border-t text-[11px]"
              style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
            >
              <div class="flex items-center gap-2">
                <span>{{ t('lowcodeForms.fieldsCount', { count: countFieldsForForm(item) }) }}</span>
                <span>·</span>
                <span>
                  {{ t('lowcodeForms.submissionsCount', { count: item.submissionCount ?? 0 }) }}
                </span>
              </div>
              <span>{{ formatDateTime(item.updatedAt) }}</span>
            </div>
          </div>

          <div
            v-if="!formsLoading && filteredForms.length === 0"
            class="rounded-xl border border-dashed p-6 text-center space-y-3"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
          >
            <FormInput class="w-8 h-8 mx-auto opacity-60" />
            <p class="text-xs leading-relaxed">{{ t('lowcodeForms.emptyForms') }}</p>
            <div class="flex items-center justify-center gap-2">
              <el-button
                v-permission="'lowcode:form:write'"
                size="small"
                type="primary"
                plain
                @click="openAiGenerateDialog"
              >
                <Sparkles class="w-3.5 h-3.5 mr-1" />
                {{ t('lowcodeForms.aiGenerate') }}
              </el-button>
            </div>
          </div>
        </div>
      </section>

      <!-- Right Pane: 3-Tab Dynamic Form Workbench -->
      <section class="bf-card p-5 lg:col-span-8 min-w-0 overflow-hidden">
        <div
          v-if="!selectedForm"
          class="py-16 text-center space-y-3"
          style="color: var(--bf-text-muted);"
        >
          <FormInput class="w-10 h-10 mx-auto opacity-50" />
          <p class="text-sm">{{ t('lowcodeForms.selectPrompt') }}</p>
        </div>

        <template v-else>
          <!-- Selected Form Summary Header -->
          <div
            class="flex flex-wrap items-start justify-between gap-3 pb-4 mb-4 border-b"
            style="border-color: var(--bf-border-subtle);"
          >
            <div class="min-w-0 flex-1 space-y-1">
              <div class="flex flex-wrap items-center gap-2">
                <h2 class="text-base font-bold tracking-tight">{{ selectedForm.formName }}</h2>
                <span class="bf-mono-pill shrink-0">{{ selectedForm.formCode }}</span>
                <el-tag
                  size="small"
                  :type="formStatusTagType(selectedForm.status)"
                  class="shrink-0 whitespace-nowrap"
                >
                  {{ formStatusLabel(selectedForm.status) }}
                </el-tag>
                <el-tag
                  v-if="selectedForm.workflowProcessCode"
                  size="small"
                  type="primary"
                  effect="plain"
                  class="font-mono shrink-0"
                >
                  <span class="inline-flex items-center gap-1">
                    <GitBranch class="w-3 h-3" />
                    {{ selectedForm.workflowProcessCode }}
                  </span>
                </el-tag>
              </div>
              <p
                v-if="selectedForm.description"
                class="text-xs"
                style="color: var(--bf-text-secondary);"
              >
                {{ selectedForm.description }}
              </p>
            </div>

            <div class="flex items-center gap-2 shrink-0">
              <span class="text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                {{ t('lowcodeForms.fieldsCount', { count: selectedFormFields.length }) }} ·
                {{
                  t('lowcodeForms.submissionsCount', { count: selectedForm.submissionCount ?? 0 })
                }}
              </span>
              <el-button
                v-permission="'lowcode:form:write'"
                size="small"
                @click="openEditFormMetaDialog(selectedForm)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('lowcodeForms.editMeta') }}
              </el-button>
            </div>
          </div>

          <!-- 3-Tab Workbench -->
          <el-tabs v-model="activeTab" class="bf-lowcode-tabs" @tab-change="handleTabChange">
            <!-- ============================================================ -->
            <!-- TAB 1: Live Dynamic Form Renderer                            -->
            <!-- ============================================================ -->
            <el-tab-pane name="renderer">
              <template #label>
                <span class="inline-flex items-center gap-1.5">
                  <Play class="w-3.5 h-3.5" />
                  {{ t('lowcodeForms.tabs.renderer') }}
                </span>
              </template>

              <div class="space-y-4 pt-2">
                <div
                  class="rounded-xl border p-3.5 flex flex-wrap items-center justify-between gap-2"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                >
                  <div>
                    <div class="text-sm font-semibold">{{ t('lowcodeForms.renderer.title') }}</div>
                    <div class="text-xs mt-0.5" style="color: var(--bf-text-secondary);">
                      {{ t('lowcodeForms.renderer.subtitle') }}
                    </div>
                  </div>
                  <span class="bf-mono-pill">
                    {{ t('lowcodeForms.fieldsCount', { count: selectedFormFields.length }) }}
                  </span>
                </div>

                <el-alert
                  v-if="(selectedForm.status || '').toUpperCase() !== 'ACTIVE'"
                  type="warning"
                  :closable="false"
                  show-icon
                  :title="t('lowcodeForms.renderer.disabledWarning')"
                />

                <el-alert
                  v-if="rendererServerError"
                  type="error"
                  show-icon
                  :title="t('lowcodeForms.renderer.serverErrorTitle')"
                  :description="rendererServerError"
                  @close="rendererServerError = null"
                />

                <div
                  v-if="selectedFormFields.length === 0"
                  class="rounded-xl border border-dashed p-10 text-center space-y-3"
                  style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
                >
                  <SlidersHorizontal class="w-8 h-8 mx-auto opacity-60" />
                  <p class="text-sm">{{ t('lowcodeForms.renderer.emptyFields') }}</p>
                  <el-button size="small" type="primary" plain @click="activeTab = 'designer'">
                    {{ t('lowcodeForms.tabs.designer') }}
                  </el-button>
                </div>

                <el-form
                  v-else
                  ref="rendererFormRef"
                  :model="rendererModel"
                  :rules="rendererRules"
                  label-position="top"
                  class="grid grid-cols-1 md:grid-cols-2 gap-x-5"
                  @submit.prevent="handleSubmitDynamicForm"
                >
                  <el-form-item
                    v-for="field in selectedFormFields"
                    :key="field.fieldKey"
                    :prop="field.fieldKey"
                    :class="field.fieldType === 'TEXTAREA' ? 'md:col-span-2' : ''"
                  >
                    <template #label>
                      <span class="inline-flex items-center gap-1.5">
                        <span class="font-medium">{{ field.label }}</span>
                        <span class="bf-mono-pill text-[10px] !py-0 !px-1.5">
                          {{ field.fieldKey }}
                        </span>
                      </span>
                    </template>

                    <!-- TEXT / EMAIL / PHONE -->
                    <el-input
                      v-if="
                        field.fieldType === 'TEXT' ||
                        field.fieldType === 'EMAIL' ||
                        field.fieldType === 'PHONE'
                      "
                      :model-value="getStringFieldValue(field.fieldKey)"
                      :type="field.fieldType === 'EMAIL' ? 'email' : 'text'"
                      :placeholder="
                        field.placeholder ||
                        t('lowcodeForms.renderer.defaultPlaceholder', { label: field.label })
                      "
                      :maxlength="field.maxLength"
                      :show-word-limit="Boolean(field.maxLength)"
                      clearable
                      @update:model-value="(val: string) => setFieldValue(field.fieldKey, val)"
                    />

                    <!-- TEXTAREA -->
                    <el-input
                      v-else-if="field.fieldType === 'TEXTAREA'"
                      :model-value="getStringFieldValue(field.fieldKey)"
                      type="textarea"
                      :rows="3"
                      :placeholder="
                        field.placeholder ||
                        t('lowcodeForms.renderer.defaultPlaceholder', { label: field.label })
                      "
                      :maxlength="field.maxLength"
                      :show-word-limit="Boolean(field.maxLength)"
                      @update:model-value="(val: string) => setFieldValue(field.fieldKey, val)"
                    />

                    <!-- NUMBER -->
                    <el-input-number
                      v-else-if="field.fieldType === 'NUMBER'"
                      :model-value="getNumberFieldValue(field.fieldKey)"
                      :min="field.min"
                      :max="field.max"
                      :value-on-clear="undefined"
                      controls-position="right"
                      class="!w-full"
                      @update:model-value="
                        (val: number | undefined) => setFieldValue(field.fieldKey, val)
                      "
                    />

                    <!-- SELECT -->
                    <el-select
                      v-else-if="field.fieldType === 'SELECT'"
                      :model-value="getStringFieldValue(field.fieldKey)"
                      :placeholder="
                        field.placeholder ||
                        t('lowcodeForms.renderer.selectPlaceholder', { label: field.label })
                      "
                      clearable
                      class="w-full"
                      @update:model-value="(val: string) => setFieldValue(field.fieldKey, val)"
                    >
                      <el-option
                        v-for="opt in field.options ?? []"
                        :key="opt"
                        :label="opt"
                        :value="opt"
                      />
                    </el-select>

                    <!-- DATE -->
                    <el-date-picker
                      v-else-if="field.fieldType === 'DATE'"
                      :model-value="getStringFieldValue(field.fieldKey)"
                      type="date"
                      value-format="YYYY-MM-DD"
                      :placeholder="field.placeholder || t('lowcodeForms.renderer.datePlaceholder')"
                      class="!w-full"
                      @update:model-value="
                        (val: string | null) => setFieldValue(field.fieldKey, val ?? '')
                      "
                    />

                    <!-- SWITCH -->
                    <div
                      v-else-if="field.fieldType === 'SWITCH'"
                      class="flex items-center gap-3 h-8"
                    >
                      <el-switch
                        :model-value="getBooleanFieldValue(field.fieldKey)"
                        @update:model-value="
                          (val: string | number | boolean) =>
                            setFieldValue(field.fieldKey, Boolean(val))
                        "
                      />
                      <span class="text-xs" style="color: var(--bf-text-secondary);">
                        {{
                          getBooleanFieldValue(field.fieldKey)
                            ? t('lowcodeForms.renderer.switchOn')
                            : t('lowcodeForms.renderer.switchOff')
                        }}
                      </span>
                    </div>

                    <div
                      v-if="buildFieldConstraintHint(field)"
                      class="text-[11px] mt-1 leading-tight w-full"
                      style="color: var(--bf-text-muted);"
                    >
                      {{ buildFieldConstraintHint(field) }}
                    </div>
                  </el-form-item>

                  <div
                    class="md:col-span-2 flex flex-wrap items-center justify-end gap-2.5 pt-3 mt-1 border-t [&_.el-button+.el-button]:!ml-0"
                    style="border-color: var(--bf-border-subtle);"
                  >
                    <el-button
                      native-type="button"
                      @click="resetRendererModelFromFields(selectedFormFields)"
                    >
                      <RotateCcw class="w-4 h-4 mr-1.5" />
                      {{ t('lowcodeForms.renderer.reset') }}
                    </el-button>
                    <el-button
                      type="primary"
                      native-type="submit"
                      :disabled="!isSelectedFormActive"
                      :loading="rendererSubmitting"
                    >
                      <Send class="w-4 h-4 mr-1.5" />
                      {{
                        rendererSubmitting
                          ? t('lowcodeForms.renderer.submitting')
                          : t('lowcodeForms.renderer.submit')
                      }}
                    </el-button>
                  </div>
                </el-form>

                <!-- Latest Submission Receipt -->
                <div
                  v-if="lastReceipt"
                  class="rounded-xl border p-4 flex flex-wrap items-center justify-between gap-3"
                  style="background: var(--bf-accent-soft); border-color: var(--bf-accent);"
                >
                  <div class="flex items-start gap-2.5">
                    <CheckCircle2 class="w-5 h-5 shrink-0 mt-0.5 text-emerald-500" />
                    <div class="text-xs space-y-0.5">
                      <div class="font-semibold text-sm">
                        {{ t('lowcodeForms.renderer.receiptTitle') }}
                      </div>
                      <div style="color: var(--bf-text-secondary);">
                        {{ t('lowcodeForms.renderer.receiptId') }}:
                        <span class="font-mono font-semibold">#{{ lastReceipt.id }}</span>
                        · {{ t('lowcodeForms.renderer.receiptSubmitter') }}:
                        <span>{{ lastReceipt.submitterName || '-' }}</span>
                        · {{ t('lowcodeForms.renderer.receiptTime') }}:
                        <span>{{ formatDateTime(lastReceipt.createdAt) }}</span>
                        <el-tag
                          v-if="lastReceipt.workflowInstanceNo"
                          size="small"
                          type="primary"
                          effect="plain"
                          class="ml-2 font-mono"
                        >
                          <span class="inline-flex items-center gap-1">
                            <GitBranch class="w-3 h-3" />
                            {{ lastReceipt.workflowInstanceNo }}
                          </span>
                        </el-tag>
                      </div>
                    </div>
                  </div>
                  <el-button size="small" type="primary" plain @click="jumpToSubmissionsTab">
                    {{ t('lowcodeForms.renderer.viewInSubmissions') }}
                  </el-button>
                </div>
              </div>
            </el-tab-pane>

            <!-- ============================================================ -->
            <!-- TAB 2: Visual Schema Designer                                -->
            <!-- ============================================================ -->
            <el-tab-pane name="designer">
              <template #label>
                <span class="inline-flex items-center gap-1.5">
                  <SlidersHorizontal class="w-3.5 h-3.5" />
                  {{ t('lowcodeForms.tabs.designer') }}
                  <span
                    v-if="designerDirty"
                    class="w-2 h-2 rounded-full bg-amber-500 inline-block"
                  />
                </span>
              </template>

              <div class="space-y-4 pt-2">
                <!-- Designer Toolbar -->
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="flex items-center gap-2 flex-wrap">
                    <span class="text-sm font-semibold">
                      {{ t('lowcodeForms.designer.title') }}
                    </span>
                    <el-tag
                      v-if="!canWriteForms"
                      size="small"
                      type="info"
                      effect="plain"
                    >
                      {{ t('lowcodeForms.designer.readOnlyBadge') }}
                    </el-tag>
                    <el-tag
                      v-else
                      size="small"
                      :type="designerDirty ? 'warning' : 'success'"
                      effect="plain"
                    >
                      {{
                        designerDirty
                          ? t('lowcodeForms.designer.unsavedBadge')
                          : t('lowcodeForms.designer.syncedBadge')
                      }}
                    </el-tag>
                  </div>

                  <div class="flex flex-wrap items-center gap-2 [&_.el-button+.el-button]:!ml-0">
                    <el-button size="small" @click="showRawSchemaJson = !showRawSchemaJson">
                      <Braces class="w-3.5 h-3.5 mr-1" />
                      {{
                        showRawSchemaJson
                          ? t('lowcodeForms.designer.hideRawJson')
                          : t('lowcodeForms.designer.toggleRawJson')
                      }}
                    </el-button>
                    <el-button
                      v-if="canWriteForms && designerDirty"
                      size="small"
                      @click="hydrateDesignerFromSelectedForm(selectedForm)"
                    >
                      <RotateCcw class="w-3.5 h-3.5 mr-1" />
                      {{ t('lowcodeForms.designer.revert') }}
                    </el-button>
                    <el-button
                      v-permission="'lowcode:form:write'"
                      size="small"
                      type="primary"
                      plain
                      @click="addDesignerField"
                    >
                      <Plus class="w-3.5 h-3.5 mr-1" />
                      {{ t('lowcodeForms.designer.addField') }}
                    </el-button>
                    <el-button
                      v-permission="'lowcode:form:write'"
                      size="small"
                      type="primary"
                      :loading="designerSaving"
                      @click="handleSaveDesignerSchema"
                    >
                      <Save class="w-3.5 h-3.5 mr-1" />
                      {{
                        designerSaving
                          ? t('lowcodeForms.designer.saving')
                          : t('lowcodeForms.designer.saveSchema')
                      }}
                    </el-button>
                  </div>
                </div>

                <!-- Form Workflow Binding Setting in Designer -->
                <div
                  class="rounded-xl border p-3.5 flex flex-wrap items-center justify-between gap-3"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center gap-2 text-xs min-w-0">
                    <GitBranch class="w-4 h-4 shrink-0" style="color: var(--bf-accent);" />
                    <div>
                      <div class="font-semibold">{{ t('lowcodeForms.designer.workflowProcessCode') }}</div>
                      <div class="text-[11px]" style="color: var(--bf-text-muted);">
                        {{ t('lowcodeForms.designer.workflowProcessCodeHint') }}
                      </div>
                    </div>
                  </div>
                  <div class="w-full sm:w-64">
                    <el-select
                      v-if="workflowDefinitions.length > 0"
                      v-model="designerWorkflowProcessCode"
                      size="small"
                      clearable
                      filterable
                      allow-create
                      default-first-option
                      :disabled="!canWriteForms"
                      :placeholder="t('lowcodeForms.designer.workflowProcessCodePlaceholder')"
                      class="w-full"
                      @change="markDesignerMutated"
                    >
                      <el-option
                        v-for="wf in workflowDefinitions"
                        :key="wf.processCode"
                        :label="`${wf.processName} (${wf.processCode})`"
                        :value="wf.processCode"
                      />
                    </el-select>
                    <el-input
                      v-else
                      v-model="designerWorkflowProcessCode"
                      size="small"
                      clearable
                      :disabled="!canWriteForms"
                      class="font-mono"
                      :placeholder="t('lowcodeForms.designer.workflowProcessCodePlaceholder')"
                      @input="markDesignerMutated"
                    />
                  </div>
                </div>

                <!-- Visual Field Cards -->
                <div
                  v-if="designerFields.length === 0"
                  class="rounded-xl border border-dashed p-8 text-center space-y-3"
                  style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
                >
                  <ListChecks class="w-8 h-8 mx-auto opacity-60" />
                  <p class="text-sm">{{ t('lowcodeForms.designer.emptyFields') }}</p>
                  <el-button
                    v-permission="'lowcode:form:write'"
                    size="small"
                    type="primary"
                    @click="addDesignerField"
                  >
                    <Plus class="w-3.5 h-3.5 mr-1" />
                    {{ t('lowcodeForms.designer.addField') }}
                  </el-button>
                </div>

                <div v-else class="space-y-3">
                  <div
                    v-for="(field, idx) in designerFields"
                    :key="field._uid"
                    class="rounded-xl border p-3.5 space-y-3 transition-colors"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                  >
                    <!-- Single-Row Card Header Toolbar -->
                    <div
                      class="flex items-center justify-between gap-2 pb-2 border-b"
                      style="border-color: var(--bf-border-subtle);"
                    >
                      <div class="flex items-center gap-2 min-w-0">
                        <span class="bf-mono-pill !text-[11px] shrink-0">#{{ idx + 1 }}</span>
                        <span class="text-xs font-semibold truncate">
                          {{ field.label || field.fieldKey }}
                        </span>
                        <el-tag
                          size="small"
                          :type="fieldTypeTagColor(field.fieldType)"
                          effect="plain"
                          class="shrink-0"
                        >
                          {{ fieldTypeLabel(field.fieldType) }}
                        </el-tag>
                      </div>

                      <div class="flex items-center gap-1 shrink-0 [&_.el-button+.el-button]:!ml-0">
                        <div class="flex items-center gap-1.5 mr-1.5">
                          <span class="text-[11px] whitespace-nowrap" style="color: var(--bf-text-secondary);">
                            {{ t('lowcodeForms.designer.required') }}
                          </span>
                          <el-switch
                            v-model="field.required"
                            size="small"
                            :disabled="!canWriteForms"
                            @change="markDesignerMutated"
                          />
                        </div>

                        <el-button
                          v-if="canWriteForms"
                          text
                          size="small"
                          :disabled="idx === 0"
                          :title="t('lowcodeForms.designer.moveUp')"
                          @click="moveDesignerField(idx, -1)"
                        >
                          <ArrowUp class="w-3.5 h-3.5" />
                        </el-button>
                        <el-button
                          v-if="canWriteForms"
                          text
                          size="small"
                          :disabled="idx === designerFields.length - 1"
                          :title="t('lowcodeForms.designer.moveDown')"
                          @click="moveDesignerField(idx, 1)"
                        >
                          <ArrowDown class="w-3.5 h-3.5" />
                        </el-button>
                        <el-button
                          text
                          size="small"
                          :title="t('lowcodeForms.designer.advanced')"
                          @click="toggleFieldAdvanced(field._uid)"
                        >
                          <ChevronUp v-if="expandedFieldIds.has(field._uid)" class="w-3.5 h-3.5" />
                          <ChevronDown v-else class="w-3.5 h-3.5" />
                        </el-button>
                        <el-button
                          v-permission="'lowcode:form:write'"
                          text
                          type="danger"
                          size="small"
                          :title="t('common.delete')"
                          @click="removeDesignerField(idx)"
                        >
                          <Trash2 class="w-3.5 h-3.5" />
                        </el-button>
                      </div>
                    </div>

                    <!-- Primary Fields Grid -->
                    <div class="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                      <div class="space-y-1">
                        <label class="text-[11px] font-medium block" style="color: var(--bf-text-secondary);">
                          {{ t('lowcodeForms.designer.fieldLabel') }}
                        </label>
                        <el-input
                          v-model="field.label"
                          size="small"
                          :disabled="!canWriteForms"
                          :placeholder="t('lowcodeForms.designer.fieldLabelPlaceholder')"
                          @input="markDesignerMutated"
                        />
                      </div>

                      <div class="space-y-1">
                        <label class="text-[11px] font-medium block" style="color: var(--bf-text-secondary);">
                          {{ t('lowcodeForms.designer.fieldKey') }}
                        </label>
                        <el-input
                          v-model="field.fieldKey"
                          size="small"
                          :disabled="!canWriteForms"
                          class="font-mono"
                          :placeholder="t('lowcodeForms.designer.fieldKeyPlaceholder')"
                          @input="markDesignerMutated"
                        />
                      </div>

                      <div class="space-y-1">
                        <label class="text-[11px] font-medium block" style="color: var(--bf-text-secondary);">
                          {{ t('lowcodeForms.designer.fieldType') }}
                        </label>
                        <el-select
                          v-model="field.fieldType"
                          size="small"
                          :disabled="!canWriteForms"
                          class="w-full"
                          @change="handleFieldTypeChange(field)"
                        >
                          <el-option
                            v-for="ft in FORM_FIELD_TYPES"
                            :key="ft"
                            :label="`${fieldTypeLabel(ft)} (${ft})`"
                            :value="ft"
                          />
                        </el-select>
                      </div>
                    </div>

                    <!-- Inline SELECT Options Editor -->
                    <div
                      v-if="field.fieldType === 'SELECT'"
                      class="rounded-lg border p-3 space-y-2"
                      style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                    >
                      <div class="text-[11px] font-medium" style="color: var(--bf-text-secondary);">
                        {{ t('lowcodeForms.designer.options') }}
                      </div>
                      <div class="flex flex-wrap gap-1.5">
                        <el-tag
                          v-for="(opt, optIdx) in field.options ?? []"
                          :key="`${opt}-${optIdx}`"
                          size="small"
                          :closable="canWriteForms"
                          @close="removeSelectOption(field._uid, optIdx)"
                        >
                          {{ opt }}
                        </el-tag>
                        <span
                          v-if="!field.options || field.options.length === 0"
                          class="text-xs"
                          style="color: var(--bf-text-muted);"
                        >
                          {{ t('lowcodeForms.designer.emptyOptionsHint') }}
                        </span>
                      </div>
                      <div v-if="canWriteForms" class="flex items-center gap-2">
                        <el-input
                          v-model="optionDraftInputs[field._uid]"
                          size="small"
                          :placeholder="t('lowcodeForms.designer.addOptionPlaceholder')"
                          @keyup.enter="addSelectOptions(field._uid)"
                        />
                        <el-button size="small" @click="addSelectOptions(field._uid)">
                          {{ t('lowcodeForms.designer.addOption') }}
                        </el-button>
                      </div>
                    </div>

                    <!-- Expandable Advanced Constraints -->
                    <div
                      v-if="expandedFieldIds.has(field._uid)"
                      class="grid grid-cols-1 md:grid-cols-12 gap-2.5 pt-2 border-t"
                      style="border-color: var(--bf-border-subtle);"
                    >
                      <div class="md:col-span-6 space-y-1">
                        <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                          {{ t('lowcodeForms.designer.placeholder') }}
                        </label>
                        <el-input
                          v-model="field.placeholder"
                          size="small"
                          :disabled="!canWriteForms"
                          :placeholder="t('lowcodeForms.designer.placeholderInput')"
                          @input="markDesignerMutated"
                        />
                      </div>

                      <div class="md:col-span-6 space-y-1">
                        <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                          {{ t('lowcodeForms.designer.defaultValue') }}
                        </label>
                        <el-switch
                          v-if="field.fieldType === 'SWITCH'"
                          :model-value="field.defaultValue === true || field.defaultValue === 'true'"
                          size="small"
                          :disabled="!canWriteForms"
                          @update:model-value="
                            (val: string | number | boolean) => {
                              field.defaultValue = Boolean(val);
                              markDesignerMutated();
                            }
                          "
                        />
                        <el-input
                          v-else
                          :model-value="
                            field.defaultValue !== undefined && field.defaultValue !== null
                              ? String(field.defaultValue)
                              : ''
                          "
                          size="small"
                          :disabled="!canWriteForms"
                          :placeholder="t('lowcodeForms.designer.defaultValueInput')"
                          @update:model-value="
                            (val: string) => {
                              field.defaultValue = val === '' ? undefined : val;
                              markDesignerMutated();
                            }
                          "
                        />
                      </div>

                      <template
                        v-if="field.fieldType === 'TEXT' || field.fieldType === 'TEXTAREA'"
                      >
                        <div class="md:col-span-3 space-y-1">
                          <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                            {{ t('lowcodeForms.designer.minLength') }}
                          </label>
                          <el-input-number
                            v-model="field.minLength"
                            :min="0"
                            :value-on-clear="undefined"
                            size="small"
                            :disabled="!canWriteForms"
                            controls-position="right"
                            class="!w-full"
                            @change="markDesignerMutated"
                          />
                        </div>
                        <div class="md:col-span-3 space-y-1">
                          <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                            {{ t('lowcodeForms.designer.maxLength') }}
                          </label>
                          <el-input-number
                            v-model="field.maxLength"
                            :min="1"
                            :value-on-clear="undefined"
                            size="small"
                            :disabled="!canWriteForms"
                            controls-position="right"
                            class="!w-full"
                            @change="markDesignerMutated"
                          />
                        </div>
                      </template>

                      <template v-if="field.fieldType === 'NUMBER'">
                        <div class="md:col-span-3 space-y-1">
                          <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                            {{ t('lowcodeForms.designer.minValue') }}
                          </label>
                          <el-input-number
                            v-model="field.min"
                            :value-on-clear="undefined"
                            size="small"
                            :disabled="!canWriteForms"
                            controls-position="right"
                            class="!w-full"
                            @change="markDesignerMutated"
                          />
                        </div>
                        <div class="md:col-span-3 space-y-1">
                          <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                            {{ t('lowcodeForms.designer.maxValue') }}
                          </label>
                          <el-input-number
                            v-model="field.max"
                            :value-on-clear="undefined"
                            size="small"
                            :disabled="!canWriteForms"
                            controls-position="right"
                            class="!w-full"
                            @change="markDesignerMutated"
                          />
                        </div>
                      </template>

                      <div v-if="field.fieldType !== 'SWITCH'" class="md:col-span-6 space-y-1">
                        <label class="text-[11px] block" style="color: var(--bf-text-muted);">
                          {{ t('lowcodeForms.designer.pattern') }}
                        </label>
                        <el-input
                          v-model="field.pattern"
                          size="small"
                          clearable
                          :disabled="!canWriteForms"
                          class="font-mono"
                          :placeholder="t('lowcodeForms.designer.patternPlaceholder')"
                          @input="markDesignerMutated"
                        />
                      </div>
                    </div>
                  </div>
                </div>

                <!-- Raw JSON Schema Editor Panel -->
                <div
                  v-if="showRawSchemaJson"
                  class="rounded-xl border p-4 space-y-3"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <div class="text-xs font-semibold flex items-center gap-1.5">
                        <Braces class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                        {{ t('lowcodeForms.designer.rawJsonTitle') }}
                      </div>
                      <div class="text-[11px] mt-0.5" style="color: var(--bf-text-muted);">
                        {{ t('lowcodeForms.designer.rawJsonHint') }}
                      </div>
                    </div>
                    <div class="flex items-center gap-1.5 [&_.el-button+.el-button]:!ml-0">
                      <el-button v-if="canWriteForms" size="small" @click="formatRawSchemaJson">
                        {{ t('lowcodeForms.designer.formatJson') }}
                      </el-button>
                      <el-button
                        size="small"
                        @click="copyText(rawSchemaJsonText, 'raw-schema-json')"
                      >
                        <Check
                          v-if="copiedMarker === 'raw-schema-json'"
                          class="w-3.5 h-3.5 mr-1 text-emerald-500"
                        />
                        <Copy v-else class="w-3.5 h-3.5 mr-1" />
                        {{ t('common.copy') }}
                      </el-button>
                      <el-button
                        v-if="canWriteForms"
                        size="small"
                        type="primary"
                        plain
                        @click="applyRawJsonToDesigner"
                      >
                        {{ t('lowcodeForms.designer.applyJson') }}
                      </el-button>
                    </div>
                  </div>

                  <el-alert
                    v-if="rawSchemaJsonError"
                    type="error"
                    :closable="false"
                    show-icon
                    :title="rawSchemaJsonError"
                  />

                  <el-input
                    v-model="rawSchemaJsonText"
                    type="textarea"
                    :rows="12"
                    :readonly="!canWriteForms"
                    class="font-mono text-xs"
                  />
                </div>
              </div>
            </el-tab-pane>

            <!-- ============================================================ -->
            <!-- TAB 3: Submissions Table                                     -->
            <!-- ============================================================ -->
            <el-tab-pane name="submissions">
              <template #label>
                <span class="inline-flex items-center gap-1.5">
                  <Table2 class="w-3.5 h-3.5" />
                  {{ t('lowcodeForms.tabs.submissions') }}
                  <span class="bf-mono-pill text-[10px] !py-0 !px-1.5">
                    {{ selectedForm.submissionCount ?? submissionsTotal }}
                  </span>
                </span>
              </template>

              <div class="space-y-4 pt-2">
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <div class="text-sm font-semibold">
                      {{ t('lowcodeForms.submissions.title') }}
                    </div>
                    <div class="text-xs mt-0.5" style="color: var(--bf-text-secondary);">
                      {{ t('lowcodeForms.submissions.subtitle') }}
                    </div>
                  </div>

                  <div class="flex items-center gap-2">
                    <span class="bf-mono-pill">
                      {{ t('lowcodeForms.submissions.totalBadge', { total: submissionsTotal }) }}
                    </span>
                    <el-button
                      size="small"
                      :loading="exportingSubmissions"
                      @click="handleExportSubmissions"
                    >
                      <Download v-if="!exportingSubmissions" class="w-3.5 h-3.5 mr-1" />
                      {{ t('lowcodeForms.submissions.exportExcel') }}
                    </el-button>
                    <el-button
                      size="small"
                      :loading="submissionsLoading"
                      @click="fetchSubmissions(selectedForm.id, submissionsPage)"
                    >
                      <RefreshCw class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.refresh') }}
                    </el-button>
                    <el-button size="small" type="primary" plain @click="activeTab = 'renderer'">
                      <Plus class="w-3.5 h-3.5 mr-1" />
                      {{ t('lowcodeForms.submissions.goSubmit') }}
                    </el-button>
                  </div>
                </div>

                <div class="w-full min-w-0 overflow-hidden">
                  <el-table
                    v-if="activeTab === 'submissions'"
                    v-loading="submissionsLoading"
                    :data="submissions"
                    row-key="id"
                    border
                    stripe
                    class="w-full"
                    :empty-text="t('lowcodeForms.submissions.emptySubmissions')"
                  >
                    <el-table-column
                      prop="id"
                      :label="t('lowcodeForms.submissions.idColumn')"
                      width="92"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <span class="font-mono text-xs whitespace-nowrap">#{{ row.id }}</span>
                      </template>
                    </el-table-column>

                    <el-table-column
                      v-for="field in selectedFormFields"
                      :key="field.fieldKey"
                      :label="field.label"
                      :min-width="field.fieldType === 'TEXTAREA' ? 180 : 128"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <el-tag
                          v-if="field.fieldType === 'SWITCH'"
                          size="small"
                          :type="getSubmissionCellValue(row, field.fieldKey) ? 'success' : 'info'"
                          effect="plain"
                        >
                          {{
                            getSubmissionCellValue(row, field.fieldKey)
                              ? t('common.yes')
                              : t('common.no')
                          }}
                        </el-tag>
                        <span v-else class="text-xs">
                          {{ formatSubmissionCellText(getSubmissionCellValue(row, field.fieldKey)) }}
                        </span>
                      </template>
                    </el-table-column>

                    <el-table-column
                      prop="workflowInstanceNo"
                      :label="t('lowcodeForms.submissions.workflowInstanceNo')"
                      width="156"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <el-tag
                          v-if="row.workflowInstanceNo"
                          size="small"
                          type="primary"
                          effect="plain"
                          class="font-mono"
                        >
                          <span class="inline-flex items-center gap-1 whitespace-nowrap">
                            <GitBranch class="w-3 h-3 shrink-0" />
                            {{ row.workflowInstanceNo }}
                          </span>
                        </el-tag>
                        <span v-else class="text-xs" style="color: var(--bf-text-muted);">-</span>
                      </template>
                    </el-table-column>

                    <el-table-column
                      prop="submitterName"
                      :label="t('lowcodeForms.submissions.submitter')"
                      width="112"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <span class="text-xs whitespace-nowrap">{{ row.submitterName || '-' }}</span>
                      </template>
                    </el-table-column>

                    <el-table-column
                      prop="createdAt"
                      :label="t('lowcodeForms.submissions.submittedAt')"
                      width="158"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <span class="text-xs font-mono whitespace-nowrap">{{ formatDateTime(row.createdAt) }}</span>
                      </template>
                    </el-table-column>

                    <el-table-column :label="t('common.actions')" width="128" fixed="right">
                      <template #default="{ row }">
                        <div class="flex items-center gap-1">
                          <el-button text size="small" @click="openSubmissionDetail(row)">
                            <Eye class="w-3.5 h-3.5 mr-1" />
                            {{ t('lowcodeForms.submissions.inspectJson') }}
                          </el-button>
                          <span v-permission="'lowcode:form:write'" class="inline-flex">
                            <el-popconfirm
                              :title="t('lowcodeForms.submissions.deleteConfirm', { id: row.id })"
                              :confirm-button-text="t('common.delete')"
                              :cancel-button-text="t('common.cancel')"
                              @confirm="handleDeleteSubmission(row)"
                            >
                              <template #reference>
                                <el-button
                                  text
                                  type="danger"
                                  size="small"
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
                </div>

                <div class="flex justify-end">
                  <el-pagination
                    v-model:current-page="submissionsPage"
                    v-model:page-size="submissionsPageSize"
                    :total="submissionsTotal"
                    :page-sizes="[10, 20, 50]"
                    layout="total, sizes, prev, pager, next"
                    background
                    @current-change="fetchSubmissions(selectedForm.id, submissionsPage)"
                    @size-change="fetchSubmissions(selectedForm.id, 1)"
                  />
                </div>
              </div>
            </el-tab-pane>
          </el-tabs>
        </template>
      </section>
    </div>

    <!-- ================================================================== -->
    <!-- Dialog 1: Create / Edit Form Metadata                              -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="formDialogVisible"
      :title="
        isEditFormMeta
          ? t('lowcodeForms.formDialog.editTitle')
          : t('lowcodeForms.formDialog.createTitle')
      "
      width="560px"
      destroy-on-close
    >
      <el-form
        ref="metaFormRef"
        :model="metaForm"
        :rules="metaFormRules"
        label-position="top"
      >
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('lowcodeForms.formDialog.formCode')" prop="formCode">
            <el-input
              v-model="metaForm.formCode"
              :disabled="isEditFormMeta"
              class="font-mono"
              :placeholder="t('lowcodeForms.formDialog.formCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('lowcodeForms.formDialog.status')" prop="status">
            <el-select v-model="metaForm.status" class="w-full">
              <el-option
                v-for="st in LOWCODE_STATUSES"
                :key="st"
                :label="formStatusLabel(st)"
                :value="st"
              />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item :label="t('lowcodeForms.formDialog.formName')" prop="formName">
          <el-input
            v-model="metaForm.formName"
            :placeholder="t('lowcodeForms.formDialog.formNamePlaceholder')"
          />
        </el-form-item>

        <el-form-item :label="t('lowcodeForms.formDialog.description')">
          <el-input
            v-model="metaForm.description"
            type="textarea"
            :rows="3"
            :placeholder="t('lowcodeForms.formDialog.descriptionPlaceholder')"
          />
        </el-form-item>

        <el-form-item :label="t('lowcodeForms.designer.workflowProcessCode')">
          <el-select
            v-if="workflowDefinitions.length > 0"
            v-model="metaForm.workflowProcessCode"
            clearable
            filterable
            allow-create
            default-first-option
            class="w-full"
            :placeholder="t('lowcodeForms.designer.workflowProcessCodePlaceholder')"
          >
            <el-option
              v-for="wf in workflowDefinitions"
              :key="wf.processCode"
              :label="`${wf.processName} (${wf.processCode})`"
              :value="wf.processCode"
            />
          </el-select>
          <el-input
            v-else
            v-model="metaForm.workflowProcessCode"
            clearable
            class="font-mono"
            :placeholder="t('lowcodeForms.designer.workflowProcessCodePlaceholder')"
          />
        </el-form-item>

        <el-form-item
          v-if="!isEditFormMeta"
          :label="t('lowcodeForms.formDialog.starterLabel')"
        >
          <el-select v-model="metaForm.starterPreset" class="w-full">
            <el-option value="blank" :label="t('lowcodeForms.formDialog.starters.blank')" />
            <el-option value="incident" :label="t('lowcodeForms.formDialog.starters.incident')" />
            <el-option
              value="onboarding"
              :label="t('lowcodeForms.formDialog.starters.onboarding')"
            />
            <el-option value="feedback" :label="t('lowcodeForms.formDialog.starters.feedback')" />
          </el-select>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="formDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="formDialogSaving" @click="handleSaveFormMeta">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 2: AI Natural Language Generate Magic Modal                 -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="aiDialogVisible"
      width="780px"
      destroy-on-close
    >
      <template #header>
        <div class="space-y-1">
          <div class="flex items-center gap-2 text-base font-bold">
            <Sparkles class="w-4 h-4" style="color: var(--bf-accent);" />
            <span>{{ t('lowcodeForms.aiDialog.title') }}</span>
          </div>
          <p class="text-xs font-normal" style="color: var(--bf-text-secondary);">
            {{ t('lowcodeForms.aiDialog.subtitle') }}
          </p>
        </div>
      </template>

      <div class="space-y-4">
        <!-- 1-Click Starter Prompt Chips -->
        <div class="space-y-2">
          <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
            {{ t('lowcodeForms.aiDialog.starterChipsLabel') }}
          </div>
          <div class="flex flex-wrap gap-2">
            <button
              v-for="chip in aiStarterChips"
              :key="chip.key"
              type="button"
              class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border cursor-pointer transition-all hover:opacity-90"
              style="
                background: var(--bf-accent-soft);
                border-color: color-mix(in srgb, var(--bf-accent) 35%, var(--bf-border-subtle));
                color: var(--bf-accent);
              "
              @click="applyAiStarterChip(chip.prompt)"
            >
              <WandSparkles class="w-3.5 h-3.5" />
              {{ chip.title }}
            </button>
          </div>
        </div>

        <!-- Requirement Input -->
        <div class="space-y-1.5">
          <label class="text-xs font-semibold block">
            {{ t('lowcodeForms.aiDialog.requirementLabel') }}
          </label>
          <el-input
            v-model="aiPromptForm.requirement"
            type="textarea"
            :rows="4"
            :placeholder="t('lowcodeForms.aiDialog.requirementPlaceholder')"
          />
        </div>

        <!-- Optional Model Routing Override -->
        <div>
          <button
            type="button"
            class="text-xs inline-flex items-center gap-1 cursor-pointer"
            style="color: var(--bf-text-secondary);"
            @click="showAiAdvancedRouting = !showAiAdvancedRouting"
          >
            <ChevronUp v-if="showAiAdvancedRouting" class="w-3.5 h-3.5" />
            <ChevronDown v-else class="w-3.5 h-3.5" />
            {{ t('lowcodeForms.aiDialog.advancedToggle') }}
          </button>

          <div
            v-if="showAiAdvancedRouting"
            class="grid grid-cols-1 sm:grid-cols-2 gap-3 mt-2.5 p-3 rounded-xl border"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
          >
            <div class="space-y-1">
              <label class="text-[11px] block" style="color: var(--bf-text-secondary);">
                {{ t('lowcodeForms.aiDialog.providerCode') }}
              </label>
              <el-select
                v-if="availableModels.length > 0"
                v-model="aiPromptForm.providerCode"
                clearable
                filterable
                allow-create
                :placeholder="t('lowcodeForms.aiDialog.providerPlaceholder')"
                class="w-full"
                size="small"
              >
                <el-option
                  v-for="provider in availableModels"
                  :key="provider.providerCode"
                  :label="`${provider.providerName} (${provider.providerCode})`"
                  :value="provider.providerCode"
                />
              </el-select>
              <el-input
                v-else
                v-model="aiPromptForm.providerCode"
                size="small"
                :placeholder="t('lowcodeForms.aiDialog.providerPlaceholder')"
              />
            </div>

            <div class="space-y-1">
              <label class="text-[11px] block" style="color: var(--bf-text-secondary);">
                {{ t('lowcodeForms.aiDialog.modelName') }}
              </label>
              <el-input
                v-model="aiPromptForm.modelName"
                size="small"
                :placeholder="t('lowcodeForms.aiDialog.modelPlaceholder')"
              />
            </div>
          </div>
        </div>

        <!-- Generated FormSchemaDsl Live Preview -->
        <div
          v-if="aiDraftPreview"
          class="rounded-xl border p-4 space-y-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-accent);"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2 text-sm font-semibold">
              <CheckCircle2 class="w-4 h-4 text-emerald-500" />
              {{ t('lowcodeForms.aiDialog.previewTitle') }}
            </div>
            <span class="bf-mono-pill">
              {{
                t('lowcodeForms.aiDialog.previewFieldsCount', {
                  count: aiDraftPreview.fields.length,
                })
              }}
            </span>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div class="space-y-1">
              <label class="text-[11px] block" style="color: var(--bf-text-secondary);">
                {{ t('lowcodeForms.formDialog.formCode') }}
              </label>
              <el-input v-model="aiDraftPreview.formCode" size="small" class="font-mono" />
            </div>
            <div class="space-y-1">
              <label class="text-[11px] block" style="color: var(--bf-text-secondary);">
                {{ t('lowcodeForms.formDialog.formName') }}
              </label>
              <el-input v-model="aiDraftPreview.formName" size="small" />
            </div>
          </div>

          <el-table :data="aiDraftPreview.fields" size="small" border max-height="260">
            <el-table-column prop="label" :label="t('lowcodeForms.designer.fieldLabel')" min-width="130" />
            <el-table-column prop="fieldKey" :label="t('lowcodeForms.designer.fieldKey')" min-width="120">
              <template #default="{ row }">
                <span class="font-mono text-xs">{{ row.fieldKey }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="fieldType" :label="t('lowcodeForms.designer.fieldType')" width="118">
              <template #default="{ row }">
                <el-tag size="small" :type="fieldTypeTagColor(row.fieldType)" effect="plain">
                  {{ fieldTypeLabel(row.fieldType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="required" :label="t('lowcodeForms.designer.required')" width="78" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.required ? 'danger' : 'info'" effect="plain">
                  {{ row.required ? t('common.yes') : t('common.no') }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('lowcodeForms.designer.options')" min-width="140" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="text-xs" style="color: var(--bf-text-secondary);">
                  {{
                    row.options && row.options.length > 0
                      ? row.options.join(' / ')
                      : row.placeholder || '-'
                  }}
                </span>
              </template>
            </el-table-column>
            <el-table-column width="54" align="center">
              <template #default="{ $index }">
                <el-button text type="danger" size="small" @click="removeAiPreviewField($index)">
                  <Trash2 class="w-3.5 h-3.5" />
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>

      <template #footer>
        <div class="flex items-center justify-end gap-2 flex-wrap [&_.el-button+.el-button]:!ml-0">
          <el-button @click="aiDialogVisible = false">{{ t('common.cancel') }}</el-button>
          <el-button
            :type="aiDraftPreview ? 'default' : 'primary'"
            :loading="aiGenerating"
            @click="handleRunAiGenerate"
          >
            <Sparkles class="w-4 h-4 mr-1.5" />
            {{
              aiGenerating
                ? t('lowcodeForms.aiDialog.generating')
                : t('lowcodeForms.aiDialog.generateBtn')
            }}
          </el-button>
          <el-button
            v-if="aiDraftPreview"
            type="primary"
            :loading="aiSaving"
            @click="handleSaveAiGeneratedForm"
          >
            <Save class="w-4 h-4 mr-1.5" />
            {{
              aiSaving
                ? t('lowcodeForms.aiDialog.saving')
                : t('lowcodeForms.aiDialog.saveAndOpen')
            }}
          </el-button>
        </div>
      </template>
    </el-dialog>

    <!-- ================================================================== -->
    <!-- Dialog 3: Submission Record Detail & Raw JSON Inspector            -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="submissionDetailVisible"
      :title="
        inspectedSubmission
          ? t('lowcodeForms.submissions.detailTitle', { id: inspectedSubmission.id })
          : ''
      "
      width="640px"
    >
      <div v-if="inspectedSubmission" class="space-y-4">
        <div
          class="rounded-xl border p-3 flex flex-wrap items-center justify-between gap-2 text-xs"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center gap-3 flex-wrap">
            <span class="bf-mono-pill">{{ inspectedSubmission.formCode }}</span>
            <el-tag
              v-if="inspectedSubmission.workflowInstanceNo"
              size="small"
              type="primary"
              effect="plain"
              class="font-mono"
            >
              <span class="inline-flex items-center gap-1">
                <GitBranch class="w-3 h-3" />
                {{ inspectedSubmission.workflowInstanceNo }}
              </span>
            </el-tag>
            <span>
              {{ t('lowcodeForms.submissions.submitter') }}:
              <strong>{{ inspectedSubmission.submitterName || '-' }}</strong>
            </span>
          </div>
          <span class="font-mono" style="color: var(--bf-text-muted);">
            {{ formatDateTime(inspectedSubmission.createdAt) }}
          </span>
        </div>

        <div class="space-y-2">
          <div class="text-xs font-semibold">{{ t('lowcodeForms.submissions.parsedFields') }}</div>
          <div
            class="rounded-xl border divide-y overflow-hidden"
            style="border-color: var(--bf-border-subtle);"
          >
            <div
              v-for="(val, key) in inspectedSubmissionData"
              :key="String(key)"
              class="px-3.5 py-2.5 flex items-start justify-between gap-4 text-xs"
              style="border-color: var(--bf-border-subtle);"
            >
              <span class="font-mono shrink-0" style="color: var(--bf-text-secondary);">
                {{ key }}
              </span>
              <span class="text-right break-all font-medium">
                {{ formatSubmissionCellText(val) }}
              </span>
            </div>
            <div
              v-if="Object.keys(inspectedSubmissionData).length === 0"
              class="p-4 text-center text-xs"
              style="color: var(--bf-text-muted);"
            >
              <AlertCircle class="w-4 h-4 inline mr-1" />
              {}
            </div>
          </div>
        </div>

        <div class="space-y-2">
          <div class="flex items-center justify-between">
            <span class="text-xs font-semibold">{{ t('lowcodeForms.submissions.rawDataJson') }}</span>
            <el-button
              size="small"
              text
              @click="
                copyText(
                  prettyJson(inspectedSubmission.data ?? inspectedSubmission.dataJson),
                  'submission-json',
                )
              "
            >
              <Check
                v-if="copiedMarker === 'submission-json'"
                class="w-3.5 h-3.5 mr-1 text-emerald-500"
              />
              <Copy v-else class="w-3.5 h-3.5 mr-1" />
              {{ t('common.copy') }}
            </el-button>
          </div>
          <pre
            class="rounded-xl border p-3 text-xs font-mono overflow-x-auto max-h-60"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          ><code>{{ prettyJson(inspectedSubmission.data ?? inspectedSubmission.dataJson) }}</code></pre>
        </div>
      </div>

      <template #footer>
        <el-button @click="submissionDetailVisible = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.bf-lowcode-tabs :deep(.el-tabs__item) {
  padding: 0 14px;
}
</style>
