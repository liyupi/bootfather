<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  Braces,
  Check,
  Clock,
  Copy,
  Cpu,
  Pencil,
  Play,
  Plug,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Trash2,
} from '@lucide/vue';
import { pluginsApi } from '@/api/plugins';
import {
  AI_BRIDGE_PLATFORM_TYPES,
  prettyFormatJson,
  type AiBridgeConnector,
  type AiBridgeConnectorPayload,
  type AiBridgeInvokeResult,
} from '@/types/plugins';
import { formatDateTime, formatDurationMs } from '@/utils/format';
import { renderSafeMarkdown } from '@/utils/markdown';

defineOptions({ name: 'AiBridgeView' });

type BridgeTab = 'connectors' | 'bench';

const { t, te } = useI18n();

const activeTab = ref<BridgeTab>('connectors');
const loading = ref(false);
const saving = ref(false);
const connectors = ref<AiBridgeConnector[]>([]);
const keyword = ref('');
const platformFilter = ref('');
const copiedKey = ref<string | null>(null);

// Session-level PII redaction telemetry for quick visual feedback
const sessionRedactedTotal = ref(0);
const lastInvokeResult = ref<AiBridgeInvokeResult | null>(null);

const enabledCount = computed(() => connectors.value.filter((c) => c.enabled).length);

const filteredConnectors = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return connectors.value.filter((item) => {
    if (platformFilter.value && item.platformType !== platformFilter.value) {
      return false;
    }
    if (!kw) return true;
    return (
      item.connectorCode.toLowerCase().includes(kw) ||
      item.connectorName.toLowerCase().includes(kw) ||
      item.endpointUrl.toLowerCase().includes(kw) ||
      (item.appId || '').toLowerCase().includes(kw) ||
      (item.remark || '').toLowerCase().includes(kw)
    );
  });
});

function platformLabel(type?: string | null): string {
  const key = `pluginAiBridge.platforms.${type || ''}`;
  return type && te(key) ? t(key) : type || '-';
}

function platformTagType(type?: string | null): 'primary' | 'success' | 'warning' | 'info' {
  switch ((type || '').toUpperCase()) {
    case 'DIFY_WORKFLOW':
      return 'primary';
    case 'RAGFLOW_RETRIEVER':
      return 'success';
    case 'BAILIAN_APP':
      return 'warning';
    default:
      return 'info';
  }
}

async function copyText(text: string, marker: string): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    copiedKey.value = marker;
    ElMessage.success(t('common.copySuccess'));
    window.setTimeout(() => {
      if (copiedKey.value === marker) {
        copiedKey.value = null;
      }
    }, 1800);
  } catch {
    // 非安全上下文忽略剪贴板权限拒绝
  }
}

async function fetchConnectors(): Promise<void> {
  loading.value = true;
  try {
    const list = await pluginsApi.listBridgeConnectors();
    connectors.value = Array.isArray(list) ? list : [];
    if (
      connectors.value.length > 0 &&
      (selectedConnectorId.value === null ||
        !connectors.value.some((c) => c.id === selectedConnectorId.value))
    ) {
      selectedConnectorId.value = connectors.value[0]?.id ?? null;
    }
  } finally {
    loading.value = false;
  }
}

// ============================================================================
// Connector CRUD Dialog
// ============================================================================
const DEFAULT_ENDPOINT_PLACEHOLDER = 'https://api.dify.ai/v1/workflows/run';

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const editingKeyMasked = ref<string | null>(null);
const formRef = ref<FormInstance>();

const connectorForm = reactive<{
  connectorCode: string;
  connectorName: string;
  platformType: string;
  endpointUrl: string;
  appId: string;
  apiKey: string;
  piiMaskingEnabled: boolean;
  timeoutSeconds: number;
  enabled: boolean;
  remark: string;
}>({
  connectorCode: '',
  connectorName: '',
  platformType: 'DIFY_WORKFLOW',
  endpointUrl: '',
  appId: '',
  apiKey: '',
  piiMaskingEnabled: true,
  timeoutSeconds: 30,
  enabled: true,
  remark: '',
});

