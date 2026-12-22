<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  Building2,
  ChevronDown,
  ChevronRight,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
} from '@lucide/vue';
import { systemApi } from '@/api/system';
import type { DepartmentNode, RecordStatus } from '@/types/iam';
import { collectSelfAndDescendantIds } from '@/utils/format';

defineOptions({ name: 'DepartmentsView' });

interface ParentDeptOption {
  id: number;
  label: string;
  disabled?: boolean;
  children?: ParentDeptOption[];
}

const { t } = useI18n();

const loading = ref(false);
const saving = ref(false);
const treeData = ref<DepartmentNode[]>([]);
const expandAll = ref(true);
const tableRenderKey = ref(0);

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

const form = reactive<{
  parentId: number;
  deptCode: string;
  deptName: string;
  leaderName: string;
  sortOrder: number;
  status: RecordStatus;
}>({
  parentId: 0,
  deptCode: '',
  deptName: '',
  leaderName: '',
  sortOrder: 0,
  status: 'ACTIVE',
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  deptCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  deptName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

const parentSelectOptions = computed<ParentDeptOption[]>(() => {
  const blockedIds =
    editingId.value !== null ? collectSelfAndDescendantIds(treeData.value, editingId.value) : new Set<number>();

  const transform = (nodes: DepartmentNode[]): ParentDeptOption[] =>
    nodes.map((node) => ({
      id: node.id,
      label: `${node.deptName} (${node.deptCode})`,
      disabled: blockedIds.has(node.id),
      children: node.children?.length ? transform(node.children) : undefined,
    }));

  return [
    {
      id: 0,
      label: t('departments.rootDept'),
      children: transform(treeData.value),
    },
  ];
});

function toggleExpandAll(): void {
  expandAll.value = !expandAll.value;
  tableRenderKey.value += 1;
}

async function fetchTree(): Promise<void> {
  loading.value = true;
  try {
    treeData.value = await systemApi.getDepartmentTree();
  } finally {
    loading.value = false;
  }
}

function openCreateDialog(parentDept?: DepartmentNode): void {
  editingId.value = null;
  form.parentId = parentDept ? parentDept.id : 0;
  form.deptCode = '';
  form.deptName = '';
  form.leaderName = '';
  form.sortOrder = 0;
  form.status = 'ACTIVE';
  dialogVisible.value = true;
}

function openEditDialog(row: DepartmentNode): void {
  editingId.value = row.id;
  form.parentId = row.parentId ?? 0;
  form.deptCode = row.deptCode;
  form.deptName = row.deptName;
  form.leaderName = row.leaderName || '';
  form.sortOrder = row.sortOrder ?? 0;
  form.status = row.status;
  dialogVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) {
    return;
  }
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) {
    return;
  }

  saving.value = true;
  try {
    const payload = {
      parentId: form.parentId ?? 0,
      deptCode: form.deptCode.trim().toUpperCase(),
      deptName: form.deptName.trim(),
      leaderName: form.leaderName.trim() || undefined,
      sortOrder: form.sortOrder,
      status: form.status,
    };

    if (isEditMode.value && editingId.value !== null) {
      await systemApi.updateDepartment(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await systemApi.createDepartment(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchTree();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: DepartmentNode): Promise<void> {
  await systemApi.deleteDepartment(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchTree();
}

onMounted(() => {
  void fetchTree();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Building2 class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('departments.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('departments.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2">
        <el-button @click="toggleExpandAll">
          <ChevronDown v-if="!expandAll" class="w-3.5 h-3.5 mr-1" />
          <ChevronRight v-else class="w-3.5 h-3.5 mr-1" />
          {{ expandAll ? t('common.collapseAll') : t('common.expandAll') }}
        </el-button>
        <el-button :loading="loading" @click="fetchTree">
          <RefreshCw class="w-3.5 h-3.5 mr-1.5" />
          {{ t('common.refresh') }}
        </el-button>
        <el-button
          v-permission="['iam:department:write', 'iam:dept:write', 'iam:department:create']"
          type="primary"
          @click="openCreateDialog()"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('departments.createTitle') }}
        </el-button>
      </div>
    </section>

    <section class="bf-card p-5">
      <el-table
        :key="tableRenderKey"
        v-loading="loading"
        :data="treeData"
        row-key="id"
        :default-expand-all="expandAll"
        :tree-props="{ children: 'children' }"
        class="w-full"
      >
        <el-table-column prop="deptName" :label="t('departments.deptName')" min-width="220">
          <template #default="{ row }">
            <span class="inline-flex items-center gap-2 font-medium">
              <Building2 class="w-4 h-4 shrink-0" style="color: var(--bf-accent);" />
              <span>{{ row.deptName }}</span>
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="deptCode" :label="t('departments.deptCode')" min-width="150">
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.deptCode }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="leaderName" :label="t('departments.leaderName')" min-width="140">
          <template #default="{ row }">
            <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.leaderName || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="sortOrder" :label="t('common.sortOrder')" width="90" align="center" />

        <el-table-column prop="status" :label="t('common.status')" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
              {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="220" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <el-button
                v-permission="['iam:department:write', 'iam:dept:write', 'iam:department:create']"
                link
                type="primary"
                size="small"
                @click="openCreateDialog(row)"
              >
                <Plus class="w-3.5 h-3.5 mr-0.5" />
                {{ t('departments.addChild') }}
              </el-button>

              <el-button
                v-permission="['iam:department:write', 'iam:dept:write', 'iam:department:update']"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-0.5" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="['iam:department:write', 'iam:dept:write', 'iam:department:delete']" class="inline-flex">
                <el-popconfirm
                  :title="t('departments.deleteConfirm', { name: row.deptName })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button link type="danger" size="small">
                      <Trash2 class="w-3.5 h-3.5 mr-0.5" />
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

    <!-- Create / Edit Department Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('departments.editTitle') : t('departments.createTitle')"
      width="520px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item :label="t('departments.parentDept')" prop="parentId">
          <el-tree-select
            v-model="form.parentId"
            :data="parentSelectOptions"
            :props="{ value: 'id', label: 'label', children: 'children', disabled: 'disabled' }"
            check-strictly
            default-expand-all
            class="w-full"
          />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('departments.deptCode')" prop="deptCode">
            <el-input
              v-model="form.deptCode"
              :disabled="isEditMode"
              :placeholder="t('departments.deptCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('departments.deptName')" prop="deptName">
            <el-input v-model="form.deptName" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-x-4">
          <el-form-item :label="t('departments.leaderName')" prop="leaderName" class="sm:col-span-2">
            <el-input v-model="form.leaderName" />
          </el-form-item>

          <el-form-item :label="t('common.sortOrder')" prop="sortOrder">
            <el-input-number v-model="form.sortOrder" :min="0" :max="9999" class="!w-full" />
          </el-form-item>
        </div>

        <el-form-item :label="t('common.status')" prop="status">
          <el-radio-group v-model="form.status">
            <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
            <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
          </el-radio-group>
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
