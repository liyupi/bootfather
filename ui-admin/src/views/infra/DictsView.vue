<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import { BookOpen, Pencil, Plus, RefreshCw, Search, Trash2 } from '@lucide/vue';
import { infraApi } from '@/api/infra';
import { useDictStore } from '@/stores/dict';
import type { DictItem, DictTagType, DictType } from '@/types/infra';

defineOptions({ name: 'DictsView' });

const { t, te } = useI18n();
const dictStore = useDictStore();

const typesLoading = ref(false);
const itemsLoading = ref(false);
const typeSaving = ref(false);
const itemSaving = ref(false);

const dictTypes = ref<DictType[]>([]);
const dictItems = ref<DictItem[]>([]);
const selectedType = ref<DictType | null>(null);
const typeKeyword = ref('');

// Dict Type Dialog
const typeDialogVisible = ref(false);
const editingTypeId = ref<number | null>(null);
const typeFormRef = ref<FormInstance>();
const typeForm = reactive<{
  dictCode: string;
  dictName: string;
  status: string;
  remark: string;
}>({
  dictCode: '',
  dictName: '',
  status: 'ACTIVE',
  remark: '',
});

// Dict Item Dialog
const itemDialogVisible = ref(false);
const editingItemId = ref<number | null>(null);
const itemFormRef = ref<FormInstance>();
const itemForm = reactive<{
  dictCode: string;
  itemLabel: string;
  itemValue: string;
  sortOrder: number;
  status: string;
  tagType: DictTagType;
}>({
  dictCode: '',
  itemLabel: '',
  itemValue: '',
  sortOrder: 0,
  status: 'ACTIVE',
  tagType: 'primary',
});

const tagTypeOptions: DictTagType[] = ['primary', 'success', 'warning', 'danger', 'info'];

const isEditType = computed(() => editingTypeId.value !== null);
const isEditItem = computed(() => editingItemId.value !== null);

const filteredTypes = computed(() => {
  const kw = typeKeyword.value.trim().toLowerCase();
  if (!kw) return dictTypes.value;
  return dictTypes.value.filter(
    (item) =>
      item.dictCode.toLowerCase().includes(kw) ||
      item.dictName.toLowerCase().includes(kw) ||
      (item.remark || '').toLowerCase().includes(kw),
  );
});

