<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  ChevronDown,
  ChevronRight,
  Eye,
  EyeOff,
  KeyRound,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
} from '@lucide/vue';
import { systemApi } from '@/api/system';
import { useAuthStore } from '@/stores/auth';
import type { PermissionNode, PermissionType, RecordStatus } from '@/types/iam';
import { collectSelfAndDescendantIds } from '@/utils/format';
import { MENU_ICON_OPTIONS, resolveMenuIcon } from '@/utils/icons';

defineOptions({ name: 'MenusView' });

interface ParentTreeOption {
  id: number;
  label: string;
  disabled?: boolean;
  children?: ParentTreeOption[];
}

const { t } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const saving = ref(false);
const treeData = ref<PermissionNode[]>([]);
const expandAll = ref(true);
const tableRenderKey = ref(0);

const dialogVisible = ref(false);
const editingId = ref<number | null>(null);
const formRef = ref<FormInstance>();

const permTypes: PermissionType[] = ['DIRECTORY', 'MENU', 'BUTTON', 'API'];

const form = reactive<{
  parentId: number;
  permCode: string;
  permName: string;
  permType: PermissionType;
  routePath: string;
  componentPath: string;
  icon: string;
  sortOrder: number;
  visible: number;
  status: RecordStatus;
}>({
  parentId: 0,
  permCode: '',
  permName: '',
  permType: 'MENU',
  routePath: '',
  componentPath: '',
  icon: '',
  sortOrder: 0,
  visible: 1,
  status: 'ACTIVE',
});

const isEditMode = computed(() => editingId.value !== null);
const showNavigationFields = computed(() => form.permType === 'DIRECTORY' || form.permType === 'MENU');

const rules = computed<FormRules>(() => ({
  permName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  permCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  permType: [{ required: true, message: t('common.requiredField'), trigger: 'change' }],
}));

const parentSelectOptions = computed<ParentTreeOption[]>(() => {
  const blockedIds =
    editingId.value !== null ? collectSelfAndDescendantIds(treeData.value, editingId.value) : new Set<number>();

  const transform = (nodes: PermissionNode[]): ParentTreeOption[] =>
    nodes.map((node) => ({
      id: node.id,
      label: `${node.permName} (${node.permCode})`,
      disabled: blockedIds.has(node.id),
      children: node.children?.length ? transform(node.children) : undefined,
    }));

  return [
    {
      id: 0,
      label: t('menus.rootNode'),
      children: transform(treeData.value),
    },
  ];
});

function permTypeTagType(type: PermissionType): 'primary' | 'success' | 'warning' | 'info' {
  switch (type) {
    case 'DIRECTORY':
      return 'primary';
    case 'MENU':
      return 'success';
    case 'BUTTON':
      return 'warning';
    default:
      return 'info';
  }
}

function toggleExpandAll(): void {
  expandAll.value = !expandAll.value;
  tableRenderKey.value += 1;
}

async function fetchTree(): Promise<void> {
  loading.value = true;
  try {
    treeData.value = await systemApi.getPermissionTree();
  } finally {
    loading.value = false;
  }
}

function openCreateDialog(parentNode?: PermissionNode): void {
  editingId.value = null;
  form.parentId = parentNode ? parentNode.id : 0;
  form.permCode = '';
  form.permName = '';
  form.permType = parentNode?.permType === 'MENU' ? 'BUTTON' : 'MENU';
  form.routePath = '';
  form.componentPath = '';
  form.icon = '';
  form.sortOrder = 0;
  form.visible = 1;
  form.status = 'ACTIVE';
  dialogVisible.value = true;
}

