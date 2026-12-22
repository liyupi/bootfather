<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  FileSpreadsheet,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  SlidersHorizontal,
  Trash2,
  Upload,
} from '@lucide/vue';
import { infraApi } from '@/api/infra';
import type { InfraParam } from '@/types/infra';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'ParamsView' });

const { t } = useI18n();

const loading = ref(false);
const saving = ref(false);
const exporting = ref(false);
const importing = ref(false);

const params = ref<InfraParam[]>([]);
const total = ref(0);
const fileInputRef = ref<HTMLInputElement | null>(null);

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
});

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

const form = reactive<{
  paramKey: string;
  paramName: string;
  paramValue: string;
  category: string;
  builtIn: boolean;
  remark: string;
}>({
  paramKey: '',
  paramName: '',
  paramValue: '',
  category: 'SYSTEM',
  builtIn: false,
  remark: '',
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  paramKey: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  paramName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  paramValue: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

async function fetchParams(): Promise<void> {
  loading.value = true;
  try {
    const res = await infraApi.listParams({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
    });
    params.value = res.items;
    total.value = res.total;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchParams();
}

function handleReset(): void {
  query.keyword = '';
  query.page = 1;
  void fetchParams();
}

function openCreateDialog(): void {
  editingId.value = null;
  form.paramKey = '';
  form.paramName = '';
  form.paramValue = '';
  form.category = 'SYSTEM';
  form.builtIn = false;
  form.remark = '';
  dialogVisible.value = true;
}

function openEditDialog(row: InfraParam): void {
  editingId.value = row.id;
  form.paramKey = row.paramKey;
  form.paramName = row.paramName;
  form.paramValue = row.paramValue;
  form.category = row.category || 'SYSTEM';
  form.builtIn = Boolean(row.builtIn);
  form.remark = row.remark || '';
  dialogVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload = {
      paramKey: form.paramKey.trim(),
      paramName: form.paramName.trim(),
      paramValue: form.paramValue,
      category: form.category.trim() || undefined,
      builtIn: form.builtIn,
      remark: form.remark.trim() || undefined,
    };

    if (isEditMode.value && editingId.value !== null) {
      await infraApi.updateParam(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createParam(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchParams();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: InfraParam): Promise<void> {
  await infraApi.deleteParam(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (params.value.length === 1 && query.page > 1) {
    query.page -= 1;
  }
  await fetchParams();
}

async function handleExportExcel(): Promise<void> {
  if (exporting.value) return;
  exporting.value = true;
  try {
    await infraApi.exportParams();
    ElMessage.success(t('params.exportSuccess'));
  } finally {
    exporting.value = false;
  }
}

function triggerImportSelect(): void {
  fileInputRef.value?.click();
}

async function handleImportFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  // 立即重置 value，保证连续导入同名文件仍可触发 change 事件
  input.value = '';
  if (!file) return;

  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    ElMessage.warning(t('params.invalidExcelHint'));
    return;
  }

  importing.value = true;
  try {
    const result = await infraApi.importParams(file);
    let count: number | undefined;
    if (typeof result === 'number') {
      count = result;
    } else if (result && typeof result === 'object') {
      count =
        result.importedCount ??
        result.imported ??
        result.total ??
        (typeof result.created === 'number' || typeof result.updated === 'number'
          ? (result.created ?? 0) + (result.updated ?? 0)
          : undefined);
    }
    if (typeof count === 'number') {
      ElMessage.success(t('params.importSuccessCount', { count }));
    } else {
      ElMessage.success(t('params.importSuccess'));
    }
    await fetchParams();
  } finally {
    importing.value = false;
  }
}

onMounted(() => {
  void fetchParams();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <SlidersHorizontal class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('params.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('params.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <input
          ref="fileInputRef"
          type="file"
          accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
          class="hidden"
          @change="handleImportFileChange"
        />

        <el-button
          v-permission="['infra:param:read', 'infra:param:write']"
          :loading="exporting"
          @click="handleExportExcel"
        >
          <FileSpreadsheet class="w-4 h-4 mr-1.5" />
          {{ t('params.exportExcel') }}
        </el-button>

        <el-button
          v-permission="'infra:param:write'"
          :loading="importing"
          @click="triggerImportSelect"
        >
          <Upload class="w-4 h-4 mr-1.5" />
          {{ t('params.importExcel') }}
        </el-button>

        <el-button
          v-permission="'infra:param:write'"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('params.createTitle') }}
        </el-button>
      </div>
    </section>

    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="query.keyword"
          :placeholder="t('params.searchPlaceholder')"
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
        <el-button class="ml-auto" :loading="loading" @click="fetchParams">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
      </div>

      <el-table v-loading="loading" :data="params" row-key="id" class="w-full">
        <el-table-column prop="paramName" :label="t('params.paramName')" min-width="130" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-medium">{{ row.paramName }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="paramKey" :label="t('params.paramKey')" min-width="165" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.paramKey }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="paramValue" :label="t('params.paramValue')" min-width="145" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-mono text-xs font-medium" style="color: var(--bf-text-primary);">
              {{ row.paramValue }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="category" :label="t('params.category')" width="105">
          <template #default="{ row }">
            <el-tag v-if="row.category" size="small" effect="plain" class="font-mono">
              {{ row.category }}
            </el-tag>
            <span v-else style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column prop="builtIn" :label="t('params.builtIn')" width="86" align="center">
          <template #default="{ row }">
            <el-tag :type="Boolean(row.builtIn) ? 'warning' : 'info'" size="small" effect="plain" round>
              {{ Boolean(row.builtIn) ? t('params.builtInTag') : t('params.customTag') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="remark" :label="t('common.remark')" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.remark || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.updatedAt')" width="150">
          <template #default="{ row }">
            <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
              {{ formatDateTime(row.updatedAt) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="136" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <el-button
                v-permission="'infra:param:write'"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="'infra:param:write'" class="inline-flex">
                <el-popconfirm
                  :title="t('params.deleteConfirm', { name: row.paramName })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      :disabled="Boolean(row.builtIn)"
                      :title="Boolean(row.builtIn) ? t('params.builtInProtected') : t('common.delete')"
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

      <div class="flex justify-end pt-2">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="fetchParams"
          @size-change="handleSearch"
        />
      </div>
    </section>

    <!-- Create / Edit Parameter Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('params.editTitle') : t('params.createTitle')"
      width="560px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('params.paramKey')" prop="paramKey">
            <el-input
              v-model="form.paramKey"
              :disabled="isEditMode"
              :placeholder="t('params.paramKeyPlaceholder')"
              autocomplete="off"
            />
          </el-form-item>

          <el-form-item :label="t('params.paramName')" prop="paramName">
            <el-input v-model="form.paramName" autocomplete="off" />
          </el-form-item>
        </div>

        <el-form-item :label="t('params.paramValue')" prop="paramValue">
          <el-input v-model="form.paramValue" type="textarea" :rows="2" autocomplete="off" />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('params.category')" prop="category">
            <el-input
              v-model="form.category"
              :placeholder="t('params.categoryPlaceholder')"
              autocomplete="off"
            />
          </el-form-item>

          <el-form-item :label="t('params.builtIn')" prop="builtIn">
            <el-switch
              v-model="form.builtIn"
              :disabled="isEditMode"
              :active-text="t('common.yes')"
              :inactive-text="t('common.no')"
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