const typeRules = computed<FormRules>(() => ({
  dictCode: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  dictName: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

const itemRules = computed<FormRules>(() => ({
  itemLabel: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
  itemValue: [{ required: true, message: t('common.requiredField'), trigger: 'blur' }],
}));

function normalizeTagType(raw?: string | null): DictTagType {
  const lower = raw?.toLowerCase() as DictTagType | undefined;
  return lower && tagTypeOptions.includes(lower) ? lower : 'info';
}

function tagTypeLabel(raw?: string | null): string {
  const normalized = normalizeTagType(raw);
  const key = `dicts.tagTypes.${normalized}`;
  return te(key) ? t(key) : normalized;
}

async function fetchDictTypes(preferredCode?: string): Promise<void> {
  typesLoading.value = true;
  try {
    dictTypes.value = await infraApi.listDictTypes();
    const targetCode = preferredCode ?? selectedType.value?.dictCode;
    const matched = targetCode
      ? dictTypes.value.find((d) => d.dictCode === targetCode)
      : dictTypes.value[0];

    if (matched) {
      await selectDictType(matched);
    } else {
      selectedType.value = null;
      dictItems.value = [];
    }
  } finally {
    typesLoading.value = false;
  }
}

async function selectDictType(dictType: DictType): Promise<void> {
  selectedType.value = dictType;
  await fetchDictItems(dictType.dictCode);
}

let dictItemsSeq = 0;

async function fetchDictItems(dictCode: string): Promise<void> {
  const seq = ++dictItemsSeq;
  itemsLoading.value = true;
  try {
    const res = await infraApi.listDictItems(dictCode);
    if (seq !== dictItemsSeq) return;
    dictItems.value = res;
  } finally {
    if (seq === dictItemsSeq) {
      itemsLoading.value = false;
    }
  }
}

function openCreateTypeDialog(): void {
  editingTypeId.value = null;
  typeForm.dictCode = '';
  typeForm.dictName = '';
  typeForm.status = 'ACTIVE';
  typeForm.remark = '';
  typeDialogVisible.value = true;
}

function openEditTypeDialog(row: DictType): void {
  editingTypeId.value = row.id;
  typeForm.dictCode = row.dictCode;
  typeForm.dictName = row.dictName;
  typeForm.status = row.status || 'ACTIVE';
  typeForm.remark = row.remark || '';
  typeDialogVisible.value = true;
}

async function handleSaveType(): Promise<void> {
  if (!typeFormRef.value || typeSaving.value) return;
  const valid = await typeFormRef.value.validate().catch(() => false);
  if (!valid) return;

  typeSaving.value = true;
  try {
    const payload = {
      dictCode: typeForm.dictCode.trim(),
      dictName: typeForm.dictName.trim(),
      status: typeForm.status,
      remark: typeForm.remark.trim() || undefined,
    };

    if (isEditType.value && editingTypeId.value !== null) {
      await infraApi.updateDictType(editingTypeId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createDictType(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    dictStore.invalidate(payload.dictCode);
    typeDialogVisible.value = false;
    await fetchDictTypes(payload.dictCode);
  } finally {
    typeSaving.value = false;
  }
}

async function handleDeleteType(row: DictType): Promise<void> {
  await infraApi.deleteDictType(row.id);
  dictStore.invalidate(row.dictCode);
  ElMessage.success(t('common.deleteSuccess'));
  const nextPreferred =
    selectedType.value?.id === row.id ? undefined : selectedType.value?.dictCode;
  await fetchDictTypes(nextPreferred);
}

function openCreateItemDialog(): void {
  if (!selectedType.value) return;
  editingItemId.value = null;
  itemForm.dictCode = selectedType.value.dictCode;
  itemForm.itemLabel = '';
  itemForm.itemValue = '';
  itemForm.sortOrder = (dictItems.value.length + 1) * 10;
  itemForm.status = 'ACTIVE';
  itemForm.tagType = 'primary';
  itemDialogVisible.value = true;
}

function openEditItemDialog(row: DictItem): void {
  editingItemId.value = row.id;
  itemForm.dictCode = row.dictCode;
  itemForm.itemLabel = row.itemLabel;
  itemForm.itemValue = row.itemValue;
  itemForm.sortOrder = row.sortOrder ?? 0;
  itemForm.status = row.status || 'ACTIVE';
  itemForm.tagType = normalizeTagType(row.tagType);
  itemDialogVisible.value = true;
}

async function handleSaveItem(): Promise<void> {
  if (!itemFormRef.value || itemSaving.value || !selectedType.value) return;
  const valid = await itemFormRef.value.validate().catch(() => false);
  if (!valid) return;

  itemSaving.value = true;
  try {
    const payload = {
      dictCode: selectedType.value.dictCode,
      itemLabel: itemForm.itemLabel.trim(),
      itemValue: itemForm.itemValue.trim(),
      sortOrder: itemForm.sortOrder,
      status: itemForm.status,
      tagType: itemForm.tagType,
    };

    if (isEditItem.value && editingItemId.value !== null) {
      await infraApi.updateDictItem(editingItemId.value, payload);
      ElMessage.success(t('common.updateSuccess'));
    } else {
      await infraApi.createDictItem(payload);
      ElMessage.success(t('common.createSuccess'));
    }
    dictStore.invalidate(selectedType.value.dictCode);
    itemDialogVisible.value = false;
    await fetchDictItems(selectedType.value.dictCode);
  } finally {
    itemSaving.value = false;
  }
}

async function handleDeleteItem(row: DictItem): Promise<void> {
  await infraApi.deleteDictItem(row.id);
  dictStore.invalidate(row.dictCode || selectedType.value?.dictCode);
  ElMessage.success(t('common.deleteSuccess'));
  if (selectedType.value) {
    await fetchDictItems(selectedType.value.dictCode);
  }
}

onMounted(() => {
  void fetchDictTypes();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <div class="flex items-center gap-2.5">
          <BookOpen class="w-5 h-5" style="color: var(--bf-accent);" />
          <h1 class="text-xl font-bold tracking-tight">{{ t('dicts.title') }}</h1>
        </div>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          {{ t('dicts.subtitle') }}
        </p>
      </div>
    </section>

    <!-- Split Left Dict Types / Right Dict Items -->
    <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
      <!-- Left Pane: Dict Types -->
      <section class="bf-card p-5 lg:col-span-5 space-y-4">
        <div class="flex items-center justify-between gap-2">
          <h2 class="text-sm font-semibold tracking-tight">{{ t('dicts.typesTitle') }}</h2>
          <div class="flex items-center gap-1.5">
            <el-button size="small" :loading="typesLoading" @click="fetchDictTypes()">
              <RefreshCw class="w-3.5 h-3.5" />
            </el-button>
            <el-button
              v-permission="'infra:dict:write'"
              type="primary"
              size="small"
              @click="openCreateTypeDialog"
            >
              <Plus class="w-3.5 h-3.5 mr-1" />
              {{ t('common.create') }}
            </el-button>
          </div>
        </div>

        <el-input
          v-model="typeKeyword"
          :placeholder="t('dicts.searchTypePlaceholder')"
          clearable
          size="default"
        >
          <template #prefix>
            <Search class="w-4 h-4" style="color: var(--bf-text-muted);" />
          </template>
        </el-input>

        <div v-loading="typesLoading" class="space-y-2 max-h-[560px] overflow-y-auto pr-0.5">
          <div
            v-for="item in filteredTypes"
            :key="item.id"
            class="rounded-xl border p-3.5 cursor-pointer transition-all"
            :style="
              selectedType?.id === item.id
                ? 'background: var(--bf-accent-soft); border-color: var(--bf-accent);'
                : 'background: var(--bf-bg-surface); border-color: var(--bf-border-subtle);'
            "
            @click="selectDictType(item)"
          >
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0 space-y-1">
                <div class="flex items-center gap-2">
                  <span class="font-medium text-sm truncate">{{ item.dictName }}</span>
                  <el-tag
                    :type="item.status === 'ACTIVE' ? 'success' : 'info'"
                    size="small"
                    effect="plain"
                    round
                  >
                    {{ item.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
                  </el-tag>
                </div>
                <div>
                  <span class="bf-mono-pill">{{ item.dictCode }}</span>
                </div>
                <p
                  v-if="item.remark"
                  class="text-xs line-clamp-2 pt-0.5"
                  style="color: var(--bf-text-muted);"
                >
                  {{ item.remark }}
                </p>
              </div>

              <div class="flex items-center gap-0.5 shrink-0" @click.stop>
                <el-button
                  v-permission="'infra:dict:write'"
                  link
                  type="primary"
                  size="small"
                  @click="openEditTypeDialog(item)"
                >
                  <Pencil class="w-3.5 h-3.5" />
                </el-button>

                <span v-permission="'infra:dict:write'" class="inline-flex">
                  <el-popconfirm
                    :title="t('dicts.deleteTypeConfirm', { name: item.dictName })"
                    :confirm-button-text="t('common.confirm')"
                    :cancel-button-text="t('common.cancel')"
                    @confirm="handleDeleteType(item)"
                  >
                    <template #reference>
                      <el-button link type="danger" size="small">
                        <Trash2 class="w-3.5 h-3.5" />
                      </el-button>
                    </template>
                  </el-popconfirm>
                </span>
              </div>
            </div>
          </div>

          <el-empty v-if="!typesLoading && filteredTypes.length === 0" :image-size="64" />
        </div>
      </section>

      <!-- Right Pane: Dict Items -->
      <section class="bf-card p-5 lg:col-span-7 space-y-4">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div class="flex items-center gap-2.5 min-w-0">
            <h2 class="text-sm font-semibold tracking-tight">{{ t('dicts.itemsTitle') }}</h2>
            <span v-if="selectedType" class="bf-mono-pill truncate">
              {{ selectedType.dictName }} · {{ selectedType.dictCode }}
            </span>
          </div>

          <div class="flex items-center gap-1.5">
            <el-button
              size="small"
              :disabled="!selectedType"
              :loading="itemsLoading"
              @click="selectedType && fetchDictItems(selectedType.dictCode)"
            >
              <RefreshCw class="w-3.5 h-3.5" />
            </el-button>
            <el-button
              v-permission="'infra:dict:write'"
              type="primary"
              size="small"
              :disabled="!selectedType"
              @click="openCreateItemDialog"
            >
              <Plus class="w-3.5 h-3.5 mr-1" />
              {{ t('dicts.createItemTitle') }}
            </el-button>
          </div>
        </div>

        <div
          v-if="!selectedType"
          class="py-16 text-center text-sm rounded-xl border border-dashed"
          style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
        >
          {{ t('dicts.selectTypeHint') }}
        </div>

        <el-table
          v-else
          v-loading="itemsLoading"
          :data="dictItems"
          row-key="id"
          class="w-full"
          :empty-text="t('dicts.emptyItems')"
        >
          <el-table-column prop="itemLabel" :label="t('dicts.itemLabel')" min-width="120" show-overflow-tooltip>
            <template #default="{ row }">
              <el-tag :type="normalizeTagType(row.tagType)" size="small" effect="plain" round>
                {{ row.itemLabel }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column prop="itemValue" :label="t('dicts.itemValue')" min-width="115" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="bf-mono-pill">{{ row.itemValue }}</span>
            </template>
          </el-table-column>

          <el-table-column prop="sortOrder" :label="t('common.sortOrder')" width="70" align="center" />

          <el-table-column prop="status" :label="t('common.status')" width="86">
            <template #default="{ row }">
              <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="plain" round>
                {{ row.status === 'ACTIVE' ? t('common.active') : t('common.disabled') }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column :label="t('common.actions')" width="132" fixed="right">
            <template #default="{ row }">
              <div class="flex items-center gap-1">
                <el-button
                  v-permission="'infra:dict:write'"
                  link
                  type="primary"
                  size="small"
                  @click="openEditItemDialog(row)"
                >
                  <Pencil class="w-3.5 h-3.5 mr-1" />
                  {{ t('common.edit') }}
                </el-button>

                <span v-permission="'infra:dict:write'" class="inline-flex">
                  <el-popconfirm
                    :title="t('dicts.deleteItemConfirm', { name: row.itemLabel })"
                    :confirm-button-text="t('common.confirm')"
                    :cancel-button-text="t('common.cancel')"
                    @confirm="handleDeleteItem(row)"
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
    </div>

    <!-- Dict Type Create / Edit Dialog -->
    <el-dialog
      v-model="typeDialogVisible"
      :title="isEditType ? t('dicts.editTypeTitle') : t('dicts.createTypeTitle')"
      width="480px"
      destroy-on-close
    >
      <el-form ref="typeFormRef" :model="typeForm" :rules="typeRules" label-position="top">
        <el-form-item :label="t('dicts.dictCode')" prop="dictCode">
          <el-input
            v-model="typeForm.dictCode"
            :disabled="isEditType"
            :placeholder="t('dicts.dictCodePlaceholder')"
            autocomplete="off"
          />
        </el-form-item>

        <el-form-item :label="t('dicts.dictName')" prop="dictName">
          <el-input v-model="typeForm.dictName" autocomplete="off" />
        </el-form-item>

        <el-form-item :label="t('common.status')" prop="status">
          <el-radio-group v-model="typeForm.status">
            <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
            <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item :label="t('common.remark')" prop="remark">
          <el-input v-model="typeForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="typeDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="typeSaving" @click="handleSaveType">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Dict Item Create / Edit Dialog -->
    <el-dialog
      v-model="itemDialogVisible"
      :title="isEditItem ? t('dicts.editItemTitle') : t('dicts.createItemTitle')"
      width="500px"
      destroy-on-close
    >
      <el-form ref="itemFormRef" :model="itemForm" :rules="itemRules" label-position="top">
        <el-form-item :label="t('dicts.dictCode')">
          <el-input :model-value="itemForm.dictCode" disabled />
        </el-form-item>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('dicts.itemLabel')" prop="itemLabel">
            <el-input v-model="itemForm.itemLabel" autocomplete="off" />
          </el-form-item>

          <el-form-item :label="t('dicts.itemValue')" prop="itemValue">
            <el-input v-model="itemForm.itemValue" autocomplete="off" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
          <el-form-item :label="t('dicts.tagType')" prop="tagType">
            <el-select v-model="itemForm.tagType" class="w-full">
              <el-option
                v-for="tag in tagTypeOptions"
                :key="tag"
                :value="tag"
                :label="tagTypeLabel(tag)"
              >
                <div class="flex items-center justify-between gap-2">
                  <span class="text-xs">{{ tagTypeLabel(tag) }}</span>
                  <el-tag :type="tag" size="small" effect="plain" round>{{ tag }}</el-tag>
                </div>
              </el-option>
            </el-select>
          </el-form-item>

          <el-form-item :label="t('common.sortOrder')" prop="sortOrder">
            <el-input-number v-model="itemForm.sortOrder" :min="0" :max="9999" class="!w-full" />
          </el-form-item>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4 items-center">
          <el-form-item :label="t('common.status')" prop="status">
            <el-radio-group v-model="itemForm.status">
              <el-radio-button value="ACTIVE">{{ t('common.active') }}</el-radio-button>
              <el-radio-button value="DISABLED">{{ t('common.disabled') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>

          <el-form-item :label="t('dicts.tagPreview')">
            <el-tag :type="itemForm.tagType" effect="plain" round>
              {{ itemForm.itemLabel || t('dicts.itemLabel') }}
            </el-tag>
          </el-form-item>
        </div>
      </el-form>

      <template #footer>
        <el-button @click="itemDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="itemSaving" @click="handleSaveItem">
          {{ t('common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
