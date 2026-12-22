<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus';
import { Download, KeyRound, Pencil, Plus, Search, ShieldCheck, Trash2, Upload, Users } from '@lucide/vue';
import { systemApi } from '@/api/system';
import DictSelect from '@/components/DictSelect.vue';
import DictTag from '@/components/DictTag.vue';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import { useAuthStore } from '@/stores/auth';
import type {
  DepartmentNode,
  PositionSummary,
  RecordStatus,
  RoleSummary,
  UserSummary,
} from '@/types/iam';
import { flattenTree, formatDateTime } from '@/utils/format';

defineOptions({ name: 'UsersView' });

const { t } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const isDesktopTable = ref(typeof window !== 'undefined' ? window.innerWidth >= 768 : true);
let desktopMediaQuery: MediaQueryList | null = null;
function syncDesktopTable(event?: MediaQueryListEvent): void {
  isDesktopTable.value = event ? event.matches : (desktopMediaQuery?.matches ?? true);
}
const saving = ref(false);
const exporting = ref(false);
const importing = ref(false);
const showSearch = ref(true);
const tableDensity = ref<TableDensity>('default');
const importInputRef = ref<HTMLInputElement | null>(null);
const users = ref<UserSummary[]>([]);
const total = ref(0);
const roles = ref<RoleSummary[]>([]);
const positions = ref<PositionSummary[]>([]);
const departments = ref<DepartmentNode[]>([]);

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
  departmentId: undefined as number | undefined,
});

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const editingEmailMasked = ref('');
const editingInitialEmail = ref('');
const formRef = ref<FormInstance>();