function openEditDialog(row: PermissionNode): void {
  editingId.value = row.id;
  form.parentId = row.parentId ?? 0;
  form.permCode = row.permCode;
  form.permName = row.permName;
  form.permType = row.permType;
  form.routePath = row.routePath || '';
  form.componentPath = row.componentPath || '';
  form.icon = row.icon || '';
  form.sortOrder = row.sortOrder ?? 0;
  form.visible = row.visible ? 1 : 0;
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
      permCode: form.permCode.trim(),
      permName: form.permName.trim(),
      permType: form.permType,
      routePath: showNavigationFields.value ? form.routePath.trim() || undefined : undefined,
      componentPath: form.permType === 'MENU' ? form.componentPath.trim() || undefined : undefined,
      icon: showNavigationFields.value ? form.icon.trim() || undefined : undefined,
      sortOrder: form.sortOrder,
      visible: form.visible,
      status: form.status,
    };

    if (isEditMode.value && editingId.value !== null) {
      await systemApi.updatePermission(editingId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await systemApi.createPermission(payload);
      ElMessage.success(t('common.createSuccess'));
    }

    dialogVisible.value = false;
    await fetchTree();
    // 菜单配置变更后实时水合侧边栏动态导航树
    void authStore.hydrate(true);
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: PermissionNode): Promise<void> {
  await systemApi.deletePermission(row.id);
  ElMessage.success(t('common.deleteSuccess'));
  await fetchTree();
  void authStore.hydrate(true);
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
          <KeyRound class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('menus.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('menus.subtitle') }}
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
          v-permission="['iam:permission:write', 'iam:menu:write', 'iam:permission:create']"
          type="primary"
          @click="openCreateDialog()"
        >
          <Plus class="w-4 h-4 mr-1.5" />
          {{ t('menus.createTitle') }}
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
        <el-table-column prop="permName" :label="t('menus.permName')" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="inline-flex items-center gap-2 font-medium">
              <component
                :is="resolveMenuIcon(row.icon, row.routePath)"
                v-if="row.permType === 'DIRECTORY' || row.permType === 'MENU'"
                class="w-4 h-4 shrink-0"
                style="color: var(--bf-accent);"
              />
              <span>{{ row.permName }}</span>
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="permCode" :label="t('menus.permCode')" min-width="155" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="bf-mono-pill">{{ row.permCode }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="permType" :label="t('menus.permType')" width="96">
          <template #default="{ row }">
            <el-tag :type="permTypeTagType(row.permType)" size="small" effect="plain">
              {{ t(`menus.types.${row.permType}`) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="routePath" :label="t('menus.routePath')" min-width="135" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.routePath" class="font-mono text-xs" style="color: var(--bf-text-secondary);">
              {{ row.routePath }}
            </span>
            <span v-else style="color: var(--bf-text-muted);">-</span>
          </template>
        </el-table-column>

        <el-table-column prop="sortOrder" :label="t('common.sortOrder')" width="70" align="center" />

        <el-table-column :label="t('menus.visible')" width="76" align="center">
          <template #default="{ row }">
            <span class="inline-flex items-center justify-center" :title="row.visible ? t('common.visible') : t('common.hidden')">
              <Eye v-if="row.visible" class="w-4 h-4 text-emerald-500" />
              <EyeOff v-else class="w-4 h-4" style="color: var(--bf-text-muted);" />
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="status" :label="t('common.status')" width="86">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
              {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column :label="t('common.actions')" width="210" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-2">
              <el-button
                v-permission="['iam:permission:write', 'iam:menu:write', 'iam:permission:create']"
                link
                type="primary"
                size="small"
                @click="openCreateDialog(row)"
              >
                <Plus class="w-3.5 h-3.5 mr-0.5" />
                {{ t('menus.addChild') }}
              </el-button>

              <el-button
                v-permission="['iam:permission:write', 'iam:menu:write', 'iam:permission:update']"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                <Pencil class="w-3.5 h-3.5 mr-0.5" />
                {{ t('common.edit') }}
              </el-button>

              <span v-permission="['iam:permission:write', 'iam:menu:write', 'iam:permission:delete']" class="inline-flex">
                <el-popconfirm
                  :title="t('menus.deleteConfirm', { name: row.permName })"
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

    <!-- Create / Edit Permission Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? t('menus.editTitle') : t('menus.createTitle')"
      width="580px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item :label="t('menus.parentNode')" prop="parentId">
          <el-tree-select
            v-model="form.parentId"
            :data="parentSelectOptions"
            :props="{ value: 'id', label: 'label', children: 'children', disabled: 'disabled' }"
            check-strictly
            default-expand-all
            class="w-full"
          />
        </el-form-item>

        <el-form-item :label="t('menus.permType')" prop="permType">
          <el-radio-group v-model="form.permType">
            <el-radio-button v-for="pt in permTypes" :key="pt" :value="pt">
              {{ t(`menus.types.${pt}`) }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('menus.permName')" prop="permName">
            <el-input v-model="form.permName" />
          </el-form-item>

          <el-form-item :label="t('menus.permCode')" prop="permCode">
            <el-input
              v-model="form.permCode"
              :disabled="isEditMode"
              :placeholder="t('menus.permCodePlaceholder')"
            />
          </el-form-item>
        </div>

        <div v-if="showNavigationFields" class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('menus.routePath')" prop="routePath">
            <el-input v-model="form.routePath" :placeholder="t('menus.routePathPlaceholder')" />
          </el-form-item>

          <el-form-item :label="t('menus.icon')" prop="icon">
            <el-select v-model="form.icon" filterable allow-create clearable class="w-full">
              <el-option v-for="iconName in MENU_ICON_OPTIONS" :key="iconName" :label="iconName" :value="iconName">
                <div class="flex items-center gap-2">
                  <component :is="resolveMenuIcon(iconName)" class="w-4 h-4" />
                  <span class="font-mono text-xs">{{ iconName }}</span>
                </div>
              </el-option>
            </el-select>
          </el-form-item>
        </div>

        <el-form-item v-if="form.permType === 'MENU'" :label="t('menus.componentPath')" prop="componentPath">
          <el-input v-model="form.componentPath" :placeholder="t('menus.componentPathPlaceholder')" />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-3 gap-x-4">
          <el-form-item :label="t('common.sortOrder')" prop="sortOrder">
            <el-input-number v-model="form.sortOrder" :min="0" :max="9999" class="!w-full" />
          </el-form-item>

          <el-form-item :label="t('menus.visible')" prop="visible">
            <el-switch
              v-model="form.visible"
              :active-value="1"
              :inactive-value="0"
              :active-text="t('common.visible')"
              :inactive-text="t('common.hidden')"
            />
          </el-form-item>

          <el-form-item :label="t('common.status')" prop="status">
            <el-radio-group v-model="form.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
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
  </div>
</template>
