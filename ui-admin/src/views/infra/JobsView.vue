<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  CalendarClock,
  CircleCheck,
  CircleX,
  Clock,
  History,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  Search,
  Trash2,
} from '@lucide/vue';
import { infraApi } from '@/api/infra';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import { useAuthStore } from '@/stores/auth';
import type { InfraJob, InfraJobExecution } from '@/types/infra';
import { formatDateTime, formatDurationMs } from '@/utils/format';

defineOptions({ name: 'JobsView' });

const { t, te } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const tableDensity = ref<TableDensity>('default');
const triggeringId = ref<number | null>(null);
const togglingId = ref<number | null>(null);
const clearingExecutions = ref(false);
const previewingCron = ref(false);
const cronPreviewTimes = ref<string[]>([]);
const handlers = ref<string[]>([]);
const jobs = ref<InfraJob[]>([]);
const keyword = ref('');

// Create / Edit Dialog
const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

// Execution Logs Drawer
const drawerVisible = ref(false);
const executionsLoading = ref(false);
const activeJob = ref<InfraJob | null>(null);
const executions = ref<InfraJobExecution[]>([]);

const jobStatusOptions = ['ACTIVE', 'PAUSED', 'DISABLED'] as const;
const cronPresets = computed(() => [
  { label: t('jobs.presets.every5m'), expr: '0 */5 * * * ?' },
  { label: t('jobs.presets.hourly'), expr: '0 0 * * * ?' },
  { label: t('jobs.presets.daily2am'), expr: '0 0 2 * * ?' },
]);

const form = reactive<{
  jobCode: string;
  jobName: string;
  handlerCode: string;
  cronExpression: string;
  jobParams: string;
  status: string;
}>({
  jobCode: '',
  jobName: '',
  handlerCode: '',
  cronExpression: '0 */5 * * * ?',
  jobParams: '',
  status: 'ACTIVE',
});

const isEditMode = computed(() => editingId.value !== null);

const filteredJobs = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  if (!kw) return jobs.value;
  return jobs.value.filter(
    (job) =>
      job.jobName.toLowerCase().includes(kw) ||
      job.jobCode.toLowerCase().includes(kw) ||
      job.handlerCode.toLowerCase().includes(kw) ||
      job.cronExpression.toLowerCase().includes(kw),
  );
});

