<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type ElTree, type FormInstance, type FormRules } from 'element-plus';
import {
  Building,
  CheckCircle2,
  Copy,
  Layers,
  Pencil,
  Plus,
  Search,
  Trash2,
} from '@lucide/vue';
import { tenantApi } from '@/api/infra';
import { systemApi } from '@/api/system';
import TableToolbar, { type TableDensity } from '@/components/TableToolbar.vue';
import type { PermissionNode } from '@/types/iam';
import type { TenantAccount, TenantBootstrapAdmin, TenantPackage } from '@/types/infra';
import { flattenTree, formatDateTime } from '@/utils/format';

defineOptions({ name: 'TenantsView' });

const { t, te } = useI18n();

const activeTab = ref<'tenants' | 'packages'>('tenants');

// ============================================================================
// Tab 1: Tenants Management
// ============================================================================
const loading = ref(false);
const saving = ref(false);
const showTenantSearch = ref(true);
const tenantTableDensity = ref<TableDensity>('default');
const showPkgSearch = ref(true);
const pkgTableDensity = ref<TableDensity>('default');
const tenants = ref<TenantAccount[]>([]);
const total = ref(0);
const packages = ref<TenantPackage[]>([]);
const permissionTree = ref<PermissionNode[]>([]);
const permissionTreeLoaded = ref(false);

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
});

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const editingPhoneMasked = ref('');
const editingInitialPhone = ref('');
const formRef = ref<FormInstance>();

const tierOptions = ['FREE', 'TRIAL', 'STANDARD', 'PRO', 'ENTERPRISE'] as const;

const form = reactive<{
  tenantCode: string;
  tenantName: string;
  contactName: string;
  contactPhone: string;
  status: string;
  packageTier: string;
  packageId: number | null;
  maxUsers: number;
  expireAt: string;
  adminUsername: string;
  adminPassword: string;
}>({
  tenantCode: '',
  tenantName: '',
  contactName: '',
  contactPhone: '',
  status: 'ACTIVE',
  packageTier: 'STANDARD',
  packageId: null,
  maxUsers: 50,
  expireAt: '',
  adminUsername: '',
  adminPassword: '',
});

const isEditMode = computed(() => editingId.value !== null);

const packageMap = computed(() => {
  const map = new Map<number, TenantPackage>();
  for (const pkg of packages.value) {
    map.set(pkg.id, pkg);
  }
  return map;
});

