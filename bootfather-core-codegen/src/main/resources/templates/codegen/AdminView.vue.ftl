<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus';
<#if hasDictColumn>
import DictSelect from '@/components/DictSelect.vue';
</#if>
<#if hasListDictColumn>
import DictTag from '@/components/DictTag.vue';
</#if>
import { triggerBrowserDownload } from '@/utils/http';
import {
  ${entityVar}Api,
  type EntityId,
<#if isMasterDetailTemplate>
  type ${entityName}DetailItem,
</#if>
  type ${entityName}Item,
  type ${entityName}Payload,
} from '@/api/${kebabName}';

defineOptions({ name: '${entityName}View' });

const { t, te } = useI18n();
const labelOf = (key: string, fallback: string): string => (te(key) ? t(key) : fallback);

const loading = ref(false);
const saving = ref(false);
const exporting = ref(false);
const rows = ref<${entityName}Item[]>([]);
const total = ref(0);
const selectedIds = ref<EntityId[]>([]);
<#if isMasterDetailTemplate>
const detailMap = reactive<Record<string, ${entityName}DetailItem[]>>({});
const detailItems = ref<${entityName}DetailItem[]>([]);
</#if>

const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
});

const dialogVisible = ref(false);
const editingId = ref<EntityId | null>(null);
const formRef = ref<FormInstance>();

const form = reactive<${entityName}Payload>({
<#list columns as col>
  ${col.fieldName}: ${col.tsDefaultValue},
</#list>
});

const isEditMode = computed(() => editingId.value !== null);

const rules = computed<FormRules>(() => ({
<#list columns as col>
<#if col.required>
  ${col.fieldName}: [{ required: true, message: labelOf('${moduleName}.${entityVar}.rules.${col.fieldName}', '请填写${col.label}'), trigger: 'blur' }],
</#if>
</#list>
}));

