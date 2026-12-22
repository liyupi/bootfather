<script setup lang="ts">
import { computed, onActivated, onMounted, watch } from 'vue';
import { useDictStore } from '@/stores/dict';

type SelectValue = string | number | Array<string | number> | null | undefined;

export interface DictFallbackOption {
  label: string;
  value: string | number;
}

const props = withDefaults(
  defineProps<{
    dictCode: string;
    modelValue?: SelectValue;
    multiple?: boolean;
    clearable?: boolean;
    disabled?: boolean;
    filterable?: boolean;
    allowCreate?: boolean;
    placeholder?: string;
    size?: 'small' | 'default' | 'large';
    fallbackOptions?: DictFallbackOption[];
  }>(),
  {
    modelValue: undefined,
    multiple: false,
    clearable: true,
    disabled: false,
    filterable: false,
    allowCreate: false,
    placeholder: '',
    size: 'default',
    fallbackOptions: () => [],
  },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: SelectValue): void;
  (e: 'change', value: SelectValue): void;
}>();

const dictStore = useDictStore();
const effectiveOptions = computed<DictFallbackOption[]>(() => {
  const dictItems = dictStore.getItems(props.dictCode);
  if (dictItems.length > 0) {
    return dictItems.map((item) => ({
      label: item.itemLabel,
      value: item.itemValue,
    }));
  }
  return props.fallbackOptions;
});

function handleChange(val: SelectValue): void {
  emit('update:modelValue', val);
  emit('change', val);
}

function loadDict(): void {
  if (props.dictCode) {
    void dictStore.ensureDict(props.dictCode);
  }
}

onMounted(loadDict);
onActivated(loadDict);
watch(() => props.dictCode, loadDict);
watch(
  () => dictStore.cache[props.dictCode],
  (cached) => {
    if (cached === undefined && props.dictCode) {
      loadDict();
    }
  },
);
</script>

<template>
  <el-select
    :model-value="modelValue"
    :multiple="multiple"
    :clearable="clearable"
    :disabled="disabled"
    :filterable="filterable"
    :allow-create="allowCreate"
    :default-first-option="allowCreate"
    :placeholder="placeholder"
    :size="size"
    class="w-full"
    @update:model-value="handleChange"
  >
    <el-option
      v-for="item in effectiveOptions"
      :key="String(item.value)"
      :label="item.label"
      :value="item.value"
    />
  </el-select>
</template>
