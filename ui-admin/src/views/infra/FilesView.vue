<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  Check,
  CheckCircle2,
  Copy,
  Download,
  Eye,
  FileText,
  FolderOpen,
  HardDrive,
  Hash,
  Info,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  Star,
  Trash2,
  Upload,
  Wifi,
} from '@lucide/vue';
import { infraApi } from '@/api/infra';
import FileUpload from '@/components/FileUpload.vue';
import ImagePreview from '@/components/ImagePreview.vue';
import { useAuthStore } from '@/stores/auth';
import {
  STORAGE_PROVIDER_TYPES,
  type InfraFileRecord,
  type StorageConfigSummary,
} from '@/types/infra';
import { formatDateTime, formatFileSize } from '@/utils/format';

defineOptions({ name: 'FilesView' });

const { t } = useI18n();
const authStore = useAuthStore();

const activeTab = ref<'files' | 'storage'>('files');
const canViewStorageConfigs = computed(() => authStore.hasPermission('infra:storage:read'));

// ============================================================================
// Tab 1: Files Library
// ============================================================================
const loading = ref(false);
const downloadingId = ref<number | null>(null);
const copiedKey = ref<string | null>(null);

const files = ref<InfraFileRecord[]>([]);
const total = ref(0);

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
});

const uploadDialogVisible = ref(false);
const detailDialogVisible = ref(false);
const selectedFile = ref<InfraFileRecord | null>(null);

// Real authenticated inline Image/PDF preview modal
const previewVisible = ref(false);
const previewTarget = ref<InfraFileRecord | null>(null);

function openInlinePreview(row: InfraFileRecord): void {
  previewTarget.value = row;
  previewVisible.value = true;
}

async function fetchFiles(): Promise<void> {
  loading.value = true;
  try {
    const res = await infraApi.listFiles({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
    });
    files.value = res.items;
    total.value = res.total;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchFiles();
}

function handleReset(): void {
  query.keyword = '';
  query.page = 1;
  void fetchFiles();
}

function shortenHash(sha256?: string | null): string {
  if (!sha256) return '-';
  if (sha256.length <= 16) return sha256;
  return `${sha256.slice(0, 12)}…${sha256.slice(-4)}`;
}

async function copyText(text: string, marker: string): Promise<void> {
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
    // ignore
  }
}

async function handleFileUploaded(): Promise<void> {
  uploadDialogVisible.value = false;
  await fetchFiles();
}

async function handleDownload(row: InfraFileRecord): Promise<void> {
  if (downloadingId.value !== null) return;
  downloadingId.value = row.id;
  try {
    await infraApi.downloadFile(row.id, row.originalName);
    ElMessage.success(t('files.downloadSuccess', { name: row.originalName }));
  } finally {
    downloadingId.value = null;
  }
}

