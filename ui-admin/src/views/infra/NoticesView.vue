<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import { Bell, Calendar, Eye, MailCheck, Pencil, Plus, Search, Trash2 } from '@lucide/vue';
import { infraApi } from '@/api/infra';
import DictSelect from '@/components/DictSelect.vue';
import DictTag from '@/components/DictTag.vue';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import type { InfraNotice, InfraNotifyLog } from '@/types/infra';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'NoticesView' });

const { t, te } = useI18n();

const activeTab = ref<'notices' | 'logs'>('notices');
const showNoticeSearch = ref(true);
const noticeTableDensity = ref<TableDensity>('default');
const showLogSearch = ref(true);
const logTableDensity = ref<TableDensity>('default');

const loading = ref(false);
const saving = ref(false);
const notices = ref<InfraNotice[]>([]);
const total = ref(0);

// Tab 2: Notify Logs (bf_infra_notify_log)
const logsLoading = ref(false);
const notifyLogs = ref<InfraNotifyLog[]>([]);
const logsTotal = ref(0);
const logQuery = reactive({
  page: 1,
  pageSize: 20,
  channelType: '',
  sendStatus: '',
  keyword: '',
});
const notifyChannelOptions = ['EMAIL', 'SMS', 'WECOM', 'DINGTALK', 'FEISHU', 'INBOX'] as const;
const notifyStatusOptions = ['SUCCESS', 'FAILED', 'SIMULATED'] as const;

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
});

const dialogVisible = ref(false);
const previewVisible = ref(false);
const previewNotice = ref<InfraNotice | null>(null);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

const noticeTypeOptions = ['ANNOUNCEMENT', 'NOTIFICATION', 'MAINTENANCE', 'ALERT'] as const;
const publishStatusOptions = ['DRAFT', 'PUBLISHED', 'ARCHIVED'] as const;

const noticeTypeFallbackOptions = computed(() =>
  noticeTypeOptions.map((nt) => ({
    value: nt,
    label: `${noticeTypeLabel(nt)} (${nt})`,
  })),
);

