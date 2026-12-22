<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage } from 'element-plus';
import {
  Bell,
  Check,
  CheckCircle2,
  Copy,
  ExternalLink,
  Link2,
  RefreshCw,
  Send,
  Share2,
  Sparkles,
  Unlink,
  Users,
} from '@lucide/vue';
import { pluginsApi } from '@/api/plugins';
import SocialBrandIcon from '@/components/SocialBrandIcon.vue';
import { BRAND_CONFIG } from '@/config/brand';
import {
  SOCIAL_PROVIDER_CODES,
  prettyFormatJson,
  type SocialBindingItem,
  type SocialBotNotifyResult,
  type SocialProviderInfo,
} from '@/types/plugins';
import { formatDateTime, formatDurationMs } from '@/utils/format';

defineOptions({ name: 'SocialSsoView' });

type SocialTab = 'sso' | 'bot';

const { t, te } = useI18n();

const activeTab = ref<SocialTab>('sso');
const loadingProviders = ref(false);
const loadingBindings = ref(false);
const providers = ref<SocialProviderInfo[]>([]);
const bindings = ref<SocialBindingItem[]>([]);
const copiedMarker = ref<string | null>(null);

function isProviderEnabled(provider: SocialProviderInfo): boolean {
  return provider.enabled !== false;
}

const enabledProviderCount = computed(() => providers.value.filter((p) => isProviderEnabled(p)).length);

const botPlatforms = ['WECOM', 'DINGTALK', 'FEISHU'] as const;

function normalizeSocialProviderKey(code?: string | null): string {
  const upper = (code || '').toUpperCase();
  return upper === 'WECHAT_MP' ? 'WECHAT' : upper;
}

function providerDisplayTitle(item: SocialProviderInfo): string {
  return item.displayName || item.providerName || providerLabel(item.providerCode);
}

function providerLabel(code?: string | null): string {
  const normalized = normalizeSocialProviderKey(code);
  const key = `pluginSocial.providers.${normalized}`;
  return normalized && te(key) ? t(key) : code || '-';
}

function providerTagType(code?: string | null): 'success' | 'primary' | 'warning' | 'info' {
  switch (normalizeSocialProviderKey(code)) {
    case 'WECHAT':
      return 'success';
    case 'WECOM':
      return 'primary';
    case 'DINGTALK':
      return 'warning';
    case 'FEISHU':
      return 'info';
    default:
      return 'info';
  }
}