async function fetchList(): Promise<void> {
  loading.value = true;
  try {
<#if isTreeTemplate>
    rows.value = await ${entityVar}Api.tree(query.keyword);
    total.value = rows.value.length;
<#else>
    const res = await ${entityVar}Api.list({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
    });
    rows.value = res.items;
    total.value = res.total;
</#if>
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void fetchList();
}

function handleReset(): void {
  query.keyword = '';
  query.page = 1;
  void fetchList();
}

function handleSelectionChange(selection: ${entityName}Item[]): void {
  selectedIds.value = selection.map((item) => item.id);
}

function openCreateDialog(<#if isTreeTemplate && hasParentIdColumn>parentId: EntityId = <#if parentIdIsLong>'0'<#else>0</#if></#if>): void {
  editingId.value = null;
<#list columns as col>
<#if isTreeTemplate && hasParentIdColumn && col.fieldName == "parentId">
  form.parentId = <#if parentIdIsLong>parentId<#else>Number(parentId)</#if>;
<#else>
  form.${col.fieldName} = ${col.tsDefaultValue};
</#if>
</#list>
<#if isMasterDetailTemplate>
  detailItems.value = [];
</#if>
  dialogVisible.value = true;
}

async function openEditDialog(row: ${entityName}Item): Promise<void> {
  editingId.value = row.id;
<#list columns as col>
  form.${col.fieldName} = row.${col.fieldName} ?? ${col.tsDefaultValue};
</#list>
<#if isMasterDetailTemplate>
  detailItems.value = await ${entityVar}Api.listDetails(row.id).catch(() => []);
</#if>
  dialogVisible.value = true;
}

async function handleSave(): Promise<void> {
  if (!formRef.value || saving.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid) return;

  saving.value = true;
  try {
    const payload: ${entityName}Payload = { ...form };
<#if isMasterDetailTemplate>
    let savedId: EntityId;
    if (isEditMode.value && editingId.value !== null) {
      const updated = await ${entityVar}Api.update(editingId.value, payload);
      savedId = updated.id;
      ElMessage.success(labelOf('common.updateSuccess', '更新成功'));
    } else {
      const created = await ${entityVar}Api.create(payload);
      savedId = created.id;
      ElMessage.success(labelOf('common.createSuccess', '新增成功'));
    }
    if (isEditMode.value || detailItems.value.length > 0) {
      await ${entityVar}Api.saveDetails(savedId, detailItems.value);
      detailMap[String(savedId)] = [...detailItems.value];
    }
<#else>
    if (isEditMode.value && editingId.value !== null) {
      await ${entityVar}Api.update(editingId.value, payload);
      ElMessage.success(labelOf('common.updateSuccess', '更新成功'));
    } else {
      await ${entityVar}Api.create(payload);
      ElMessage.success(labelOf('common.createSuccess', '新增成功'));
    }
</#if>
    dialogVisible.value = false;
    await fetchList();
  } finally {
    saving.value = false;
  }
}

async function handleDelete(row: ${entityName}Item): Promise<void> {
  await ${entityVar}Api.remove(row.id);
  ElMessage.success(labelOf('common.deleteSuccess', '删除成功'));
  await fetchList();
}

async function handleBatchDelete(): Promise<void> {
  if (selectedIds.value.length === 0) return;
  await ElMessageBox.confirm(
    labelOf('common.deleteConfirm', `确认批量删除已选中的 ${r"${selectedIds.value.length}"} 条记录？`),
    labelOf('common.delete', '批量删除'),
    { type: 'warning' },
  );
  await ${entityVar}Api.batchRemove(selectedIds.value);
  selectedIds.value = [];
  ElMessage.success(labelOf('common.deleteSuccess', '删除成功'));
  await fetchList();
}

async function handleExportExcel(): Promise<void> {
  if (exporting.value) return;
  exporting.value = true;
  try {
    const { blob, filename } = await ${entityVar}Api.exportExcel(query.keyword);
    triggerBrowserDownload(blob, filename || '${kebabName}.xlsx');
    ElMessage.success(labelOf('common.success', '导出成功'));
  } finally {
    exporting.value = false;
  }
}
<#if isMasterDetailTemplate>

async function handleExpandChange(row: ${entityName}Item, expandedRows: ${entityName}Item[]): Promise<void> {
  const rowKey = String(row.id);
  if (expandedRows.some((item) => String(item.id) === rowKey) && !detailMap[rowKey]) {
    detailMap[rowKey] = await ${entityVar}Api.listDetails(row.id).catch(() => []);
  }
}

function addDetailRow(): void {
  detailItems.value.push({ itemName: '', quantity: 1, remark: '' });
}

function removeDetailRow(index: number): void {
  detailItems.value.splice(index, 1);
}
</#if>

onMounted(() => {
  void fetchList();
});
</script>

<template>
  <div class="space-y-5">
    <section class="bf-page-header">
      <div>
        <h1 class="text-xl font-bold tracking-tight">
          {{ labelOf('${moduleName}.${entityVar}.title', '${businessTitle}') }}
        </h1>
        <p class="text-sm mt-1" style="color: var(--bf-text-secondary);">
          BootFather 代码生成器生成的 Vue 3.5 + Element Plus + TailwindCSS v4 标准管理视图（${templateType}）
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <el-button
          v-permission="'${permissionPrefix}:read'"
          :loading="exporting"
          @click="handleExportExcel"
        >
          {{ labelOf('common.exportExcel', '导出 Excel') }}
        </el-button>
        <el-button
          v-permission="'${permissionPrefix}:write'"
          type="danger"
          plain
          :disabled="selectedIds.length === 0"
          @click="handleBatchDelete"
        >
          {{ labelOf('common.batchDelete', '批量删除') }} ({{ selectedIds.length }})
        </el-button>
        <el-button
          v-permission="'${permissionPrefix}:write'"
          type="primary"
          @click="openCreateDialog()"
        >
          {{ labelOf('${moduleName}.${entityVar}.create', '新增${businessTitle}') }}
        </el-button>
      </div>
    </section>

    <section class="bf-card p-5 space-y-4">
      <div class="flex flex-wrap items-center gap-3">
        <el-input
          v-model="query.keyword"
          :placeholder="labelOf('common.keywordPlaceholder', '输入关键字搜索...')"
          clearable
          class="!w-72"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
        <el-button type="primary" plain @click="handleSearch">
          {{ labelOf('common.search', '查询') }}
        </el-button>
        <el-button @click="handleReset">
          {{ labelOf('common.reset', '重置') }}
        </el-button>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
<#if isTreeTemplate>
        :tree-props="{ children: 'children' }"
        default-expand-all
</#if>
        class="w-full"
        @selection-change="handleSelectionChange"
<#if isMasterDetailTemplate>
        @expand-change="handleExpandChange"
</#if>
      >
        <el-table-column type="selection" width="48" />
<#if isMasterDetailTemplate>
        <el-table-column type="expand" width="48">
          <template #default="{ row }">
            <div class="px-6 py-3 bg-slate-50/70">
              <div class="text-xs font-semibold mb-2 text-slate-600">关联子表明细</div>
              <el-table :data="detailMap[String(row.id)] || []" size="small" border>
                <el-table-column prop="itemName" label="明细名称" min-width="160" />
                <el-table-column prop="quantity" label="数量" width="110" />
                <el-table-column prop="remark" label="备注" min-width="180" />
              </el-table>
            </div>
          </template>
        </el-table-column>
</#if>
<#list listColumns as col>
        <el-table-column
          prop="${col.fieldName}"
          :label="labelOf('${moduleName}.${entityVar}.fields.${col.fieldName}', '${col.label}')"
          min-width="140"
          show-overflow-tooltip
        >
<#if (col.dictType?length > 0)>
          <template #default="{ row }">
            <DictTag dict-code="${col.dictType}" :value="row.${col.fieldName}" />
          </template>
<#elseif col.formComponent == "SWITCH">
          <template #default="{ row }">
            <el-tag :type="row.${col.fieldName} ? 'success' : 'info'" size="small" effect="plain">
              {{ row.${col.fieldName} ? labelOf('common.yes', '是') : labelOf('common.no', '否') }}
            </el-tag>
          </template>
</#if>
        </el-table-column>
</#list>
        <el-table-column :label="labelOf('common.actions', '操作')" width="<#if isTreeTemplate && hasParentIdColumn>210<#else>150</#if>" fixed="right">
          <template #default="{ row }">
            <div class="flex items-center gap-2">
<#if isTreeTemplate && hasParentIdColumn>
              <el-button
                v-permission="'${permissionPrefix}:write'"
                link
                type="success"
                size="small"
                @click="openCreateDialog(row.id)"
              >
                {{ labelOf('common.addChild', '新增子项') }}
              </el-button>
</#if>
              <el-button
                v-permission="'${permissionPrefix}:write'"
                link
                type="primary"
                size="small"
                @click="openEditDialog(row)"
              >
                {{ labelOf('common.edit', '编辑') }}
              </el-button>
              <span v-permission="'${permissionPrefix}:write'" class="inline-flex">
                <el-popconfirm :title="labelOf('common.deleteConfirm', '确认删除该记录？')" @confirm="handleDelete(row)">
                  <template #reference>
                    <el-button link type="danger" size="small">
                      {{ labelOf('common.delete', '删除') }}
                    </el-button>
                  </template>
                </el-popconfirm>
              </span>
            </div>
          </template>
        </el-table-column>
      </el-table>
<#if !isTreeTemplate>

      <div class="flex justify-end pt-2">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="fetchList"
          @size-change="handleSearch"
        />
      </div>
</#if>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="isEditMode ? labelOf('${moduleName}.${entityVar}.edit', '编辑${businessTitle}') : labelOf('${moduleName}.${entityVar}.create', '新增${businessTitle}')"
      width="<#if isMasterDetailTemplate>760px<#else>600px</#if>"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
<#list columns as col>
        <el-form-item :label="labelOf('${moduleName}.${entityVar}.fields.${col.fieldName}', '${col.label}')" prop="${col.fieldName}">
<#if (col.dictType?length > 0)>
          <DictSelect v-model="form.${col.fieldName}" dict-code="${col.dictType}" class="!w-full" />
<#elseif col.formComponent == "SELECT">
          <el-select v-model="form.${col.fieldName}" clearable filterable class="!w-full" placeholder="请选择${col.label}">
<#if (col.options?size > 0)>
<#list col.options as opt>
            <el-option label="${opt}" value="${opt}" />
</#list>
<#else>
            <el-option label="默认选项" value="DEFAULT" />
</#if>
          </el-select>
<#elseif col.formComponent == "TEXTAREA">
          <el-input v-model="form.${col.fieldName}" type="textarea" :rows="3" />
<#elseif col.formComponent == "NUMBER" && col.javaType != "Long">
          <el-input-number v-model="form.${col.fieldName}" class="!w-full" />
<#elseif col.formComponent == "SWITCH">
          <el-switch v-model="form.${col.fieldName}" />
<#elseif col.formComponent == "DATE">
          <el-date-picker v-model="form.${col.fieldName}" type="date" value-format="YYYY-MM-DD" class="!w-full" />
<#elseif col.formComponent == "DATETIME">
          <el-date-picker v-model="form.${col.fieldName}" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" class="!w-full" />
<#else>
          <el-input v-model="form.${col.fieldName}" autocomplete="off" />
</#if>
        </el-form-item>
</#list>
      </el-form>
<#if isMasterDetailTemplate>

      <div class="mt-4 border-t pt-4 space-y-3">
        <div class="flex items-center justify-between">
          <span class="text-sm font-semibold">子表明细项</span>
          <el-button size="small" type="primary" plain @click="addDetailRow">新增明细行</el-button>
        </div>
        <el-table :data="detailItems" size="small" border>
          <el-table-column label="明细名称" min-width="180">
            <template #default="{ row }">
              <el-input v-model="row.itemName" size="small" placeholder="输入明细名称" />
            </template>
          </el-table-column>
          <el-table-column label="数量" width="130">
            <template #default="{ row }">
              <el-input-number v-model="row.quantity" size="small" :min="1" class="!w-full" />
            </template>
          </el-table-column>
          <el-table-column label="备注" min-width="160">
            <template #default="{ row }">
              <el-input v-model="row.remark" size="small" placeholder="可选备注" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="80">
            <template #default="{ $index }">
              <el-button link type="danger" size="small" @click="removeDetailRow($index)">移除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
</#if>

      <template #footer>
        <el-button @click="dialogVisible = false">{{ labelOf('common.cancel', '取消') }}</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">{{ labelOf('common.save', '保存') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
