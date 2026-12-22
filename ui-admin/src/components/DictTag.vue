<script setup lang="ts">
import { computed, onActivated, onMounted, watch } from 'vue';
import { useDictStore } from '@/stores/dict';
import type { DictTagType } from '@/types/infra';

const props = withDefaults(
  defineProps<{
    dictCode: string;
    value: string | number | boolean | null | undefined;
    fallback?: string;
    fallbackLabel?: string;
    fallbackType?: DictTagType;
    size?: 'small' | 'default' | 'large';
    effect?: 'dark' | 'light' | 'plain';
    round?: boolean;
  }>(),
  {
    fallback: '-',
    fallbackLabel: '',
    fallbackType: 'info',
    size: 'small',
    effect: 'plain',
    round: false,
  },
);

const ALLOWED_TAG_TYPES = new Set<DictTagType>(['primary', 'success', 'warning', 'danger', 'info']);
const dictStore = useDictStore();

const matchedItem = computed(() => dictStore.findItem(props.dictCode, props.value));

const displayLabel = computed(() => {
  if (matchedItem.value) {
    return matchedItem.value.itemLabel;
  }
  if (props.fallbackLabel) {
    return props.fallbackLabel;
  }
  if (props.value === null || props.value === undefined || props.value === '') {
    return props.fallback;
  }
  return String(props.value);
});

const resolvedTagType = computed<DictTagType>(() => {
  const raw = matchedItem.value?.tagType?.toLowerCase();
  if (raw && ALLOWED_TAG_TYPES.has(raw as DictTagType)) {
    return raw as DictTagType;
  }
  return props.fallbackType;
});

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
  <el-tag :type="resolvedTagType" :size="size" :effect="effect" :round="round">
    {{ displayLabel }}
  </el-tag>
</template>