function providerAccentStyle(code?: string | null): string {
  switch (normalizeSocialProviderKey(code)) {
    case 'WECHAT':
      return 'background: rgba(16, 185, 129, 0.12); color: #10b981;';
    case 'WECOM':
      return 'background: rgba(37, 99, 235, 0.12); color: #2563eb;';
    case 'DINGTALK':
      return 'background: rgba(245, 158, 11, 0.12); color: #d97706;';
    case 'FEISHU':
      return 'background: rgba(139, 92, 246, 0.12); color: #7c3aed;';
    default:
      return 'background: var(--bf-accent-soft); color: var(--bf-accent);';
  }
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

async function fetchProviders(): Promise<void> {
  loadingProviders.value = true;
  try {
    const list = await pluginsApi.listSocialProviders();
    providers.value = Array.isArray(list) ? list : [];
  } finally {
    loadingProviders.value = false;
  }
}

async function fetchBindings(): Promise<void> {
  loadingBindings.value = true;
  try {
    const list = await pluginsApi.listSocialBindings();
    bindings.value = Array.isArray(list) ? list : [];
  } finally {
    loadingBindings.value = false;
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([fetchProviders(), fetchBindings()]);
}

async function handleUnbind(row: SocialBindingItem): Promise<void> {
  await pluginsApi.deleteSocialBinding(row.id);
  ElMessage.success(t('pluginSocial.unbindSuccess'));
  await fetchBindings();
}

// ============================================================================
// Authorize URL Generator Dialog
// ============================================================================
const authUrlDialogVisible = ref(false);
const generatingAuthUrl = ref(false);
const authUrlForm = reactive({
  providerCode: 'WECOM',
  redirectUri: `${window.location.origin}/auth/social/callback`,
});
const generatedAuthUrl = ref('');
const generatedState = ref('');

function openAuthUrlDialog(providerCode: string): void {
  authUrlForm.providerCode = providerCode;
  authUrlForm.redirectUri = `${window.location.origin}/auth/social/callback`;
  generatedAuthUrl.value = '';
  generatedState.value = '';
  authUrlDialogVisible.value = true;
}

const SOCIAL_PENDING_PROVIDER_KEY = 'bf_social_pending_provider';
const SOCIAL_PENDING_PROVIDER_CTX_KEY = 'bf_social_pending_provider_ctx';

function persistPendingSocialContext(providerCode: string): void {
  const normalized = providerCode.trim().toUpperCase();
  if (!normalized) return;
  try {
    sessionStorage.setItem(SOCIAL_PENDING_PROVIDER_KEY, normalized);
    localStorage.setItem(
      SOCIAL_PENDING_PROVIDER_CTX_KEY,
      JSON.stringify({
        provider: normalized,
        redirect: '/plugins/social',
        intent: 'bind',
        ts: Date.now(),
      }),
    );
  } catch {
    // 忽略无痕模式下的本地存储限制
  }
}

async function handleGenerateAuthUrl(): Promise<void> {
  if (generatingAuthUrl.value) return;
  if (!authUrlForm.redirectUri.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  generatingAuthUrl.value = true;
  try {
    const res = await pluginsApi.createSocialAuthorizeUrl({
      providerCode: authUrlForm.providerCode,
      redirectUri: authUrlForm.redirectUri.trim(),
    });
    if (typeof res === 'string') {
      generatedAuthUrl.value = res;
      generatedState.value = '';
    } else {
      generatedAuthUrl.value = res.authorizeUrl || res.url || '';
      generatedState.value = res.state || '';
    }
    if (generatedAuthUrl.value) {
      persistPendingSocialContext(authUrlForm.providerCode);
    }
  } finally {
    generatingAuthUrl.value = false;
  }
}

// ============================================================================
// Offline Simulate Callback Bind Dialog
// ============================================================================
const simulateDialogVisible = ref(false);
const simulatingBind = ref(false);
const simulateForm = reactive({
  providerCode: 'WECOM',
  authCode: '',
  externalNickname: '',
});

function openSimulateDialog(providerCode: string): void {
  simulateForm.providerCode = providerCode;
  simulateForm.authCode = `mock-${providerCode.toLowerCase()}-${Date.now().toString().slice(-5)}`;
  simulateForm.externalNickname = '';
  simulateDialogVisible.value = true;
}

async function handleSimulateCallback(): Promise<void> {
  if (simulatingBind.value) return;
  if (!simulateForm.authCode.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  simulatingBind.value = true;
  try {
    await pluginsApi.simulateSocialCallback({
      providerCode: simulateForm.providerCode,
      authCode: simulateForm.authCode.trim(),
      externalNickname: simulateForm.externalNickname.trim() || undefined,
    });
    ElMessage.success(
      t('pluginSocial.simulateDialog.bindSuccess', {
        provider: providerLabel(simulateForm.providerCode),
      }),
    );
    simulateDialogVisible.value = false;
    await fetchBindings();
  } finally {
    simulatingBind.value = false;
  }
}

// ============================================================================
// Tab 2: Enterprise Group Bot Notification Console
// ============================================================================
const botSending = ref(false);
const botForm = reactive({
  channelCode: 'WECOM',
  webhookUrl: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=demo-webhook-key',
  title: '',
  markdownContent: '',
});
const botReceipt = ref<SocialBotNotifyResult | null>(null);

const botDeliveredOk = computed(() => {
  if (!botReceipt.value) return false;
  if (typeof botReceipt.value.delivered === 'boolean') {
    return botReceipt.value.delivered;
  }
  return botReceipt.value.success !== false;
});

function applyBotPreset(preset: 'alert' | 'hitl' | 'pay'): void {
  if (preset === 'alert') {
    botForm.title = t('pluginSocial.bot.presetAlertTitle', { brand: BRAND_CONFIG.name });
    botForm.markdownContent = t('pluginSocial.bot.presetAlertContent');
  } else if (preset === 'hitl') {
    botForm.title = t('pluginSocial.bot.presetHitlTitle', { brand: BRAND_CONFIG.name });
    botForm.markdownContent = t('pluginSocial.bot.presetHitlContent');
  } else {
    botForm.title = t('pluginSocial.bot.presetPayTitle', { brand: BRAND_CONFIG.name });
    botForm.markdownContent = t('pluginSocial.bot.presetPayContent');
  }
}

async function handleSendBotNotify(): Promise<void> {
  if (botSending.value) return;
  if (
    !botForm.webhookUrl.trim() ||
    !botForm.title.trim() ||
    !botForm.markdownContent.trim()
  ) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }

  botSending.value = true;
  try {
    botReceipt.value = await pluginsApi.sendSocialBotNotify({
      channelCode: botForm.channelCode,
      webhookUrl: botForm.webhookUrl.trim(),
      title: botForm.title.trim(),
      markdownContent: botForm.markdownContent.trim(),
    });
    if (botDeliveredOk.value) {
      ElMessage.success(t('pluginSocial.bot.sendSuccess'));
    } else {
      ElMessage.warning(botReceipt.value.message || t('common.requestFailed'));
    }
  } finally {
    botSending.value = false;
  }
}

onMounted(() => {
  applyBotPreset('hitl');
  void refreshAll();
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
            <Share2 class="w-5 h-5" />
          </div>
          <h1 class="text-xl font-semibold tracking-tight">{{ t('pluginSocial.title') }}</h1>
        </div>
        <p class="text-sm mt-1.5" style="color: var(--bf-text-secondary);">
          {{ t('pluginSocial.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2 flex-wrap">
        <el-button :loading="loadingProviders || loadingBindings" @click="refreshAll">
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
            {{ t('pluginSocial.kpiProviders') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ providers.length || SOCIAL_PROVIDER_CODES.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.kpiProvidersSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-blue-500/10 text-blue-600 dark:text-blue-400"
        >
          <Share2 class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.kpiEnabledProviders') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ enabledProviderCount }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.kpiEnabledProvidersSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
        >
          <CheckCircle2 class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.kpiBindings') }}
          </div>
          <div class="text-2xl font-semibold font-mono tracking-tight">
            {{ bindings.length }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.kpiBindingsSub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-violet-500/10 text-violet-600 dark:text-violet-400"
        >
          <Users class="w-4 h-4" />
        </div>
      </div>

      <div class="bf-card p-4 flex items-start justify-between gap-3">
        <div class="min-w-0 space-y-1">
          <div class="text-xs font-medium" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.kpiBotReady') }}
          </div>
          <div class="text-xl font-semibold tracking-tight">
            {{ t('pluginSocial.kpiBotReadyValue') }}
          </div>
          <div class="text-xs" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.kpiBotReadySub') }}
          </div>
        </div>
        <div
          class="w-9 h-9 rounded-lg flex items-center justify-center shrink-0 bg-amber-500/10 text-amber-600 dark:text-amber-400"
        >
          <Bell class="w-4 h-4" />
        </div>
      </div>
    </section>

    <!-- Main 2-Tab Card -->
    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- Tab 1: SSO Providers & Bindings -->
        <el-tab-pane :label="t('pluginSocial.tabProvidersAndBindings')" name="sso">
          <div class="space-y-6 pt-2">
            <!-- Provider Cards -->
            <div class="space-y-3">
              <div class="text-sm font-semibold">{{ t('pluginSocial.providersSectionTitle') }}</div>

              <div
                v-loading="loadingProviders"
                class="grid grid-cols-1 md:grid-cols-2 2xl:grid-cols-4 gap-4"
              >
                <div
                  v-for="item in providers"
                  :key="item.providerCode"
                  class="rounded-xl border p-4 flex flex-col justify-between gap-4 transition-colors min-w-0"
                  style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
                >
                  <div class="space-y-2.5">
                    <div class="flex items-start justify-between gap-2">
                      <div class="flex items-center gap-2.5 min-w-0">
                        <div
                          class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0"
                          :style="providerAccentStyle(item.providerCode)"
                        >
                          <SocialBrandIcon :provider="item.providerCode" class="w-5 h-5" />
                        </div>
                        <div class="min-w-0">
                          <div class="font-semibold text-sm leading-snug">
                            {{ providerDisplayTitle(item) }}
                          </div>
                          <div
                            class="text-[11px] font-mono shrink-0 whitespace-nowrap"
                            style="color: var(--bf-text-muted);"
                          >
                            {{ item.providerCode }}
                          </div>
                        </div>
                      </div>

                      <el-tag
                        :type="isProviderEnabled(item) ? 'success' : 'info'"
                        size="small"
                        effect="plain"
                        class="shrink-0 whitespace-nowrap"
                      >
                        {{
                          isProviderEnabled(item)
                            ? t('pluginSocial.providerEnabled')
                            : t('pluginSocial.providerDisabled')
                        }}
                      </el-tag>
                    </div>

                    <p
                      v-if="item.description"
                      class="text-xs leading-relaxed m-0"
                      style="color: var(--bf-text-secondary);"
                    >
                      {{ item.description }}
                    </p>

                    <div v-if="item.appIdMasked" class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
                      AppID: {{ item.appIdMasked }}
                    </div>
                  </div>

                  <div
                    class="flex flex-wrap items-center gap-2 pt-2 border-t [&_.el-button+.el-button]:!ml-0"
                    style="border-color: var(--bf-border-subtle);"
                  >
                    <el-button
                      size="small"
                      class="flex-1 min-w-[116px]"
                      plain
                      @click="openAuthUrlDialog(item.providerCode)"
                    >
                      <Link2 class="w-3.5 h-3.5 mr-1 shrink-0" />
                      {{ t('pluginSocial.genAuthUrl') }}
                    </el-button>

                    <el-button
                      v-permission="'plugin:social:write'"
                      size="small"
                      type="primary"
                      plain
                      class="flex-1 min-w-[116px]"
                      @click="openSimulateDialog(item.providerCode)"
                    >
                      <Sparkles class="w-3.5 h-3.5 mr-1 shrink-0" />
                      {{ t('pluginSocial.simulateBind') }}
                    </el-button>
                  </div>
                </div>
              </div>
            </div>

            <!-- Bindings List -->
            <div class="space-y-3">
              <div class="text-sm font-semibold">{{ t('pluginSocial.bindingsSectionTitle') }}</div>

              <el-table
                v-loading="loadingBindings"
                :data="bindings"
                row-key="id"
                class="w-full"
                :empty-text="t('pluginSocial.emptyBindings')"
              >
                <el-table-column :label="t('pluginSocial.providerCode')" width="160">
                  <template #default="{ row }">
                    <div class="inline-flex items-center gap-1.5">
                      <SocialBrandIcon :provider="row.providerCode" class="w-4 h-4 shrink-0" />
                      <el-tag :type="providerTagType(row.providerCode)" size="small" effect="plain">
                        {{ providerLabel(row.providerCode) }}
                      </el-tag>
                    </div>
                  </template>
                </el-table-column>

                <el-table-column :label="t('pluginSocial.username')" min-width="140">
                  <template #default="{ row }">
                    <span class="font-medium text-sm">
                      {{ row.username || (row.userId ? `#${row.userId}` : '-') }}
                    </span>
                  </template>
                </el-table-column>

                <el-table-column :label="t('pluginSocial.externalNickname')" min-width="160">
                  <template #default="{ row }">
                    <span>{{ row.externalNickname || '-' }}</span>
                  </template>
                </el-table-column>

                <el-table-column :label="t('pluginSocial.externalUserId')" min-width="220">
                  <template #default="{ row }">
                    <span class="bf-mono-pill">
                      {{ row.externalUserId || row.openId || row.unionId || '-' }}
                    </span>
                  </template>
                </el-table-column>

                <el-table-column :label="t('pluginSocial.boundAt')" width="170">
                  <template #default="{ row }">
                    <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
                      {{ formatDateTime(row.boundAt || row.createdAt) }}
                    </span>
                  </template>
                </el-table-column>

                <el-table-column :label="t('common.actions')" width="120" fixed="right">
                  <template #default="{ row }">
                    <span v-permission="'plugin:social:write'" class="inline-flex">
                      <el-popconfirm
                        :title="
                          t('pluginSocial.unbindConfirm', {
                            provider: providerLabel(row.providerCode),
                            nickname: row.externalNickname || row.externalUserId || row.openId || '-',
                          })
                        "
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleUnbind(row)"
                      >
                        <template #reference>
                          <el-button
                            size="small"
                            type="danger"
                            link
                          >
                            <Unlink class="w-3.5 h-3.5 mr-1" />
                            {{ t('pluginSocial.unbindAction') }}
                          </el-button>
                        </template>
                      </el-popconfirm>
                    </span>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Enterprise Bot Notification Console -->
        <el-tab-pane :label="t('pluginSocial.tabBotConsole')" name="bot">
          <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 pt-2">
            <div
              class="lg:col-span-7 rounded-xl border p-4 space-y-4"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div>
                <div class="text-sm font-semibold">{{ t('pluginSocial.bot.title') }}</div>
                <p class="text-xs mt-1 m-0" style="color: var(--bf-text-secondary);">
                  {{ t('pluginSocial.bot.subtitle') }}
                </p>
              </div>

              <div class="flex items-center gap-2 flex-wrap">
                <el-button size="small" plain @click="applyBotPreset('alert')">
                  {{ t('pluginSocial.bot.presetAlert') }}
                </el-button>
                <el-button size="small" plain @click="applyBotPreset('hitl')">
                  {{ t('pluginSocial.bot.presetHitl') }}
                </el-button>
                <el-button size="small" plain @click="applyBotPreset('pay')">
                  {{ t('pluginSocial.bot.presetPay') }}
                </el-button>
              </div>

              <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
                <div class="space-y-1.5">
                  <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
                    {{ t('pluginSocial.bot.providerLabel') }}
                  </label>
                  <el-select v-model="botForm.channelCode" class="w-full">
                    <el-option
                      v-for="bp in botPlatforms"
                      :key="bp"
                      :label="providerLabel(bp)"
                      :value="bp"
                    />
                  </el-select>
                </div>

                <div class="sm:col-span-2 space-y-1.5">
                  <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
                    {{ t('pluginSocial.bot.webhookUrlLabel') }}
                  </label>
                  <el-input
                    v-model="botForm.webhookUrl"
                    :placeholder="t('pluginSocial.bot.webhookUrlPlaceholder')"
                  />
                </div>
              </div>

              <div class="space-y-1.5">
                <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
                  {{ t('pluginSocial.bot.titleLabel') }}
                </label>
                <el-input
                  v-model="botForm.title"
                  :placeholder="t('pluginSocial.bot.titlePlaceholder')"
                />
              </div>

              <div class="space-y-1.5">
                <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
                  {{ t('pluginSocial.bot.contentLabel') }}
                </label>
                <el-input
                  v-model="botForm.markdownContent"
                  type="textarea"
                  :rows="5"
                  :placeholder="t('pluginSocial.bot.contentPlaceholder')"
                />
              </div>

              <el-button
                v-permission="'plugin:social:write'"
                type="primary"
                :loading="botSending"
                @click="handleSendBotNotify"
              >
                <Send class="w-4 h-4 mr-1.5" />
                {{ botSending ? t('pluginSocial.bot.sending') : t('pluginSocial.bot.sendBtn') }}
              </el-button>
            </div>

            <div
              class="lg:col-span-5 rounded-xl border p-4 flex flex-col gap-3"
              style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="text-sm font-semibold">{{ t('pluginSocial.bot.receiptTitle') }}</div>
                <div v-if="botReceipt" class="flex items-center gap-1.5">
                  <el-tag
                    :type="botDeliveredOk ? 'success' : 'danger'"
                    size="small"
                    effect="plain"
                  >
                    {{ botDeliveredOk ? t('pluginSocial.bot.statusDelivered') : t('pluginSocial.bot.statusFailed') }}
                  </el-tag>
                  <el-tag v-if="botReceipt.latencyMs" size="small" type="info" effect="plain">
                    {{ formatDurationMs(botReceipt.latencyMs) }}
                  </el-tag>
                </div>
              </div>

              <div
                v-if="!botReceipt"
                class="flex-1 min-h-[240px] flex flex-col items-center justify-center text-center px-6 py-8 rounded-xl border border-dashed"
                style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
              >
                <Bell class="w-8 h-8 mb-2 opacity-60" />
                <p class="text-xs leading-relaxed m-0">{{ t('pluginSocial.bot.emptyReceipt') }}</p>
              </div>

              <pre
                v-else
                class="flex-1 rounded-xl border p-3.5 text-xs font-mono whitespace-pre-wrap break-all m-0 overflow-y-auto"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
              >{{ prettyFormatJson(botReceipt) }}</pre>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- Generate OAuth2 Authorize URL Dialog -->
    <el-dialog
      v-model="authUrlDialogVisible"
      :title="t('pluginSocial.authUrlDialog.title')"
      width="560px"
    >
      <div class="space-y-4">
        <div class="flex items-center gap-2">
          <span class="text-xs" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.authUrlDialog.providerLabel') }}:
          </span>
          <el-tag :type="providerTagType(authUrlForm.providerCode)" size="small" effect="plain">
            {{ providerLabel(authUrlForm.providerCode) }}
          </el-tag>
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.authUrlDialog.redirectUriLabel') }}
          </label>
          <el-input
            v-model="authUrlForm.redirectUri"
            :placeholder="t('pluginSocial.authUrlDialog.redirectUriPlaceholder')"
          />
        </div>

        <el-button
          type="primary"
          :loading="generatingAuthUrl"
          @click="handleGenerateAuthUrl"
        >
          <Link2 class="w-4 h-4 mr-1.5" />
          {{ t('pluginSocial.authUrlDialog.generateBtn') }}
        </el-button>

        <div v-if="generatedAuthUrl" class="space-y-2 pt-2 border-t" style="border-color: var(--bf-border-subtle);">
          <div class="flex items-center justify-between gap-2">
            <span class="text-xs font-medium" style="color: var(--bf-text-secondary);">
              {{ t('pluginSocial.authUrlDialog.resultUrlLabel') }}
            </span>
            <div class="flex items-center gap-1.5">
              <el-button size="small" plain @click="copyText(generatedAuthUrl, 'social-auth-url')">
                <Check v-if="copiedMarker === 'social-auth-url'" class="w-3.5 h-3.5 mr-1 text-emerald-500" />
                <Copy v-else class="w-3.5 h-3.5 mr-1" />
                {{ t('common.copy') }}
              </el-button>
              <a
                :href="generatedAuthUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="el-button el-button--small el-button--primary no-underline"
                @click="persistPendingSocialContext(authUrlForm.providerCode)"
              >
                <ExternalLink class="w-3.5 h-3.5 mr-1" />
                {{ t('pluginSocial.authUrlDialog.openInNewTab') }}
              </a>
            </div>
          </div>
          <pre
            class="rounded-xl border p-3 text-xs font-mono whitespace-pre-wrap break-all m-0"
            style="background: var(--bf-bg-canvas); border-color: var(--bf-border-subtle);"
          >{{ generatedAuthUrl }}</pre>
          <div v-if="generatedState" class="text-xs font-mono" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.authUrlDialog.stateLabel') }}: {{ generatedState }}
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="authUrlDialogVisible = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>

    <!-- Simulate OAuth Callback Bind Dialog -->
    <el-dialog
      v-model="simulateDialogVisible"
      :title="t('pluginSocial.simulateDialog.title')"
      width="520px"
      destroy-on-close
    >
      <div class="space-y-4">
        <p class="text-xs leading-relaxed m-0" style="color: var(--bf-text-secondary);">
          {{ t('pluginSocial.simulateDialog.subtitle') }}
        </p>

        <div class="flex items-center gap-2">
          <span class="text-xs" style="color: var(--bf-text-muted);">
            {{ t('pluginSocial.simulateDialog.providerLabel') }}:
          </span>
          <el-tag :type="providerTagType(simulateForm.providerCode)" size="small" effect="plain">
            {{ providerLabel(simulateForm.providerCode) }}
          </el-tag>
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.simulateDialog.authCodeLabel') }}
          </label>
          <el-input
            v-model="simulateForm.authCode"
            :placeholder="t('pluginSocial.simulateDialog.authCodePlaceholder')"
          />
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium block" style="color: var(--bf-text-secondary);">
            {{ t('pluginSocial.simulateDialog.nicknameLabel') }}
          </label>
          <el-input
            v-model="simulateForm.externalNickname"
            :placeholder="t('pluginSocial.simulateDialog.nicknamePlaceholder')"
          />
        </div>
      </div>

      <template #footer>
        <el-button @click="simulateDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="simulatingBind" @click="handleSimulateCallback">
          {{ t('pluginSocial.simulateDialog.submitBtn') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
