<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  Activity,
  Clock,
  Coins,
  Cpu,
  Globe,
  KeyRound,
  LayoutGrid,
  List,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  Server,
  ShieldCheck,
  Sparkles,
  Trash2,
} from '@lucide/vue';
import { aiApi } from '@/api/ai';
import { useAuthStore } from '@/stores/auth';
import {
  AI_PROVIDER_TYPES,
  type AiProvider,
  type AiProviderPayload,
  type AiProviderType,
  type EntityId,
  type ProviderConnectivityResult,
} from '@/types/ai';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'AiModelsView' });

interface ProviderPreset {
  baseUrl: string;
  defaultModel: string;
  timeoutSeconds: number;
  priority: number;
  inputPricePer1m: number;
  outputPricePer1m: number;
}

const PROVIDER_PRESETS: Record<AiProviderType, ProviderPreset> = {
  DEEPSEEK: {
    baseUrl: 'https://api.deepseek.com',
    defaultModel: 'deepseek-chat',
    timeoutSeconds: 60,
    priority: 10,
    inputPricePer1m: 2,
    outputPricePer1m: 8,
  },
  DASHSCOPE: {
    baseUrl: 'https://dashscope.aliyuncs.com',
    defaultModel: 'qwen-plus',
    timeoutSeconds: 60,
    priority: 20,
    inputPricePer1m: 4,
    outputPricePer1m: 12,
  },
  VOLCENGINE: {
    baseUrl: 'https://ark.cn-beijing.volces.com/api/v3',
    defaultModel: 'doubao-1-5-pro-32k',
    timeoutSeconds: 60,
    priority: 30,
    inputPricePer1m: 0.8,
    outputPricePer1m: 2,
  },
  ZHIPU: {
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    defaultModel: 'glm-4-plus',
    timeoutSeconds: 60,
    priority: 40,
    inputPricePer1m: 5,
    outputPricePer1m: 5,
  },
  OPENAI_COMPATIBLE: {
    baseUrl: 'https://api.openai.com/v1',
    defaultModel: 'gpt-4o-mini',
    timeoutSeconds: 60,
    priority: 50,
    inputPricePer1m: 1.1,
    outputPricePer1m: 4.4,
  },
  OLLAMA: {
    baseUrl: 'http://localhost:11434',
    defaultModel: 'qwen2.5:7b',
    timeoutSeconds: 90,
    priority: 60,
    inputPricePer1m: 0,
    outputPricePer1m: 0,
  },
  OFFLINE_MOCK: {
    baseUrl: 'mock://bootfather-local',
    defaultModel: 'bootfather-offline-mock',
    timeoutSeconds: 15,
    priority: 100,
    inputPricePer1m: 0,
    outputPricePer1m: 0,
  },
};

const { t, te } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const saving = ref(false);
const togglingId = ref<EntityId | null>(null);
const testingId = ref<EntityId | null>(null);
const connectivityResults = reactive<Record<string, ProviderConnectivityResult>>({});
const providers = ref<AiProvider[]>([]);
const keyword = ref('');
const filterType = ref<string>('');
const viewMode = ref<'cards' | 'table'>('cards');

const dialogVisible = ref(false);
const editingId = ref<EntityId | null>(null);
const editingMaskedKey = ref<string | null>(null);
const formRef = ref<FormInstance>();

const form = reactive<{
  providerCode: string;
  providerName: string;
  providerType: AiProviderType | string;
  baseUrl: string;
  apiKey: string;
  defaultModel: string;
  priority: number;
  enabled: boolean;
  timeoutSeconds: number;
  inputPricePer1m: number;
  outputPricePer1m: number;
  remark: string;
}>({
  providerCode: '',
  providerName: '',
  providerType: 'DEEPSEEK',
  baseUrl: PROVIDER_PRESETS.DEEPSEEK.baseUrl,
  apiKey: '',
  defaultModel: PROVIDER_PRESETS.DEEPSEEK.defaultModel,
  priority: PROVIDER_PRESETS.DEEPSEEK.priority,
  enabled: true,
  timeoutSeconds: PROVIDER_PRESETS.DEEPSEEK.timeoutSeconds,
  inputPricePer1m: PROVIDER_PRESETS.DEEPSEEK.inputPricePer1m,
  outputPricePer1m: PROVIDER_PRESETS.DEEPSEEK.outputPricePer1m,
  remark: '',
});

