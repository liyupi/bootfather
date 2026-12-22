<script setup lang="ts">
import { useI18n } from 'vue-i18n';
import { Columns3, RefreshCw, Search, SlidersHorizontal } from '@lucide/vue';

export type TableDensity = 'large' | 'default' | 'small';

export interface TableColumnOption {
  key: string;
  label: string;
  visible: boolean;
}

const props = withDefaults(
  defineProps<{
    showSearch?: boolean;
    showSearchToggle?: boolean;
    density?: TableDensity;
    columns?: TableColumnOption[];
    loading?: boolean;
  }>(),
  {
    showSearch: true,
    showSearchToggle: true,
    density: 'default',
    columns: () => [],
    loading: false,
  },
);

const emit = defineEmits<{
  (e: 'update:showSearch', val: boolean): void;
  (e: 'update:density', val: TableDensity): void;
  (e: 'update:columns', cols: TableColumnOption[]): void;
  (e: 'refresh'): void;
}>();

const { t } = useI18n();

function toggleSearch(): void {
  emit('update:showSearch', !props.showSearch);
}

function handleDensityChange(next: string | number | object): void {
  if (next === 'large' || next === 'default' || next === 'small') {
    emit('update:density', next);
  }
}

function toggleColumn(key: string, checked: boolean): void {
  const next = props.columns.map((col) =>
    col.key === key ? { ...col, visible: checked } : col,
  );
  emit('update:columns', next);
}
</script>

<template>
  <div class="flex flex-wrap items-center justify-between gap-2">
    <div class="flex flex-wrap items-center gap-2">
      <slot name="left" />
    </div>

    <div class="flex items-center gap-1.5">
      <slot name="export" />

      <el-tooltip
        v-if="showSearchToggle"
        :content="showSearch ? t('components.tableToolbar.hideSearch') : t('components.tableToolbar.showSearch')"
        placement="top"
      >
        <el-button
          circle
          size="small"
          :type="showSearch ? 'primary' : 'default'"
          plain
          @click="toggleSearch"
        >
          <Search class="w-3.5 h-3.5" />
        </el-button>
      </el-tooltip>

      <el-tooltip :content="t('common.refresh')" placement="top">
        <el-button circle size="small" plain :loading="loading" @click="emit('refresh')">
          <RefreshCw v-if="!loading" class="w-3.5 h-3.5" />
        </el-button>
      </el-tooltip>

      <el-dropdown trigger="click" @command="handleDensityChange">
        <el-button circle size="small" plain :title="t('components.tableToolbar.density')">
          <SlidersHorizontal class="w-3.5 h-3.5" />
        </el-button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="large" :class="density === 'large' ? 'font-semibold' : ''">
              {{ t('components.tableToolbar.densityLarge') }}
            </el-dropdown-item>
            <el-dropdown-item command="default" :class="density === 'default' ? 'font-semibold' : ''">
              {{ t('components.tableToolbar.densityDefault') }}
            </el-dropdown-item>
            <el-dropdown-item command="small" :class="density === 'small' ? 'font-semibold' : ''">
              {{ t('components.tableToolbar.densitySmall') }}
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>

      <el-popover
        v-if="columns.length > 0"
        placement="bottom-end"
        :width="210"
        trigger="click"
      >
        <template #reference>
          <el-button circle size="small" plain :title="t('components.tableToolbar.columns')">
            <Columns3 class="w-3.5 h-3.5" />
          </el-button>
        </template>
        <div class="space-y-2">
          <div class="text-xs font-semibold pb-1.5 border-b" style="border-color: var(--bf-border-subtle);">
            {{ t('components.tableToolbar.columns') }}
          </div>
          <div class="max-h-56 overflow-y-auto space-y-1">
            <el-checkbox
              v-for="col in columns"
              :key="col.key"
              :model-value="col.visible"
              class="!flex !mr-0"
              @update:model-value="(val: string | number | boolean) => toggleColumn(col.key, Boolean(val))"
            >
              <span class="text-xs">{{ col.label }}</span>
            </el-checkbox>
          </div>
        </div>
      </el-popover>
    </div>
  </div>
</template>