const rules = computed<FormRules>(() => ({
  tenantCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  tenantName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  packageTier: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

// Newly provisioned bootstrapAdmin info dialog
const bootstrapDialogVisible = ref(false);
const createdTenantInfo = ref<{
  tenantId: number;
  tenantCode: string;
  tenantName: string;
  bootstrapAdmin: TenantBootstrapAdmin;
} | null>(null);

function tierLabel(tier?: string | null): string {
  if (!tier) return '-';
  const key = `tenants.tiers.${tier.toUpperCase()}`;
  return te(key) ? t(key) : tier;
}

function tierTagType(tier?: string | null): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  switch (tier?.toUpperCase()) {
    case 'ENTERPRISE':
      return 'danger';
    case 'PRO':
      return 'primary';
    case 'STANDARD':
      return 'success';
    case 'TRIAL':
      return 'warning';
    default:
      return 'info';
  }
}

function isExpired(expireAt?: string | null): boolean {
  if (!expireAt) return false;
  const ts = new Date(expireAt).getTime();
  return !Number.isNaN(ts) && ts < Date.now();
}

function isDefaultTenant(row: TenantAccount): boolean {
  const code = row.tenantCode?.toUpperCase();
  return row.id === 0 || code === 'DEFAULT' || code === 'PLATFORM';
}

async function fetchTenants(): Promise<void> {
  loading.value = true;
  try {
    const res = await tenantApi.list({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
    });
    tenants.value = res.items;
    total.value = res.total;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchTenants();
}

function handleReset(): void {
  query.keyword = '';
  query.page = 1;
  void fetchTenants();
}

function openCreateDialog(): void {
  editingId.value = null;
  editingPhoneMasked.value = '';
  editingInitialPhone.value = '';
  form.tenantCode = '';
  form.tenantName = '';
  form.contactName = '';
  form.contactPhone = '';
  form.status = 'ACTIVE';
  form.packageTier = 'STANDARD';
  form.packageId = packages.value[0]?.id ?? null;
  form.maxUsers = packages.value[0]?.maxUsersDefault ?? 50;
  form.expireAt = '';
  form.adminUsername = '';
  form.adminPassword = '';
  dialogVisible.value = true;
}

function openEditDialog(row: TenantAccount): void {
  editingId.value = row.id;
  form.tenantCode = row.tenantCode;
  form.tenantName = row.tenantName;
  form.contactName = row.contactName || '';
  // 防止将 @Sensitive 脱敏后的联系电话（含 *）回填进输入框并写回数据库
  if (row.contactPhone?.includes('*')) {
    editingPhoneMasked.value = row.contactPhone;
    editingInitialPhone.value = '';
    form.contactPhone = '';
  } else {
    editingPhoneMasked.value = '';
    editingInitialPhone.value = row.contactPhone || '';
    form.contactPhone = row.contactPhone || '';
  }
  form.status = row.status || 'ACTIVE';
  form.packageTier = row.packageTier || 'STANDARD';
  form.packageId = row.packageId ?? null;
  form.maxUsers = row.maxUsers ?? 50;
  form.expireAt = row.expireAt ? row.expireAt.slice(0, 19) : '';
  form.adminUsername = '';
  form.adminPassword = '';
  dialogVisible.value = true;
}

function handlePackageBindingChange(pkgId: number | null): void {
  if (!pkgId) return;
  const pkg = packageMap.value.get(pkgId);
  if (pkg?.maxUsersDefault && !isEditMode.value) {
    form.maxUsers = pkg.maxUsersDefault;
  }
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) {
    return;
  }
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) {
    return;
  }

  const trimmedPhone = form.contactPhone.trim();
  if (trimmedPhone.includes('*')) {
    ElMessage.warning(t('tenants.maskedPhoneWarning'));
    return;
  }

  saving.value = true;
  try {
    const shouldSendContactPhone = isEditMode.value
      ? Boolean(trimmedPhone) && !trimmedPhone.includes('*') && trimmedPhone !== editingInitialPhone.value
      : Boolean(trimmedPhone);
    const payload = {
      tenantCode: form.tenantCode.trim(),
      tenantName: form.tenantName.trim(),
      contactName: form.contactName.trim() || undefined,
      ...(shouldSendContactPhone ? { contactPhone: trimmedPhone } : {}),
      status: form.status,
      packageTier: form.packageTier.trim().toUpperCase(),
      packageId: form.packageId,
      maxUsers: form.maxUsers,
      expireAt: form.expireAt || null,
      ...(!isEditMode.value && form.adminUsername.trim()
        ? { adminUsername: form.adminUsername.trim() }
        : {}),
      ...(!isEditMode.value && form.adminPassword.trim()
        ? { adminPassword: form.adminPassword.trim() }
        : {}),
    };

    if (isEditMode.value && editingId.value !== null) {
      await tenantApi.update(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      const created = await tenantApi.create(payload);
      ElMessage.success(t('common.createSuccess'));
      if (created.bootstrapAdmin) {
        createdTenantInfo.value = {
          tenantId: created.id,
          tenantCode: created.tenantCode,
          tenantName: created.tenantName,
          bootstrapAdmin: created.bootstrapAdmin,
        };
        bootstrapDialogVisible.value = true;
      }
    }

    dialogVisible.value = false;
    await fetchTenants();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: TenantAccount): Promise<void> {
  await tenantApi.remove(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  if (tenants.value.length === 1 && query.page > 1) {
    query.page -= 1;
  }
  await fetchTenants();
}

async function copyBootstrapText(text?: string | null): Promise<void> {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    ElMessage.success(t('common.copySuccess'));
  } catch {
    // ignore
  }
}

// ============================================================================
// Tab 2: Tenant Packages CRUD (bf_tenant_package)
// ============================================================================
const pkgLoading = ref(false);
const pkgSaving = ref(false);
const pkgKeyword = ref('');
const pkgDialogVisible = ref(false);
const editingPkgId = ref<number | null>(null);
const pkgFormRef = ref<FormInstance>();
const pkgTreeRef = ref<InstanceType<typeof ElTree>>();

const pkgForm = reactive<{
  packageCode: string;
  packageName: string;
  maxUsersDefault: number;
  status: string;
  remark: string;
  permissionIds: number[];
}>({
  packageCode: '',
  packageName: '',
  maxUsersDefault: 50,
  status: 'ACTIVE',
  remark: '',
  permissionIds: [],
});

const pkgRules = computed<FormRules>(() => ({
  packageCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  packageName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

async function fetchPackages(): Promise<void> {
  pkgLoading.value = true;
  try {
    packages.value = await tenantApi.listPackages({ keyword: pkgKeyword.value });
  } finally {
    pkgLoading.value = false;
  }
}

async function loadPermissions(): Promise<void> {
  try {
    const tree = await systemApi.getPermissionTree(true);
    permissionTree.value = tree;
    permissionTreeLoaded.value = true;
  } catch {
    permissionTree.value = [];
    permissionTreeLoaded.value = false;
  }
}

async function openCreatePackageDialog(): Promise<void> {
  editingPkgId.value = null;
  pkgForm.packageCode = '';
  pkgForm.packageName = '';
  pkgForm.maxUsersDefault = 50;
  pkgForm.status = 'ACTIVE';
  pkgForm.remark = '';
  pkgForm.permissionIds = [];
  pkgDialogVisible.value = true;
  await nextTick();
  pkgTreeRef.value?.setCheckedKeys([], false);
}

async function openEditPackageDialog(row: TenantPackage): Promise<void> {
  editingPkgId.value = row.id;
  pkgForm.packageCode = row.packageCode;
  pkgForm.packageName = row.packageName;
  pkgForm.maxUsersDefault = row.maxUsersDefault ?? 50;
  pkgForm.status = row.status || 'ACTIVE';
  pkgForm.remark = row.remark || '';
  pkgForm.permissionIds = [...(row.permissionIds ?? [])];
  pkgDialogVisible.value = true;
  await nextTick();
  pkgTreeRef.value?.setCheckedKeys(pkgForm.permissionIds, false);
}

// 权限树异步就绪后立即回填当前编辑中套餐的原有权限勾选，杜绝在树加载竞态窗口点击保存导致套餐权限被级联清空
watch(permissionTreeLoaded, async (loaded) => {
  if (loaded && pkgDialogVisible.value) {
    await nextTick();
    pkgTreeRef.value?.setCheckedKeys(pkgForm.permissionIds, false);
  }
});

function selectAllPkgPermissions(): void {
  const allIds = flattenTree(permissionTree.value).map((n) => n.id);
  pkgTreeRef.value?.setCheckedKeys(allIds, false);
}

function clearAllPkgPermissions(): void {
  pkgTreeRef.value?.setCheckedKeys([], false);
}

async function handleSavePackage(): Promise<void> {
  if (!pkgFormRef.value || pkgSaving.value) return;
  const valid = await pkgFormRef.value.validate().catch(() => false);
  if (!valid) return;

  const checkedKeys = (pkgTreeRef.value?.getCheckedKeys(false) ?? []) as number[];
  pkgSaving.value = true;
  try {
    // 权限树未成功加载时编辑套餐省略 permissionIds，避免空数组清空套餐既有权限边界
    const includePermissions = editingPkgId.value === null || permissionTreeLoaded.value;
    const payload = {
      packageCode: pkgForm.packageCode.trim().toUpperCase(),
      packageName: pkgForm.packageName.trim(),
      ...(includePermissions ? { permissionIds: checkedKeys } : {}),
      maxUsersDefault: pkgForm.maxUsersDefault,
      status: pkgForm.status,
      remark: pkgForm.remark.trim() || undefined,
    };
    if (editingPkgId.value !== null) {
      await tenantApi.updatePackage(editingPkgId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await tenantApi.createPackage(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    pkgDialogVisible.value = false;
    await fetchPackages();
  } finally {
    pkgSaving.value = false;
  }
}

async function handleDeletePackage(row: TenantPackage): Promise<void> {
  await tenantApi.deletePackage(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchPackages();
}

onMounted(() => {
  void Promise.all([fetchTenants(), fetchPackages(), loadPermissions()]);
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <Building class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('tenants.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('tenants.subtitle') }}
        </p>
      </div>

      <el-button
        v-if="activeTab === 'tenants'"
        v-permission="'tenant:manage:write'"
        type="primary"
        @click="openCreateDialog"
      >
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('tenants.createTitle') }}
      </el-button>
      <el-button
        v-else
        v-permission="'tenant:manage:write'"
        type="primary"
        @click="openCreatePackageDialog"
      >
        <Plus class="w-4 h-4 mr-1.5" />
        {{ t('tenants.packages.createTitle') }}
      </el-button>
    </section>

    <section class="bf-card p-5">
      <el-tabs v-model="activeTab">
        <!-- Tab 1: Tenants -->
        <el-tab-pane :label="t('tenants.tabs.tenants')" name="tenants">
          <div class="space-y-4 pt-2">
            <div v-show="showTenantSearch" class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="query.keyword"
                :placeholder="t('tenants.searchPlaceholder')"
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
              v-model:show-search="showTenantSearch"
              v-model:density="tenantTableDensity"
              :loading="loading"
              @refresh="fetchTenants"
            />

            <el-table v-loading="loading" :data="tenants" :size="tenantTableDensity" row-key="id" class="w-full">
              <el-table-column prop="tenantName" :label="t('tenants.tenantName')" min-width="115">
                <template #default="{ row }">
                  <div class="font-medium truncate">{{ row.tenantName }}</div>
                </template>
              </el-table-column>

              <el-table-column prop="tenantCode" :label="t('tenants.tenantCode')" min-width="105">
                <template #default="{ row }">
                  <span class="bf-mono-pill !text-[11px]">{{ row.tenantCode }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('tenants.packageBinding')" min-width="175">
                <template #default="{ row }">
                  <div class="flex flex-col items-start gap-1">
                    <el-tag :type="tierTagType(row.packageTier)" size="small" effect="plain" round>
                      {{ tierLabel(row.packageTier) }}
                    </el-tag>
                    <el-tag
                      v-if="row.packageId && packageMap.get(row.packageId)"
                      size="small"
                      type="info"
                      effect="plain"
                    >
                      {{ packageMap.get(row.packageId)?.packageName }}
                    </el-tag>
                  </div>
                </template>
              </el-table-column>

              <el-table-column prop="maxUsers" :label="t('tenants.maxUsers')" width="112" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold">{{ row.maxUsers ?? '-' }}</span>
                </template>
              </el-table-column>

              <el-table-column :label="t('tenants.contactName')" min-width="120">
                <template #default="{ row }">
                  <div v-if="row.contactName || row.contactPhone" class="text-xs leading-5">
                    <div class="truncate" style="color: var(--bf-text-primary);">{{ row.contactName || '-' }}</div>
                    <div v-if="row.contactPhone" class="font-mono text-[11px]" style="color: var(--bf-text-muted);">
                      {{ row.contactPhone }}
                    </div>
                  </div>
                  <span v-else style="color: var(--bf-text-muted);">-</span>
                </template>
              </el-table-column>

              <el-table-column prop="status" :label="t('common.status')" width="88">
                <template #default="{ row }">
                  <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('tenants.expireAt')" width="165">
                <template #default="{ row }">
                  <div v-if="row.expireAt" class="flex items-center gap-1 flex-wrap">
                    <span class="font-mono text-[11px] whitespace-nowrap" style="color: var(--bf-text-secondary);">
                      {{ formatDateTime(row.expireAt) }}
                    </span>
                    <el-tag v-if="isExpired(row.expireAt)" type="danger" size="small" effect="plain">
                      {{ t('tenants.expired') }}
                    </el-tag>
                  </div>
                  <el-tag v-else type="success" size="small" effect="plain">
                    {{ t('tenants.permanent') }}
                  </el-tag>
                </template>
              </el-table-column>

              <el-table-column :label="t('common.actions')" width="132">
                <template #default="{ row }">
                  <div class="flex items-center gap-1">
                    <el-button
                      v-permission="'tenant:manage:write'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>

                    <span v-permission="'tenant:manage:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('tenants.deleteConfirm', { name: row.tenantName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDelete(row)"
                      >
                        <template #reference>
                          <el-button
                            link
                            type="danger"
                            size="small"
                            :disabled="isDefaultTenant(row)"
                            :title="isDefaultTenant(row) ? t('tenants.defaultProtected') : t('common.delete')"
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
                @current-change="fetchTenants"
                @size-change="handleSearch"
              />
            </div>
          </div>
        </el-tab-pane>

        <!-- Tab 2: Tenant Packages (bf_tenant_package) -->
        <el-tab-pane :label="t('tenants.tabs.packages')" name="packages">
          <div class="space-y-4 pt-2">
            <div v-show="showPkgSearch" class="flex flex-wrap items-center gap-3">
              <el-input
                v-model="pkgKeyword"
                :placeholder="t('tenants.packages.searchPlaceholder')"
                clearable
                class="!w-72"
                @keyup.enter="fetchPackages"
                @clear="fetchPackages"
              >
                <template #prefix>
                  <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
                </template>
              </el-input>
              <el-button type="primary" plain @click="fetchPackages">
                {{ t('common.search') }}
              </el-button>
            </div>

            <TableToolbar
              v-model:show-search="showPkgSearch"
              v-model:density="pkgTableDensity"
              :loading="pkgLoading"
              @refresh="fetchPackages"
            />

            <el-table v-loading="pkgLoading" :data="packages" :size="pkgTableDensity" row-key="id" class="w-full">
              <el-table-column prop="packageName" :label="t('tenants.packages.packageName')" min-width="140">
                <template #default="{ row }">
                  <div class="flex items-center gap-2">
                    <Layers class="w-4 h-4 shrink-0" style="color: var(--bf-accent);" />
                    <span class="font-medium">{{ row.packageName }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="packageCode" :label="t('tenants.packages.packageCode')" min-width="130">
                <template #default="{ row }">
                  <span class="bf-mono-pill !text-[11px]">{{ row.packageCode }}</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('tenants.packages.permissionsCount')" width="105" align="center">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain" class="font-mono">
                    {{ row.permissionIds?.length ?? 0 }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="maxUsersDefault" :label="t('tenants.packages.maxUsersDefault')" width="115" align="center">
                <template #default="{ row }">
                  <span class="font-mono text-xs font-semibold">{{ row.maxUsersDefault ?? '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="t('common.status')" width="85">
                <template #default="{ row }">
                  <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
                    {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="remark" :label="t('common.remark')" min-width="150" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="text-xs" style="color: var(--bf-text-secondary);">{{ row.remark || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column :label="t('common.actions')" width="132">
                <template #default="{ row }">
                  <div class="flex items-center gap-1">
                    <el-button
                      v-permission="'tenant:manage:write'"
                      link
                      type="primary"
                      size="small"
                      @click="openEditPackageDialog(row)"
                    >
                      <Pencil class="w-3.5 h-3.5 mr-1" />
                      {{ t('common.edit') }}
                    </el-button>
                    <span v-permission="'tenant:manage:write'" class="inline-flex">
                      <el-popconfirm
                        :title="t('tenants.packages.deleteConfirm', { name: row.packageName })"
                        :confirm-button-text="t('common.confirm')"
                        :cancel-button-text="t('common.cancel')"
                        @confirm="handleDeletePackage(row)"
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

    <!-- Create / Edit Tenant Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('tenants.editTitle') : t('tenants.createTitle')"
      width="620px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('tenants.tenantCode')" prop="tenantCode">
            <el-input
              v-model="form.tenantCode"
              :disabled="isEditMode"
              :placeholder="t('tenants.tenantCodePlaceholder')"
              autocomplete="off"
            />
          </el-form-item>

          <el-form-item :label="t('tenants.tenantName')" prop="tenantName">
            <el-input v-model="form.tenantName" autocomplete="off" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('tenants.contactName')" prop="contactName">
            <el-input v-model="form.contactName" autocomplete="off" />
          </el-form-item>

          <el-form-item :label="t('tenants.contactPhone')" prop="contactPhone">
            <el-input
              v-model="form.contactPhone"
              :placeholder="
                isEditMode && editingPhoneMasked
                  ? t('tenants.maskedPhonePlaceholder', { masked: editingPhoneMasked })
                  : t('tenants.contactPhonePlaceholder')
              "
              autocomplete="off"
            />
            <div
              v-if="isEditMode && editingPhoneMasked"
              class="text-[11px] mt-1"
              style="color: var(--bf-text-muted);"
            >
              {{ t('tenants.phoneEditHint') }}
            </div>
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('tenants.packageBinding')">
            <el-select
              v-model="form.packageId"
              clearable
              class="w-full"
              :placeholder="t('tenants.packageSelectPlaceholder')"
              @change="handlePackageBindingChange"
            >
              <el-option
                v-for="pkg in packages"
                :key="pkg.id"
                :value="pkg.id"
                :label="`${pkg.packageName} (${pkg.packageCode})`"
              />
            </el-select>
          </el-form-item>

          <el-form-item :label="t('tenants.packageTier')" prop="packageTier">
            <el-select
              v-model="form.packageTier"
              filterable
              allow-create
              default-first-option
              class="w-full"
            >
              <el-option
                v-for="tier in tierOptions"
                :key="tier"
                :value="tier"
                :label="`${tierLabel(tier)} (${tier})`"
              />
            </el-select>
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-x-4">
          <el-form-item :label="t('tenants.maxUsers')" prop="maxUsers">
            <el-input-number v-model="form.maxUsers" :min="1" :max="100000" class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('tenants.expireAt')" prop="expireAt">
            <el-date-picker
              v-model="form.expireAt"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm:ss"
              format="YYYY-MM-DD HH:mm:ss"
              clearable
              :placeholder="t('tenants.expireAtPlaceholder')"
              class="!w-full"
            />
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="status">
            <el-radio-group v-model="form.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <div
          v-if="!isEditMode"
          class="grid grid-cols-1 sm:grid-cols-2 gap-x-4 pt-3 mt-1 border-t"
          style="border-color: var(--bf-border-subtle);"
        >
          <el-form-item :label="t('tenants.bootstrapAdminUsername')">
            <el-input
              v-model="form.adminUsername"
              :placeholder="t('tenants.bootstrapAdminUsernamePlaceholder')"
              autocomplete="off"
            />
          </el-form-item>
          <el-form-item :label="t('tenants.bootstrapAdminPassword')">
            <el-input
              v-model="form.adminPassword"
              type="password"
              show-password
              :placeholder="t('tenants.bootstrapAdminPasswordPlaceholder')"
              autocomplete="new-password"
            />
          </el-form-item>
        </div>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Bootstrap Admin Provisioned Info Dialog -->
    <el-dialog
      v-model="bootstrapDialogVisible"
      :title="t('tenants.bootstrapDialogTitle')"
      width="480px"
    >
      <div v-if="createdTenantInfo" class="space-y-4">
        <div
          class="p-3.5 rounded-xl border border-emerald-500/30 bg-emerald-500/10 flex items-start gap-2.5 text-xs"
        >
          <CheckCircle2 class="w-4 h-4 text-emerald-500 shrink-0 mt-0.5" />
          <span>
            {{
              t('tenants.bootstrapDialogHint', {
                name: createdTenantInfo.tenantName,
                id: createdTenantInfo.tenantId,
              })
            }}
          </span>
        </div>

        <div
          class="p-4 rounded-xl border space-y-2.5 text-xs"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
        >
          <div class="flex items-center justify-between gap-2">
            <span style="color: var(--bf-text-muted);">{{ t('tenants.bootstrapAdminUsername') }}</span>
            <div class="flex items-center gap-1.5">
              <span class="bf-mono-pill font-semibold">{{ createdTenantInfo.bootstrapAdmin.adminUsername }}</span>
              <el-button
                text
                size="small"
                @click="copyBootstrapText(createdTenantInfo.bootstrapAdmin.adminUsername)"
              >
                <Copy class="w-3.5 h-3.5" />
              </el-button>
            </div>
          </div>
          <div class="flex items-center justify-between gap-2">
            <span style="color: var(--bf-text-muted);">{{ t('tenants.bootstrapPasswordHintLabel') }}</span>
            <div class="flex items-center gap-1.5">
              <span class="bf-mono-pill">{{ createdTenantInfo.bootstrapAdmin.initialPasswordHint }}</span>
              <el-button
                text
                size="small"
                @click="copyBootstrapText(createdTenantInfo.bootstrapAdmin.initialPasswordHint)"
              >
                <Copy class="w-3.5 h-3.5" />
              </el-button>
            </div>
          </div>
          <div class="flex items-center justify-between gap-2">
            <span style="color: var(--bf-text-muted);">{{ t('tenants.tenantIdLabel') }}</span>
            <span class="font-mono">#{{ createdTenantInfo.tenantId }} ({{ createdTenantInfo.tenantCode }})</span>
          </div>
        </div>
      </div>
      <template #footer>
        <el-button type="primary" @click="bootstrapDialogVisible = false">
          {{ t('common.confirm') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Create / Edit Tenant Package Dialog -->
    <el-dialog
      v-model="pkgDialogVisible"
      :title="editingPkgId !== null ? t('tenants.packages.editTitle') : t('tenants.packages.createTitle')"
      width="620px"
      top="5vh"
      append-to-body
      destroy-on-close
    >
      <el-form ref="pkgFormRef" :model="pkgForm" :rules="pkgRules" label-position="top">
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('tenants.packages.packageCode')" prop="packageCode">
            <el-input v-model="pkgForm.packageCode" :disabled="editingPkgId !== null" placeholder="PRO_PACK" />
          </el-form-item>
          <el-form-item :label="t('tenants.packages.packageName')" prop="packageName">
            <el-input v-model="pkgForm.packageName" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('tenants.packages.maxUsersDefault')">
            <el-input-number v-model="pkgForm.maxUsersDefault" :min="1" :max="100000" class="!w-full" />
          </el-form-item>
          <el-form-item :label="t('common.status')">
            <el-radio-group v-model="pkgForm.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </div>

        <el-form-item :label="t('common.remark')">
          <el-input v-model="pkgForm.remark" type="textarea" :rows="2" />
        </el-form-item>

        <el-form-item :label="t('tenants.packages.permissionBoundary')">
          <div class="w-full space-y-2">
            <el-alert
              v-if="!permissionTreeLoaded"
              type="warning"
              :closable="false"
              show-icon
              :title="t('roles.permissionTreeUnavailable')"
            />
            <template v-else>
              <div class="flex items-center justify-end gap-2">
                <el-button link type="primary" size="small" @click="selectAllPkgPermissions">
                  {{ t('common.selectAll') }}
                </el-button>
                <el-button link size="small" @click="clearAllPkgPermissions">
                  {{ t('common.clearAll') }}
                </el-button>
              </div>
              <div
                class="rounded-xl border p-3 max-h-52 overflow-y-auto"
                style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
              >
                <el-tree
                  ref="pkgTreeRef"
                  :data="permissionTree"
                  node-key="id"
                  :default-checked-keys="pkgForm.permissionIds"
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
                    </div>
                  </template>
                </el-tree>
              </div>
            </template>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pkgDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="pkgSaving" @click="handleSavePackage">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
