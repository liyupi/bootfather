<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type ElTree, type FormInstance, type FormRules } from 'element-plus';
import { Pencil, Plus, Search, Shield, Trash2 } from '@lucide/vue';
import { systemApi } from '@/api/system';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import { useAuthStore } from '@/stores/auth';
import type {
  DataScopeLevel,
  DepartmentNode,
  PermissionNode,
  RecordStatus,
  RoleSummary,
} from '@/types/iam';
import { flattenTree } from '@/utils/format';

defineOptions({ name: 'RolesView' });

const { t } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const saving = ref(false);
const showSearch = ref(true);
const tableDensity = ref<TableDensity>('default');
const keyword = ref('');
const roles = ref<RoleSummary[]>([]);

const filteredRoles = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  if (!kw) return roles.value;
  return roles.value.filter(
    (r) =>
      r.roleName.toLowerCase().includes(kw) ||
      r.roleCode.toLowerCase().includes(kw) ||
      (r.description || '').toLowerCase().includes(kw),
  );
});
const permissionTree = ref<PermissionNode[]>([]);
const permissionTreeLoaded = ref(false);
const departmentTree = ref<DepartmentNode[]>([]);
const departmentTreeLoaded = ref(false);

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();
const treeRef = ref<InstanceType<typeof ElTree>>();
const customDeptTreeRef = ref<InstanceType<typeof ElTree>>();

const dataScopeOptions: DataScopeLevel[] = [
  'ALL',
  'DEPT_AND_CHILDREN',
  'DEPT_ONLY',
  'CUSTOM',
  'SELF_ONLY',
];