async function handleDelete(row: InfraFileRecord): Promise<void> {
  await infraApi.deleteFile(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (files.value.length === 1 && query.page > 1) {
    query.page -= 1;
  }
  await fetchFiles();
}

function openDetailDialog(row: InfraFileRecord): void {
  selectedFile.value = row;
  detailDialogVisible.value = true;
}

// ============================================================================
// Tab 2: Dynamic Storage Configs CRUD + Activate Default
// ============================================================================
const storageLoading = ref(false);
const storageSaving = ref(false);
const activatingId = ref<number | null>(null);
const testingStorageId = ref<number | null>(null);
const storageConfigs = ref<StorageConfigSummary[]>([]);
const storageDialogVisible = ref(false);
const editingStorageId = ref<number | null>(null);
const storageFormRef = ref<FormInstance>();

const storageForm = ref({
  configCode: '',
  configName: '',
  providerType: 'LOCAL',
  endpoint: '',
  region: '',
  bucketName: '',
  accessKey: '',
  secretKey: '',
  basePath: './data/uploads',
  publicDomain: '',
  isDefault: false,
  status: 'ACTIVE',
  remark: '',
});

const isLocalStorageProvider = computed(() => storageForm.value.providerType === 'LOCAL');

const storageRules = computed<FormRules>(() => ({
  configCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  configName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  providerType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

async function fetchStorageConfigs(): Promise<void> {
  if (!canViewStorageConfigs.value) return;
  storageLoading.value = true;
  try {
    storageConfigs.value = await infraApi.listStorageConfigs();
  } finally {
    storageLoading.value = false;
  }
}

function openCreateStorageDialog(): void {
  editingStorageId.value = null;
  storageForm.value = {
    configCode: '',
    configName: '',
    providerType: 'MINIO',
    endpoint: '',
    region: 'us-east-1',
    bucketName: '',
    accessKey: '',
    secretKey: '',
    basePath: './data/uploads',
    publicDomain: '',
    isDefault: false,
    status: 'ACTIVE',
    remark: '',
  };
  storageDialogVisible.value = true;
}

function openEditStorageDialog(row: StorageConfigSummary): void {
  editingStorageId.value = row.id;
  storageForm.value = {
    configCode: row.configCode,
    configName: row.configName,
    providerType: row.providerType,
    endpoint: row.endpoint || '',
    region: row.region || '',
    bucketName: row.bucketName || '',
    accessKey: '',
    secretKey: '',
    basePath: row.basePath || './data/uploads',
    publicDomain: row.publicDomain || '',
    isDefault: row.isDefault,
    status: row.status || 'ACTIVE',
    remark: row.remark || '',
  };
  storageDialogVisible.value = true;
}

async function handleSaveStorageConfig(): Promise<void> {
  if (!storageFormRef.value || storageSaving.value) return;
  const valid = await storageFormRef.value.validate().catch(() => false);
  if (!valid) return;

  storageSaving.value = true;
  try {
    const f = storageForm.value;
    const payload = {
      configCode: f.configCode.trim(),
      configName: f.configName.trim(),
      providerType: f.providerType,
      endpoint: f.endpoint.trim() || undefined,
      region: f.region.trim() || undefined,
      bucketName: f.bucketName.trim() || undefined,
      accessKey: f.accessKey.trim() || undefined,
      secretKey: f.secretKey.trim() || undefined,
      basePath: f.basePath.trim() || undefined,
      publicDomain: f.publicDomain.trim() || undefined,
      isDefault: f.isDefault,
      status: f.status,
      remark: f.remark.trim() || undefined,
    };
    if (editingStorageId.value !== null) {
      await infraApi.updateStorageConfig(editingStorageId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createStorageConfig(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    storageDialogVisible.value = false;
    await fetchStorageConfigs();
  } finally {
    storageSaving.value = false;
  }
}

async function handleActivateDefault(row: StorageConfigSummary): Promise<void> {
  if (activatingId.value !== null) return;
  activatingId.value = row.id;
  try {
    await infraApi.activateDefaultStorageConfig(row.id);
    ElMessage.success(t('files.storage.activateSuccess', { name: row.configName }));
    await fetchStorageConfigs();
  } finally {
    activatingId.value = null;
  }
}

async function handleTestStorageConnectivity(row: StorageConfigSummary): Promise<void> {
  if (testingStorageId.value !== null) return;
  testingStorageId.value = row.id;
  try {
    const result = await infraApi.testStorageConfig(row.id);
    if (result.reachable) {
      ElMessage.success(
        t('files.storage.testSuccess', {
          name: row.configName,
          latency: result.latencyMs,
          message: result.message || 'OK',
        }),
      );
    } else {
      ElMessage.warning(
        t('files.storage.testFailed', {
          name: row.configName,
          message: result.message || '-',
        }),
      );
    }
  } finally {
    testingStorageId.value = null;
  }
}

async function handleDeleteStorageConfig(row: StorageConfigSummary): Promise<void> {
  await infraApi.deleteStorageConfig(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchStorageConfigs();
}

function handleTabChange(name: string | number): void {
  if (name === 'storage') {
    void fetchStorageConfigs();
  } else {
    void fetchFiles();
  }
}

onMounted(() => {
  void fetchFiles();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <FolderOpen class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('files.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('files.subtitle') }}
        </p>
      </div>

      <el-button
        v-if="activeTab === 'files'"
        v-permission="'infra:file:write'"
        type="primary"
        @click="uploadDialogVisible = true"
      >
        <Upload class="w-4 h-4 mr-1.5" />
        {{ t('files.uploadTitle') }}
      </el-button>
      <el-button
        v-else
        v-permission="'infra:storage:write'"
        type="primary"
        @click="openCreateStorageDialog"
      >
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('files.storage.createTitle') }}
      </el-button>
    </section>

    <section class="bf-card p-5">
      <el-tabs v-model="activeTab" @tab-change="handleTabChange">
        <!-- Tab 1: File Objects -->
        <el-tab-pane :label="t('files.tabs.files')" name="files">
          <div class="space-y-4 pt-2">
            <div class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="query.keyword"
                :placeholder="t('files.searchPlaceholder')"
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
              <el-button class="ml-auto" :loading="loading" @click="fetchFiles">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table v-loading="loading" :data="files" row-key="id" class="w-full">
              <el-table-column prop="originalName" :label="t('files.originalName')" min-width="165" show-overflow-tooltip>
                <template #default="{ row }">
                  <div class="flex items-center gap-2 min-w-0">
                    <FileText class="w-4 h-4 shrink-0" style="color: var(--bf-accent);" />
                    <span class="font-medium truncate">{{ row.originalName }}</span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column prop="storageProvider" :label="t('files.storageProvider')" width="105">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">
                    <span class="inline-flex items-center gap-1">
                      <HardDrive class="w-3 h-3" />
                      {{ row.storageProvider || 'LOCAL' }}
                    </span>
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column prop="contentType" :label="t('files.contentType')" min-width="130" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.contentType || '-' }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column prop="fileSize" :label="t('files.fileSize')" width="92" align="right">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-medium whitespace-nowrap">{{ formatFileSize(row.fileSize) }}</span>
                </template>
              </el-table-column>

              <el-table-column prop="sha256" :label="t('files.sha256')" min-width="165">
                <template #default="{ row }">
                  <div v-if="row.sha256" class="inline-flex items-center gap-1.5">
                    <el-tooltip :content="row.sha256" placement="top">
                      <span class="bf-mono-pill">{{ shortenHash(row.sha256) }}</span>
                    </el-tooltip>
                    <button
                      type="button"
                      class="p-1 rounded hover:opacity-80 cursor-pointer"
                      style="color: var(--bf-text-muted);"
                      :title="t('common.copy')"
                      @click="copyText(row.sha256, `hash-${row.id}`)"
                    >
                      <Check v-if="copiedKey === `hash-${row.id}`" class="w-3.5 h-3.5 text-emerald-500" />
                      <Copy v-else class="w-3.5 h-3.5" />
                    </button>
                  </div>
                  <span v-else style="color: var(--bf-text-muted);">-</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.createdAt')" width="148">
                <template #default="{ row }">
                  <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
                    {{ formatDateTime(row.createdAt) }}
                  </span>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="235" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5 flex-wrap">
                    <el-button link type="success" size="small" @click="openInlinePreview(row)">
                      <Eye class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.preview') }}
                    </el-button>

                    <el-button link type="info" size="small" @click="openDetailDialog(row)">
                      <Info class="w-3.5 h-3.5 mr-1" />
                      {{ t('files.metadataBtn') }}
                    </el-button>

                    <el-button
                      v-permission="['infra:file:read', 'infra:file:write']"
                      link
                      type="primary"
                      size="small"
                      :loading="downloadingId === row.id"
                      @click="handleDownload(row)"
                    >
                      <Download v-if="downloadingId !== row.id" class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.download') }}
                    </el-button>

                    <span v-permission="'infra:file:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('files.deleteConfirm', { name: row.originalName })"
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
                @current-change="fetchFiles"
                @size-change="handleSearch"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Dynamic Storage Configs -->
        <el-tab-pane v-if="canViewStorageConfigs" :label="t('files.tabs.storage')" name="storage">
          <div class="space-y-4 pt-2">
            <div class="flex items-center justify-between gap-2">
              <p class="text-xs m-0" style="color: var(--bf-text-secondary);">
                {{ t('files.storage.subtitle') }}
              </p>
              <el-button :loading="storageLoading" @click="fetchStorageConfigs">
                <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
                {{ t('common.refresh') }}
              </el-button>
            </div>

            <el-table v-loading="storageLoading" :data="storageConfigs" row-key="id" class="w-full">
              <el-table-column prop="configName" :label="t('files.storage.configName')" min-width="162">
                <template #default="{ row }">
                  <div class="flex flex-wrap items-center gap-1.5 min-w-0">
                    <span class="font-medium leading-snug">{{ row.configName }}</span>
                    <el-tag v-if="row.isDefault" type="success" size="small" effect="plain" round class="shrink-0">
                      <span class="inline-flex items-center gap-1">
                        <CheckCircle2 class="w-3 h-3" />
                        {{ t('files.storage.defaultBadge') }}
                      </span>
                    </el-tag>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="configCode" :label="t('files.storage.configCode')" width="120" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="bf-mono-pill">{{ row.configCode }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="providerType" :label="t('files.storage.providerType')" width="114">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">{{ row.providerType }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column :label="t('files.storage.endpointOrPath')" min-width="142" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="font-mono text-xs" style="color: var(--bf-text-secondary);">
                    {{ row.providerType === 'LOCAL' ? row.basePath || './data/uploads' : `${row.endpoint || '-'} / ${row.bucketName || '-'}` }}
                  </span>
                </template>
              </el-table-column>
              <el-table-column :label="t('files.storage.credentials')" width="104">
                <template #default="{ row }">
                  <span v-if="row.providerType === 'LOCAL'" class="text-xs" style="color: var(--bf-text-muted);">-</span>
                  <div v-else class="text-[11px] font-mono">
                    <div>{{ row.accessKeyMasked || '-' }}</div>
                    <el-tag size="small" :type="row.secretKeyConfigured ? 'success' : 'info'" effect="plain">
                      {{ row.secretKeyConfigured ? t('files.storage.secretEncrypted') : t('files.storage.secretNotSet') }}
                    </el-tag>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="t('common.status')" width="82">
                <template #default="{ row }">
                  <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column :label="t('common.actions')" width="210" fixed="right">
                <template #default="{ row }">
                  <div class="flex items-center gap-1.5 whitespace-nowrap">
                    <el-tooltip :content="t('files.storage.testConnectivity')" placement="top">
                      <el-button
                        v-permission="'infra:storage:write'"
                        link
                        type="info"
                        size="small"
                        :aria-label="t('files.storage.testConnectivity')"
                        :loading="testingStorageId === row.id"
                        @click="handleTestStorageConnectivity(row)"
                      >
                        <Wifi v-if="testingStorageId !== row.id" class="w-4 h-4" />
                      </el-button>
                    </el-tooltip>
                    <el-tooltip v-if="!row.isDefault" :content="t('files.storage.activateDefault')" placement="top">
                      <el-button
                        v-permission="'infra:storage:write'"
                        link
                        type="success"
                        size="small"
                        :aria-label="t('files.storage.activateDefault')"
                        :loading="activatingId === row.id"
                        @click="handleActivateDefault(row)"
                      >
                        <Star class="w-4 h-4" />
                      </el-button>
                    </el-tooltip>
                    <el-button
                      v-permission="'infra:storage:write'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditStorageDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>
                    <span v-if="!row.isDefault" v-permission="'infra:storage:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('files.storage.deleteConfirm', { name: row.configName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeleteStorageConfig(row)"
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

    <!-- Upload Dialog using reusable FileUpload -->
    <el-dialog
      v-model="uploadDialogVisible"
      :title="t('files.uploadTitle')"
      width="520px"
      destroy-on-close
    >
      <div class="space-y-3">
        <p class="text-xs m-0" style="color: var(--bf-text-secondary);">
          {{ t('files.dropSubHint') }}
        </p>
        <FileUpload @uploaded="handleFileUploaded" />
      </div>
    </el-dialog>

    <!-- Authenticated Image / PDF Inline Preview Modal -->
    <ImagePreview
      v-model="previewVisible"
      :file-id="previewTarget?.id"
      :file-name="previewTarget?.originalName"
      :content-type="previewTarget?.contentType"
    />

    <!-- File Metadata Detail Dialog -->
    <el-dialog
      v-model="detailDialogVisible"
      :title="t('files.detailTitle')"
      width="560px"
      destroy-on-close
    >
      <div v-if="selectedFile" class="space-y-4 text-xs">
        <div
          class="p-4 rounded-xl border space-y-3"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center gap-2.5">
            <FileText class="w-5 h-5 shrink-0" style="color: var(--bf-accent);" />
            <div class="min-w-0">
              <div class="text-sm font-semibold break-all" style="color: var(--bf-text-primary);">
                {{ selectedFile.originalName }}
              </div>
              <div class="font-mono mt-0.5" style="color: var(--bf-text-muted);">
                {{ formatFileSize(selectedFile.fileSize) }} ·
                {{ t('files.bytesUnit', { bytes: selectedFile.fileSize }) }}
              </div>
            </div>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-2 border-t" style="border-color: var(--bf-border-subtle);">
            <div>
              <div class="mb-1" style="color: var(--bf-text-muted);">{{ t('files.storageProvider') }}</div>
              <span class="bf-mono-pill">{{ selectedFile.storageProvider }}</span>
            </div>
            <div>
              <div class="mb-1" style="color: var(--bf-text-muted);">{{ t('files.contentType') }}</div>
              <span class="font-mono" style="color: var(--bf-text-secondary);">
                {{ selectedFile.contentType || '-' }}
              </span>
            </div>
            <div class="sm:col-span-2">
              <div class="mb-1 flex items-center justify-between" style="color: var(--bf-text-muted);">
                <span>{{ t('files.objectKey') }}</span>
                <el-button
                  link
                  type="primary"
                  size="small"
                  @click="copyText(selectedFile.objectKey, 'detail-key')"
                >
                  <Copy class="w-3 h-3 mr-1" />
                  {{ t('common.copy') }}
                </el-button>
              </div>
              <div
                class="font-mono break-all p-2 rounded-lg border"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
              >
                {{ selectedFile.objectKey }}
              </div>
            </div>
            <div v-if="selectedFile.sha256" class="sm:col-span-2">
              <div class="mb-1 flex items-center justify-between" style="color: var(--bf-text-muted);">
                <span class="inline-flex items-center gap-1">
                  <Hash class="w-3 h-3" />
                  {{ t('files.sha256') }}
                </span>
                <el-button
                  link
                  type="primary"
                  size="small"
                  @click="copyText(selectedFile.sha256, 'detail-hash')"
                >
                  <Copy class="w-3 h-3 mr-1" />
                  {{ t('common.copy') }}
                </el-button>
              </div>
              <div
                class="font-mono break-all p-2 rounded-lg border"
                style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);"
              >
                {{ selectedFile.sha256 }}
              </div>
            </div>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="detailDialogVisible = false">{{ t('common.close') }}</el-button>
        <el-button
          v-if="selectedFile"
          v-permission="['infra:file:read', 'infra:file:write']"
          type="primary"
          :loading="downloadingId === selectedFile.id"
          @click="handleDownload(selectedFile)"
        >
          <Download class="w-4 h-4 mr-1.5" />
          {{ t('common.download') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Create / Edit Storage Config Dialog -->
    <el-dialog
      v-model="storageDialogVisible"
      :title="editingStorageId !== null ? t('files.storage.editTitle') : t('files.storage.createTitle')"
      width="600px"
      destroy-on-close
    >
      <el-form ref="storageFormRef" :model="storageForm" :rules="storageRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('files.storage.configCode')" prop="configCode">
            <el-input v-model="storageForm.configCode" :disabled="editingStorageId !== null" placeholder="minio-prod" />
          </el-form-item>
          <el-form-item :label="t('files.storage.configName')" prop="configName">
            <el-input v-model="storageForm.configName" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('files.storage.providerType')" prop="providerType">
            <el-select v-model="storageForm.providerType" class="w-full">
              <el-option v-for="pt in STORAGE_PROVIDER_TYPES" :key="pt" :value="pt" :label="pt" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('common.status')">
            <el-radio-group v-model="storageForm.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <el-form-item v-if="isLocalStorageProvider" :label="t('files.storage.basePath')">
          <el-input v-model="storageForm.basePath" placeholder="./data/uploads" />
        </el-form-item>

        <template v-else>
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
            <el-form-item :label="t('files.storage.endpoint')">
              <el-input v-model="storageForm.endpoint" :placeholder="'https://oss-cn-hangzhou.aliyuncs.com'" />
            </el-form-item>
            <el-form-item :label="t('files.storage.bucketName')">
              <el-input v-model="storageForm.bucketName" placeholder="bootfather-assets" />
            </el-form-item>
          </div>
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
            <el-form-item :label="t('files.storage.region')">
              <el-input v-model="storageForm.region" placeholder="cn-hangzhou" />
            </el-form-item>
            <el-form-item :label="t('files.storage.publicDomain')">
              <el-input v-model="storageForm.publicDomain" :placeholder="'https://cdn.example.com'" />
            </el-form-item>
          </div>
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
            <el-form-item :label="t('files.storage.accessKey')">
              <el-input v-model="storageForm.accessKey" autocomplete="off" />
            </el-form-item>
            <el-form-item :label="t('files.storage.secretKey')">
              <el-input
                v-model="storageForm.secretKey"
                type="password"
                show-password
                :placeholder="editingStorageId !== null ? t('files.storage.secretKeepHint') : ''"
                autocomplete="new-password"
              />
            </el-form-item>
          </div>
        </template>

        <el-form-item :label="t('common.remark')">
          <el-input v-model="storageForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="storageDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="storageSaving" @click="handleSaveStorageConfig">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
