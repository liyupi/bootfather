<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  CircleCheck,
  CircleX,
  Download,
  FileClock,
  FlaskConical,
  Laptop,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Trash2,
  UserX,
} from '@lucide/vue';
import { authApi } from '@/api/auth';
import { infraApi } from '@/api/infra';
import { systemApi } from '@/api/system';
import { useAuthStore } from '@/stores/auth';
import type { LoginRecordItem, OnlineSessionSummary, OperationAuditItem } from '@/types/iam';
import type { SensitiveCheckResult, SensitiveWordSummary } from '@/types/infra';
import { formatDateTime, formatDurationMs } from '@/utils/format';

defineOptions({ name: 'AuditsView' });

type AuditTab = 'operations' | 'logins' | 'sessions' | 'sensitive';

const { t, te } = useI18n();
const authStore = useAuthStore();

const SENSITIVE_CATEGORIES = ['COMPLIANCE', 'SECURITY', 'PII', 'CUSTOM'] as const;

function sensitiveActionLabel(action?: string | null): string {
  const upper = (action || '').toUpperCase();
  const key = `audits.sensitive.actions.${upper}`;
  return upper && te(key) ? t(key) : action || '-';
}

function sensitiveCategoryLabel(category?: string | null): string {
  const upper = (category || '').toUpperCase();
  const key = `audits.sensitive.categories.${upper}`;
  return upper && te(key) ? t(key) : category || '-';
}

const activeTab = ref<AuditTab>('operations');

const canViewSessions = computed(() => authStore.hasPermission('iam:session:view'));
const canViewSensitive = computed(() => authStore.hasPermission('infra:sensitive:read'));

// Operation audits state
const opsLoading = ref(false);
const opsExporting = ref(false);
const opsItems = ref<OperationAuditItem[]>([]);
const opsTotal = ref(0);
const opsQuery = reactive({ page: 1, pageSize: 20, keyword: '' });

// Login records state
const loginLoading = ref(false);
const loginItems = ref<LoginRecordItem[]>([]);
const loginTotal = ref(0);
const loginQuery = reactive({ page: 1, pageSize: 20, keyword: '' });

// Online sessions state
const sessionsLoading = ref(false);
const sessionItems = ref<OnlineSessionSummary[]>([]);

// Sensitive words DFA state
const swLoading = ref(false);
const swSaving = ref(false);
const swTesting = ref(false);
const swItems = ref<SensitiveWordSummary[]>([]);
const swQuery = reactive({ keyword: '', actionType: '' });
const swDialogVisible = ref(false);
const editingSwId = ref<number | null>(null);
const swFormRef = ref<FormInstance>();
const swForm = reactive({
  word: '',
  category: 'COMPLIANCE',
  actionType: 'REPLACE',
  replacement: '***',
  status: 'ACTIVE',
  remark: '',
});
const swTestText = ref('');
const swTestResult = ref<SensitiveCheckResult | null>(null);