const rules = computed<FormRules>(() => ({
  jobCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  jobName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  handlerCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  cronExpression: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function jobStatusLabel(status?: string | null): string {
  if (!status) return '-';
  const key = `jobs.statuses.${status.toUpperCase()}`;
  return te(key) ? t(key) : status;
}

function jobStatusTagType(status?: string | null): 'success' | 'warning' | 'info' {
  switch (status?.toUpperCase()) {
    case 'ACTIVE':
      return 'success';
    case 'PAUSED':
      return 'warning';
    default:
      return 'info';
  }
}

function executionStatusLabel(status?: string | null): string {
  if (!status) return '-';
  const key = `jobs.execStatuses.${status.toUpperCase()}`;
  return te(key) ? t(key) : status;
}

function executionStatusTagType(status?: string | null): 'success' | 'danger' | 'warning' | 'info' {
  switch (status?.toUpperCase()) {
    case 'SUCCESS':
      return 'success';
    case 'FAILED':
    case 'ERROR':
      return 'danger';
    case 'RUNNING':
      return 'warning';
    default:
      return 'info';
  }
}

async function fetchJobs(): Promise<void> {
  loading.value = true;
  try {
    jobs.value = await infraApi.listJobs();
  } finally {
    loading.value = false;
  }
}

async function loadHandlers(): Promise<void> {
  try {
    handlers.value = await infraApi.listJobHandlers();
  } catch {
    handlers.value = [];
  }
}

async function handleToggleJobStatus(row: InfraJob): Promise<void> {
  if (togglingId.value !== null) return;
  togglingId.value = row.id;
  try {
    const isActive = row.status?.toUpperCase() === 'ACTIVE';
    if (isActive) {
      await infraApi.pauseJob(row.id);
      ElMessage.success(t('jobs.pauseSuccess', { name: row.jobName }));
    } else {
      await infraApi.resumeJob(row.id);
      ElMessage.success(t('jobs.resumeSuccess', { name: row.jobName }));
    }
    await fetchJobs();
  } finally {
    togglingId.value = null;
  }
}

async function handlePreviewCron(): Promise<void> {
  if (!form.cronExpression.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  previewingCron.value = true;
  try {
    cronPreviewTimes.value = await infraApi.previewCron(form.cronExpression.trim(), 5);
  } catch {
    cronPreviewTimes.value = [];
  } finally {
    previewingCron.value = false;
  }
}

async function handleClearExecutions(): Promise<void> {
  if (!activeJob.value || clearingExecutions.value) return;
  clearingExecutions.value = true;
  try {
    const removed = await infraApi.clearJobExecutions(activeJob.value.id);
    ElMessage.success(t('jobs.clearExecutionsSuccess', { count: removed ?? 0 }));
    await fetchExecutions(activeJob.value.id);
  } finally {
    clearingExecutions.value = false;
  }
}

let executionsSeq = 0;

async function fetchExecutions(jobId: number): Promise<void> {
  const seq = ++executionsSeq;
  executionsLoading.value = true;
  try {
    const res = await infraApi.listJobExecutions(jobId);
    if (seq !== executionsSeq) return;
    executions.value = res;
  } finally {
    if (seq === executionsSeq) {
      executionsLoading.value = false;
    }
  }
}

function openCreateDialog(): void {
  editingId.value = null;
  form.jobCode = '';
  form.jobName = '';
  form.handlerCode = handlers.value[0] || '';
  form.cronExpression = '0 */5 * * * ?';
  form.jobParams = '';
  form.status = 'ACTIVE';
  cronPreviewTimes.value = [];
  dialogVisible.value = true;
}

function openEditDialog(row: InfraJob): void {
  editingId.value = row.id;
  form.jobCode = row.jobCode;
  form.jobName = row.jobName;
  form.handlerCode = row.handlerCode;
  form.cronExpression = row.cronExpression;
  form.jobParams = row.jobParams || '';
  form.status = row.status || 'ACTIVE';
  cronPreviewTimes.value = [];
  dialogVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload = {
      jobCode: form.jobCode.trim(),
      jobName: form.jobName.trim(),
      handlerCode: form.handlerCode.trim(),
      cronExpression: form.cronExpression.trim(),
      jobParams: form.jobParams.trim() || undefined,
      status: form.status,
    };

    if (isEditMode.value && editingId.value !== null) {
      await infraApi.updateJob(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createJob(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchJobs();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: InfraJob): Promise<void> {
  await infraApi.deleteJob(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchJobs();
}

async function handleTrigger(row: InfraJob): Promise<void> {
  if (triggeringId.value !== null) return;
  triggeringId.value = row.id;
  try {
    const exec = await infraApi.triggerJob(row.id);
    ElMessage.success(
      t('jobs.triggerSuccess', {
        name: row.jobName,
        status: executionStatusLabel(exec?.status || 'SUCCESS'),
        duration: formatDurationMs(exec?.durationMs ?? 0),
      }),
    );
    if (drawerVisible.value && activeJob.value?.id === row.id) {
      await fetchExecutions(row.id);
    }
  } finally {
    triggeringId.value = null;
  }
}

async function openExecutionsDrawer(row: InfraJob): Promise<void> {
  activeJob.value = row;
  executions.value = [];
  drawerVisible.value = true;
  await fetchExecutions(row.id);
}

onMounted(() => {
  void Promise.all([fetchJobs(), loadHandlers()]);
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Clock class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('jobs.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('jobs.subtitle') }}
        </p>
      </div>

      <el-button
        v-permission="'infra:job:write'"
        type="primary"
        @click="openCreateDialog"
      >
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('jobs.createTitle') }}
      </el-button>
    </section>

    <section class="bf-card p-5 space-y-4">
      <div v-show="showSearch" class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="keyword"
          :placeholder="t('jobs.searchPlaceholder')"
          clearable
          class="!w-80"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>
      </div>

      <TableToolbar
        v-model:show-search="showSearch"
        v-model:density="tableDensity"
        :loading="loading"
        @refresh="fetchJobs"
      />

      <el-table v-loading="loading" :data="filteredJobs" :size="tableDensity" row-key="id" class="w-full">
        <el-table-column prop="jobName" :label="t('jobs.jobName')" min-width="160">
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <div class="font-medium truncate">{{ row.jobName }}</div>
              <span class="bf-mono-pill !text-[10px] max-w-full truncate">{{ row.jobCode }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="handlerCode" :label="t('jobs.handlerCode')" min-width="135" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="space-y-0.5 min-w-0">
              <div class="font-mono text-xs truncate" style="color: var(--bf-text-secondary);">
                {{ row.handlerCode }}
              </div>
              <div
                v-if="row.jobParams"
                class="font-mono text-[11px] truncate"
                style="color: var(--bf-text-muted);"
              >
                {{ row.jobParams }}
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="cronExpression" :label="t('jobs.cronExpression')" width="132">
          <template #default="{ row }">
            <span class="bf-mono-pill !text-[11px] whitespace-nowrap">{{ row.cronExpression }}</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('jobs.nextFireTime')" width="142">
          <template #default="{ row }">
            <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-secondary);">
              {{ row.nextFireTime ? formatDateTime(row.nextFireTime) : '-' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="status" :label="t('common.status')" width="122">
          <template #default="{ row }">
            <div class="flex items-center gap-1.5">
              <el-switch
                v-if="authStore.hasPermission('infra:job:write')"
                :model-value="row.status?.toUpperCase() === 'ACTIVE'"
                :loading="togglingId === row.id"
                size="small"
                @change="handleToggleJobStatus(row)"
              />
              <el-tag :type="jobStatusTagType(row.status)" size="small" effect="plain" round>
                {{ jobStatusLabel(row.status) }}
              </el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="242">
          <template #default="{ row }">
            <div class="flex items-center gap-x-2 gap-y-1 flex-wrap">
              <el-button
                v-permission="'infra:job:write'"
                link
                type="success"
                size="small"
                :loading="triggeringId === row.id"
                @click="handleTrigger(row)"
              >
                <Play v-if="triggeringId !== row.id" class="w-3.5 h-3.5 mr-1" />
                {{ t('jobs.triggerNow') }}
              </el-button>

              <el-button
                v-permission="['infra:job:read', 'infra:job:write']"
                link
                type="info"
                size="small"
                @click="openExecutionsDrawer(row)"
              >
                <History class="w-3.5 h-3.5 mr-1" />
                {{ t('jobs.executionsTitle') }}
              </el-button>

              <el-button
                v-permission="'infra:job:write'"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="'infra:job:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('jobs.deleteConfirm', { name: row.jobName })"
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

    <!-- Create / Edit Scheduled Job Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('jobs.editTitle') : t('jobs.createTitle')"
      width="580px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('jobs.jobCode')" prop="jobCode">
            <el-input
              v-model="form.jobCode"
              :disabled="isEditMode"
              :placeholder="t('jobs.jobCodePlaceholder')"
              autocomplete="off"
            />
          </el-form-item>

          <el-form-item :label="t('jobs.jobName')" prop="jobName">
            <el-input v-model="form.jobName" autocomplete="off" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('jobs.handlerCode')" prop="handlerCode">
            <el-select
              v-model="form.handlerCode"
              filterable
              allow-create
              default-first-option
              class="w-full"
              :placeholder="t('jobs.handlerCodePlaceholder')"
            >
              <el-option v-for="h in handlers" :key="h" :label="h" :value="h" />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="status">
            <el-radio-group v-model="form.status">
              <el-radio-button v-for="st in jobStatusOptions" :key="st" :value="st">
                {{ jobStatusLabel(st) }}
              </el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <el-form-item :label="t('jobs.cronExpression')" prop="cronExpression">
          <div class="flex items-center gap-2 w-full">
            <el-input
              v-model="form.cronExpression"
              :placeholder="t('jobs.cronPlaceholder')"
              autocomplete="off"
              class="flex-1"
            />
            <el-button :loading="previewingCron" plain @click="handlePreviewCron">
              <CalendarClock class="w-3.5 h-3.5 mr-1" />
              {{ t('jobs.previewCronBtn') }}
            </el-button>
          </div>
          <div class="flex flex-wrap items-center gap-1.5 mt-2">
            <span class="text-[11px]" style="color: var(--bf-text-muted);">
              {{ t('jobs.cronPresets') }}:
            </span>
            <button
              v-for="preset in cronPresets"
              :key="preset.expr"
              type="button"
              class="bf-mono-pill cursor-pointer hover:opacity-80"
              @click="form.cronExpression = preset.expr; handlePreviewCron()"
            >
              {{ preset.label }} ({{ preset.expr }})
            </button>
          </div>
          <div
            v-if="cronPreviewTimes.length > 0"
            class="mt-2.5 p-2.5 rounded-lg border text-xs space-y-1 w-full"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
          >
            <div class="font-medium text-[11px]" style="color: var(--bf-text-secondary);">
              {{ t('jobs.previewCronResultTitle') }}
            </div>
            <div class="flex flex-wrap gap-1.5">
              <span v-for="(ts, idx) in cronPreviewTimes" :key="idx" class="bf-mono-pill !text-[11px]">
                #{{ idx + 1 }} {{ formatDateTime(ts) }}
              </span>
            </div>
          </div>
        </el-form-item>

        <el-form-item :label="t('jobs.jobParams')" prop="jobParams">
          <el-input
            v-model="form.jobParams"
            type="textarea"
            :rows="3"
            :placeholder="t('jobs.jobParamsPlaceholder')"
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

    <!-- Execution Logs Drawer -->
    <el-drawer
      v-model="drawerVisible"
      :title="activeJob ? `${t('jobs.executionsTitle')} · ${activeJob.jobName}` : t('jobs.executionsTitle')"
      size="680px"
      destroy-on-close
    >
      <div v-if="activeJob" class="space-y-4">
        <div
          class="flex flex-wrap items-center justify-between gap-3 p-3.5 rounded-xl border"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="space-y-1 min-w-0">
            <div class="flex flex-wrap items-center gap-2">
              <span class="bf-mono-pill">{{ activeJob.jobCode }}</span>
              <span class="bf-mono-pill">{{ activeJob.cronExpression }}</span>
            </div>
            <p class="text-xs" style="color: var(--bf-text-muted);">
              {{ t('jobs.executionsSubtitle') }}
            </p>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <el-button
              v-permission="'infra:job:write'"
              type="success"
              size="small"
              plain
              :loading="triggeringId === activeJob.id"
              @click="handleTrigger(activeJob)"
            >
              <Play v-if="triggeringId !== activeJob.id" class="w-3.5 h-3.5 mr-1" />
              {{ t('jobs.triggerNow') }}
            </el-button>

            <el-button
              size="small"
              :loading="executionsLoading"
              @click="fetchExecutions(activeJob.id)"
            >
              <RefreshCw class="w-3.5 h-3.5 mr-1" />
              {{ t('common.refresh') }}
            </el-button>

            <span v-permission="'infra:job:write'" class="inline-flex">
              <el-popconfirm
                :title="t('jobs.clearExecutionsConfirm')"
                :confirm-button-text="t('common.confirm')"
                :cancel-button-text="t('common.cancel')"
                @confirm="handleClearExecutions"
              >
                <template #reference>
                  <el-button size="small" type="danger" plain :loading="clearingExecutions">
                    <Trash2 class="w-3.5 h-3.5 mr-1" />
                    {{ t('jobs.clearExecutionsBtn') }}
                  </el-button>
                </template>
              </el-popconfirm>
            </span>
          </div>
        </div>

        <el-table
          v-loading="executionsLoading"
          :data="executions"
          row-key="id"
          class="w-full"
          :empty-text="t('jobs.noExecutions')"
        >
          <el-table-column :label="t('jobs.executionStatus')" width="110">
            <template #default="{ row }">
              <el-tag
                :type="executionStatusTagType(row.status)"
                size="small"
                effect="plain"
                round
              >
                <span class="inline-flex items-center gap-1">
                  <CircleCheck v-if="row.status?.toUpperCase() === 'SUCCESS'" class="w-3 h-3" />
                  <CircleX
                    v-else-if="row.status?.toUpperCase() === 'FAILED' || row.status?.toUpperCase() === 'ERROR'"
                    class="w-3 h-3"
                  />
                  {{ executionStatusLabel(row.status) }}
                </span>
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column prop="durationMs" :label="t('jobs.duration')" width="100" align="right">
            <template #default="{ row }">
              <span class="font-mono text-xs">{{ formatDurationMs(row.durationMs) }}</span>
            </template>
          </el-table-column>

          <el-table-column prop="outputMessage" :label="t('jobs.outputMessage')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                {{ row.outputMessage || '-' }}
              </span>
            </template>
          </el-table-column>

          <el-table-column :label="t('jobs.executedAt')" width="165">
            <template #default="{ row }">
              <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
                {{ formatDateTime(row.executedAt) }}
              </span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-drawer>
  </div>
</template>