const form = reactive<{
  username: string;
  password: string;
  displayName: string;
  email: string;
  phone: string;
  departmentId: number | null;
  status: RecordStatus;
  roleIds: number[];
  positionIds: number[];
}>({
  username: '',
  password: '',
  displayName: '',
  email: '',
  phone: '',
  departmentId: null,
  status: 'ACTIVE',
  roleIds: [],
  positionIds: [],
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
  username: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  password: isEditMode.value
    ? []
    : [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  displayName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

const departmentMap = computed(() => {
  const map = new Map<number, string>();
  for (const dept of flattenTree(departments.value)) {
    map.set(dept.id, dept.deptName);
  }
  return map;
});

const roleMap = computed(() => {
  const map = new Map<number, RoleSummary>();
  for (const role of roles.value) {
    map.set(role.id, role);
  }
  return map;
});

const positionMap = computed(() => {
  const map = new Map<number, PositionSummary>();
  for (const pos of positions.value) {
    map.set(pos.id, pos);
  }
  return map;
});

const statusFallbackOptions = computed(() => [
  { label: t('common.active'), value: 'ACTIVE' },
  { label: t('common.disabled'), value: 'DISABLED' },
]);

const activeDataScopeLabel = computed(() => {
  const scope = authStore.subject?.dataScope;
  return scope ? t(`dataScope.${scope}`) : '-';
});

async function loadReferenceData(): Promise<void> {
  // 低权限角色可能仅具备 iam:user:read 而无角色/部门/岗位全量查询权，静默降级不阻断主列表
  const [deptRes, roleRes, posRes] = await Promise.allSettled([
    systemApi.getDepartmentTree(true),
    systemApi.listRoles(true),
    systemApi.listPositions({ status: 'ACTIVE' }, true),
  ]);
  if (deptRes.status === 'fulfilled') {
    departments.value = deptRes.value;
  }
  if (roleRes.status === 'fulfilled') {
    roles.value = roleRes.value;
  }
  if (posRes.status === 'fulfilled') {
    positions.value = posRes.value;
  }
}

async function fetchUsers(): Promise<void> {
  loading.value = true;
  try {
    const res = await systemApi.listUsers({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
      departmentId: query.departmentId,
    });
    users.value = res.items;
    total.value = res.total;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchUsers();
}

function handleReset(): void {
  query.keyword = '';
  query.departmentId = undefined;
  query.page = 1;
  void fetchUsers();
}

function openCreateDialog(): void {
  editingId.value = null;
  editingEmailMasked.value = '';
  editingInitialEmail.value = '';
  form.username = '';
  form.password = '';
  form.displayName = '';
  form.email = '';
  form.phone = '';
  form.departmentId = null;
  form.status = 'ACTIVE';
  form.roleIds = [];
  form.positionIds = [];
  dialogVisible.value = true;
}

function openEditDialog(row: UserSummary): void {
  editingId.value = row.id;
  form.username = row.username;
  form.password = '';
  form.displayName = row.displayName;
  // 若后端列表接口返回 @Sensitive 脱敏邮箱（含 *），禁止回填至可编辑输入框，避免误提交污染数据库
  if (row.email?.includes('*')) {
    editingEmailMasked.value = row.email;
    editingInitialEmail.value = '';
    form.email = '';
  } else {
    editingEmailMasked.value = '';
    editingInitialEmail.value = row.email || '';
    form.email = row.email || '';
  }
  form.phone = '';
  form.departmentId = row.departmentId ?? null;
  form.status = row.status;
  form.roleIds = [...(row.roleIds ?? [])];
  form.positionIds = [...(row.positionIds ?? [])];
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

  const trimmedEmail = form.email.trim();
  if (trimmedEmail.includes('*')) {
    ElMessage.warning(t('users.maskedEmailWarning'));
    return;
  }

  saving.value = true;
  try {
    if (isEditMode.value && editingId.value !== null) {
      const shouldSendEmail =
        Boolean(trimmedEmail) &&
        !trimmedEmail.includes('*') &&
        trimmedEmail !== editingInitialEmail.value;
      await systemApi.updateUser(editingId.value, {
        displayName: form.displayName.trim(),
        ...(shouldSendEmail ? { email: trimmedEmail } : {}),
        phone: form.phone.trim() || undefined,
        departmentId: form.departmentId,
        status: form.status,
        roleIds: form.roleIds,
        positionIds: form.positionIds,
      });
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await systemApi.createUser({
        username: form.username.trim(),
        password: form.password,
        displayName: form.displayName.trim(),
        email: trimmedEmail || undefined,
        phone: form.phone.trim() || undefined,
        departmentId: form.departmentId,
        status: form.status,
        roleIds: form.roleIds,
        positionIds: form.positionIds,
      });
      ElMessage.success(t('common.createSuccess'));
    }
    dialogVisible.value = false;
    await fetchUsers();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: UserSummary): Promise<void> {
  await systemApi.deleteUser(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (users.value.length === 1 && query.page > 1) {
    query.page -= 1;
  }
  await fetchUsers();
}

async function handleResetPassword(row: UserSummary): Promise<void> {
  try {
    const res = await ElMessageBox.prompt(
      t('users.resetPasswordPrompt', { username: row.username }),
      t('users.resetPassword'),
      {
        inputType: 'password',
        inputPlaceholder: 'BootFather@2026!',
        confirmButtonText: t('common.confirm'),
        cancelButtonText: t('common.cancel'),
      },
    );
    if (!res.value || !res.value.trim()) return;
    await systemApi.resetUserPassword(row.id, res.value.trim());
    ElMessage.success(t('users.resetPasswordSuccess', { username: row.username }));
  } catch {
    // 取消操作
  }
}

async function handleExportExcel(): Promise<void> {
  exporting.value = true;
  try {
    await systemApi.exportUsers(query.departmentId);
    ElMessage.success(t('users.exportSuccess'));
  } finally {
    exporting.value = false;
  }
}

function triggerImportInput(): void {
  importInputRef.value?.click();
}

async function handleImportFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement | null;
  const file = input?.files?.[0];
  if (!file) return;
  importing.value = true;
  try {
    const res = await systemApi.importUsers(file);
    ElMessage.success(
      t('users.importSuccess', {
        created: res.created,
        updated: res.updated,
        skipped: res.skipped,
      }),
    );
    await fetchUsers();
  } finally {
    importing.value = false;
    if (input) input.value = '';
  }
}

function isProtectedUser(row: UserSummary): boolean {
  return row.username.toLowerCase() === 'admin' || row.id === authStore.subject?.userId;
}

onMounted(() => {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    desktopMediaQuery = window.matchMedia('(min-width: 768px)');
    syncDesktopTable();
    desktopMediaQuery.addEventListener('change', syncDesktopTable);
  }
  void loadReferenceData();
  void fetchUsers();
});

onBeforeUnmount(() => {
  desktopMediaQuery?.removeEventListener('change', syncDesktopTable);
});
</script>

<template>
  <div class="space-y-5">
    <!-- Header -->
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Users class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('users.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('users.subtitle') }}
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <div
          class="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium border"
          style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
        >
          <ShieldCheck class="w-3.5 h-3.5 text-emerald-500" />
          <span>{{ t('users.rowScopeBanner') }}:</span>
          <span class="font-semibold" style="color: var(--bf-text-primary);">{{ activeDataScopeLabel }}</span>
        </div>

        <input
          ref="importInputRef"
          type="file"
          accept=".xlsx,.xls"
          class="hidden"
          @change="handleImportFileChange"
        />

        <el-button
          v-permission="['iam:user:read']"
          :loading="exporting"
          @click="handleExportExcel"
        >
          <Download class="w-4 h-4 mr-1.5" />
          {{ t('users.exportExcel') }}
        </el-button>

        <el-button
          v-permission="['iam:user:write', 'iam:user:create']"
          :loading="importing"
          @click="triggerImportInput"
        >
          <Upload class="w-4 h-4 mr-1.5" />
          {{ t('users.importExcel') }}
        </el-button>

        <el-button
          v-permission="['iam:user:write', 'iam:user:create']"
          type="primary"
          @click="openCreateDialog"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('users.createTitle') }}
        </el-button>
      </div>
    </section>

    <!-- Filter & table card -->
    <section class="bf-card p-5 space-y-4">
      <div v-show="showSearch" class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="query.keyword"
          :placeholder="t('users.searchPlaceholder')"
          clearable
          class="!w-64"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <el-tree-select
          v-if="departments.length > 0"
          v-model="query.departmentId"
          :data="departments"
          :props="{ value: 'id', label: 'deptName', children: 'children' }"
          check-strictly
          clearable
          :placeholder="t('users.filterDept')"
          class="!w-56"
          @change="handleSearch"
        />

        <el-button type="primary" plain @click="handleSearch">
          {{ t('common.search') }}
        </el-button>
        <el-button @click="handleReset">
          {{ t('common.reset') }}
        </el-button>
      </div>

      <TableToolbar
        v-model:show-search="showSearch"
        v-model:density="tableDensity"
        :loading="loading"
        @refresh="fetchUsers"
      />

      <el-table v-loading="loading" :data="users" :size="tableDensity" row-key="id" class="w-full">
        <el-table-column prop="username" :label="t('users.username')" min-width="175">
          <template #default="{ row }">
            <div class="flex items-center gap-1.5 flex-wrap">
              <span class="font-mono text-xs font-semibold">{{ row.username }}</span>
              <el-tag
                v-if="row.id === authStore.subject?.userId"
                size="small"
                type="primary"
                effect="light"
                round
                class="whitespace-nowrap shrink-0 font-medium"
              >
                {{ t('common.currentUser') }}
              </el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="displayName" :label="t('users.displayName')" min-width="138" show-overflow-tooltip />

        <el-table-column :label="t('users.department')" min-width="125" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.departmentId" class="text-xs" style="color: var(--bf-text-secondary);">
              {{ departmentMap.get(row.departmentId) || `#${row.departmentId}` }}
            </span>
            <span v-else style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column :label="t('users.roles')" min-width="155">
          <template #default="{ row }">
            <div class="flex flex-wrap gap-1">
              <el-tag
                v-for="roleId in row.roleIds || []"
                :key="roleId"
                size="small"
                type="primary"
                effect="light"
                class="font-medium whitespace-nowrap"
              >
                {{ roleMap.get(roleId)?.roleName || `#${roleId}` }}
              </el-tag>
              <span v-if="!row.roleIds?.length" style="color: var(--bf-text-muted);">-</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="t('users.positions')" min-width="145">
          <template #default="{ row }">
            <div class="flex flex-wrap gap-1">
              <el-tag
                v-for="posId in row.positionIds || []"
                :key="posId"
                size="small"
                type="info"
                effect="light"
                class="!text-slate-700 dark:!text-slate-200 font-medium whitespace-nowrap"
              >
                {{ positionMap.get(posId)?.positionName || `#${posId}` }}
              </el-tag>
              <span v-if="!row.positionIds?.length" style="color: var(--bf-text-muted);">-</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="email" :label="t('users.email')" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.email || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="phoneMasked" :label="t('users.phone')" min-width="150">
          <template #default="{ row }">
            <span v-if="row.phoneMasked" class="bf-mono-pill">{{ row.phoneMasked }}</span>
            <span v-else style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column prop="status" :label="t('common.status')" width="105">
          <template #default="{ row }">
            <DictTag
              dict-code="common_status"
              :value="row.status"
              :fallback-label="row.status === 'ACTIVE' ? t('common.active') : t('common.disabled')"
              :fallback-type="row.status === 'ACTIVE' ? 'success' : 'info'"
              round
            />
          </template>
        </el-table-column>

        <el-table-column :label="t('common.createdAt')" width="165">
          <template #default="{ row }">
            <span class="font-mono text-xs" style="color: var(--bf-text-muted);">
              {{ formatDateTime(row.createdAt) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="230" :fixed="isDesktopTable ? 'right' : false">
          <template #default="{ row }">
            <div class="flex items-center gap-2">
              <el-button
                v-permission="['iam:user:write', 'iam:user:update']"
                link
                type="warning"
                size="small"
                @click="handleResetPassword(row)"
              >
                <KeyRound class="w-3.5 h-3.5 mr-1" />
                {{ t('users.resetPasswordShort') }}
              </el-button>
              <el-button
                v-permission="['iam:user:write', 'iam:user:update']"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-1" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="['iam:user:write', 'iam:user:delete']" class="inline-flex">
                <el-popconfirm
                  :title="t('users.deleteConfirm', { name: row.displayName || row.username })"
                  :confirm-button-text="t('common.confirm')"
                  :cancel-button-text="t('common.cancel')"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      :disabled="isProtectedUser(row)"
                      :title="isProtectedUser(row) ? t('users.builtinProtected') : t('common.delete')"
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
          @current-change="fetchUsers"
          @size-change="handleSearch"
        />
      </div>
    </section>

    <!-- Create / Edit User Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('users.editTitle') : t('users.createTitle')"
      width="560px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('users.username')" prop="username">
            <el-input v-model="form.username" :disabled="isEditMode" autocomplete="off" />
          </el-form-item>

          <el-form-item :label="t('users.displayName')" prop="displayName">
            <el-input v-model="form.displayName" autocomplete="off" />
          </el-form-item>
        </div>

        <el-form-item v-if="!isEditMode" :label="t('users.password')" prop="password">
          <el-input v-model="form.password" type="password" show-password autocomplete="new-password" />
          <div class="text-[11px] mt-1" style="color: var(--bf-text-muted);">
            {{ t('users.passwordHint') }}
          </div>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('users.email')" prop="email">
            <el-input
              v-model="form.email"
              :placeholder="
                isEditMode && editingEmailMasked
                  ? t('users.maskedEmailPlaceholder', { masked: editingEmailMasked })
                  : t('users.emailPlaceholder')
              "
              autocomplete="off"
            />
            <div
              v-if="isEditMode && editingEmailMasked"
              class="text-[11px] mt-1"
              style="color: var(--bf-text-muted);"
            >
              {{ t('users.emailEditHint') }}
            </div>
          </el-form-item>

          <el-form-item :label="t('users.phone')" prop="phone">
            <el-input
              v-model="form.phone"
              :placeholder="isEditMode ? t('users.phoneEditHint') : '13800138000'"
              autocomplete="off"
            />
            <div class="text-[11px] mt-1" style="color: var(--bf-text-muted);">
              {{ isEditMode ? t('users.phoneEditHint') : t('users.phoneSm4Hint') }}
            </div>
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('users.department')" prop="departmentId">
            <el-tree-select
              v-model="form.departmentId"
              :data="departments"
              :props="{ value: 'id', label: 'deptName', children: 'children' }"
              check-strictly
              clearable
              class="w-full"
            />
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="status">
            <DictSelect
              v-model="form.status"
              dict-code="common_status"
              :clearable="false"
              :fallback-options="statusFallbackOptions"
            />
          </el-form-item>
        </div>

        <el-form-item :label="t('users.roles')" prop="roleIds">
          <el-select v-model="form.roleIds" multiple collapse-tags collapse-tags-tooltip class="w-full">
            <el-option
              v-for="role in roles"
              :key="role.id"
              :label="`${role.roleName} (${role.roleCode})`"
              :value="role.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item :label="t('users.positions')" prop="positionIds">
          <el-select
            v-model="form.positionIds"
            multiple
            collapse-tags
            collapse-tags-tooltip
            clearable
            class="w-full"
            :placeholder="t('users.positionsPlaceholder')"
          >
            <el-option
              v-for="pos in positions"
              :key="pos.id"
              :label="`${pos.positionName} (${pos.positionCode})`"
              :value="pos.id"
            />
          </el-select>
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
