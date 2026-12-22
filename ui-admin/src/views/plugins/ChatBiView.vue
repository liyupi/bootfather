<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import * as echarts from 'echarts/core';
import { BarChart, LineChart, PieChart, ScatterChart } from 'echarts/charts';
import {
  DatasetComponent,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
} from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import {
  BarChart3,
  Check,
  Code2,
  Copy,
  Database,
  History,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Table,
  Trash2,
} from '@lucide/vue';
import { pluginsApi } from '@/api/plugins';
import { useAppStore } from '@/stores/app';
import {
  CHATBI_CHART_TYPES,
  normalizeAllowedColumns,
  type ChatBiAskResult,
  type ChatBiQueryLog,
  type ChatBiTablePolicy,
  type ChatBiTablePolicyPayload,
  type ChatBiValidateSqlResult,
} from '@/types/plugins';
import { formatDateTime, formatDurationMs } from '@/utils/format';
import { ApiClientError } from '@/utils/http';

echarts.use([
  BarChart,
  LineChart,
  PieChart,
  ScatterChart,
  GridComponent,
  LegendComponent,
  TooltipComponent,
  TitleComponent,
  DatasetComponent,
  CanvasRenderer,
]);

defineOptions({ name: 'ChatBiView' });

type ChatBiTab = 'workbench' | 'policies' | 'history';

const { t, te } = useI18n();
const appStore = useAppStore();

const activeTab = ref<ChatBiTab>('workbench');
const copiedMarker = ref<string | null>(null);

// ============================================================================
// Policies & History State
// ============================================================================
const policiesLoading = ref(false);
const policies = ref<ChatBiTablePolicy[]>([]);
const policyKeyword = ref('');

const historyLoading = ref(false);
const historyLogs = ref<ChatBiQueryLog[]>([]);
const historyKeyword = ref('');

const enabledPoliciesCount = computed(() => policies.value.filter((p) => p.enabled).length);

const filteredPolicies = computed(() => {
  const kw = policyKeyword.value.trim().toLowerCase();
  if (!kw) return policies.value;
  return policies.value.filter(
    (p) =>
      p.tableName.toLowerCase().includes(kw) ||
      (p.displayName || '').toLowerCase().includes(kw) ||
      (p.description || '').toLowerCase().includes(kw) ||
      (p.remark || '').toLowerCase().includes(kw),
  );
});

const filteredHistory = computed(() => {
  const kw = historyKeyword.value.trim().toLowerCase();
  if (!kw) return historyLogs.value;
  return historyLogs.value.filter(
    (h) =>
      (h.question || '').toLowerCase().includes(kw) ||
      (h.sql || h.generatedSql || '').toLowerCase().includes(kw) ||
      (h.username || '').toLowerCase().includes(kw),
  );
});

function chartTypeLabel(type?: string | null): string {
  const upper = (type || '').toUpperCase();
  const key = `pluginChatBi.chartTypes.${upper}`;
  return upper && te(key) ? t(key) : type || '-';
}

function historyStatusLabel(row: ChatBiQueryLog): string {
  const raw = (row.status || (row.safe === false ? 'BLOCKED' : 'SUCCESS')).toUpperCase();
  const key = `pluginChatBi.history.statuses.${raw}`;
  return te(key) ? t(key) : raw;
}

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

async function fetchPolicies(): Promise<void> {
  policiesLoading.value = true;
  try {
    const list = await pluginsApi.listChatBiPolicies();
    policies.value = Array.isArray(list) ? list : [];
  } finally {
    policiesLoading.value = false;
  }
}

async function fetchHistory(): Promise<void> {
  historyLoading.value = true;
  try {
    const list = await pluginsApi.listChatBiHistory();
    historyLogs.value = Array.isArray(list) ? list : [];
  } finally {
    historyLoading.value = false;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchPolicies(), fetchHistory()]);
}

// ============================================================================
// Tab 1: Ask Data Workbench + Live ECharts Canvas (with Dark Mode support)
// ============================================================================
const questionInput = ref('');
const selectedChartType = ref('AUTO');
const showCustomSql = ref(false);
const customSqlInput = ref('');
const asking = ref(false);
const askResult = ref<ChatBiAskResult | null>(null);
const askError = ref<{ code?: string; message: string } | null>(null);