const form = reactive<{
  roleCode: string;
  roleName: string;
  dataScope: DataScopeLevel;
  status: RecordStatus;
  description: string;
  permissionIds: number[];
  customDeptIds: number[];
}>({
  roleCode: '',
  roleName: '',
  dataScope: 'SELF_ONLY',
  status: 'ACTIVE',
  description: '',
  permissionIds: [],
  customDeptIds: [],
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  roleCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  roleName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  dataScope: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

function dataScopeTagType(scope: DataScopeLevel): 'danger' | 'warning' | 'primary' | 'success' | 'info' {
  switch (scope) {
    case 'ALL':
      return 'danger';
    case 'DEPT_AND_CHILDREN':
      return 'warning';
    case 'DEPT_ONLY':
      return 'primary';
    case 'CUSTOM':
      return 'success';
    default:
      return 'info';
  }
}

async function fetchRoles(): Promise<void> {
  loading.value = true;
  try {
    roles.value = await systemApi.listRoles();
  } finally {
    loading.value = false;
  }
}

async function loadPermissions(): Promise<void> {
  const [permRes, deptRes] = await Promise.allSettled([
    systemApi.getPermissionTree(true),
    systemApi.getDepartmentTree(true),
  ]);
  permissionTreeLoaded.value = permRes.status === 'fulfilled' && Array.isArray(permRes.value);
  permissionTree.value = permissionTreeLoaded.value && permRes.status === 'fulfilled' ? permRes.value : [];
  departmentTreeLoaded.value = deptRes.status === 'fulfilled' && Array.isArray(deptRes.value);
  departmentTree.value = departmentTreeLoaded.value && deptRes.status === 'fulfilled' ? deptRes.value : [];
}

async function openCreateDialog(): Promise<void> {
  editingId.value = null;
  form.roleCode = '';
  form.roleName = '';
  form.dataScope = 'SELF_ONLY';
  form.status = 'ACTIVE';
  form.description = '';
  form.permissionIds = [];
  form.customDeptIds = [];
  dialogVisible.value = true;
  await nextTick();
  treeRef.value?.setCheckedKeys([], false);
  customDeptTreeRef.value?.setCheckedKeys([], false);
}

async function openEditDialog(row: RoleSummary): Promise<void> {
  editingId.value = row.id;
  form.roleCode = row.roleCode;
  form.roleName = row.roleName;
  form.dataScope = row.dataScope;
  form.status = row.status;
  form.description = row.description || '';
  form.permissionIds = [...(row.permissionIds ?? [])];
  form.customDeptIds = [...(row.customDeptIds ?? [])];
  dialogVisible.value = true;
  await nextTick();
  treeRef.value?.setCheckedKeys(form.permissionIds, false);
  if (form.dataScope === 'CUSTOM') {
    customDeptTreeRef.value?.setCheckedKeys(form.customDeptIds, false);
  }
}

watch(
  () => form.dataScope,
  async (nextScope) => {
    if (nextScope === 'CUSTOM' && dialogVisible.value) {
      await nextTick();
      customDeptTreeRef.value?.setCheckedKeys(form.customDeptIds, false);
    }
  },
);

// 若用户在权限树/部门树异步加载完成前提前打开编辑弹窗，树就绪后自动回填原有勾选，防止保存时提交空数组误清空授权
watch(permissionTreeLoaded, async (loaded) => {
  if (loaded && dialogVisible.value) {
    await nextTick();
    treeRef.value?.setCheckedKeys(form.permissionIds, false);
  }
});

watch(departmentTreeLoaded, async (loaded) => {
  if (loaded && dialogVisible.value && form.dataScope === 'CUSTOM') {
    await nextTick();
    customDeptTreeRef.value?.setCheckedKeys(form.customDeptIds, false);
  }
});

function selectAllPermissions(): void {
  const allIds = flattenTree(permissionTree.value).map((node) => node.id);
  treeRef.value?.setCheckedKeys(allIds, false);
}

function clearAllPermissions(): void {
  treeRef.value?.setCheckedKeys([], false);
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) {
    return;
  }
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) {
    return;
  }

  // check-strictly 模式下直接读取已选节点主键；若权限树未能加载则编辑态省略 permissionIds，防止误清空角色权限
  const checkedKeys = (treeRef.value?.getCheckedKeys(false) ?? []) as number[];
  const customDeptKeys =
    form.dataScope === 'CUSTOM'
      ? ((customDeptTreeRef.value?.getCheckedKeys(false) ?? []) as number[])
      : [];
  const includePermissions = !isEditMode.value || permissionTreeLoaded.value;
  const includeCustomDepts =
    form.dataScope !== 'CUSTOM' || !isEditMode.value || departmentTreeLoaded.value;

  saving.value = true;
  try {
    const payload = {
      roleCode: form.roleCode.trim().toUpperCase(),
      roleName: form.roleName.trim(),
      dataScope: form.dataScope,
      status: form.status,
      description: form.description.trim() || undefined,
      ...(includePermissions ? { permissionIds: checkedKeys } : {}),
      ...(includeCustomDepts ? { customDeptIds: customDeptKeys } : {}),
    };

    if (isEditMode.value && editingId.value !== null) {
      await systemApi.updateRole(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await systemApi.createRole(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchRoles();
    // 角色授权变更后同步刷新当前会话权限与动态菜单
    void authStore.hydrate(true);
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: RoleSummary): Promise<void> {
  await systemApi.deleteRole(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchRoles();
}

onMounted(() => {
  void fetchRoles();
  void loadPermissions();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Shield class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('roles.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('roles.subtitle') }}
        </p>
      </div>

      <div class="flex items-center gap-2">
        <el-button
          v-permission="['iam:role:write', 'iam:role:create']"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('roles.createTitle') }}
        </el-button>
      </div>
    </section>

    <section class="bf-card p-5 space-y-4">
      <div v-show="showSearch" class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="keyword"
          :placeholder="t('roles.searchPlaceholder')"
          clearable
          class="!w-72"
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
        @refresh="fetchRoles"
      />

      <el-table v-loading="loading" :data="filteredRoles" :size="tableDensity" row-key="id" class="w-full">
        <el-table-column prop="roleName" :label="t('roles.roleName')" min-width="130" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="font-medium">{{ row.roleName }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="roleCode" :label="t('roles.roleCode')" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.roleCode }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="dataScope" :label="t('roles.dataScope')" min-width="165">
          <template #default="{ row }">
            <div class="flex items-center gap-1.5 flex-wrap">
              <el-tag :type="dataScopeTagType(row.dataScope)" size="small" effect="plain" round>
                {{ t(`dataScope.${row.dataScope}`) }}
              </el-tag>
              <span
                v-if="row.dataScope === 'CUSTOM' && row.customDeptIds?.length"
                class="text-[11px] font-mono"
                style="color: var(--bf-text-muted);"
              >
                ({{ row.customDeptIds.length }})
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('roles.permissionsColumn')" width="116">
          <template #default="{ row }">
            <span class="text-xs font-mono" style="color: var(--bf-text-secondary);">
              {{ t('roles.permissionCount', { count: row.permissionIds?.length ?? 0 }) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="status" :label="t('common.status')" width="92">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
              {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="description" :label="t('roles.description')" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.description || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="142" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-1">
              <el-button
                v-permission="['iam:role:write', 'iam:role:update']"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="['iam:role:write', 'iam:role:delete']" class="inline-flex">
                <el-popconfirm
                  :title="t('roles.deleteConfirm', { name: row.roleName })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      :disabled="row.roleCode === 'SUPER_ADMIN'"
                      :title="row.roleCode === 'SUPER_ADMIN' ? t('roles.superAdminProtected') : t('common.delete')"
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
    </section>

    <!-- Create / Edit Role Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('roles.editTitle') : t('roles.createTitle')"
      width="620px"
      top="5vh"
      append-to-body
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('roles.roleCode')" prop="roleCode">
            <el-input
              v-model="form.roleCode"
              :disabled="isEditMode"
              :placeholder="t('roles.roleCodePlaceholder')"
            />
          </el-form-item>

          <el-form-item :label="t('roles.roleName')" prop="roleName">
            <el-input v-model="form.roleName" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('roles.dataScope')" prop="dataScope">
            <el-select v-model="form.dataScope" class="w-full">
              <el-option
                v-for="scope in dataScopeOptions"
                :key="scope"
                :value="scope"
                :label="t(`dataScope.${scope}`)"
              >
                <div class="py-0.5">
                  <div class="text-xs font-medium">{{ t(`dataScope.${scope}`) }}</div>
                  <div class="text-[11px]" style="color: var(--bf-text-muted);">
                    {{ t(`dataScope.${scope}_DESC`) }}
                  </div>
                </div>
              </el-option>
            </el-select>
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="status">
            <el-radio-group v-model="form.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <el-form-item v-if="form.dataScope === 'CUSTOM'" :label="t('roles.customDeptsLabel')">
          <div
            class="w-full rounded-xl border p-3 max-h-48 overflow-y-auto"
            style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
          >
            <el-tree
              ref="customDeptTreeRef"
              :data="departmentTree"
              node-key="id"
              :default-checked-keys="form.customDeptIds"
              show-checkbox
              check-strictly
              default-expand-all
              :props="{ label: 'deptName', children: 'children' }"
            />
          </div>
        </el-form-item>

        <el-form-item :label="t('roles.description')" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="2" />
        </el-form-item>

        <el-form-item :label="t('roles.permissions')">
          <div class="w-full space-y-2">
            <el-alert
              v-if="!permissionTreeLoaded"
              type="warning"
              :closable="false"
              show-icon
              :title="t('roles.permissionTreeUnavailable')"
            />
            <template v-else>
              <div class="flex items-center justify-between gap-2 text-xs">
                <span style="color: var(--bf-text-muted);">{{ t('roles.strictTreeHint') }}</span>
                <div class="flex items-center gap-2 shrink-0">
                  <el-button link type="primary" size="small" @click="selectAllPermissions">
                    {{ t('common.selectAll') }}
                  </el-button>
                  <el-button link size="small" @click="clearAllPermissions">
                    {{ t('common.clearAll') }}
                  </el-button>
                </div>
              </div>

              <div
                class="rounded-xl border p-3 max-h-52 overflow-y-auto"
                style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
              >
                <el-tree
                  ref="treeRef"
                  :data="permissionTree"
                  node-key="id"
                  :default-checked-keys="form.permissionIds"
                  show-checkbox
                  check-strictly
                  default-expand-all
                  :props="{ label: 'permName', children: 'children' }"
                >
                  <template #default="{ data }">
                    <div class="flex items-center gap-2 text-xs py-0.5">
                      <span class="font-medium">{{ data.permName }}</span>
                      <span class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                        {{ data.permCode }}
                      </span>
                      <el-tag size="small" effect="plain" class="scale-90">
                        {{ t(`menus.types.${data.permType}`) }}
                      </el-tag>
                    </div>
                  </template>
                </el-tree>
              </div>
            </template>
          </div>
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