const form = reactive<{
  title: string;
  content: string;
  noticeType: string;
  publishStatus: string;
}>({
  title: '',
  content: '',
  noticeType: 'ANNOUNCEMENT',
  publishStatus: 'PUBLISHED',
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  title: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  content: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  noticeType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

function noticeTypeLabel(type?: string | null): string {
  if (!type) return '-';
  const key = `notices.types.${type.toUpperCase()}`;
  return te(key) ? t(key) : type;
}

function noticeTypeTagType(type?: string | null): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  switch (type?.toUpperCase()) {
    case 'ALERT':
      return 'danger';
    case 'MAINTENANCE':
      return 'warning';
    case 'NOTIFICATION':
      return 'success';
    case 'ANNOUNCEMENT':
      return 'primary';
    default:
      return 'info';
  }
}

function publishStatusLabel(status?: string | null): string {
  if (!status) return '-';
  const key = `notices.statuses.${status.toUpperCase()}`;
  return te(key) ? t(key) : status;
}

function publishStatusTagType(status?: string | null): 'success' | 'warning' | 'info' {
  switch (status?.toUpperCase()) {
    case 'PUBLISHED':
      return 'success';
    case 'ARCHIVED':
      return 'warning';
    default:
      return 'info';
  }
}

async function fetchNotices(): Promise<void> {
  loading.value = true;
  try {
    const res = await infraApi.listNotices({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
    });
    notices.value = res.items;
    total.value = res.total;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchNotices();
}

function handleReset(): void {
  query.keyword = '';
  query.page = 1;
  void fetchNotices();
}

function openCreateDialog(): void {
  editingId.value = null;
  form.title = '';
  form.content = '';
  form.noticeType = 'ANNOUNCEMENT';
  form.publishStatus = 'PUBLISHED';
  dialogVisible.value = true;
}

function openEditDialog(row: InfraNotice): void {
  editingId.value = row.id;
  form.title = row.title;
  form.content = row.content;
  form.noticeType = row.noticeType || 'ANNOUNCEMENT';
  form.publishStatus = row.publishStatus || 'DRAFT';
  dialogVisible.value = true;
}

function openPreviewDialog(row: InfraNotice): void {
  previewNotice.value = row;
  previewVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload = {
      title: form.title.trim(),
      content: form.content.trim(),
      noticeType: form.noticeType.trim().toUpperCase(),
      publishStatus: form.publishStatus.trim().toUpperCase(),
    };

    if (isEditMode.value && editingId.value !== null) {
      await infraApi.updateNotice(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createNotice(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchNotices();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: InfraNotice): Promise<void> {
  await infraApi.deleteNotice(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (notices.value.length === 1 && query.page > 1) {
    query.page -= 1;
  }
  await fetchNotices();
}

function notifyChannelLabel(channel?: string | null): string {
  const upper = (channel || '').toUpperCase();
  const key = `notices.notifyLogs.channels.${upper}`;
  return upper && te(key) ? t(key) : channel || '-';
}

function notifyStatusLabel(status?: string | null): string {
  const upper = (status || '').toUpperCase();
  const key = `notices.notifyLogs.statuses.${upper}`;
  return upper && te(key) ? t(key) : status || '-';
}

function notifyStatusTagType(status?: string | null): 'success' | 'danger' | 'warning' | 'info' {
  switch ((status || '').toUpperCase()) {
    case 'SUCCESS':
      return 'success';
    case 'FAILED':
      return 'danger';
    case 'SIMULATED':
      return 'warning';
    default:
      return 'info';
  }
}

async function fetchNotifyLogs(): Promise<void> {
  logsLoading.value = true;
  try {
    const res = await infraApi.listNotifyLogs({
      page: logQuery.page,
      pageSize: logQuery.pageSize,
      channelType: logQuery.channelType || undefined,
      sendStatus: logQuery.sendStatus || undefined,
      keyword: logQuery.keyword,
    });
    notifyLogs.value = res.items ?? [];
    logsTotal.value = res.total ?? 0;
  } finally {
    logsLoading.value = false;
  }
}

function handleLogSearch(): void {
  logQuery.page = 1;
  void fetchNotifyLogs();
}

function handleLogReset(): void {
  logQuery.channelType = '';
  logQuery.sendStatus = '';
  logQuery.keyword = '';
  logQuery.page = 1;
  void fetchNotifyLogs();
}

function handleTabChange(name: string | number): void {
  if (name === 'logs') {
    void fetchNotifyLogs();
  } else {
    void fetchNotices();
  }
}

onMounted(() => {
  void fetchNotices();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Bell class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('notices.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('notices.subtitle') }}
        </p>
      </div>

      <el-button
        v-if="activeTab === 'notices'"
        v-permission="'infra:notice:write'"
        type="primary"
        @click="openCreateDialog"
      >
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('notices.createTitle') }}
      </el-button>
    </section>

    <section class="bf-card p-5">
      <el-tabs v-model="activeTab" @tab-change="handleTabChange">
        <!-- Tab 1: Platform Notices -->
        <el-tab-pane :label="t('notices.tabs.notices')" name="notices">
          <div class="space-y-4 pt-2">
            <div v-show="showNoticeSearch" class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="query.keyword"
                :placeholder="t('notices.searchPlaceholder')"
                clearable
                class="!w-72"
                @keyup.enter="handleSearch"
                @clear="handleSearch"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button type="primary" plain @click="handleSearch">
                {{ t('common.search') }}
              </el-button>
              <el-button @click="handleReset">
                {{ t('common.reset') }}
              </el-button>
            </div>

            <TableToolbar
              v-model:show-search="showNoticeSearch"
              v-model:density="noticeTableDensity"
              :loading="loading"
              @refresh="fetchNotices"
            />

            <el-table v-loading="loading" :data="notices" :size="noticeTableDensity" row-key="id" class="w-full">
              <el-table-column prop="title" :label="t('notices.noticeTitle')" min-width="240" show-overflow-tooltip>
                <template #default="{ row }">
                  <button
                    type="button"
                    class="font-medium text-left hover:underline cursor-pointer"
                    style="color: var(--bf-text-primary);"
                    @click="openPreviewDialog(row)"
                  >
                    {{ row.title }}
                  </button>
                </template>
              </el-table-column>

              <el-table-column prop="noticeType" :label="t('notices.noticeType')" width="130">
                <template #default="{ row }">
                  <DictTag
                    dict-code="notice_type"
                    :value="row.noticeType"
                    :fallback-label="noticeTypeLabel(row.noticeType)"
                    :fallback-type="noticeTypeTagType(row.noticeType)"
                  />
                </template>
              </el-table-column>

              <el-table-column prop="publishStatus" :label="t('notices.publishStatus')" width="110">
                <template #default="{ row }">
                  <el-tag :type="publishStatusTagType(row.publishStatus)" size="small" effect="plain" round>
                    {{ publishStatusLabel(row.publishStatus) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('notices.publishedAt')" width="170">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                    {{ formatDateTime(row.publishedAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="170">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="180">
                <template #default="{ row }">
                  <div class="flex items-center gap-1">
                    <el-button link type="info" size="small" @click="openPreviewDialog(row)">
                      <Eye class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.preview') }}
                    </el-button>

                    <el-button
                      v-permission="'infra:notice:write'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'infra:notice:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('notices.deleteConfirm', { name: row.title })"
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

            <div class="flex justify-end pt-2">
              <el-pagination
                v-model:current-page="query.page"
                v-model:page-size="query.pageSize"
                :total="total"
                :page-sizes="[10, 20, 50, 100]"
                layout="total, sizes, prev, pager, next"
                background
                @current-change="fetchNotices"
                @size-change="handleSearch"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Notification Delivery Audit Logs (bf_infra_notify_log) -->
        <el-tab-pane name="logs">
          <template #label>
            <span class="inline-flex items-center gap-1.5">
              <MailCheck class="w-3.5 h-3.5" />
              {{ t('notices.tabs.notifyLogs') }}
            </span>
          </template>

          <div class="space-y-4 pt-2">
            <div v-show="showLogSearch" class="flex flex-wrap items-center gap-3">
              <el-select
                v-model="logQuery.channelType"
                clearable
                :placeholder="t('notices.notifyLogs.channelFilter')"
                class="!w-40"
                @change="handleLogSearch"
              >
                <el-option
                  v-for="ch in notifyChannelOptions"
                  :key="ch"
                  :label="notifyChannelLabel(ch)"
                  :value="ch"
                />
              </el-select>

              <el-select
                v-model="logQuery.sendStatus"
                clearable
                :placeholder="t('notices.notifyLogs.statusFilter')"
                class="!w-36"
                @change="handleLogSearch"
              >
                <el-option
                  v-for="st in notifyStatusOptions"
                  :key="st"
                  :label="notifyStatusLabel(st)"
                  :value="st"
                />
              </el-select>

              <el-input
                v-model="logQuery.keyword"
                :placeholder="t('notices.notifyLogs.searchPlaceholder')"
                clearable
                class="!w-64"
                @keyup.enter="handleLogSearch"
                @clear="handleLogSearch"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>

              <el-button type="primary" plain @click="handleLogSearch">
                {{ t('common.search') }}
              </el-button>
              <el-button @click="handleLogReset">
                {{ t('common.reset') }}
              </el-button>
            </div>

            <TableToolbar
              v-model:show-search="showLogSearch"
              v-model:density="logTableDensity"
              :loading="logsLoading"
              @refresh="fetchNotifyLogs"
            />

            <el-table
              v-loading="logsLoading"
              :data="notifyLogs"
              :size="logTableDensity"
              row-key="id"
              class="w-full"
              :empty-text="t('notices.notifyLogs.empty')"
            >
              <el-table-column prop="channelType" :label="t('notices.notifyLogs.channelType')" width="115">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain">{{ notifyChannelLabel(row.channelType) }}</el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="recipient" :label="t('notices.notifyLogs.recipient')" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs">{{ row.recipient }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="subject" :label="t('notices.notifyLogs.subject')" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-medium text-xs">{{ row.subject || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="contentDigest" :label="t('notices.notifyLogs.contentDigest')" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.contentDigest || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="sendStatus" :label="t('notices.notifyLogs.sendStatus')" width="110">
                <template #default="{ row }">
                  <el-tag :type="notifyStatusTagType(row.sendStatus)" size="small" effect="plain" round>
                    {{ notifyStatusLabel(row.sendStatus) }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="providerCode" :label="t('notices.notifyLogs.providerCode')" width="125" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="bf-mono-pill !text-[11px]">{{ row.providerCode || '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="errorMessage" :label="t('notices.notifyLogs.errorMessage')" min-width="160" show-overflow-tooltip>
                <template #default="{ row }">
                  <span v-if="row.errorMessage" class="text-xs text-rose-500">{{ row.errorMessage }}</span>
                  <span v-else class="text-xs" style="color: var(--bf-text-muted);">-</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="165">
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>
            </el-table>

            <div class="flex justify-end pt-2">
              <el-pagination
                v-model:current-page="logQuery.page"
                v-model:page-size="logQuery.pageSize"
                :total="logsTotal"
                :page-sizes="[10, 20, 50, 100]"
                layout="total, sizes, prev, pager, next"
                background
                @current-change="fetchNotifyLogs"
                @size-change="handleLogSearch"
              />
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>

    <!-- Create / Edit Notice Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('notices.editTitle') : t('notices.createTitle')"
      width="620px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item :label="t('notices.noticeTitle')" prop="title">
          <el-input v-model="form.title" autocomplete="off" />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('notices.noticeType')" prop="noticeType">
            <DictSelect
              v-model="form.noticeType"
              dict-code="notice_type"
              :clearable="false"
              filterable
              allow-create
              :fallback-options="noticeTypeFallbackOptions"
            />
          </el-form-item>

          <el-form-item :label="t('notices.publishStatus')" prop="publishStatus">
            <el-radio-group v-model="form.publishStatus">
              <el-radio-button v-for="st in publishStatusOptions" :key="st" :value="st">
                {{ publishStatusLabel(st) }}
              </el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <el-form-item :label="t('notices.content')" prop="content">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="7"
            :placeholder="t('notices.contentPlaceholder')"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Notice Preview Dialog -->
    <el-dialog
      v-model="previewVisible"
      :title="t('notices.previewTitle')"
      width="600px"
      destroy-on-close
    >
      <div v-if="previewNotice" class="space-y-4">
        <div class="space-y-2 pb-3 border-b" style="border-color: var(--bf-border-subtle);">
          <h3 class="text-lg font-bold tracking-tight" style="color: var(--bf-text-primary);">
            {{ previewNotice.title }}
          </h3>
          <div class="flex flex-wrap items-center gap-2 text-xs" style="color: var(--bf-text-muted);">
            <DictTag
              dict-code="notice_type"
              :value="previewNotice.noticeType"
              :fallback-label="noticeTypeLabel(previewNotice.noticeType)"
              :fallback-type="noticeTypeTagType(previewNotice.noticeType)"
            />
            <el-tag
              :type="publishStatusTagType(previewNotice.publishStatus)"
              size="small"
              effect="plain"
              round
            >
              {{ publishStatusLabel(previewNotice.publishStatus) }}
            </el-tag>
            <span class="inline-flex items-center gap-1 font-mono ml-auto">
              <Calendar class="w-3.5 h-3.5" />
              {{ formatDateTime(previewNotice.publishedAt || previewNotice.createdAt) }}
            </span>
          </div>
        </div>

        <div
          class="rounded-xl border p-4 text-sm leading-relaxed whitespace-pre-wrap break-words"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-primary);"
        >
          {{ previewNotice.content }}
        </div>
      </div>

      <template #footer>
        <el-button @click="previewVisible = false">{{ t('common.close') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