const canWrite = computed(() => authStore.hasPermission('ai:provider:write'));
const isEditMode = computed(() => editingId.value !== null);

const sortedProviders = computed(() =>
  [...providers.value].sort(
    (a, b) => a.priority - b.priority || String(a.id).localeCompare(String(b.id)),
  ),
);

const primaryProvider = computed(
  () => sortedProviders.value.find((p) => p.enabled) ?? null,
);

const enabledCount = computed(() => providers.value.filter((p) => p.enabled).length);

const ecosystemCount = computed(() => new Set(providers.value.map((p) => p.providerType)).size);

const filteredProviders = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return sortedProviders.value.filter((p) => {
    if (filterType.value && p.providerType !== filterType.value) {
      return false;
    }
    if (!kw) return true;
    return (
      p.providerName.toLowerCase().includes(kw) ||
      p.providerCode.toLowerCase().includes(kw) ||
      p.defaultModel.toLowerCase().includes(kw) ||
      (p.baseUrl || '').toLowerCase().includes(kw) ||
      (p.remark || '').toLowerCase().includes(kw)
    );
  });
});

const rules = computed<FormRules>(() => ({
  providerCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  providerName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  providerType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
  baseUrl: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  defaultModel: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function providerTypeLabel(type?: string | null): string {
  if (!type) return '-';
  const key = `aiModels.types.${type}`;
  return te(key) ? t(key) : type;
}

function providerTypeTagType(
  type?: string | null,
): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  switch (type) {
    case 'DEEPSEEK':
      return 'primary';
    case 'DASHSCOPE':
    case 'VOLCENGINE':
      return 'warning';
    case 'ZHIPU':
    case 'OLLAMA':
      return 'success';
    case 'OFFLINE_MOCK':
      return 'info';
    default:
      return 'primary';
  }
}

function handleProviderTypeChange(type: string): void {
  if (isEditMode.value) return;
  const preset = PROVIDER_PRESETS[type as AiProviderType];
  if (!preset) return;
  form.baseUrl = preset.baseUrl;
  form.defaultModel = preset.defaultModel;
  form.timeoutSeconds = preset.timeoutSeconds;
  form.priority = preset.priority;
  form.inputPricePer1m = preset.inputPricePer1m;
  form.outputPricePer1m = preset.outputPricePer1m;
}

function formatPriceRmb(val?: number | null): string {
  const num = Number(val ?? 0);
  if (!Number.isFinite(num) || num <= 0) return '¥0';
  if (num % 1 === 0) return `¥${num.toFixed(0)}`;
  // 保留最多 4 位有效小数，防止低单价模型（如 ¥0.0025/1M）被四舍五入为 ¥0.00
  const trimmed = num.toFixed(4).replace(/0+$/, '').replace(/\.$/, '');
  const decimals = trimmed.includes('.') ? (trimmed.split('.')[1]?.length ?? 0) : 0;
  return `¥${decimals < 2 ? num.toFixed(2) : trimmed}`;
}

async function handleTestConnectivity(row: AiProvider): Promise<void> {
  if (testingId.value !== null) return;
  testingId.value = row.id;
  try {
    const res = await aiApi.testProviderConnectivity(row.id);
    connectivityResults[String(row.id)] = res;
    if (res.reachable) {
      ElMessage.success(
        t('aiModels.testSuccess', {
          name: row.providerName,
          latency: res.latencyMs,
        }),
      );
    } else {
      ElMessage.warning(
        t('aiModels.testUnreachable', {
          name: row.providerName,
          message: res.message,
        }),
      );
    }
  } finally {
    testingId.value = null;
  }
}

async function fetchProviders(): Promise<void> {
  loading.value = true;
  try {
    providers.value = await aiApi.listProviders();
  } finally {
    loading.value = false;
  }
}

function openCreateDialog(): void {
  editingId.value = null;
  editingMaskedKey.value = null;
  form.providerCode = '';
  form.providerName = '';
  form.providerType = 'DEEPSEEK';
  form.baseUrl = PROVIDER_PRESETS.DEEPSEEK.baseUrl;
  form.apiKey = '';
  form.defaultModel = PROVIDER_PRESETS.DEEPSEEK.defaultModel;
  form.priority = PROVIDER_PRESETS.DEEPSEEK.priority;
  form.enabled = true;
  form.timeoutSeconds = PROVIDER_PRESETS.DEEPSEEK.timeoutSeconds;
  form.inputPricePer1m = PROVIDER_PRESETS.DEEPSEEK.inputPricePer1m;
  form.outputPricePer1m = PROVIDER_PRESETS.DEEPSEEK.outputPricePer1m;
  form.remark = '';
  dialogVisible.value = true;
}

function openEditDialog(row: AiProvider): void {
  editingId.value = row.id;
  editingMaskedKey.value = row.apiKeyMasked ?? null;
  form.providerCode = row.providerCode;
  form.providerName = row.providerName;
  form.providerType = row.providerType;
  form.baseUrl = row.baseUrl;
  form.apiKey = '';
  form.defaultModel = row.defaultModel;
  form.priority = row.priority;
  form.enabled = Boolean(row.enabled);
  form.timeoutSeconds = row.timeoutSeconds || 60;
  form.inputPricePer1m = Number(row.inputPricePer1m ?? 0);
  form.outputPricePer1m = Number(row.outputPricePer1m ?? 0);
  form.remark = row.remark || '';
  dialogVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload: AiProviderPayload = {
      providerCode: form.providerCode.trim(),
      providerName: form.providerName.trim(),
      providerType: form.providerType,
      baseUrl: form.baseUrl.trim(),
      defaultModel: form.defaultModel.trim(),
      priority: Number(form.priority) || 50,
      enabled: form.enabled,
      timeoutSeconds: Number(form.timeoutSeconds) || 60,
      inputPricePer1m: Number(form.inputPricePer1m ?? 0),
      outputPricePer1m: Number(form.outputPricePer1m ?? 0),
      remark: form.remark.trim() || undefined,
    };

    if (form.apiKey.trim()) {
      payload.apiKey = form.apiKey.trim();
    }

    if (isEditMode.value && editingId.value !== null) {
      await aiApi.updateProvider(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await aiApi.createProvider(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchProviders();
  } finally {
    saving.value = false;
  }
}

async function handleToggleEnabled(row: AiProvider, nextEnabled: boolean): Promise<void> {
  if (!canWrite.value || togglingId.value !== null) return;
  togglingId.value = row.id;
  try {
    await aiApi.updateProvider(row.id, {
      providerCode: row.providerCode,
      providerName: row.providerName,
      providerType: row.providerType,
      baseUrl: row.baseUrl,
      defaultModel: row.defaultModel,
      priority: row.priority,
      enabled: nextEnabled,
      timeoutSeconds: row.timeoutSeconds,
      inputPricePer1m: Number(row.inputPricePer1m ?? 0),
      outputPricePer1m: Number(row.outputPricePer1m ?? 0),
      remark: row.remark || undefined,
    });
    row.enabled = nextEnabled;
    ElMessage.success(t('aiModels.toggleSuccess', { name: row.providerName }));
    await fetchProviders();
  } finally {
    togglingId.value = null;
  }
}

async function handleDelete(row: AiProvider): Promise<void> {
  await aiApi.deleteProvider(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchProviders();
}

onMounted(() => {
  void fetchProviders();
});
</script>

<template>
  <div class="space-y-5">
    <!-- Page Header -->
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Cpu class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('aiModels.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('aiModels.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2.5">
        <div
          class="hidden md:inline-flex items-center gap-2 px-3 py-1.5 rounded-lg text-xs border"
          style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
        >
          <ShieldCheck class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
          <span>{{ t('aiModels.failoverNotice') }}</span>
        </div>

        <el-button
          v-permission="'ai:provider:write'"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('aiModels.createTitle') }}
        </el-button>
      </div>
    </section>

    <!-- Overview KPI Strip -->
    <section class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      <div class="bf-card p-4">
        <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('aiModels.statTotal') }}</div>
        <div class="text-2xl font-bold mt-1 font-mono">{{ providers.length }}</div>
      </div>

      <div class="bf-card p-4">
        <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('aiModels.statEnabled') }}</div>
        <div class="text-2xl font-bold mt-1 font-mono text-emerald-600 dark:text-emerald-400">
          {{ enabledCount }}
        </div>
      </div>

      <div class="bf-card p-4">
        <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('aiModels.statPrimary') }}</div>
        <div class="text-base font-semibold mt-1 truncate">
          {{ primaryProvider ? primaryProvider.providerName : t('aiModels.noPrimary') }}
        </div>
        <div v-if="primaryProvider" class="text-xs font-mono mt-0.5 truncate" style="color: var(--bf-text-muted);">
          P{{ primaryProvider.priority }} · {{ primaryProvider.defaultModel }}
        </div>
      </div>

      <div class="bf-card p-4">
        <div class="text-xs" style="color: var(--bf-text-muted);">{{ t('aiModels.statEcosystems') }}</div>
        <div class="text-2xl font-bold mt-1 font-mono">{{ ecosystemCount }}</div>
      </div>
    </section>

    <!-- Main Filter & Content Surface -->
    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="keyword"
          :placeholder="t('aiModels.searchPlaceholder')"
          clearable
          class="!w-72"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <el-select
          v-model="filterType"
          :placeholder="t('aiModels.filterTypePlaceholder')"
          clearable
          class="!w-52"
        >
          <el-option :label="t('aiModels.allTypes')" value="" />
          <el-option
            v-for="ptype in AI_PROVIDER_TYPES"
            :key="ptype"
            :label="providerTypeLabel(ptype)"
            :value="ptype"
          />
        </el-select>

        <div class="ml-auto flex items-center gap-2">
          <el-button-group size="small">
            <el-button
              :type="viewMode === 'cards' ? 'primary' : 'default'"
              :title="t('aiModels.viewCards')"
              @click="viewMode = 'cards'"
            >
              <LayoutGrid class="w-3.5 h-3.5" />
            </el-button>
            <el-button
              :type="viewMode === 'table' ? 'primary' : 'default'"
              :title="t('aiModels.viewTable')"
              @click="viewMode = 'table'"
            >
              <List class="w-3.5 h-3.5" />
            </el-button>
          </el-button-group>

          <el-button :loading="loading" @click="fetchProviders">
            <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
            {{ t('common.refresh') }}
          </el-button>
        </div>
      </div>

      <!-- Cards View -->
      <div
        v-if="viewMode === 'cards'"
        v-loading="loading"
        class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4"
      >
        <div
          v-for="item in filteredProviders"
          :key="item.id"
          class="rounded-2xl border p-4 flex flex-col justify-between gap-4 transition-all"
          :style="
            item.enabled
              ? 'background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);'
              : 'background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); opacity: 0.78;'
          "
        >
          <div class="space-y-3">
            <!-- Top Row: Type & Priority + Switch -->
            <div class="flex items-start justify-between gap-2">
              <div class="flex flex-wrap items-center gap-1.5">
                <el-tag
                  :type="providerTypeTagType(item.providerType)"
                  size="small"
                  effect="plain"
                  class="font-mono"
                >
                  {{ providerTypeLabel(item.providerType) }}
                </el-tag>
                <span class="bf-mono-pill !text-[11px]">P{{ item.priority }}</span>
                <el-tag
                  v-if="primaryProvider?.id === item.id"
                  size="small"
                  type="success"
                  effect="light"
                  round
                >
                  <span class="inline-flex items-center gap-1">
                    <Sparkles class="w-3 h-3" />
                    {{ t('aiModels.primaryTag') }}
                  </span>
                </el-tag>
              </div>

              <el-switch
                :model-value="item.enabled"
                size="small"
                :loading="togglingId === item.id"
                :disabled="!canWrite || togglingId !== null"
                @change="(val: string | number | boolean) => handleToggleEnabled(item, Boolean(val))"
              />
            </div>

            <!-- Title & Code -->
            <div>
              <h3 class="font-semibold text-sm truncate" style="color: var(--bf-text-primary);">
                {{ item.providerName }}
              </h3>
              <div class="mt-1">
                <span class="bf-mono-pill !text-[11px]">{{ item.providerCode }}</span>
              </div>
            </div>

            <!-- Technical Metadata -->
            <div class="space-y-1.5 text-xs pt-1" style="color: var(--bf-text-secondary);">
              <div class="flex items-center gap-2 min-w-0">
                <Server class="w-3.5 h-3.5 shrink-0" style="color: var(--bf-text-muted);" />
                <span class="font-mono truncate">{{ item.defaultModel }}</span>
              </div>

              <div class="flex items-center gap-2 min-w-0">
                <Globe class="w-3.5 h-3.5 shrink-0" style="color: var(--bf-text-muted);" />
                <el-tooltip :content="item.baseUrl" placement="top">
                  <span class="font-mono truncate">{{ item.baseUrl }}</span>
                </el-tooltip>
              </div>

              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2 min-w-0">
                  <KeyRound class="w-3.5 h-3.5 shrink-0" style="color: var(--bf-text-muted);" />
                  <span class="font-mono truncate">
                    {{ item.apiKeyMasked || t('aiModels.apiKeyUnset') }}
                  </span>
                </div>
                <span class="inline-flex items-center gap-1 font-mono shrink-0" style="color: var(--bf-text-muted);">
                  <Clock class="w-3 h-3" />
                  {{ item.timeoutSeconds }}{{ t('aiModels.timeoutUnit') }}
                </span>
              </div>
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2 min-w-0">
                  <Coins class="w-3.5 h-3.5 shrink-0" style="color: var(--bf-text-muted);" />
                  <span class="font-mono truncate">
                    {{ t('aiModels.pricingPair', { input: formatPriceRmb(item.inputPricePer1m), output: formatPriceRmb(item.outputPricePer1m) }) }}
                  </span>
                </div>
                <el-tag
                  v-if="connectivityResults[String(item.id)]"
                  :type="connectivityResults[String(item.id)]?.reachable ? 'success' : 'danger'"
                  size="small"
                  effect="plain"
                  round
                >
                  {{
                    connectivityResults[String(item.id)]?.reachable
                      ? `${connectivityResults[String(item.id)]?.latencyMs}ms`
                      : connectivityResults[String(item.id)]?.status
                  }}
                </el-tag>
              </div>
            </div>

            <p
              v-if="item.remark"
              class="text-xs line-clamp-2 pt-1 border-t"
              style="color: var(--bf-text-muted); border-color: var(--bf-border-subtle);"
            >
              {{ item.remark }}
            </p>
          </div>

          <!-- Footer Actions -->
          <div
            class="flex flex-wrap items-center justify-between gap-x-2 gap-y-1.5 pt-3 border-t text-xs"
            style="border-color: var(--bf-border-subtle);"
          >
            <span class="font-mono text-[11px] whitespace-nowrap shrink-0" style="color: var(--bf-text-muted);">
              {{ formatDateTime(item.updatedAt) }}
            </span>

            <div class="flex items-center gap-1 shrink-0">
              <el-button
                v-permission="'ai:provider:read'"
                link
                type="success"
                size="small"
                :loading="testingId === item.id"
                :disabled="testingId !== null && testingId !== item.id"
                @click="handleTestConnectivity(item)"
              >
                <Activity v-if="testingId !== item.id" class="w-3.5 h-3.5 mr-1" />
                {{ t('aiModels.testConnectivity') }}
              </el-button>

              <el-button
                v-permission="'ai:provider:write'"
                link
                type="primary"
                size="small"
                @click="openEditDialog(item)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="'ai:provider:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('aiModels.deleteConfirm', { name: item.providerName })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(item)"
                >
                  <template #reference>
                    <el-button link type="danger" size="small">
                      <Trash2 class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.delete') }}
                    </el-button>
                  </template>
                </el-popconfirm>
              </span>
            </div>
          </div>
        </div>
      </div>

      <!-- Compact Table View -->
      <el-table
        v-else
        v-loading="loading"
        :data="filteredProviders"
        row-key="id"
        class="w-full"
      >
        <el-table-column :label="t('aiModels.priority')" width="78" align="center">
          <template #default="{ row }">
            <span class="bf-mono-pill">P{{ row.priority }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="providerName" :label="t('aiModels.providerName')" min-width="155" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="space-y-0.5">
              <div class="font-medium flex items-center gap-1.5">
                <span class="truncate">{{ row.providerName }}</span>
                <el-tag
                  v-if="primaryProvider?.id === row.id"
                  size="small"
                  type="success"
                  effect="plain"
                  round
                  class="shrink-0"
                >
                  {{ t('aiModels.primaryTag') }}
                </el-tag>
              </div>
              <div class="font-mono text-[11px] truncate" style="color: var(--bf-text-muted);">
                {{ row.providerCode }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="providerType" :label="t('aiModels.providerType')" width="142">
          <template #default="{ row }">
            <el-tag :type="providerTypeTagType(row.providerType)" size="small" effect="plain">
              {{ providerTypeLabel(row.providerType) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="defaultModel" :label="t('aiModels.defaultModel')" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.defaultModel }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="baseUrl" :label="t('aiModels.baseUrl')" min-width="165" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
              {{ row.baseUrl }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="apiKeyMasked" :label="t('aiModels.apiKeyMasked')" width="132" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
              {{ row.apiKeyMasked || t('aiModels.apiKeyUnset') }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('aiModels.pricingColumn')" width="145">
          <template #default="{ row }">
            <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-secondary);">
              {{ formatPriceRmb(row.inputPricePer1m) }} / {{ formatPriceRmb(row.outputPricePer1m) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="timeoutSeconds" :label="t('aiModels.timeoutSeconds')" width="82" align="right">
          <template #default="{ row }">
            <span class="font-mono text-xs">{{ row.timeoutSeconds }}{{ t('aiModels.timeoutUnit') }}</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.status')" width="82" align="center">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled"
              size="small"
              :loading="togglingId === row.id"
              :disabled="!canWrite || togglingId !== null"
              @change="(val: string | number | boolean) => handleToggleEnabled(row, Boolean(val))"
            />
          </template>
        </el-table-column>

        <el-table-column :label="t('common.updatedAt')" width="148">
          <template #default="{ row }">
            <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
              {{ formatDateTime(row.updatedAt) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="205" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <el-button
                v-permission="'ai:provider:read'"
                link
                type="success"
                size="small"
                :loading="testingId === row.id"
                :disabled="testingId !== null && testingId !== row.id"
                @click="handleTestConnectivity(row)"
              >
                <Activity v-if="testingId !== row.id" class="w-3.5 h-3.5 mr-1" />
                {{ t('aiModels.testConnectivity') }}
              </el-button>

              <el-button
                v-permission="'ai:provider:write'"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="'ai:provider:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('aiModels.deleteConfirm', { name: row.providerName })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button link type="danger" size="small">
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
    </section>

    <!-- Add / Edit Provider Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('aiModels.editTitle') : t('aiModels.createTitle')"
      width="620px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('aiModels.providerType')" prop="providerType">
            <el-select
              v-model="form.providerType"
              class="w-full"
              @change="handleProviderTypeChange"
            >
              <el-option
                v-for="ptype in AI_PROVIDER_TYPES"
                :key="ptype"
                :label="providerTypeLabel(ptype)"
                :value="ptype"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('aiModels.providerCode')" prop="providerCode">
            <el-input
              v-model="form.providerCode"
              :disabled="isEditMode"
              :placeholder="t('aiModels.providerCodePlaceholder')"
              autocomplete="off"
            />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('aiModels.providerName')" prop="providerName">
            <el-input
              v-model="form.providerName"
              :placeholder="t('aiModels.providerNamePlaceholder')"
              autocomplete="off"
            />
          </el-form-item>

          <el-form-item :label="t('aiModels.defaultModel')" prop="defaultModel">
            <el-input
              v-model="form.defaultModel"
              :placeholder="t('aiModels.defaultModelPlaceholder')"
              autocomplete="off"
            />
          </el-form-item>
        </div>

        <el-form-item :label="t('aiModels.baseUrl')" prop="baseUrl">
          <el-input
            v-model="form.baseUrl"
            :placeholder="t('aiModels.baseUrlPlaceholder')"
            autocomplete="off"
          />
          <div v-if="!isEditMode" class="text-[11px] mt-1" style="color: var(--bf-text-muted);">
            {{ t('aiModels.presetApplied') }}
          </div>
        </el-form-item>

        <el-form-item :label="t('aiModels.apiKey')" prop="apiKey">
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            :placeholder="isEditMode ? t('aiModels.apiKeyEditPlaceholder') : t('aiModels.apiKeyPlaceholder')"
            autocomplete="new-password"
          />
          <div
            v-if="isEditMode && editingMaskedKey"
            class="mt-1.5 flex items-center gap-2 text-[11px]"
            style="color: var(--bf-text-muted);"
          >
            <span>{{ t('aiModels.apiKeyMasked') }}:</span>
            <span class="bf-mono-pill !text-[11px]">{{ editingMaskedKey }}</span>
          </div>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-x-4">
          <el-form-item :label="t('aiModels.priority')" prop="priority">
            <el-input-number v-model="form.priority" :min="1" :max="9999" :value-on-clear="50" class="!w-full" />
            <div class="text-[11px] mt-1" style="color: var(--bf-text-muted);">
              {{ t('aiModels.priorityHint') }}
            </div>
          </el-form-item>

          <el-form-item :label="t('aiModels.timeoutSeconds')" prop="timeoutSeconds">
            <el-input-number v-model="form.timeoutSeconds" :min="5" :max="300" :value-on-clear="60" class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="enabled">
            <div class="h-8 flex items-center gap-2">
              <el-switch v-model="form.enabled" />
              <span class="text-xs" style="color: var(--bf-text-secondary);">
                {{ form.enabled ? t('aiModels.enabled') : t('aiModels.disabled') }}
              </span>
            </div>
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('aiModels.inputPricePer1m')" prop="inputPricePer1m">
            <el-input-number
              v-model="form.inputPricePer1m"
              :min="0"
              :max="10000"
              :precision="4"
              :step="0.5"
              class="!w-full"
            />
          </el-form-item>

          <el-form-item :label="t('aiModels.outputPricePer1m')" prop="outputPricePer1m">
            <el-input-number
              v-model="form.outputPricePer1m"
              :min="0"
              :max="10000"
              :precision="4"
              :step="0.5"
              class="!w-full"
            />
          </el-form-item>
        </div>

        <el-form-item :label="t('common.remark')" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
