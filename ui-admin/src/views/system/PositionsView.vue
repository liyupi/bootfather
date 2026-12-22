<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import { Briefcase, Pencil, Plus, Search, Trash2 } from '@lucide/vue';
import { systemApi } from '@/api/system';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import type { PositionSummary } from '@/types/iam';
import { formatDateTime } from '@/utils/format';

defineOptions({ name: 'PositionsView' });

const { t } = useI18n();

const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const tableDensity = ref<TableDensity>('default');
const keyword = ref('');
const positions = ref<PositionSummary[]>([]);

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

const form = reactive({
  positionCode: '',
  positionName: '',
  gradeCode: '',
  sortOrder: 0,
  status: 'ACTIVE',
  remark: '',
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  positionCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  positionName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

async function fetchPositions(): Promise<void> {
  loading.value = true;
  try {
    positions.value = await systemApi.listPositions({ keyword: keyword.value });
  } finally {
    loading.value = false;
  }
}

function openCreateDialog(): void {
  editingId.value = null;
  form.positionCode = '';
  form.positionName = '';
  form.gradeCode = '';
  form.sortOrder = positions.value.length + 1;
  form.status = 'ACTIVE';
  form.remark = '';
  dialogVisible.value = true;
}

function openEditDialog(row: PositionSummary): void {
  editingId.value = row.id;
  form.positionCode = row.positionCode;
  form.positionName = row.positionName;
  form.gradeCode = row.gradeCode || '';
  form.sortOrder = row.sortOrder ?? 0;
  form.status = row.status || 'ACTIVE';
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
      positionCode: form.positionCode.trim().toUpperCase(),
      positionName: form.positionName.trim(),
      gradeCode: form.gradeCode.trim(),
      sortOrder: form.sortOrder,
      status: form.status,
      remark: form.remark.trim(),
    };
    if (isEditMode.value && editingId.value !== null) {
      await systemApi.updatePosition(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await systemApi.createPosition(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    dialogVisible.value = false;
    await fetchPositions();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: PositionSummary): Promise<void> {
  await systemApi.deletePosition(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchPositions();
}

onMounted(() => {
  void fetchPositions();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Briefcase class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('positions.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('positions.subtitle') }}
        </p>
      </div>

      <el-button v-permission="'iam:position:write'" type="primary" @click="openCreateDialog">
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('positions.createTitle') }}
      </el-button>
    </section>

    <section class="bf-card p-5 space-y-4">
      <div v-show="showSearch" class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="keyword"
          :placeholder="t('positions.searchPlaceholder')"
          clearable
          class="!w-72"
          @keyup.enter="fetchPositions"
          @clear="fetchPositions"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <el-button type="primary" plain @click="fetchPositions">
          {{ t('common.search') }}
        </el-button>
      </div>

      <TableToolbar
        v-model:show-search="showSearch"
        v-model:density="tableDensity"
        :loading="loading"
        @refresh="fetchPositions"
      />

      <el-table v-loading="loading" :data="positions" :size="tableDensity" row-key="id" class="w-full">
        <el-table-column prop="positionCode" :label="t('positions.code')" width="135" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.positionCode }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="positionName" :label="t('positions.name')" min-width="125" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-medium">{{ row.positionName }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="gradeCode" :label="t('positions.grade')" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.gradeCode" size="small" effect="plain" class="font-mono whitespace-nowrap">
              {{ row.gradeCode }}
            </el-tag>
            <span v-else style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="sortOrder" :label="t('common.sortOrder')" width="68" align="center" />
        <el-table-column prop="status" :label="t('common.status')" width="88" align="center">
          <template #default="{ row }">
            <el-tag
              :type="row.status === 'ACTIVE' ? 'success' : 'info'"
              size="small"
              effect="plain"
              round
              class="whitespace-nowrap"
            >
              {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" :label="t('common.remark')" min-width="140" show-overflow-tooltip />
        <el-table-column :label="t('common.createdAt')" width="155">
          <template #default="{ row }">
            <span class="font-mono text-xs whitespace-nowrap" style="color: var(--bf-text-muted);">
              {{ formatDateTime(row.createdAt) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="104" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <el-button
                v-permission="'iam:position:write'"
                text
                size="small"
                type="primary"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5" />
              </el-button>
              <span v-permission="'iam:position:write'" class="inline-flex">
                <el-popconfirm :title="t('common.deleteConfirm')" @confirm="handleDelete(row)">
                  <template #reference>
                    <el-button text size="small" type="danger">
                      <Trash2 class="w-3.5 h-3.5" />
                    </el-button>
                  </template>
                </el-popconfirm>
              </span>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('positions.editTitle') : t('positions.createTitle')"
      width="480px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item :label="t('positions.code')" prop="positionCode">
          <el-input v-model="form.positionCode" :disabled="isEditMode" placeholder="ARCH_LEAD" />
        </el-form-item>
        <el-form-item :label="t('positions.name')" prop="positionName">
          <el-input v-model="form.positionName" :placeholder="t('positions.namePlaceholder')" />
        </el-form-item>
        <div class="grid grid-cols-2 gap-3">
          <el-form-item :label="t('positions.grade')">
            <el-input v-model="form.gradeCode" placeholder="P8 / M2" />
          </el-form-item>
          <el-form-item :label="t('common.sortOrder')">
            <el-input-number v-model="form.sortOrder" :min="0" :max="9999" class="!w-full" />
          </el-form-item>
        </div>
        <el-form-item :label="t('common.status')">
          <el-radio-group v-model="form.status">
            <el-radio value="ACTIVE">{{ t('common.active') }}</el-radio>
            <el-radio value="DISABLED">{{ t('common.disabled') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('common.remark')">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
