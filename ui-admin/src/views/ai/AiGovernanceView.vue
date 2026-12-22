<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import * as echarts from 'echarts/core';
import { BarChart, PieChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import {
  Activity,
  AlertTriangle,
  ArrowRightLeft,
  Building2,
  CircleCheck,
  CircleX,
  Clock,
  Copy,
  Cpu,
  Eye,
  Gauge,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { systemApi } from '@/api/system';
import { useAppStore } from '@/stores/app';
import { useAuthStore } from '@/stores/auth';
import type {
  AiEventLog,
  AiQuotaPolicy,
  AiQuotaPolicyPayload,
  AiUsageSummary,
  EntityId,
} from '@/types/ai';
import type { DepartmentNode } from '@/types/iam';
import { flattenTree, formatDateTime, formatDurationMs } from '@/utils/format';
import { renderSafeMarkdown } from '@/utils/markdown';

echarts.use([BarChart, PieChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

defineOptions({ name: 'AiGovernanceView' });

type GovernanceTab = 'events' | 'quotas' | 'usage';

const { t, te } = useI18n();
const appStore = useAppStore();
const authStore = useAuthStore();

const canReadQuotas = computed(() => authStore.hasPermission('ai:quota:read'));
const activeTab = ref<GovernanceTab>('events');

// Optional department name lookup (silently loaded when IAM department read permission is present)
const deptList = ref<DepartmentNode[]>([]);
const deptNameMap = computed(() => {
  const map = new Map<string, string>();
  for (const dept of deptList.value) {
    map.set(String(dept.id), dept.deptName);
  }
  return map;
});

function formatDepartment(deptId?: EntityId | null): string {
  if (deptId === null || deptId === undefined) {
    return t('aiGovernance.unassignedDept');
  }
  if (String(deptId) === '0') {
    return t('aiGovernance.globalDepartment');
  }
  const name = deptNameMap.value.get(String(deptId));
  return name ? `${name} (#${deptId})` : `#${deptId}`;
}

function formatNumber(value?: number | null): string {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return '0';
  }
  return value.toLocaleString();
}

// ============================================================================
// Tab 1: Immutable AI Event Log
// ============================================================================
const eventsLoading = ref(false);
const eventItems = ref<AiEventLog[]>([]);
const eventsTotal = ref(0);
const eventsQuery = reactive({ page: 1, pageSize: 20, keyword: '' });

const drawerVisible = ref(false);
const activeEvent = ref<AiEventLog | null>(null);
const outputRenderMode = ref<'markdown' | 'raw'>('markdown');

function eventStatusTagType(status?: string | null): 'success' | 'danger' | 'warning' | 'info' {
  switch (status?.toUpperCase()) {
    case 'SUCCESS':
      return 'success';
    case 'FAILED':
    case 'ERROR':
    case 'BLOCKED':
      return 'danger';
    case 'FALLBACK':
      return 'warning';
    default:
      return 'info';
  }
}

function eventStatusLabel(status?: string | null): string {
  if (!status) return '-';
  const key = `aiGovernance.statuses.${status.toUpperCase()}`;
  return te(key) ? t(key) : status;
}

async function fetchEvents(): Promise<void> {
  eventsLoading.value = true;
  try {
    const res = await aiApi.listEvents({
      page: eventsQuery.page,
      pageSize: eventsQuery.pageSize,
      keyword: eventsQuery.keyword,
    });
    eventItems.value = res.items;
    eventsTotal.value = res.total;
  } finally {
    eventsLoading.value = false;
  }
}

function searchEvents(): void {
  eventsQuery.page = 1;
  void fetchEvents();
}

function inspectEvent(row: AiEventLog): void {
  activeEvent.value = row;
  outputRenderMode.value = 'markdown';
  drawerVisible.value = true;
}

async function copyText(text?: string | null): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    ElMessage.success(t('common.copySuccess'));
  } catch {
    // 忽略非安全上下文剪贴板权限拒绝
  }
}

// ============================================================================
// Tab 2: Department Token Quotas CRUD
// ============================================================================
const quotasLoading = ref(false);
const quotaSaving = ref(false);
const quotaItems = ref<AiQuotaPolicy[]>([]);

const quotaDialogVisible = ref(false);
const editingQuotaId = ref<EntityId | null>(null);
const quotaFormRef = ref<FormInstance>();

const dailyPresets = [
  { label: '50K', value: 50_000 },
  { label: '200K', value: 200_000 },
  { label: '1M', value: 1_000_000 },
  { label: '5M', value: 5_000_000 },
] as const;

const monthlyPresets = [
  { label: '1M', value: 1_000_000 },
  { label: '5M', value: 5_000_000 },
  { label: '20M', value: 20_000_000 },
  { label: '100M', value: 100_000_000 },
] as const;

const quotaForm = reactive<AiQuotaPolicyPayload>({
  departmentId: 0,
  dailyTokenLimit: 200_000,
  monthlyTokenLimit: 5_000_000,
  enabled: true,
  remark: '',
});

const isEditQuota = computed(() => editingQuotaId.value !== null);

const quotaRules = computed<FormRules>(() => ({
  departmentId: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  dailyTokenLimit: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  monthlyTokenLimit: [
    { required: true, message: t('common.requiredField'), trigger: 'blur' },
    {
      validator: (_rule, value: number, callback) => {
        if (value > 0 && quotaForm.dailyTokenLimit > 0 && value < quotaForm.dailyTokenLimit) {
          callback(new Error(t('aiGovernance.monthlyLessThanDailyError')));
          return;
        }
        callback();
      },
      trigger: 'change',
    },
  ],
}));

async function fetchQuotas(): Promise<void> {
  if (!canReadQuotas.value) return;
  quotasLoading.value = true;
  try {
    quotaItems.value = await aiApi.listQuotas();
  } finally {
    quotasLoading.value = false;
  }
}

function openCreateQuotaDialog(): void {
  editingQuotaId.value = null;
  quotaForm.departmentId = 0;
  quotaForm.dailyTokenLimit = 200_000;
  quotaForm.monthlyTokenLimit = 5_000_000;
  quotaForm.enabled = true;
  quotaForm.remark = '';
  quotaDialogVisible.value = true;
}

function openEditQuotaDialog(row: AiQuotaPolicy): void {
  editingQuotaId.value = row.id;
  quotaForm.departmentId = row.departmentId;
  quotaForm.dailyTokenLimit = row.dailyTokenLimit;
  quotaForm.monthlyTokenLimit = row.monthlyTokenLimit;
  quotaForm.enabled = Boolean(row.enabled);
  quotaForm.remark = row.remark || '';
  quotaDialogVisible.value = true;
}

async function handleSaveQuota(): Promise<void> {
  if (!quotaFormRef.value || quotaSaving.value) return;
  const valid = await quotaFormRef.value.validate().catch(() => false);
  if (!valid) return;

  quotaSaving.value = true;
  try {
    const rawDeptId =
      typeof quotaForm.departmentId === 'string'
        ? quotaForm.departmentId.trim()
        : quotaForm.departmentId;
    const payload: AiQuotaPolicyPayload = {
      departmentId: rawDeptId === '' ? 0 : rawDeptId,
      dailyTokenLimit: Number(quotaForm.dailyTokenLimit),
      monthlyTokenLimit: Number(quotaForm.monthlyTokenLimit),
      enabled: quotaForm.enabled,
      remark: quotaForm.remark?.trim() || undefined,
    };

    if (isEditQuota.value && editingQuotaId.value !== null) {
      await aiApi.updateQuota(editingQuotaId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await aiApi.createQuota(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    quotaDialogVisible.value = false;
    await fetchQuotas();
  } finally {
    quotaSaving.value = false;
  }
}

// ============================================================================
// Tab 3: Token Usage & Cost Summary (KPIs + ECharts)
// ============================================================================
const usageLoading = ref(false);
const usageSummary = ref<AiUsageSummary | null>(null);

const modelChartEl = ref<HTMLElement | null>(null);
const deptChartEl = ref<HTMLElement | null>(null);
let modelChartInstance: echarts.ECharts | null = null;
let deptChartInstance: echarts.ECharts | null = null;
let chartResizeObserver: ResizeObserver | null = null;

const promptSharePct = computed(() => {
  const total = usageSummary.value?.totalTokens ?? 0;
  if (total <= 0) return '0.0';
  return (((usageSummary.value?.totalPromptTokens ?? 0) / total) * 100).toFixed(1);
});

const completionSharePct = computed(() => {
  const total = usageSummary.value?.totalTokens ?? 0;
  if (total <= 0) return '0.0';
  return (((usageSummary.value?.totalCompletionTokens ?? 0) / total) * 100).toFixed(1);
});

const avgTokensPerRequest = computed(() => {
  const reqs = usageSummary.value?.totalRequests ?? 0;
  if (reqs <= 0) return '0';
  return Math.round((usageSummary.value?.totalTokens ?? 0) / reqs).toLocaleString();
});

const CHART_PALETTE = [
  '#2563eb',
  '#0ea5e9',
  '#10b981',
  '#f59e0b',
  '#8b5cf6',
  '#ec4899',
  '#14b8a6',
  '#6366f1',
];

function escapeTooltipText(raw?: string | null): string {
  return String(raw ?? '-').replace(/[&<>"']/g, (ch) => {
    switch (ch) {
      case '&':
        return '&amp;';
      case '<':
        return '&lt;';
      case '>':
        return '&gt;';
      case '"':
        return '&quot;';
      default:
        return '&#39;';
    }
  });
}

function disposeCharts(): void {
  modelChartInstance?.dispose();
  modelChartInstance = null;
  deptChartInstance?.dispose();
  deptChartInstance = null;
  chartResizeObserver?.disconnect();
  chartResizeObserver = null;
}

function renderCharts(): void {
  if (activeTab.value !== 'usage' || !usageSummary.value) {
    return;
  }

  const isDark = appStore.darkMode;
  const textPrimary = isDark ? '#f8fafc' : '#0f172a';
  const textMuted = isDark ? '#94a3b8' : '#64748b';
  const splitLineColor = isDark ? '#1f2937' : '#e2e8f0';
  const tooltipBg = isDark ? '#111827' : '#ffffff';
  const tooltipBorder = isDark ? '#334155' : '#e2e8f0';

  const byModel = [...(usageSummary.value.byModel ?? [])].sort(
    (a, b) => b.totalTokens - a.totalTokens,
  );
  const byDepartment = [...(usageSummary.value.byDepartment ?? [])].sort(
    (a, b) => b.totalTokens - a.totalTokens,
  );

  // 1. Model Token Bar Chart
  if (modelChartEl.value && byModel.length > 0) {
    if (!modelChartInstance) {
      modelChartInstance = echarts.init(modelChartEl.value);
    }
    const reversed = [...byModel].reverse();
    modelChartInstance.setOption({
      backgroundColor: 'transparent',
      tooltip: {
        trigger: 'axis',
        axisPointer: { type: 'shadow' },
        backgroundColor: tooltipBg,
        borderColor: tooltipBorder,
        textStyle: { color: textPrimary, fontSize: 12 },
        formatter: (params: unknown) => {
          const item = Array.isArray(params) ? params[0] : params;
          const idx = (item as { dataIndex?: number })?.dataIndex ?? 0;
          const row = reversed[idx];
          if (!row) return '';
          return [
            `<div style="font-weight:600;margin-bottom:4px;">${escapeTooltipText(row.modelName)}</div>`,
            `<div>${t('aiGovernance.tokens')}: <b>${formatNumber(row.totalTokens)}</b></div>`,
            `<div>${t('aiGovernance.requests')}: <b>${formatNumber(row.requests)}</b></div>`,
          ].join('');
        },
      },
      grid: {
        left: 12,
        right: 28,
        top: 12,
        bottom: 12,
        containLabel: true,
      },
      xAxis: {
        type: 'value',
        axisLabel: { color: textMuted, fontSize: 11 },
        splitLine: { lineStyle: { color: splitLineColor, type: 'dashed' } },
      },
      yAxis: {
        type: 'category',
        data: reversed.map((m) => m.modelName),
        axisLine: { lineStyle: { color: splitLineColor } },
        axisTick: { show: false },
        axisLabel: {
          color: textPrimary,
          fontSize: 11,
          width: 140,
          overflow: 'truncate',
        },
      },
      series: [
        {
          name: t('aiGovernance.tokens'),
          type: 'bar',
          barMaxWidth: 22,
          data: reversed.map((m, index) => ({
            value: m.totalTokens,
            itemStyle: {
              color: CHART_PALETTE[index % CHART_PALETTE.length],
              borderRadius: [0, 6, 6, 0],
            },
          })),
        },
      ],
    });
    modelChartInstance.resize();
  } else if (modelChartInstance) {
    modelChartInstance.dispose();
    modelChartInstance = null;
  }

  // 2. Department Token Share Donut Chart
  if (deptChartEl.value && byDepartment.length > 0) {
    if (!deptChartInstance) {
      deptChartInstance = echarts.init(deptChartEl.value);
    }
    deptChartInstance.setOption({
      backgroundColor: 'transparent',
      color: CHART_PALETTE,
      tooltip: {
        trigger: 'item',
        backgroundColor: tooltipBg,
        borderColor: tooltipBorder,
        textStyle: { color: textPrimary, fontSize: 12 },
        formatter: (params: unknown) => {
          const p = params as {
            name?: string;
            value?: number;
            percent?: number;
            data?: { requests?: number };
          };
          return [
            `<div style="font-weight:600;margin-bottom:4px;">${escapeTooltipText(p.name)}</div>`,
            `<div>${t('aiGovernance.tokens')}: <b>${formatNumber(p.value)}</b> (${p.percent ?? 0}%)</div>`,
            `<div>${t('aiGovernance.requests')}: <b>${formatNumber(p.data?.requests)}</b></div>`,
          ].join('');
        },
      },
      legend: {
        bottom: 0,
        type: 'scroll',
        textStyle: { color: textMuted, fontSize: 11 },
      },
      series: [
        {
          name: t('aiGovernance.department'),
          type: 'pie',
          radius: ['52%', '76%'],
          center: ['50%', '44%'],
          avoidLabelOverlap: true,
          itemStyle: {
            borderRadius: 6,
            borderColor: isDark ? '#111827' : '#ffffff',
            borderWidth: 2,
          },
          label: { show: false },
          emphasis: {
            label: {
              show: true,
              fontSize: 13,
              fontWeight: 600,
              color: textPrimary,
              formatter: '{d}%',
            },
          },
          data: byDepartment.map((d) => ({
            name: formatDepartment(d.departmentId),
            value: d.totalTokens,
            requests: d.requests,
          })),
        },
      ],
    });
    deptChartInstance.resize();
  } else if (deptChartInstance) {
    deptChartInstance.dispose();
    deptChartInstance = null;
  }

  // Re-observe active chart containers so newly mounted charts after empty->populated refresh also resize smoothly
  chartResizeObserver?.disconnect();
  if (modelChartEl.value || deptChartEl.value) {
    chartResizeObserver = new ResizeObserver(() => {
      modelChartInstance?.resize();
      deptChartInstance?.resize();
    });
    if (modelChartEl.value) chartResizeObserver.observe(modelChartEl.value);
    if (deptChartEl.value) chartResizeObserver.observe(deptChartEl.value);
  }
}

async function fetchUsageSummary(): Promise<void> {
  usageLoading.value = true;
  try {
    usageSummary.value = await aiApi.getUsageSummary();
    await nextTick();
    renderCharts();
  } finally {
    usageLoading.value = false;
  }
}

function handleTabChange(name: string | number): void {
  if (name === 'events') {
    void fetchEvents();
  } else if (name === 'quotas' && canReadQuotas.value) {
    void fetchQuotas();
  } else if (name === 'usage') {
    void fetchUsageSummary();
  }
}

async function fetchDepartmentsSilently(): Promise<void> {
  try {
    const tree = await systemApi.getDepartmentTree(true);
    deptList.value = flattenTree(tree);
  } catch {
    deptList.value = [];
  }
}

watch([() => appStore.darkMode, () => appStore.locale], () => {
  if (activeTab.value === 'usage') {
    void nextTick(() => renderCharts());
  }
});

onMounted(() => {
  void Promise.all([fetchDepartmentsSilently(), fetchEvents()]);
});

onBeforeUnmount(() => {
  disposeCharts();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header -->
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <ShieldAlert class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('aiGovernance.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('aiGovernance.subtitle') }}
        </p>
      </div>

      <div
        class="inline-flex items-center gap-2 px-3 py-1.5 rounded-lg text-xs border"
        style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
      >
        <ShieldCheck class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
        <span>{{ t('aiGovernance.immutableNotice') }}</span>
      </div>
    </section>

    <!-- Main 3-Tab Governance Card -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab" @tab-change="handleTabChange">
        <!-- ================================================================ -->
        <!-- Tab 1: Immutable AI Event Log                                    -->
        <!-- ================================================================ -->
        <el-tab-pane :label="t('aiGovernance.tabEvents')" name="events">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="eventsQuery.keyword"
                :placeholder="t('aiGovernance.searchEvents')"
                clearable
                class="!w-80"
                @keyup.enter="searchEvents"
                @clear="searchEvents"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button type="primary" plain @click="searchEvents">
                {{ t('common.search') }}
              </el-button>

              <el-button class="ml-auto" :loading="eventsLoading" @click="fetchEvents">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table
              v-loading="eventsLoading"
              :data="eventItems"
              row-key="id"
              class="w-full"
              @row-click="inspectEvent"
            >
              <el-table-column prop="traceId" :label="t('aiGovernance.traceId')" width="132">
                <template #default="{ row }">
                  <button
                    type="button"
                    class="bf-mono-pill !text-[11px] max-w-[112px] truncate cursor-pointer hover:opacity-80"
                    :title="row.traceId"
                    @click.stop="copyText(row.traceId)"
                  >
                    {{ row.traceId }}
                  </button>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.username')" min-width="125" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-0.5">
                    <div class="font-mono text-xs font-semibold truncate">{{ row.username }}</div>
                    <div class="text-[11px] truncate" style="color: var(--bf-text-muted);">
                      {{ formatDepartment(row.departmentId) }}
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.providerModel')" min-width="160" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-0.5">
                    <div class="font-mono text-xs font-medium truncate">{{ row.modelName }}</div>
                    <div class="font-mono text-[11px] truncate" style="color: var(--bf-text-muted);">
                      {{ row.providerCode }}
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.tokens')" width="108" align="right">
                <template #default="{ row }">
                  <el-tooltip
                    :content="`${t('aiGovernance.promptTokens')}: ${formatNumber(row.promptTokens)} · ${t('aiGovernance.completionTokens')}: ${formatNumber(row.completionTokens)}`"
                    placement="top"
                  >
                    <span class="bf-mono-pill">{{ formatNumber(row.totalTokens) }}</span>
                  </el-tooltip>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.latency')" width="88" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-secondary);">
                    {{ formatDurationMs(row.latencyMs) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.governance')" min-width="148">
                <template #default="{ row }">
                  <div class="flex flex-wrap items-center gap-1.5">
                    <el-tag
                      v-if="row.piiRedactedCount > 0"
                      size="small"
                      type="warning"
                      effect="plain"
                      round
                    >
                      <span class="inline-flex items-center gap-1">
                        <ShieldAlert class="w-3 h-3" />
                        {{ t('aiGovernance.piiCount', { count: row.piiRedactedCount }) }}
                      </span>
                    </el-tag>
                    <el-tag v-else size="small" type="success" effect="plain" round>
                      <span class="inline-flex items-center gap-1">
                        <ShieldCheck class="w-3 h-3" />
                        {{ t('aiGovernance.piiClean') }}
                      </span>
                    </el-tag>

                    <el-tag v-if="row.fallbackUsed" size="small" type="warning" effect="light" round>
                      <span class="inline-flex items-center gap-1">
                        <ArrowRightLeft class="w-3 h-3" />
                        {{ t('aiGovernance.fallbackTag') }}
                      </span>
                    </el-tag>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.status')" width="104">
                <template #default="{ row }">
                  <el-tag :type="eventStatusTagType(row.status)" size="small" effect="plain" round>
                    <span class="inline-flex items-center gap-1 whitespace-nowrap">
                      <CircleCheck v-if="row.status?.toUpperCase() === 'SUCCESS'" class="w-3 h-3" />
                      <CircleX
                        v-else-if="row.status?.toUpperCase() === 'FAILED' || row.status?.toUpperCase() === 'BLOCKED'"
                        class="w-3 h-3"
                      />
                      {{ eventStatusLabel(row.status) }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.createdAt')" width="148">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="96" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" size="small" @click.stop="inspectEvent(row)">
                    <Eye class="w-3.5 h-3.5 mr-1" />
                    {{ t('aiGovernance.inspect') }}
                  </el-button>
                </template>
              </el-table-column>
            </el-table>

            <div class="flex justify-end pt-1">
              <el-pagination
                v-model:current-page="eventsQuery.page"
                v-model:page-size="eventsQuery.pageSize"
                :total="eventsTotal"
                :page-sizes="[10, 20, 50]"
                layout="total, sizes, prev, pager, next"
                background
                @current-change="fetchEvents"
                @size-change="searchEvents"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- ================================================================ -->
        <!-- Tab 2: Department Token Quotas CRUD                              -->
        <!-- ================================================================ -->
        <el-tab-pane v-if="canReadQuotas" :label="t('aiGovernance.tabQuotas')" name="quotas">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <p class="text-xs" style="color: var(--bf-text-secondary);">
                {{ t('aiGovernance.quotasSubtitle') }}
              </p>

              <div class="flex items-center gap-2">
                <el-button :loading="quotasLoading" @click="fetchQuotas">
                  <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                  {{ t('common.refresh') }}
                </el-button>
                <el-button
                  v-permission="'ai:quota:write'"
                  type="primary"
                  @click="openCreateQuotaDialog"
                >
                  <Plus class="w-4 h-4 mr-1.5" />
                  {{ t('aiGovernance.createQuotaTitle') }}
                </el-button>
              </div>
            </div>

            <el-table
              v-loading="quotasLoading"
              :data="quotaItems"
              row-key="id"
              class="w-full"
              :empty-text="t('aiGovernance.emptyQuotas')"
            >
              <el-table-column :label="t('aiGovernance.departmentId')" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="flex items-center gap-2 min-w-0">
                    <Building2 class="w-4 h-4 shrink-0" style="color: var(--bf-accent);" />
                    <span class="font-medium text-sm truncate">{{ formatDepartment(row.departmentId) }}</span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.dailyTokenLimit')" width="148" align="right">
                <template #default="{ row }">
                  <span v-if="row.dailyTokenLimit > 0" class="bf-mono-pill">
                    {{ formatNumber(row.dailyTokenLimit) }}
                  </span>
                  <el-tag v-else size="small" type="info" effect="plain">
                    {{ t('aiGovernance.unlimited') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.monthlyTokenLimit')" width="152" align="right">
                <template #default="{ row }">
                  <span v-if="row.monthlyTokenLimit > 0" class="bf-mono-pill">
                    {{ formatNumber(row.monthlyTokenLimit) }}
                  </span>
                  <el-tag v-else size="small" type="info" effect="plain">
                    {{ t('aiGovernance.unlimited') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('aiGovernance.quotaEnabled')" width="100" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.enabled ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="remark" :label="t('common.remark')" min-width="150" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.remark || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.updatedAt')" width="148">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.updatedAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="96" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-permission="'ai:quota:write'"
                    link
                    type="primary"
                    size="small"
                    @click="openEditQuotaDialog(row)"
                  >
                    <Pencil class="w-3.5 h-3.5 mr-1" />
                    {{ t('common.edit') }}
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- ================================================================ -->
        <!-- Tab 3: Token Usage & Cost Analytics                              -->
        <!-- ================================================================ -->
        <el-tab-pane :label="t('aiGovernance.tabUsage')" name="usage">
          <div v-loading="usageLoading" class="space-y-5 pt-2">
            <div class="flex justify-end">
              <el-button :loading="usageLoading" @click="fetchUsageSummary">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <!-- KPI Cards -->
            <div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
              <div
                class="rounded-2xl p-4 border space-y-1"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                  <span>{{ t('aiGovernance.kpiTotalTokens') }}</span>
                  <Sparkles class="w-4 h-4" style="color: var(--bf-accent);" />
                </div>
                <div class="text-2xl font-bold font-mono tracking-tight">
                  {{ formatNumber(usageSummary?.totalTokens) }}
                </div>
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiGovernance.avgPerRequest', { avg: avgTokensPerRequest }) }}
                </div>
              </div>

              <div
                class="rounded-2xl p-4 border space-y-1"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                  <span>{{ t('aiGovernance.kpiPromptTokens') }}</span>
                  <Gauge class="w-4 h-4 text-sky-500" />
                </div>
                <div class="text-2xl font-bold font-mono tracking-tight">
                  {{ formatNumber(usageSummary?.totalPromptTokens) }}
                </div>
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiGovernance.shareOfTotal', { pct: promptSharePct }) }}
                </div>
              </div>

              <div
                class="rounded-2xl p-4 border space-y-1"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                  <span>{{ t('aiGovernance.kpiCompletionTokens') }}</span>
                  <Cpu class="w-4 h-4 text-emerald-500" />
                </div>
                <div class="text-2xl font-bold font-mono tracking-tight">
                  {{ formatNumber(usageSummary?.totalCompletionTokens) }}
                </div>
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiGovernance.shareOfTotal', { pct: completionSharePct }) }}
                </div>
              </div>

              <div
                class="rounded-2xl p-4 border space-y-1"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div class="flex items-center justify-between text-xs" style="color: var(--bf-text-muted);">
                  <span>{{ t('aiGovernance.kpiTotalRequests') }}</span>
                  <Activity class="w-4 h-4 text-violet-500" />
                </div>
                <div class="text-2xl font-bold font-mono tracking-tight">
                  {{ formatNumber(usageSummary?.totalRequests) }}
                </div>
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('aiGovernance.kpiTotalRequestsSub') }}
                </div>
              </div>
            </div>

            <!-- ECharts Panels -->
            <div class="grid grid-cols-1 lg:grid-cols-2 gap-4">
              <!-- By Model Bar Chart -->
              <div
                class="rounded-2xl border p-5 space-y-3"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div>
                  <h3 class="text-sm font-semibold">{{ t('aiGovernance.chartByModelTitle') }}</h3>
                  <p class="text-xs mt-0.5" style="color: var(--bf-text-muted);">
                    {{ t('aiGovernance.chartByModelSubtitle') }}
                  </p>
                </div>

                <div
                  v-if="usageSummary && usageSummary.byModel.length > 0"
                  ref="modelChartEl"
                  class="w-full h-72"
                />
                <div
                  v-else
                  class="h-72 flex items-center justify-center text-xs"
                  style="color: var(--bf-text-muted);"
                >
                  {{ t('aiGovernance.noUsageData') }}
                </div>
              </div>

              <!-- By Department Donut Chart -->
              <div
                class="rounded-2xl border p-5 space-y-3"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <div>
                  <h3 class="text-sm font-semibold">{{ t('aiGovernance.chartByDeptTitle') }}</h3>
                  <p class="text-xs mt-0.5" style="color: var(--bf-text-muted);">
                    {{ t('aiGovernance.chartByDeptSubtitle') }}
                  </p>
                </div>

                <div
                  v-if="usageSummary && usageSummary.byDepartment.length > 0"
                  ref="deptChartEl"
                  class="w-full h-72"
                />
                <div
                  v-else
                  class="h-72 flex items-center justify-center text-xs"
                  style="color: var(--bf-text-muted);"
                >
                  {{ t('aiGovernance.noUsageData') }}
                </div>
              </div>
            </div>

            <!-- Detailed Breakdown Tables -->
            <div
              v-if="usageSummary && (usageSummary.byModel.length > 0 || usageSummary.byDepartment.length > 0)"
              class="grid grid-cols-1 lg:grid-cols-2 gap-4"
            >
              <div
                class="rounded-2xl border p-4"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <el-table :data="usageSummary.byModel" size="small" class="w-full">
                  <el-table-column prop="modelName" :label="t('aiGovernance.modelName')" min-width="150">
                    <template #default="{ row }">
                      <span class="font-mono text-xs font-medium">{{ row.modelName }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('aiGovernance.requests')" width="95" align="right">
                    <template #default="{ row }">
                      <span class="font-mono text-xs">{{ formatNumber(row.requests) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('aiGovernance.tokens')" width="125" align="right">
                    <template #default="{ row }">
                      <span class="bf-mono-pill">{{ formatNumber(row.totalTokens) }}</span>
                    </template>
                  </el-table-column>
                </el-table>
              </div>

              <div
                class="rounded-2xl border p-4"
                style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
              >
                <el-table :data="usageSummary.byDepartment" size="small" class="w-full">
                  <el-table-column :label="t('aiGovernance.department')" min-width="150">
                    <template #default="{ row }">
                      <span class="text-xs font-medium">{{ formatDepartment(row.departmentId) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('aiGovernance.requests')" width="95" align="right">
                    <template #default="{ row }">
                      <span class="font-mono text-xs">{{ formatNumber(row.requests) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('aiGovernance.tokens')" width="125" align="right">
                    <template #default="{ row }">
                      <span class="bf-mono-pill">{{ formatNumber(row.totalTokens) }}</span>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- ================================================================== -->
    <!-- AI Event Detail Inspection Drawer                                  -->
    <!-- ================================================================== -->
    <el-drawer
      v-model="drawerVisible"
      :title="activeEvent ? `${t('aiGovernance.drawerTitle')} · #${activeEvent.id}` : t('aiGovernance.drawerTitle')"
      size="min(760px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div v-if="activeEvent" class="space-y-5">
        <!-- Metadata & Governance Summary Grid -->
        <div
          class="rounded-2xl border p-4 space-y-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex flex-wrap items-center gap-2">
              <el-tag :type="eventStatusTagType(activeEvent.status)" effect="plain" round>
                {{ eventStatusLabel(activeEvent.status) }}
              </el-tag>
              <el-tag
                v-if="activeEvent.piiRedactedCount > 0"
                type="warning"
                effect="plain"
                round
              >
                <span class="inline-flex items-center gap-1">
                  <ShieldAlert class="w-3 h-3" />
                  {{ t('aiGovernance.piiCount', { count: activeEvent.piiRedactedCount }) }}
                </span>
              </el-tag>
              <el-tag v-else type="success" effect="plain" round>
                <span class="inline-flex items-center gap-1">
                  <ShieldCheck class="w-3 h-3" />
                  {{ t('aiGovernance.piiClean') }}
                </span>
              </el-tag>
              <el-tag v-if="activeEvent.fallbackUsed" type="warning" effect="light" round>
                <span class="inline-flex items-center gap-1">
                  <ArrowRightLeft class="w-3 h-3" />
                  {{ t('aiGovernance.fallbackTag') }}
                </span>
              </el-tag>
            </div>

            <span class="inline-flex items-center gap-1 font-mono text-xs" style="color: var(--bf-text-muted);">
              <Clock class="w-3.5 h-3.5" />
              {{ formatDurationMs(activeEvent.latencyMs) }} · {{ formatDateTime(activeEvent.createdAt) }}
            </span>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-2.5 text-xs pt-1">
            <div class="flex items-center justify-between gap-2">
              <span style="color: var(--bf-text-muted);">{{ t('aiGovernance.traceId') }}</span>
              <button
                type="button"
                class="bf-mono-pill !text-[11px] cursor-pointer hover:opacity-80"
                @click="copyText(activeEvent.traceId)"
              >
                {{ activeEvent.traceId }}
                <Copy class="w-3 h-3 ml-1" />
              </button>
            </div>

            <div class="flex items-center justify-between gap-2">
              <span style="color: var(--bf-text-muted);">{{ t('aiGovernance.providerModel') }}</span>
              <span class="bf-mono-pill !text-[11px]">
                {{ activeEvent.providerCode }} / {{ activeEvent.modelName }}
              </span>
            </div>

            <div class="flex items-center justify-between gap-2">
              <span style="color: var(--bf-text-muted);">{{ t('aiGovernance.username') }}</span>
              <span class="font-mono font-semibold">{{ activeEvent.username }}</span>
            </div>

            <div class="flex items-center justify-between gap-2">
              <span style="color: var(--bf-text-muted);">{{ t('aiGovernance.department') }}</span>
              <span>{{ formatDepartment(activeEvent.departmentId) }}</span>
            </div>

            <div v-if="activeEvent.conversationId" class="flex items-center justify-between gap-2">
              <span style="color: var(--bf-text-muted);">{{ t('aiGovernance.conversationId') }}</span>
              <span class="font-mono">#{{ activeEvent.conversationId }}</span>
            </div>
          </div>

          <!-- Token Breakdown -->
          <div class="grid grid-cols-3 gap-2.5 pt-2 border-t" style="border-color: var(--bf-border-subtle);">
            <div class="rounded-xl p-2.5 text-center" style="background: var(--bf-bg-surface);">
              <div class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('aiGovernance.promptTokens') }}
              </div>
              <div class="font-mono font-bold text-sm mt-0.5">
                {{ formatNumber(activeEvent.promptTokens) }}
              </div>
            </div>
            <div class="rounded-xl p-2.5 text-center" style="background: var(--bf-bg-surface);">
              <div class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('aiGovernance.completionTokens') }}
              </div>
              <div class="font-mono font-bold text-sm mt-0.5">
                {{ formatNumber(activeEvent.completionTokens) }}
              </div>
            </div>
            <div class="rounded-xl p-2.5 text-center" style="background: var(--bf-bg-surface);">
              <div class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('aiGovernance.totalTokens') }}
              </div>
              <div class="font-mono font-bold text-sm mt-0.5" style="color: var(--bf-accent);">
                {{ formatNumber(activeEvent.totalTokens) }}
              </div>
            </div>
          </div>
        </div>

        <!-- Guard Summary -->
        <div
          v-if="activeEvent.guardSummary"
          class="rounded-xl border p-3.5 space-y-1"
          style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
        >
          <div class="text-xs font-semibold flex items-center gap-1.5">
            <ShieldCheck class="w-3.5 h-3.5 text-emerald-500" />
            {{ t('aiGovernance.guardSummary') }}
          </div>
          <p class="font-mono text-xs whitespace-pre-wrap" style="color: var(--bf-text-secondary);">
            {{ activeEvent.guardSummary }}
          </p>
        </div>

        <!-- Error Alert -->
        <div
          v-if="activeEvent.errorMessage"
          class="rounded-xl border border-red-500/30 bg-red-500/10 p-3.5 space-y-1 text-red-600 dark:text-red-400"
        >
          <div class="text-xs font-semibold flex items-center gap-1.5">
            <AlertTriangle class="w-3.5 h-3.5" />
            {{ t('aiGovernance.errorMessage') }}
          </div>
          <p class="font-mono text-xs whitespace-pre-wrap">{{ activeEvent.errorMessage }}</p>
        </div>

        <!-- Sanitized Model-Visible Input -->
        <div class="space-y-2">
          <div class="flex items-center justify-between gap-2">
            <div>
              <h4 class="text-xs font-semibold">{{ t('aiGovernance.sanitizedInput') }}</h4>
              <p class="text-[11px]" style="color: var(--bf-text-muted);">
                {{ t('aiGovernance.sanitizedInputHint') }}
              </p>
            </div>
            <el-button
              v-if="activeEvent.sanitizedInput"
              size="small"
              plain
              @click="copyText(activeEvent.sanitizedInput)"
            >
              <Copy class="w-3.5 h-3.5 mr-1" />
              {{ t('common.copy') }}
            </el-button>
          </div>
          <pre
            class="rounded-xl border p-3.5 text-xs font-mono whitespace-pre-wrap break-words max-h-60 overflow-y-auto m-0"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
          >{{ activeEvent.sanitizedInput || t('aiGovernance.emptyText') }}</pre>
        </div>

        <!-- Model Output -->
        <div class="space-y-2">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <h4 class="text-xs font-semibold">{{ t('aiGovernance.modelOutput') }}</h4>
            <div class="flex items-center gap-2">
              <el-radio-group v-model="outputRenderMode" size="small">
                <el-radio-button value="markdown">{{ t('aiGovernance.renderMarkdown') }}</el-radio-button>
                <el-radio-button value="raw">{{ t('aiGovernance.rawText') }}</el-radio-button>
              </el-radio-group>
              <el-button
                v-if="activeEvent.modelOutput"
                size="small"
                plain
                @click="copyText(activeEvent.modelOutput)"
              >
                <Copy class="w-3.5 h-3.5 mr-1" />
                {{ t('common.copy') }}
              </el-button>
            </div>
          </div>

          <div
            v-if="outputRenderMode === 'markdown' && activeEvent.modelOutput"
            class="rounded-xl border p-4 max-h-96 overflow-y-auto bf-markdown"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >
            <!-- eslint-disable-next-line vue/no-v-html -->
            <div v-html="renderSafeMarkdown(activeEvent.modelOutput)" />
          </div>
          <pre
            v-else
            class="rounded-xl border p-3.5 text-xs font-mono whitespace-pre-wrap break-words max-h-96 overflow-y-auto m-0"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
          >{{ activeEvent.modelOutput || t('aiGovernance.emptyText') }}</pre>
        </div>
      </div>
    </el-drawer>

    <!-- ================================================================== -->
    <!-- Create / Edit Department Quota Dialog                              -->
    <!-- ================================================================== -->
    <el-dialog
      v-model="quotaDialogVisible"
      :title="isEditQuota ? t('aiGovernance.editQuotaTitle') : t('aiGovernance.createQuotaTitle')"
      width="540px"
      destroy-on-close
    >
      <el-form ref="quotaFormRef" :model="quotaForm" :rules="quotaRules" label-position="top">
        <el-form-item :label="t('aiGovernance.departmentId')" prop="departmentId">
          <el-select
            v-if="deptList.length > 0"
            v-model="quotaForm.departmentId"
            :disabled="isEditQuota"
            :placeholder="t('aiGovernance.departmentPlaceholder')"
            filterable
            class="w-full"
          >
            <el-option :label="t('aiGovernance.globalDepartment')" :value="0" />
            <el-option
              v-for="dept in deptList"
              :key="dept.id"
              :label="`${dept.deptName} (#${dept.id})`"
              :value="dept.id"
            />
          </el-select>

          <el-input
            v-else
            v-model="quotaForm.departmentId"
            :disabled="isEditQuota"
            class="font-mono"
            placeholder="0"
          />
        </el-form-item>

        <el-form-item :label="t('aiGovernance.dailyTokenLimit')" prop="dailyTokenLimit">
          <el-input-number
            v-model="quotaForm.dailyTokenLimit"
            :min="0"
            :max="9000000000000"
            :step="10000"
            class="!w-full"
          />
          <div class="flex flex-wrap items-center gap-1.5 mt-2">
            <span class="text-[11px]" style="color: var(--bf-text-muted);">
              {{ t('aiGovernance.dailyPresets') }}:
            </span>
            <button
              v-for="preset in dailyPresets"
              :key="preset.value"
              type="button"
              class="bf-mono-pill cursor-pointer hover:opacity-80"
              @click="quotaForm.dailyTokenLimit = preset.value"
            >
              {{ preset.label }}
            </button>
          </div>
        </el-form-item>

        <el-form-item :label="t('aiGovernance.monthlyTokenLimit')" prop="monthlyTokenLimit">
          <el-input-number
            v-model="quotaForm.monthlyTokenLimit"
            :min="0"
            :max="9000000000000"
            :step="100000"
            class="!w-full"
          />
          <div class="flex flex-wrap items-center gap-1.5 mt-2">
            <span class="text-[11px]" style="color: var(--bf-text-muted);">
              {{ t('aiGovernance.monthlyPresets') }}:
            </span>
            <button
              v-for="preset in monthlyPresets"
              :key="preset.value"
              type="button"
              class="bf-mono-pill cursor-pointer hover:opacity-80"
              @click="quotaForm.monthlyTokenLimit = preset.value"
            >
              {{ preset.label }}
            </button>
          </div>
        </el-form-item>

        <el-form-item :label="t('aiGovernance.quotaEnabled')" prop="enabled">
          <div class="flex items-center gap-2">
            <el-switch v-model="quotaForm.enabled" />
            <span class="text-xs" style="color: var(--bf-text-secondary);">
              {{ quotaForm.enabled ? t('common.active') : t('common.disabled') }}
            </span>
          </div>
        </el-form-item>

        <el-form-item :label="t('common.remark')" prop="remark">
          <el-input v-model="quotaForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="quotaDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="quotaSaving" @click="handleSaveQuota">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
