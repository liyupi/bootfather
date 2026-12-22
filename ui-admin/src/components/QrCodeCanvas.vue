<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import QRCode from 'qrcode';

const props = withDefaults(
  defineProps<{
    content: string;
    size?: number;
    errorCorrectionLevel?: 'L' | 'M' | 'Q' | 'H';
    alt?: string;
  }>(),
  {
    size: 184,
    errorCorrectionLevel: 'M',
    alt: '',
  },
);

const { t } = useI18n();
const dataUrl = ref('');
const renderError = ref('');
const resolvedAlt = computed(() => props.alt || t('components.qrCode.defaultAlt'));

async function generateQr(): Promise<void> {
  const value = props.content?.trim();
  if (!value) {
    dataUrl.value = '';
    renderError.value = '';
    return;
  }
  try {
    renderError.value = '';
    dataUrl.value = await QRCode.toDataURL(value, {
      width: props.size,
      margin: 2,
      errorCorrectionLevel: props.errorCorrectionLevel,
      color: {
        dark: '#0f172a',
        light: '#ffffff',
      },
    });
  } catch (err) {
    dataUrl.value = '';
    renderError.value = err instanceof Error ? err.message : t('components.qrCode.renderFailed');
  }
}

watch(() => [props.content, props.size, props.errorCorrectionLevel], () => {
  void generateQr();
}, { immediate: true });
</script>

<template>
  <div
    class="inline-flex items-center justify-center rounded-xl border bg-white p-2.5 shadow-sm"
    style="border-color: var(--bf-border-subtle);"
  >
    <img
      v-if="dataUrl"
      :src="dataUrl"
      :alt="resolvedAlt"
      :width="size"
      :height="size"
      class="block rounded-md"
    />
    <div
      v-else
      class="flex items-center justify-center text-xs text-slate-400 text-center px-3"
      :style="{ width: `${size}px`, height: `${size}px` }"
    >
      {{ renderError || '...' }}
    </div>
  </div>
</template>