const chartContainerEl = ref<HTMLElement | null>(null);
let chartInstance: echarts.ECharts | null = null;
let chartResizeObserver: ResizeObserver | null = null;

const hasRenderableChart = computed(() => {
  if (!askResult.value) return false;
  if ((askResult.value.chartType || '').toUpperCase() === 'TABLE') return false;
  const opt = askResult.value.echartsOption;
  return Boolean(opt && typeof opt === 'object' && Object.keys(opt).length > 0);
});

const starterQuestions = computed(() => [
  {
    key: 'deptUsers',
    title: t('pluginChatBi.starters.deptUsersTitle'),
    prompt: t('pluginChatBi.starters.deptUsersPrompt'),
    chartType: 'BAR',
  },
  {
    key: 'aiUsage',
    title: t('pluginChatBi.starters.aiUsageTitle'),
    prompt: t('pluginChatBi.starters.aiUsagePrompt'),
    chartType: 'PIE',
  },
  {
    key: 'auditTrend',
    title: t('pluginChatBi.starters.auditTrendTitle'),
    prompt: t('pluginChatBi.starters.auditTrendPrompt'),
    chartType: 'LINE',
  },
  {
    key: 'tenantQuota',
    title: t('pluginChatBi.starters.tenantQuotaTitle'),
    prompt: t('pluginChatBi.starters.tenantQuotaPrompt'),
    chartType: 'BAR',
  },
]);

function disposeChart(): void {
  chartInstance?.dispose();
  chartInstance = null;
  chartResizeObserver?.disconnect();
  chartResizeObserver = null;
}

/**
 * 将后端返回的 echartsOption 直接渲染到画布，并随全局暗黑模式切换透明背景与主题配色。
 */
function renderAskChart(): void {
  if (activeTab.value !== 'workbench' || !hasRenderableChart.value || !chartContainerEl.value) {
    disposeChart();
    return;
  }

  const rawOption = askResult.value?.echartsOption;
  if (!rawOption) {
    disposeChart();
    return;
  }

  const isDark = appStore.darkMode;
  const textPrimary = isDark ? '#f8fafc' : '#0f172a';
  const textMuted = isDark ? '#94a3b8' : '#64748b';
  const splitLineColor = isDark ? '#1f2937' : '#e2e8f0';
  const tooltipBg = isDark ? '#111827' : '#ffffff';
  const tooltipBorder = isDark ? '#334155' : '#e2e8f0';

  // 每次重绘前销毁重建，确保 ECharts 暗黑/浅色内置主题完整生效且无残留脏 Series
  disposeChart();
  chartInstance = echarts.init(chartContainerEl.value, isDark ? 'dark' : undefined);

  const styledOption: Record<string, unknown> = {
    color: ['#2563eb', '#0ea5e9', '#10b981', '#f59e0b', '#8b5cf6', '#ec4899', '#14b8a6'],
    ...rawOption,
    backgroundColor: 'transparent',
    tooltip: {
      backgroundColor: tooltipBg,
      borderColor: tooltipBorder,
      textStyle: { color: textPrimary, fontSize: 12 },
      ...(rawOption.tooltip && typeof rawOption.tooltip === 'object'
        ? (rawOption.tooltip as Record<string, unknown>)
        : {}),
    },
  };

  if (rawOption.legend && typeof rawOption.legend === 'object' && !Array.isArray(rawOption.legend)) {
    styledOption.legend = {
      textStyle: { color: textMuted, fontSize: 11 },
      ...(rawOption.legend as Record<string, unknown>),
    };
  }

  if (rawOption.xAxis && typeof rawOption.xAxis === 'object' && !Array.isArray(rawOption.xAxis)) {
    const xAxis = rawOption.xAxis as Record<string, unknown>;
    styledOption.xAxis = {
      axisLine: { lineStyle: { color: splitLineColor } },
      axisLabel: { color: textMuted, fontSize: 11 },
      ...xAxis,
    };
  }

  if (rawOption.yAxis && typeof rawOption.yAxis === 'object' && !Array.isArray(rawOption.yAxis)) {
    const yAxis = rawOption.yAxis as Record<string, unknown>;
    styledOption.yAxis = {
      splitLine: { lineStyle: { color: splitLineColor, type: 'dashed' } },
      axisLabel: { color: textMuted, fontSize: 11 },
      ...yAxis,
    };
  }

  chartInstance.setOption(styledOption, true);

  chartResizeObserver = new ResizeObserver(() => {
    window.requestAnimationFrame(() => {
      chartInstance?.resize();
    });
  });
  chartResizeObserver.observe(chartContainerEl.value);
}