const isEdit = computed(() => editingId.value !== null);

const formRules = computed<FormRules>(() => ({
  connectorCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  connectorName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  platformType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  endpointUrl: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function openCreateDialog(): void {
  editingId.value = null;
  editingKeyMasked.value = null;
  connectorForm.connectorCode = '';
  connectorForm.connectorName = '';
  connectorForm.platformType = 'DIFY_WORKFLOW';
  connectorForm.endpointUrl = 'https://api.dify.ai/v1';
  connectorForm.appId = '';
  connectorForm.apiKey = '';
  connectorForm.piiMaskingEnabled = true;
  connectorForm.timeoutSeconds = 30;
  connectorForm.enabled = true;
  connectorForm.remark = '';
  dialogVisible.value = true;
}

function openEditDialog(row: AiBridgeConnector): void {
  editingId.value = row.id;
  editingKeyMasked.value = row.apiKeyMasked ?? null;
  connectorForm.connectorCode = row.connectorCode;
  connectorForm.connectorName = row.connectorName;
  connectorForm.platformType = row.platformType || 'DIFY_WORKFLOW';
  connectorForm.endpointUrl = row.endpointUrl;
  connectorForm.appId = row.appId || '';
  connectorForm.apiKey = '';
  connectorForm.piiMaskingEnabled = true;
  connectorForm.timeoutSeconds = row.timeoutSeconds || 30;
  connectorForm.enabled = Boolean(row.enabled);
  connectorForm.remark = row.remark || '';
  dialogVisible.value = true;
}

function handlePlatformChange(nextPlatform: string): void {
  if (isEdit.value) return;
  if (nextPlatform === 'DIFY_WORKFLOW') {
    connectorForm.endpointUrl = 'https://api.dify.ai/v1';
  } else if (nextPlatform === 'RAGFLOW_RETRIEVER') {
    connectorForm.endpointUrl = 'https://ragflow.example.com';
  } else if (nextPlatform === 'BAILIAN_APP') {
    connectorForm.endpointUrl = 'https://dashscope.aliyuncs.com';
  }
}

async function handleSaveConnector(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload: AiBridgeConnectorPayload = {
      connectorCode: connectorForm.connectorCode.trim(),
      connectorName: connectorForm.connectorName.trim(),
      platformType: connectorForm.platformType,
      endpointUrl: connectorForm.endpointUrl.trim(),
      appId: connectorForm.appId.trim() || undefined,
      apiKey: connectorForm.apiKey.trim() || undefined,
      piiMaskingEnabled: connectorForm.piiMaskingEnabled,
      timeoutSeconds: Number(connectorForm.timeoutSeconds) || 30,
      enabled: connectorForm.enabled,
      remark: connectorForm.remark.trim() || undefined,
    };

    if (isEdit.value && editingId.value !== null) {
      await pluginsApi.updateBridgeConnector(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await pluginsApi.createBridgeConnector(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    dialogVisible.value = false;
    await fetchConnectors();
  } finally {
    saving.value = false;
  }
}

async function handleDeleteConnector(row: AiBridgeConnector): Promise<void> {
  await pluginsApi.deleteBridgeConnector(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchConnectors();
}

// ============================================================================
// Live Invoke Test Bench
// ============================================================================
const selectedConnectorId = ref<number | null>(null);
const benchQuery = ref('');
const benchInputsText = ref('{}');
const invoking = ref(false);
const outputMode = ref<'markdown' | 'raw'>('markdown');

function parseInputsJson(raw: string): {
  valid: boolean;
  value?: Record<string, unknown>;
  error?: string;
} {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { valid: true, value: undefined };
  }
  try {
    const parsed: unknown = JSON.parse(trimmed);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { valid: false, error: t('pluginAiBridge.bench.inputsInvalidJson') };
    }
    return { valid: true, value: parsed as Record<string, unknown> };
  } catch (err) {
    return {
      valid: false,
      error: err instanceof Error ? err.message : t('pluginAiBridge.bench.inputsInvalidJson'),
    };
  }
}

const inputsValidation = computed(() => parseInputsJson(benchInputsText.value));

function formatBenchInputs(): void {
  const check = parseInputsJson(benchInputsText.value);
  if (check.valid && check.value) {
    benchInputsText.value = JSON.stringify(check.value, null, 2);
  }
}

function loadPiiTestSample(): void {
  benchQuery.value = t('pluginAiBridge.bench.starterPiiQuery');
  benchInputsText.value = JSON.stringify(
    {
      channel: 'admin-console',
      piiGuard: true,
    },
    null,
    2,
  );
}

function openBenchForConnector(row: AiBridgeConnector): void {
  selectedConnectorId.value = row.id;
  activeTab.value = 'bench';
  if (!benchQuery.value.trim()) {
    loadPiiTestSample();
  }
}

async function handleRunInvoke(): Promise<void> {
  if (selectedConnectorId.value === null || invoking.value) return;
  const query = benchQuery.value.trim();
  if (!query) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  const check = parseInputsJson(benchInputsText.value);
  if (!check.valid) {
    ElMessage.warning(check.error || t('pluginAiBridge.bench.inputsInvalidJson'));
    return;
  }

  invoking.value = true;
  try {
    const res = await pluginsApi.invokeBridgeConnector(selectedConnectorId.value, {
      query,
      inputs: check.value,
    });
    lastInvokeResult.value = res;
    sessionRedactedTotal.value += Math.max(0, Number(res.piiRedactedCount) || 0);
  } finally {
    invoking.value = false;
  }
}

onMounted(() => {
  void fetchConnectors();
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
            <Plug class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('pluginAiBridge.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('pluginAiBridge.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="loading" @click="fetchConnectors">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>

        <el-button
          v-permission="'plugin:aibridge:write'"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1" />
          {{ t('pluginAiBridge.createConnector') }}
        </el-button>
      </div>
    </section>

    <!-- KPI Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginAiBridge.kpiTotal') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ connectors.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginAiBridge.kpiTotalSub', { enabled: enabledCount }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <Plug class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginAiBridge.kpiPlatforms') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ AI_BRIDGE_PLATFORM_TYPES.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginAiBridge.kpiPlatformsSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <Cpu class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginAiBridge.kpiPiiShield') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ sessionRedactedTotal }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginAiBridge.kpiPiiShieldSub', { count: sessionRedactedTotal }) }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <ShieldAlert class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginAiBridge.kpiLastLatency') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ lastInvokeResult ? formatDurationMs(lastInvokeResult.latencyMs) : '-' }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginAiBridge.kpiLastLatencySub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <Clock class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Main 2-Tab Card -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- Tab 1: Connectors CRUD -->
        <el-tab-pane :label="t('pluginAiBridge.tabConnectors')" name="connectors">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="keyword"
                :placeholder="t('pluginAiBridge.searchPlaceholder')"
                clearable
                class="!w-80"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-select
                v-model="platformFilter"
                clearable
                :placeholder="t('pluginAiBridge.filterPlatformAll')"
                class="!w-52"
              >
                <el-option
                  v-for="pt in AI_BRIDGE_PLATFORM_TYPES"
                  :key="pt"
                  :label="platformLabel(pt)"
                  :value="pt"
                />
              </el-select>
            </div>

            <el-table
              v-loading="loading"
              :data="filteredConnectors"
              row-key="id"
              class="w-full"
              :empty-text="t('pluginAiBridge.emptyConnectors')"
            >
              <el-table-column :label="t('pluginAiBridge.connectorName')" min-width="155" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="font-medium text-sm truncate">{{ row.connectorName }}</div>
                    <div class="flex items-center gap-1.5 flex-wrap">
                      <span class="bf-mono-pill">{{ row.connectorCode }}</span>
                      <span v-if="row.appId" class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
                        {{ t('pluginAiBridge.appIdPrefix', { id: row.appId }) }}
                      </span>
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginAiBridge.platformType')" width="128">
                <template #default="{ row }">
                  <el-tag :type="platformTagType(row.platformType)" effect="plain" size="small">
                    {{ platformLabel(row.platformType) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginAiBridge.endpointUrl')" min-width="160" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="space-y-1">
                    <div class="text-xs font-mono truncate" :title="row.endpointUrl">
                      {{ row.endpointUrl }}
                    </div>
                    <div v-if="row.apiKeyMasked" class="text-[11px] font-mono truncate" style="color: var(--bf-text-muted);">
                      {{ t('pluginAiBridge.keyPrefix', { masked: row.apiKeyMasked }) }}
                    </div>
                  </div>
                </template>
              </el-table-column>

              <el-table-column :label="t('pluginAiBridge.piiMaskingEnabled')" width="92" align="center">
                <template #default="{ row }">
                  <el-tag
                    :type="row.piiMaskingEnabled !== false ? 'success' : 'info'"
                    effect="plain"
                    size="small"
                  >
                    {{ row.piiMaskingEnabled !== false ? t('common.yes') : t('common.no') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.status')" width="76" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain">
                    {{ row.enabled ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.updatedAt')" width="138">
                <template #default="{ row }">
                  <span class="text-xs font-mono whitespace-nowrap" style="color: var(--bf-text-secondary);">
                    {{ formatDateTime(row.updatedAt || row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="175" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5 flex-wrap [&_.el-button+.el-button]:!ml-0">
                    <el-button size="small" type="primary" link @click="openBenchForConnector(row)">
                      <Play class="w-3.5 h-3.5 mr-1" />
                      {{ t('pluginAiBridge.invokeAction') }}
                    </el-button>

                    <el-button
                      v-permission="'plugin:aibridge:write'"
                      size="small"
                      link
                      @click="openEditDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'plugin:aibridge:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('pluginAiBridge.deleteConfirm', { name: row.connectorName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteConnector(row)"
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

        <!-- Tab 2: Live Invoke Test Bench -->
        <el-tab-pane :label="t('pluginAiBridge.tabTestBench')" name="bench">
          <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 pt-2">
            <!-- Left Input Form -->
            <div
              class="lg:col-span-5 rounded-xl border p-4 space-y-4"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="space-y-1.5">
                <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
                  {{ t('pluginAiBridge.bench.selectConnector') }}
                </label>
                <el-select
                  v-model="selectedConnectorId"
                  :placeholder="t('pluginAiBridge.bench.selectConnectorPlaceholder')"
                  class="w-full"
                >
                  <el-option
                    v-for="item in connectors"
                    :key="item.id"
                    :label="`${item.connectorName} (${item.connectorCode})`"
                    :value="item.id"
                  >
                    <div class="flex items-center justify-between gap-2">
                      <span class="truncate">{{ item.connectorName }}</span>
                      <el-tag :type="platformTagType(item.platformType)" size="small" effect="plain">
                        {{ platformLabel(item.platformType) }}
                      </el-tag>
                    </div>
                  </el-option>
                </el-select>
              </div>

              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <label class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                    {{ t('pluginAiBridge.bench.queryLabel') }}
                  </label>
                  <el-button size="small" link type="primary" @click="loadPiiTestSample">
                    <Sparkles class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginAiBridge.bench.starterPiiSample') }}
                  </el-button>
                </div>
                <el-input
                  v-model="benchQuery"
                  type="textarea"
                  :rows="5"
                  :placeholder="t('pluginAiBridge.bench.queryPlaceholder')"
                />
              </div>

              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <label class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                    {{ t('pluginAiBridge.bench.inputsLabel') }}
                  </label>
                  <el-button size="small" link @click="formatBenchInputs">
                    <Braces class="w-3.5 h-3.5 mr-1" />
                    {{ t('pluginAiBridge.bench.formatJson') }}
                  </el-button>
                </div>
                <el-input
                  v-model="benchInputsText"
                  type="textarea"
                  :rows="4"
                  class="font-mono text-xs"
                  :placeholder="t('pluginAiBridge.bench.inputsPlaceholder')"
                />
                <div v-if="!inputsValidation.valid" class="text-xs text-red-500">
                  {{ inputsValidation.error }}
                </div>
              </div>

              <el-button
                type="primary"
                class="w-full"
                :loading="invoking"
                :disabled="selectedConnectorId === null || !inputsValidation.valid"
                @click="handleRunInvoke"
              >
                <Play class="w-4 h-4 mr-1.5" />
                {{ invoking ? t('pluginAiBridge.bench.invoking') : t('pluginAiBridge.bench.runInvoke') }}
              </el-button>
            </div>

            <!-- Right Receipt & Output Inspector -->
            <div
              class="lg:col-span-7 rounded-xl border p-4 flex flex-col gap-4"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center justify-between gap-2 flex-wrap">
                <div class="text-sm font-semibold">{{ t('pluginAiBridge.bench.resultTitle') }}</div>

                <div v-if="lastInvokeResult" class="flex items-center gap-2 flex-wrap">
                  <span class="bf-mono-pill">{{ lastInvokeResult.connectorCode }}</span>
                  <el-tag
                    :type="platformTagType(lastInvokeResult.platformType)"
                    size="small"
                    effect="plain"
                  >
                    {{ platformLabel(lastInvokeResult.platformType) }}
                  </el-tag>
                  <el-tag
                    :type="lastInvokeResult.piiRedactedCount > 0 ? 'warning' : 'success'"
                    size="small"
                    effect="dark"
                  >
                    <span class="inline-flex items-center gap-1">
                      <ShieldAlert v-if="lastInvokeResult.piiRedactedCount > 0" class="w-3 h-3" />
                      <ShieldCheck v-else class="w-3 h-3" />
                      {{
                        lastInvokeResult.piiRedactedCount > 0
                          ? t('pluginAiBridge.bench.piiRedactedBadge', {
                              count: lastInvokeResult.piiRedactedCount,
                            })
                          : t('pluginAiBridge.bench.piiCleanBadge')
                      }}
                    </span>
                  </el-tag>
                  <el-tag size="small" type="info" effect="plain">
                    {{
                      t('pluginAiBridge.bench.latencyBadge', {
                        duration: formatDurationMs(lastInvokeResult.latencyMs),
                      })
                    }}
                  </el-tag>
                </div>
              </div>

              <div
                v-if="!lastInvokeResult"
                class="flex-1 min-h-[260px] flex flex-col items-center justify-center text-center px-6 py-10 rounded-xl border border-dashed"
                style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
              >
                <Plug class="w-8 h-8 mb-3 opacity-60" />
                <p class="text-sm max-w-md">{{ t('pluginAiBridge.bench.emptyResult') }}</p>
              </div>

              <template v-else>
                <div class="space-y-2">
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                      {{ t('pluginAiBridge.bench.outputLabel') }}
                    </span>
                    <div class="flex items-center gap-2">
                      <el-radio-group v-model="outputMode" size="small">
                        <el-radio-button value="markdown">
                          {{ t('pluginAiBridge.bench.markdownView') }}
                        </el-radio-button>
                        <el-radio-button value="raw">
                          {{ t('pluginAiBridge.bench.rawView') }}
                        </el-radio-button>
                      </el-radio-group>
                      <el-button
                        size="small"
                        plain
                        @click="copyText(lastInvokeResult.output || '', 'bridge-out')"
                      >
                        <Check v-if="copiedKey === 'bridge-out'" class="w-3.5 h-3.5 mr-1 text-emerald-500" />
                        <Copy v-else class="w-3.5 h-3.5 mr-1" />
                        {{ t('common.copy') }}
                      </el-button>
                    </div>
                  </div>

                  <div
                    class="rounded-xl border p-4 max-h-[340px] overflow-y-auto"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
                  >
                    <div
                      v-if="outputMode === 'markdown'"
                      class="bf-markdown"
                      v-html="renderSafeMarkdown(lastInvokeResult.output || '')"
                    />
                    <pre
                      v-else
                      class="text-xs font-mono whitespace-pre-wrap break-words m-0"
                      style="color: var(--bf-text-primary);"
                    >{{ lastInvokeResult.output }}</pre>
                  </div>
                </div>

                <div v-if="lastInvokeResult.rawMetadata" class="space-y-1.5">
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-xs font-medium" style="color: var(--bf-text-secondary);">
                      {{ t('pluginAiBridge.bench.rawMetadataLabel') }}
                    </span>
                    <el-button
                      size="small"
                      link
                      @click="copyText(prettyFormatJson(lastInvokeResult.rawMetadata), 'bridge-meta')"
                    >
                      <Copy class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.copy') }}
                    </el-button>
                  </div>
                  <pre
                    class="rounded-xl border p-3 text-xs font-mono overflow-x-auto max-h-52 m-0"
                    style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
                  >{{ prettyFormatJson(lastInvokeResult.rawMetadata) }}</pre>
                </div>
              </template>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- Connector Create / Edit Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? t('pluginAiBridge.editConnector') : t('pluginAiBridge.createConnector')"
      width="620px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="connectorForm" :rules="formRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginAiBridge.connectorCode')" prop="connectorCode">
            <el-input
              v-model="connectorForm.connectorCode"
              :disabled="isEdit"
              :placeholder="t('pluginAiBridge.connectorCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('pluginAiBridge.connectorName')" prop="connectorName">
            <el-input
              v-model="connectorForm.connectorName"
              :placeholder="t('pluginAiBridge.connectorNamePlaceholder')"
            />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <el-form-item :label="t('pluginAiBridge.platformType')" prop="platformType">
            <el-select
              v-model="connectorForm.platformType"
              class="w-full"
              @change="handlePlatformChange"
            >
              <el-option
                v-for="pt in AI_BRIDGE_PLATFORM_TYPES"
                :key="pt"
                :label="platformLabel(pt)"
                :value="pt"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('pluginAiBridge.appId')" prop="appId">
            <el-input
              v-model="connectorForm.appId"
              :placeholder="t('pluginAiBridge.appIdPlaceholder')"
            />
          </el-form-item>
        </div>

        <el-form-item :label="t('pluginAiBridge.endpointUrl')" prop="endpointUrl">
          <el-input
            v-model="connectorForm.endpointUrl"
            :placeholder="DEFAULT_ENDPOINT_PLACEHOLDER"
          />
        </el-form-item>

        <el-form-item :label="t('pluginAiBridge.apiKey')" prop="apiKey">
          <el-input
            v-model="connectorForm.apiKey"
            type="password"
            show-password
            :placeholder="t('pluginAiBridge.apiKeyPlaceholder')"
          />
          <div v-if="isEdit && editingKeyMasked" class="text-xs mt-1" style="color: var(--bf-text-muted);">
            {{ t('pluginAiBridge.apiKeyKeepHint', { masked: editingKeyMasked }) }}
          </div>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <el-form-item :label="t('pluginAiBridge.timeoutSeconds')">
            <el-input-number v-model="connectorForm.timeoutSeconds" :min="5" :max="180" class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('pluginAiBridge.piiMaskingEnabled')">
            <el-switch v-model="connectorForm.piiMaskingEnabled" disabled />
          </el-form-item>

          <el-form-item :label="t('pluginAiBridge.enabled')">
            <el-switch v-model="connectorForm.enabled" />
          </el-form-item>
        </div>

        <el-form-item :label="t('common.remark')">
          <el-input v-model="connectorForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSaveConnector">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