const swFormRules = computed<FormRules>(() => ({
  word: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function httpMethodTagType(method: string): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  switch (method?.toUpperCase()) {
    case 'POST':
      return 'success';
    case 'PUT':
    case 'PATCH':
      return 'warning';
    case 'DELETE':
      return 'danger';
    case 'GET':
      return 'primary';
    default:
      return 'info';
  }
}

async function fetchOperationAudits(): Promise<void> {
  opsLoading.value = true;
  try {
    const res = await systemApi.listOperationAudits({
      page: opsQuery.page,
      pageSize: opsQuery.pageSize,
      keyword: opsQuery.keyword,
    });
    opsItems.value = res.items;
    opsTotal.value = res.total;
  } finally {
    opsLoading.value = false;
  }
}

async function handleExportOperations(): Promise<void> {
  if (opsExporting.value) return;
  opsExporting.value = true;
  try {
    await systemApi.exportOperationAudits({ keyword: opsQuery.keyword });
    ElMessage.success(t('audits.exportSuccess'));
  } finally {
    opsExporting.value = false;
  }
}

async function fetchLoginRecords(): Promise<void> {
  loginLoading.value = true;
  try {
    const res = await systemApi.listLoginRecords({
      page: loginQuery.page,
      pageSize: loginQuery.pageSize,
      keyword: loginQuery.keyword,
    });
    loginItems.value = res.items;
    loginTotal.value = res.total;
  } finally {
    loginLoading.value = false;
  }
}

async function fetchOnlineSessions(): Promise<void> {
  if (!canViewSessions.value) return;
  sessionsLoading.value = true;
  try {
    sessionItems.value = await authApi.listSessions();
  } finally {
    sessionsLoading.value = false;
  }
}

async function fetchSensitiveWords(): Promise<void> {
  if (!canViewSensitive.value) return;
  swLoading.value = true;
  try {
    swItems.value = await infraApi.listSensitiveWords({
      keyword: swQuery.keyword || undefined,
      actionType: swQuery.actionType || undefined,
    });
  } finally {
    swLoading.value = false;
  }
}

function openCreateSwDialog(): void {
  editingSwId.value = null;
  swForm.word = '';
  swForm.category = 'COMPLIANCE';
  swForm.actionType = 'REPLACE';
  swForm.replacement = '***';
  swForm.status = 'ACTIVE';
  swForm.remark = '';
  swDialogVisible.value = true;
}

function openEditSwDialog(row: SensitiveWordSummary): void {
  editingSwId.value = row.id;
  swForm.word = row.word;
  swForm.category = row.category || 'COMPLIANCE';
  swForm.actionType = row.actionType || 'REPLACE';
  swForm.replacement = row.replacement || '***';
  swForm.status = row.status || 'ACTIVE';
  swForm.remark = row.remark || '';
  swDialogVisible.value = true;
}

async function handleSaveSw(): Promise<void> {
  if (!swFormRef.value || swSaving.value) return;
  const valid = await swFormRef.value.validate().catch(() => false);
  if (!valid) return;
  swSaving.value = true;
  try {
    const payload = {
      word: swForm.word.trim(),
      category: swForm.category.trim() || 'COMPLIANCE',
      actionType: swForm.actionType,
      replacement: swForm.replacement.trim() || '***',
      status: swForm.status,
      remark: swForm.remark.trim() || undefined,
    };
    if (editingSwId.value !== null) {
      await infraApi.updateSensitiveWord(editingSwId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createSensitiveWord(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    swDialogVisible.value = false;
    await fetchSensitiveWords();
  } finally {
    swSaving.value = false;
  }
}

async function handleDeleteSw(row: SensitiveWordSummary): Promise<void> {
  await infraApi.deleteSensitiveWord(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchSensitiveWords();
}

async function handleTestSensitiveText(): Promise<void> {
  if (!swTestText.value.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  swTesting.value = true;
  try {
    swTestResult.value = await infraApi.testSensitiveWords(swTestText.value);
  } finally {
    swTesting.value = false;
  }
}

function handleTabChange(name: string | number): void {
  if (name === 'operations') {
    void fetchOperationAudits();
  } else if (name === 'logins') {
    void fetchLoginRecords();
  } else if (name === 'sessions') {
    void fetchOnlineSessions();
  } else if (name === 'sensitive') {
    void fetchSensitiveWords();
  }
}

function searchOps(): void {
  opsQuery.page = 1;
  void fetchOperationAudits();
}

function searchLogins(): void {
  loginQuery.page = 1;
  void fetchLoginRecords();
}

async function handleKick(session: OnlineSessionSummary): Promise<void> {
  await authApi.kickSession(session.userId);
  ElMessage.success(t('audits.kickSuccess', { name: session.displayName || session.username }));
  await fetchOnlineSessions();
}

onMounted(() => {
  void fetchOperationAudits();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <FileClock class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('audits.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('audits.subtitle') }}
        </p>
      </div>

      <div
        class="inline-flex items-center gap-2 px-3 py-1.5 rounded-lg text-xs border"
        style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
      >
        <ShieldCheck class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
        <span>{{ t('audits.immutableNotice') }}</span>
      </div>
    </section>

    <section class="bf-card p-5">
      <el-tabs v-model="activeTab" @tab-change="handleTabChange">
        <!-- Tab 1: Operation Audits -->
        <el-tab-pane :label="t('audits.tabOperations')" name="operations">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="opsQuery.keyword"
                :placeholder="t('audits.searchOperations')"
                clearable
                class="!w-72"
                @keyup.enter="searchOps"
                @clear="searchOps"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>
              <el-button type="primary" plain @click="searchOps">
                {{ t('common.search') }}
              </el-button>

              <div class="ml-auto flex items-center gap-2">
                <el-button
                  v-permission="'iam:audit:read'"
                  :loading="opsExporting"
                  @click="handleExportOperations"
                >
                  <Download class="w-3.5 h-3.5 mr-1.5" />
                  {{ t('audits.exportExcel') }}
                </el-button>
                <el-button :loading="opsLoading" @click="fetchOperationAudits">
                  <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                  {{ t('common.refresh') }}
                </el-button>
              </div>
            </div>

            <el-table v-loading="opsLoading" :data="opsItems" row-key="id" class="w-full">
              <el-table-column prop="operatorName" :label="t('audits.operator')" width="120">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold">{{ row.operatorName }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="module" :label="t('audits.module')" width="125">
                <template #default="{ row }">
                  <span class="bf-mono-pill">{{ row.module }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="action" :label="t('audits.action')" width="145">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.action }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.endpoint')" min-width="230" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="flex items-center gap-2">
                    <el-tag :type="httpMethodTagType(row.httpMethod)" size="small" effect="plain" class="font-mono">
                      {{ row.httpMethod }}
                    </el-tag>
                    <span class="font-mono text-xs truncate" style="color: var(--bf-text-secondary);">
                      {{ row.requestPath }}
                    </span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column prop="durationMs" :label="t('audits.duration')" width="95" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.durationMs != null ? formatDurationMs(row.durationMs) : '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column prop="clientIp" :label="t('audits.clientIp')" width="125">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">{{ row.clientIp || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.result')" width="95">
                <template #default="{ row }">
                  <el-tag :type="Boolean(row.success) ? 'success' : 'danger'" size="small" effect="plain" round>
                    <span class="inline-flex items-center gap-1">
                      <CircleCheck v-if="Boolean(row.success)" class="w-3 h-3" />
                      <CircleX v-else class="w-3 h-3" />
                      {{ Boolean(row.success) ? t('audits.success') : t('audits.failed') }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="detail" :label="t('audits.detail')" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.detail || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.timestamp')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>

            <div class="flex justify-end pt-1">
              <el-pagination
                v-model:current-page="opsQuery.page"
                v-model:page-size="opsQuery.pageSize"
                :total="opsTotal"
                :page-sizes="[10, 20, 50]"
                layout="total, sizes, prev, pager, next"
                background
                @current-change="fetchOperationAudits"
                @size-change="searchOps"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Login Records (with Browser & OS) -->
        <el-tab-pane :label="t('audits.tabLogins')" name="logins">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="loginQuery.keyword"
                :placeholder="t('audits.searchLogins')"
                clearable
                class="!w-72"
                @keyup.enter="searchLogins"
                @clear="searchLogins"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>
              <el-button type="primary" plain @click="searchLogins">
                {{ t('common.search') }}
              </el-button>
              <el-button class="ml-auto" :loading="loginLoading" @click="fetchLoginRecords">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table v-loading="loginLoading" :data="loginItems" row-key="id" class="w-full">
              <el-table-column prop="username" :label="t('audits.username')" min-width="130">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold">{{ row.username }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="deviceType" :label="t('audits.deviceType')" width="110">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">
                    <span class="inline-flex items-center gap-1">
                      <Laptop class="w-3 h-3" />
                      {{ row.deviceType || 'WEB' }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="browser" :label="t('audits.browser')" width="130">
                <template #default="{ row }">
                  <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
                    {{ row.browser || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column prop="osName" :label="t('audits.osName')" width="130">
                <template #default="{ row }">
                  <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
                    {{ row.osName || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column prop="clientIp" :label="t('audits.clientIp')" width="130">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">{{ row.clientIp || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.result')" width="100">
                <template #default="{ row }">
                  <el-tag :type="Boolean(row.success) ? 'success' : 'danger'" size="small" effect="plain" round>
                    <span class="inline-flex items-center gap-1">
                      <CircleCheck v-if="Boolean(row.success)" class="w-3 h-3" />
                      <CircleX v-else class="w-3 h-3" />
                      {{ Boolean(row.success) ? t('audits.success') : t('audits.failed') }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="message" :label="t('audits.message')" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.message || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.timestamp')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>

            <div class="flex justify-end pt-1">
              <el-pagination
                v-model:current-page="loginQuery.page"
                v-model:page-size="loginQuery.pageSize"
                :total="loginTotal"
                :page-sizes="[10, 20, 50]"
                layout="total, sizes, prev, pager, next"
                background
                @current-change="fetchLoginRecords"
                @size-change="searchLogins"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 3: Online Sessions -->
        <el-tab-pane v-if="canViewSessions" :label="t('audits.tabSessions')" name="sessions">
          <div class="space-y-4 pt-2">
            <div class="flex items-center justify-end">
              <el-button :loading="sessionsLoading" @click="fetchOnlineSessions">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table v-loading="sessionsLoading" :data="sessionItems" row-key="userId" class="w-full">
              <el-table-column prop="username" :label="t('audits.username')" min-width="150">
                <template #default="{ row }">
                  <div class="flex items-center gap-2">
                    <span class="font-mono text-xs font-semibold">{{ row.username }}</span>
                    <el-tag v-if="row.userId === authStore.subject?.userId" size="small" type="success" effect="plain" round>
                      {{ t('audits.selfSession') }}
                    </el-tag>
                  </div>
                </template>
              </el-table-column>

              <el-table-column prop="displayName" :label="t('audits.displayName')" min-width="140" />

              <el-table-column prop="tenantId" :label="t('audits.tenantId')" width="110">
                <template #default="{ row }">
                  <span class="bf-mono-pill">#{{ row.tenantId }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="deviceType" :label="t('audits.deviceType')" width="120">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">{{ row.deviceType || 'WEB' }}</el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('audits.loginTime')" width="180">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.sessionCreatedAtEpochMs) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="140" fixed="right">
                <template #default="{ row }">
                  <span v-permission="'iam:session:kick'" class="inline-flex">
                    <el-popconfirm
                      :title="t('audits.kickConfirm', { name: row.displayName || row.username })"
                      :confirm-button-text="t('common.confirm')"
                      :cancel-button-text="t('common.cancel')"
                      @confirm="handleKick(row)"
                    >
                      <template #reference>
                        <el-button
                          link
                          type="danger"
                          size="small"
                          :disabled="row.userId === authStore.subject?.userId"
                        >
                          <UserX class="w-3.5 h-3.5 mr-1" />
                          {{ t('audits.kickSession') }}
                        </el-button>
                      </template>
                    </el-popconfirm>
                  </span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- Tab 4: Sensitive Words DFA Dictionary & Live Tester -->
        <el-tab-pane v-if="canViewSensitive" :label="t('audits.tabSensitiveWords')" name="sensitive">
          <div class="space-y-5 pt-2">
            <!-- Live DFA Test Panel -->
            <div
              class="p-4 rounded-xl border space-y-3"
              style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center gap-2 text-xs font-semibold">
                <FlaskConical class="w-4 h-4" style="color: var(--bf-accent);" />
                <span>{{ t('audits.sensitive.testerTitle') }}</span>
              </div>
              <div class="flex flex-col sm:flex-row gap-2.5">
                <el-input
                  v-model="swTestText"
                  :placeholder="t('audits.sensitive.testerPlaceholder')"
                  clearable
                  @keyup.enter="handleTestSensitiveText"
                />
                <el-button type="primary" :loading="swTesting" @click="handleTestSensitiveText">
                  {{ t('audits.sensitive.testBtn') }}
                </el-button>
              </div>
              <div
                v-if="swTestResult"
                class="p-3 rounded-lg border text-xs space-y-2"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
              >
                <div class="flex flex-wrap items-center gap-2">
                  <el-tag
                    :type="swTestResult.blockAction ? 'danger' : swTestResult.matchedWords.length > 0 ? 'warning' : 'success'"
                    size="small"
                    effect="plain"
                  >
                    {{
                      swTestResult.blockAction
                        ? t('audits.sensitive.resultBlocked')
                        : swTestResult.matchedWords.length > 0
                          ? t('audits.sensitive.resultReplaced')
                          : t('audits.sensitive.resultClean')
                    }}
                  </el-tag>
                  <span v-if="swTestResult.matchedWords.length > 0" class="flex flex-wrap items-center gap-1">
                    <span style="color: var(--bf-text-muted);">{{ t('audits.sensitive.matchedWords') }}:</span>
                    <el-tag
                      v-for="w in swTestResult.matchedWords"
                      :key="w"
                      size="small"
                      type="danger"
                      effect="plain"
                      class="font-mono"
                    >
                      {{ w }}
                    </el-tag>
                  </span>
                </div>
                <div>
                  <span style="color: var(--bf-text-muted);">{{ t('audits.sensitive.sanitizedOutput') }}: </span>
                  <span class="font-mono" style="color: var(--bf-text-primary);">{{ swTestResult.sanitized }}</span>
                </div>
              </div>
            </div>

            <!-- Dictionary Toolbar & Table -->
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="swQuery.keyword"
                :placeholder="t('audits.sensitive.searchPlaceholder')"
                clearable
                class="!w-64"
                @keyup.enter="fetchSensitiveWords"
                @clear="fetchSensitiveWords"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-select
                v-model="swQuery.actionType"
                clearable
                :placeholder="t('audits.sensitive.actionType')"
                class="!w-36"
                @change="fetchSensitiveWords"
              >
                <el-option value="REPLACE" :label="sensitiveActionLabel('REPLACE')" />
                <el-option value="BLOCK" :label="sensitiveActionLabel('BLOCK')" />
              </el-select>

              <el-button type="primary" plain @click="fetchSensitiveWords">
                {{ t('common.search') }}
              </el-button>

              <div class="ml-auto flex items-center gap-2">
                <el-button :loading="swLoading" @click="fetchSensitiveWords">
                  <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                  {{ t('common.refresh') }}
                </el-button>
                <el-button
                  v-permission="'infra:sensitive:write'"
                  type="primary"
                  @click="openCreateSwDialog"
                >
                  <Plus class="w-4 h-4 mr-1" />
                  {{ t('audits.sensitive.createTitle') }}
                </el-button>
              </div>
            </div>

            <el-table v-loading="swLoading" :data="swItems" row-key="id" class="w-full">
              <el-table-column prop="word" :label="t('audits.sensitive.word')" min-width="150">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5">
                    <ShieldAlert class="w-3.5 h-3.5 text-amber-500 shrink-0" />
                    <span class="font-mono font-semibold text-xs">{{ row.word }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="category" :label="t('audits.sensitive.category')" width="125">
                <template #default="{ row }">
                  <span class="bf-mono-pill">{{ sensitiveCategoryLabel(row.category) }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="actionType" :label="t('audits.sensitive.actionType')" width="110">
                <template #default="{ row }">
                  <el-tag :type="row.actionType === 'BLOCK' ? 'danger' : 'warning'" size="small" effect="plain">
                    {{ sensitiveActionLabel(row.actionType) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="replacement" :label="t('audits.sensitive.replacement')" width="120">
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.replacement }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="t('common.status')" width="100">
                <template #default="{ row }">
                  <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="remark" :label="t('common.remark')" min-width="160" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.remark || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('common.actions')" width="150" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1">
                    <el-button
                      v-permission="'infra:sensitive:write'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditSwDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>
                    <span v-permission="'infra:sensitive:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('audits.sensitive.deleteConfirm', { word: row.word })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteSw(row)"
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
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- Create / Edit Sensitive Word Dialog -->
    <el-dialog
      v-model="swDialogVisible"
      :title="editingSwId !== null ? t('audits.sensitive.editTitle') : t('audits.sensitive.createTitle')"
      width="500px"
      destroy-on-close
    >
      <el-form ref="swFormRef" :model="swForm" :rules="swFormRules" label-position="top">
        <el-form-item :label="t('audits.sensitive.word')" prop="word">
          <el-input v-model="swForm.word" />
        </el-form-item>
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('audits.sensitive.category')">
            <el-select v-model="swForm.category" filterable allow-create class="w-full">
              <el-option
                v-for="cat in SENSITIVE_CATEGORIES"
                :key="cat"
                :value="cat"
                :label="sensitiveCategoryLabel(cat)"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('audits.sensitive.actionType')">
            <el-radio-group v-model="swForm.actionType">
              <el-radio-button value="REPLACE">{{ sensitiveActionLabel('REPLACE') }}</el-radio-button>
              <el-radio-button value="BLOCK">{{ sensitiveActionLabel('BLOCK') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('audits.sensitive.replacement')">
            <el-input v-model="swForm.replacement" placeholder="***" />
          </el-form-item>
          <el-form-item :label="t('common.status')">
            <el-radio-group v-model="swForm.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>
        <el-form-item :label="t('common.remark')">
          <el-input v-model="swForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="swDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="swSaving" @click="handleSaveSw">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