watch(
  () => [appStore.darkMode, activeTab.value, askResult.value] as const,
  async () => {
    await nextTick();
    renderAskChart();
  },
);

async function handleAskData(): Promise<void> {
  const customSql = showCustomSql.value ? customSqlInput.value.trim() : '';
  const question = questionInput.value.trim() || (customSql ? customSql.slice(0, 120) : '');
  if (!question || asking.value) {
    if (!question) ElMessage.warning(t('common.requiredField'));
    return;
  }

  asking.value = true;
  askError.value = null;
  try {
    const res = await pluginsApi.askChatBi({
      question,
      customSql: customSql || undefined,
      chartType: selectedChartType.value === 'AUTO' ? undefined : selectedChartType.value,
    });
    askResult.value = {
      ...res,
      columns: Array.isArray(res.columns) ? res.columns : [],
      rows: Array.isArray(res.rows) ? res.rows : [],
    };
    await nextTick();
    renderAskChart();
    void fetchHistory();
  } catch (err) {
    if (err instanceof ApiClientError) {
      askError.value = { code: err.code, message: err.message };
    } else if (err instanceof Error) {
      askError.value = { message: err.message };
    }
    void fetchHistory();
  } finally {
    asking.value = false;
  }
}

function applyStarter(item: { prompt: string; chartType: string }): void {
  questionInput.value = item.prompt;
  selectedChartType.value = item.chartType;
  showCustomSql.value = false;
  customSqlInput.value = '';
  void handleAskData();
}

function handleAskKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
    event.preventDefault();
    void handleAskData();
  }
}

