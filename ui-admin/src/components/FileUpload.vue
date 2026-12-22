<script setup lang="ts">
import { ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ElMessage } from 'element-plus';
import { CheckCircle2, Copy, FileUp, ShieldCheck } from '@lucide/vue';
import { infraApi } from '@/api/infra';
import type { InfraFileRecord } from '@/types/infra';
import { formatFileSize } from '@/utils/format';

const props = withDefaults(
  defineProps<{
    accept?: string;
    maxSizeMb?: number;
    disabled?: boolean;
    buttonText?: string;
    showResultCard?: boolean;
  }>(),
  {
    accept: '',
    maxSizeMb: 20,
    disabled: false,
    buttonText: '',
    showResultCard: true,
  },
);

const emit = defineEmits<{
  (e: 'uploaded', record: InfraFileRecord): void;
  (e: 'error', err: unknown): void;
}>();

const { t } = useI18n();
const fileInputRef = ref<HTMLInputElement | null>(null);
const uploading = ref(false);
const progress = ref(0);
const lastUploaded = ref<InfraFileRecord | null>(null);

function triggerSelect(): void {
  if (props.disabled || uploading.value) {
    return;
  }
  fileInputRef.value?.click();
}

async function handleFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) {
    return;
  }
  if (props.maxSizeMb > 0 && file.size > props.maxSizeMb * 1024 * 1024) {
    ElMessage.warning(t('components.fileUpload.sizeExceeded', { mb: props.maxSizeMb }));
    return;
  }

  uploading.value = true;
  progress.value = 10;
  try {
    const record = await infraApi.uploadFile(file, (pct) => {
      progress.value = Math.max(10, pct);
    });
    progress.value = 100;
    lastUploaded.value = record;
    ElMessage.success(t('files.uploadSuccess', { name: record.originalName || file.name }));
    emit('uploaded', record);
  } catch (err) {
    emit('error', err);
  } finally {
    uploading.value = false;
  }
}

async function copySha256(): Promise<void> {
  if (!lastUploaded.value?.sha256) return;
  try {
    await navigator.clipboard.writeText(lastUploaded.value.sha256);
    ElMessage.success(t('common.copySuccess'));
  } catch {
    ElMessage.warning(t('common.copyFailed'));
  }
}
</script>

<template>
  <div class="space-y-2.5">
    <input
      ref="fileInputRef"
      type="file"
      class="hidden"
      :accept="accept || undefined"
      :disabled="disabled || uploading"
      @change="handleFileChange"
    />

    <div class="flex flex-wrap items-center gap-2">
      <el-button
        type="primary"
        :loading="uploading"
        :disabled="disabled"
        @click="triggerSelect"
      >
        <FileUp class="w-4 h-4 mr-1.5" />
        {{ buttonText || t('components.fileUpload.selectFile') }}
      </el-button>
      <span class="text-xs" style="color: var(--bf-text-muted);">
        {{ t('components.fileUpload.maxSizeHint', { mb: maxSizeMb }) }}
      </span>
    </div>

    <el-progress
      v-if="uploading"
      :percentage="progress"
      :stroke-width="6"
      status="success"
    />

    <div
      v-if="showResultCard && lastUploaded"
      class="p-3 rounded-xl border text-xs space-y-1.5"
      style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
    >
      <div class="flex items-center justify-between gap-2">
        <div class="flex items-center gap-1.5 font-medium truncate" style="color: var(--bf-text-primary);">
          <CheckCircle2 class="w-4 h-4 text-emerald-500 shrink-0" />
          <span class="truncate">{{ lastUploaded.originalName }}</span>
        </div>
        <div class="flex items-center gap-1.5 shrink-0">
          <el-tag size="small" effect="plain">{{ lastUploaded.storageProvider }}</el-tag>
          <span style="color: var(--bf-text-muted);">{{ formatFileSize(lastUploaded.fileSize) }}</span>
        </div>
      </div>
      <div v-if="lastUploaded.sha256" class="flex items-center gap-1.5 font-mono text-[11px]" style="color: var(--bf-text-secondary);">
        <ShieldCheck class="w-3.5 h-3.5 text-emerald-500 shrink-0" />
        <span class="truncate">SHA-256: {{ lastUploaded.sha256 }}</span>
        <el-button text size="small" @click="copySha256">
          <Copy class="w-3 h-3" />
        </el-button>
      </div>
    </div>
  </div>
</template>