function formatCellValue(value: unknown): string {
  if (value === null || value === undefined) return '-';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

// ============================================================================
// AST SQL Security Validator Playground
// ============================================================================
const DEFAULT_SAFE_SQL_SAMPLE =
  'SELECT provider_code, COUNT(*) AS calls, SUM(total_tokens) AS tokens FROM bf_ai_usage_ledger GROUP BY provider_code ORDER BY calls DESC';

const validatorSql = ref(DEFAULT_SAFE_SQL_SAMPLE);
const validatingSql = ref(false);
const validateResult = ref<ChatBiValidateSqlResult | null>(null);

const sqlTestSamples = computed(() => [
  {
    key: 'safe',
    label: t('pluginChatBi.validator.sampleSafeSelect'),
    sql: DEFAULT_SAFE_SQL_SAMPLE,
    danger: false,
  },
  {
    key: 'delete',
    label: t('pluginChatBi.validator.sampleBlockDelete'),
    sql: 'DELETE FROM iam_user WHERE id = 1',
    danger: true,
  },
  {
    key: 'drop',
    label: t('pluginChatBi.validator.sampleBlockDrop'),
    sql: 'DROP TABLE iam_user',
    danger: true,
  },
  {
    key: 'secret',
    label: t('pluginChatBi.validator.sampleBlockSecret'),
    sql: 'SELECT * FROM unauthorized_secret_table LIMIT 10',
    danger: true,
  },
]);

async function handleValidateSql(): Promise<void> {
  const sql = validatorSql.value.trim();
  if (!sql || validatingSql.value) return;
  validatingSql.value = true;
  try {
    const res = await pluginsApi.validateChatBiSql({ sql });
    validateResult.value = {
      ...res,
      referencedTables: Array.isArray(res.referencedTables) ? res.referencedTables : [],
    };
  } finally {
    validatingSql.value = false;
  }
}

function runSampleSqlValidation(sql: string): void {
  validatorSql.value = sql;
  void handleValidateSql();
}

function replayFromHistory(log: ChatBiQueryLog): void {
  questionInput.value = log.question || '';
  const sql = log.sql || log.generatedSql || '';
  if (sql) {
    showCustomSql.value = true;
    customSqlInput.value = sql;
  } else {
    showCustomSql.value = false;
    customSqlInput.value = '';
  }
  selectedChartType.value = (log.chartType || 'AUTO').toUpperCase();
  activeTab.value = 'workbench';
}

// ============================================================================
// Tab 2: Authorized Table Policy CRUD Dialog
// ============================================================================
const policyDialogVisible = ref(false);
const editingPolicyId = ref<number | null>(null);
const policySaving = ref(false);
const policyFormRef = ref<FormInstance>();

const policyForm = reactive<{
  tableName: string;
  displayName: string;
  allowedColumns: string;
  maxRows: number;
  description: string;
  enabled: boolean;
  remark: string;
}>({
  tableName: '',
  displayName: '',
  allowedColumns: '',
  maxRows: 200,
  description: '',
  enabled: true,
  remark: '',
});

const isEditPolicy = computed(() => editingPolicyId.value !== null);

const policyFormRules = computed<FormRules>(() => ({
  tableName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function openCreatePolicyDialog(): void {
  editingPolicyId.value = null;
  policyForm.tableName = '';
  policyForm.displayName = '';
  policyForm.allowedColumns = '';
  policyForm.maxRows = 200;
  policyForm.description = '';
  policyForm.enabled = true;
  policyForm.remark = '';
  policyDialogVisible.value = true;
}

function openEditPolicyDialog(row: ChatBiTablePolicy): void {
  editingPolicyId.value = row.id;
  policyForm.tableName = row.tableName;
  policyForm.displayName = row.displayName || '';
  policyForm.allowedColumns = normalizeAllowedColumns(row.allowedColumns).join(', ');
  policyForm.maxRows = row.maxRows || 200;
  policyForm.description = row.description || '';
  policyForm.enabled = Boolean(row.enabled);
  policyForm.remark = row.remark || '';
  policyDialogVisible.value = true;
}

async function handleSavePolicy(): Promise<void> {
  if (!policyFormRef.value || policySaving.value) return;
  const valid = await policyFormRef.value.validate().catch(() => false);
  if (!valid) return;

  policySaving.value = true;
  try {
    const payload: ChatBiTablePolicyPayload = {
      tableName: policyForm.tableName.trim(),
      displayName: policyForm.displayName.trim() || undefined,
      allowedColumns: policyForm.allowedColumns.trim() || undefined,
      maxRows: 200,
      description: policyForm.description.trim(),
      enabled: policyForm.enabled,
    };

    if (isEditPolicy.value && editingPolicyId.value !== null) {
      await pluginsApi.updateChatBiPolicy(editingPolicyId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await pluginsApi.createChatBiPolicy(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    policyDialogVisible.value = false;
    await fetchPolicies();
  } finally {
    policySaving.value = false;
  }
}

async function handleDeletePolicy(row: ChatBiTablePolicy): Promise<void> {
  await pluginsApi.deleteChatBiPolicy(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchPolicies();
}

onMounted(() => {
  void refreshAll();
});

onBeforeUnmount(() => {
  disposeChart();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header -->
    <section class="bf-page-header">
      <div class="min-w-0">
        <div class="flex items-center gap-2.5 flex-wrap">
          <div
            class="w-9 h-9 rounded-xl flex items-center justify-center shrink-0"
            style="background: var(--bf-accent-soft); color: var(--bf-accent);"
          >
            <BarChart3 class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('pluginChatBi.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('pluginChatBi.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="policiesLoading || historyLoading" @click="refreshAll">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginChatBi.kpiPolicies') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ policies.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{
              t('pluginChatBi.kpiPoliciesSub', {
                enabled: enabledPoliciesCount,
                total: policies.length,
              })
            }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <Database class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginChatBi.kpiQueries') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ historyLogs.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginChatBi.kpiQueriesSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <History class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginChatBi.kpiLastRows') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ askResult ? askResult.rowCount : 0 }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginChatBi.kpiLastRowsSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-cyan-500/10 text-cyan-600 dark:text-cyan-400"
        >
          <Table class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginChatBi.kpiGuardMode') }}
          </div>
          <div class="text-xl font-semibold tracking-tight text-emerald-600 dark:text-emerald-400">
            {{ t('pluginChatBi.kpiGuardModeValue') }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginChatBi.kpiGuardModeSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <ShieldCheck class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Main 3-Tab ChatBI Hub -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- Tab 1: Safe Text-to-SQL Workbench -->
        <el-tab-pane :label="t('pluginChatBi.tabWorkbench')" name="workbench">
          <div class="space-y-5 pt-2">
            <!-- Prompt Bar -->
            <div
              class="rounded-xl border p-4 space-y-3"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex flex-col md:flex-row gap-3">
                <el-input
                  v-model="questionInput"
                  type="textarea"
                  :rows="2"
                  :placeholder="t('pluginChatBi.askPlaceholder')"
                  class="flex-1"
                  @keydown="handleAskKeydown"
                />
                <div class="flex md:flex-col gap-2 shrink-0 md:w-44">
                  <el-select v-model="selectedChartType" class="w-full">
                    <el-option
                      v-for="ct in CHATBI_CHART_TYPES"
                      :key="ct"
                      :label="chartTypeLabel(ct)"
                      :value="ct"
                    />
                  </el-select>
                  <el-button
                    type="primary"
                    class="w-full"
                    :loading="asking"
                    @click="handleAskData"
                  >
                    <Sparkles class="w-4 h-4 mr-1.5" />
                    {{ asking ? t('pluginChatBi.asking') : t('pluginChatBi.askBtn') }}
                  </el-button>
                </div>
              </div>

              <div class="flex items-center justify-between gap-3 flex-wrap">
                <div class="flex items-center gap-2 flex-wrap">
                  <span class="text-xs font-medium" style="color: var(--bf-text-muted);">
                    {{ t('pluginChatBi.startersLabel') }}:
                  </span>
                  <button
                    v-for="starter in starterQuestions"
                    :key="starter.key"
                    type="button"
                    class="px-2.5 py-1 rounded-lg text-xs border transition-colors cursor-pointer"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                    @click="applyStarter(starter)"
                  >
                    {{ starter.title }}
                  </button>
                </div>

                <el-checkbox v-model="showCustomSql" size="small">
                  {{ t('pluginChatBi.customSqlToggle') }}
                </el-checkbox>
              </div>

              <el-input
                v-if="showCustomSql"
                v-model="customSqlInput"
                type="textarea"
                :rows="3"
                class="font-mono text-xs"
                :placeholder="t('pluginChatBi.customSqlPlaceholder')"
              />
            </div>

            <!-- Inline Security / Execution Error Feedback (keeps workbench & SQL editable) -->
            <div
              v-if="askError"
              class="rounded-xl border p-3.5 flex items-start gap-2.5 bg-rose-500/8 border-rose-500/30 text-rose-700 dark:text-rose-300"
            >
              <ShieldAlert class="w-4 h-4 mt-0.5 shrink-0" />
              <div class="text-xs leading-relaxed min-w-0 break-words">
                <span v-if="askError.code" class="font-mono font-semibold mr-1.5">[{{ askError.code }}]</span>
                <span>{{ askError.message }}</span>
              </div>
            </div>

            <!-- Analytics Result Area -->
            <div
              v-if="!askResult"
              class="rounded-xl border border-dashed p-10 text-center space-y-2"
              style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
            >
              <BarChart3 class="w-9 h-9 mx-auto opacity-60" />
              <p class="text-sm max-w-lg mx-auto">{{ t('pluginChatBi.result.emptyState') }}</p>
            </div>

            <div v-else class="space-y-4">
              <!-- Insight Summary Banner -->
              <div
                v-if="askResult.insight"
                class="rounded-xl border p-4 flex items-start gap-3"
                style="background: var(--bf-accent-soft); border-color: color-mix(in srgb, var(--bf-accent) 30%, var(--bf-border-subtle));"
              >
                <Sparkles class="w-4 h-4 mt-0.5 shrink-0" style="color: var(--bf-accent);" />
                <div class="space-y-1 min-w-0">
                  <div class="text-xs font-semibold uppercase tracking-wide" style="color: var(--bf-accent);">
                    {{ t('pluginChatBi.result.insightTitle') }}
                  </div>
                  <p class="text-sm leading-relaxed m-0" style="color: var(--bf-text-primary);">
                    {{ askResult.insight }}
                  </p>
                </div>
              </div>

              <!-- Live ECharts Visualization + SQL Preview -->
              <div class="grid grid-cols-1 lg:grid-cols-12 gap-4">
                <div
                  class="lg:col-span-7 rounded-xl border p-4 space-y-3"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center justify-between gap-2 flex-wrap">
                    <div class="text-sm font-semibold flex items-center gap-2">
                      <BarChart3 class="w-4 h-4" style="color: var(--bf-accent);" />
                      {{ t('pluginChatBi.result.chartTitle') }}
                    </div>
                    <div class="flex items-center gap-1.5">
                      <el-tag size="small" effect="plain">
                        {{ chartTypeLabel(askResult.chartType) }}
                      </el-tag>
                      <el-tag size="small" type="success" effect="plain">
                        {{ t('pluginChatBi.result.rowCountTag', { count: askResult.rowCount }) }}
                      </el-tag>
                      <el-tag size="small" type="info" effect="plain">
                        {{
                          t('pluginChatBi.result.latencyTag', {
                            duration: formatDurationMs(askResult.latencyMs),
                          })
                        }}
                      </el-tag>
                    </div>
                  </div>

                  <div
                    v-if="hasRenderableChart"
                    ref="chartContainerEl"
                    class="w-full h-[320px]"
                  />
                  <div
                    v-else
                    class="h-[220px] flex items-center justify-center text-center text-xs px-4 rounded-lg border border-dashed"
                    style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
                  >
                    {{ t('pluginChatBi.result.noChartFallback') }}
                  </div>
                </div>

                <div
                  class="lg:col-span-5 rounded-xl border p-4 flex flex-col gap-3"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                >
                  <div class="flex items-center justify-between gap-2">
                    <div class="text-sm font-semibold flex items-center gap-2">
                      <Code2 class="w-4 h-4 text-emerald-500" />
                      {{ t('pluginChatBi.result.sqlTitle') }}
                    </div>
                    <el-button
                      size="small"
                      plain
                      @click="copyText(askResult.sql || '', 'chatbi-sql')"
                    >
                      <Check v-if="copiedMarker === 'chatbi-sql'" class="w-3.5 h-3.5 mr-1 text-emerald-500" />
                      <Copy v-else class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.copy') }}
                    </el-button>
                  </div>

                  <pre
                    class="flex-1 rounded-xl border p-3.5 text-xs font-mono whitespace-pre-wrap break-words m-0 overflow-y-auto max-h-[300px]"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
                  >{{ askResult.sql }}</pre>
                </div>
              </div>

              <!-- Data Table Preview -->
              <div
                class="rounded-xl border p-4 space-y-3"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="text-sm font-semibold flex items-center gap-2">
                  <Table class="w-4 h-4" style="color: var(--bf-accent);" />
                  {{ t('pluginChatBi.result.tableTitle') }}
                </div>

                <el-table :data="askResult.rows" max-height="320" class="w-full" border>
                  <el-table-column
                    v-for="col in askResult.columns"
                    :key="col"
                    :prop="col"
                    :label="col"
                    min-width="140"
                    show-overflow-tooltip
                  >
                    <template #default="{ row }">
                      <span class="font-mono text-xs">{{ formatCellValue(row[col]) }}</span>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </div>

            <!-- AST SQL Security Validator Playground -->
            <div
              class="rounded-xl border p-4 space-y-3"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex flex-wrap items-start justify-between gap-3">
                <div>
                  <div class="text-sm font-semibold flex items-center gap-2">
                    <ShieldCheck class="w-4 h-4 text-emerald-500" />
                    {{ t('pluginChatBi.validator.title') }}
                  </div>
                  <p class="text-xs mt-1 m-0" style="color: var(--bf-text-secondary);">
                    {{ t('pluginChatBi.validator.subtitle') }}
                  </p>
                </div>

                <div class="flex items-center gap-1.5 flex-wrap">
                  <el-button
                    v-for="sample in sqlTestSamples"
                    :key="sample.key"
                    size="small"
                    :type="sample.danger ? 'danger' : 'success'"
                    plain
                    @click="runSampleSqlValidation(sample.sql)"
                  >
                    {{ sample.label }}
                  </el-button>
                </div>
              </div>

              <div class="flex flex-col md:flex-row gap-3">
                <el-input
                  v-model="validatorSql"
                  type="textarea"
                  :rows="2"
                  class="font-mono text-xs flex-1"
                  :placeholder="t('pluginChatBi.validator.sqlPlaceholder')"
                />
                <el-button
                  type="primary"
                  plain
                  class="md:w-44 shrink-0"
                  :loading="validatingSql"
                  @click="handleValidateSql"
                >
                  <ShieldCheck class="w-4 h-4 mr-1.5" />
                  {{
                    validatingSql
                      ? t('pluginChatBi.validator.validating')
                      : t('pluginChatBi.validator.validateBtn')
                  }}
                </el-button>
              </div>

              <div
                v-if="validateResult"
                class="rounded-xl border p-3.5 space-y-2"
                :class="
                  validateResult.safe
                    ? 'border-emerald-500/40 bg-emerald-500/5'
                    : 'border-red-500/40 bg-red-500/5'
                "
              >
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <div
                    class="text-sm font-semibold flex items-center gap-2"
                    :class="
                      validateResult.safe
                        ? 'text-emerald-600 dark:text-emerald-400'
                        : 'text-red-600 dark:text-red-400'
                    "
                  >
                    <ShieldCheck v-if="validateResult.safe" class="w-4 h-4" />
                    <ShieldAlert v-else class="w-4 h-4" />
                    {{
                      validateResult.safe
                        ? t('pluginChatBi.validator.safePassed')
                        : t('pluginChatBi.validator.unsafeBlocked')
                    }}
                  </div>

                  <div
                    v-if="validateResult.referencedTables.length > 0"
                    class="flex items-center gap-1.5 flex-wrap"
                  >
                    <span class="text-xs" style="color: var(--bf-text-muted);">
                      {{ t('pluginChatBi.validator.referencedTables') }}:
                    </span>
                    <span
                      v-for="tbl in validateResult.referencedTables"
                      :key="tbl"
                      class="bf-mono-pill"
                    >
                      {{ tbl }}
                    </span>
                  </div>
                </div>

                <div v-if="validateResult.reason" class="text-xs" style="color: var(--bf-text-secondary);">
                  <span class="font-medium">{{ t('pluginChatBi.validator.reasonLabel') }}:</span>
                  {{ validateResult.reason }}
                </div>

                <div v-if="validateResult.normalizedSql" class="space-y-1">
                  <div class="text-[11px]" style="color: var(--bf-text-muted);">
                    {{ t('pluginChatBi.validator.normalizedSql') }}
                  </div>
                  <pre
                    class="rounded-lg border p-2 text-xs font-mono whitespace-pre-wrap m-0"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                  >{{ validateResult.normalizedSql }}</pre>
                </div>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Authorized Table Policies -->
        <el-tab-pane :label="t('pluginChatBi.tabPolicies')" name="policies">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <el-input
                v-model="policyKeyword"
                :placeholder="t('pluginChatBi.policies.searchPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button
                v-permission="'plugin:chatbi:write'"
                type="primary"
                @click="openCreatePolicyDialog"
              >
                <Plus class="w-4 h-4 mr-1" />
                {{ t('pluginChatBi.policies.createPolicy') }}
              </el-button>
            </div>

            <el-table
              v-loading="policiesLoading"
              :data="filteredPolicies"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginChatBi.policies.emptyPolicies')"
            >
              <el-table-column :label="t('pluginChatBi.policies.tableName')" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-1">
                    <span class="bf-mono-pill">{{ row.tableName }}</span>
                    <div v-if="row.displayName" class="text-xs truncate" style="color: var(--bf-text-secondary);">
                      {{ row.displayName }}
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.policies.allowedColumnsShort')" min-width="185">
                <template #default="{ row }">
                  <div class="flex flex-wrap gap-1">
                    <template v-if="normalizeAllowedColumns(row.allowedColumns).length > 0">
                      <el-tag
                        v-for="col in normalizeAllowedColumns(row.allowedColumns).slice(0, 6)"
                        :key="col"
                        size="small"
                        effect="plain"
                        class="font-mono"
                      >
                        {{ col }}
                      </el-tag>
                      <el-tag
                        v-if="normalizeAllowedColumns(row.allowedColumns).length > 6"
                        size="small"
                        type="info"
                        effect="plain"
                      >
                        +{{ normalizeAllowedColumns(row.allowedColumns).length - 6 }}
                      </el-tag>
                    </template>
                    <span v-else class="text-xs" style="color: var(--bf-text-muted);">
                      {{ t('pluginChatBi.policies.allColumns') }}
                    </span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.policies.maxRows')" width="98" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.maxRows ?? 200 }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.policies.description')" min-width="165" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.description || row.remark || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.status')" width="88" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain">
                    {{ row.enabled ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="136" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5 [&_.el-button+.el-button]:!ml-0">
                    <el-button
                      v-permission="'plugin:chatbi:write'"
                      size="small"
                      link
                      @click="openEditPolicyDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'plugin:chatbi:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('pluginChatBi.policies.deleteConfirm', { name: row.tableName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeletePolicy(row)"
                      >
                        <template #reference>
                          <el-button
                            size="small"
                            type="danger"
                            link
                          >
                            <Trash2 class="w-3.5 h-3.5 mr-1" />
                            {{ t('common.delete') }}
                          </el-button>
                        </template>
                      </el-popconfirm>
                    </span>
                  </div>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- Tab 3: Query History -->
        <el-tab-pane :label="t('pluginChatBi.tabHistory')" name="history">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <el-input
                v-model="historyKeyword"
                :placeholder="t('pluginChatBi.history.searchPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button :loading="historyLoading" @click="fetchHistory">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table
              v-loading="historyLoading"
              :data="filteredHistory"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginChatBi.history.emptyHistory')"
            >
              <el-table-column :label="t('pluginChatBi.history.question')" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-sm font-medium">{{ row.question || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.history.sql')" min-width="205" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.sql || row.generatedSql || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.history.chartType')" width="96" align="center">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain">
                    {{ chartTypeLabel(row.chartType) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.history.rowCount')" width="78" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.rowCount ?? '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.history.latency')" width="88" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap">{{ formatDurationMs(row.latencyMs) }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginChatBi.history.status')" width="98" align="center">
                <template #default="{ row }">
                  <el-tag
                    :type="
                      row.safe === false || (row.status || '').toUpperCase().includes('BLOCK') || (row.status || '').toUpperCase().includes('FAIL')
                        ? 'danger'
                        : 'success'
                    "
                    size="small"
                    effect="plain"
                  >
                    {{ historyStatusLabel(row) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="148">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="98" fixed="right">
                <template #default="{ row }">
                  <el-button size="small" type="primary" link @click="replayFromHistory(row)">
                    <Play class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginChatBi.history.replayBtn') }}
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- Table Policy Create / Edit Dialog -->
    <el-dialog
      v-model="policyDialogVisible"
      :title="isEditPolicy ? t('pluginChatBi.policies.editPolicy') : t('pluginChatBi.policies.createPolicy')"
      width="580px"
      destroy-on-close
    >
      <el-form ref="policyFormRef" :model="policyForm" :rules="policyFormRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginChatBi.policies.tableName')" prop="tableName">
            <el-input
              v-model="policyForm.tableName"
              :disabled="isEditPolicy"
              :placeholder="t('pluginChatBi.policies.tableNamePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('pluginChatBi.policies.displayName')">
            <el-input
              v-model="policyForm.displayName"
              :placeholder="t('pluginChatBi.policies.displayNamePlaceholder')"
            />
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginChatBi.policies.allowedColumns')">
          <el-input
            v-model="policyForm.allowedColumns"
            :placeholder="t('pluginChatBi.policies.allowedColumnsPlaceholder')"
          />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginChatBi.policies.maxRows')">
            <el-input-number v-model="policyForm.maxRows" :min="200" :max="200" disabled class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('pluginChatBi.policies.enabled')">
            <el-switch v-model="policyForm.enabled" />
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginChatBi.policies.description')">
          <el-input v-model="policyForm.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="policyDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="policySaving" @click="handleSavePolicy">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
