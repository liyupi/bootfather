<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import { Download, FileText, RotateCcw, ZoomIn, ZoomOut } from '@lucide/vue';
import { infraApi } from '@/api/infra';
import { triggerBrowserDownload } from '@/utils/http';

const props = defineProps<{
  modelValue: boolean;
  fileId?: number | string | null;
  fileName?: string | null;
  contentType?: string | null;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', visible: boolean): void;
}>();

const { t } = useI18n();
const loading = ref(false);
const errorMsg = ref('');
const objectUrl = ref('');
const detectedType = ref('');
const currentBlob = ref<Blob | null>(null);
const zoom = ref(1);

const visible = computed({
  get: () => props.modelValue,
  set: (val: boolean) => emit('update:modelValue', val),
});

const SAFE_RASTER_IMAGE_MIMES = new Set([
  'image/png',
  'image/jpeg',
  'image/jpg',
  'image/gif',
  'image/webp',
  'image/bmp',
  'image/x-icon',
  'image/vnd.microsoft.icon',
]);

const baseMime = computed(() =>
  (detectedType.value || props.contentType || '').split(';')[0]!.trim().toLowerCase(),
);
const effectiveMime = computed(() => baseMime.value);

const isImage = computed(() => SAFE_RASTER_IMAGE_MIMES.has(baseMime.value));

// 严格按服务端返回 MIME 判定 PDF（禁止按文件名后缀回退，防止伪装 HTML 在同源 iframe 执行脚本）
const isPdf = computed(() => baseMime.value === 'application/pdf');

let loadSeq = 0;

function revokePreviewUrl(): void {
  // 递增序列号使在途请求立即失效，避免弹窗关闭或切换文件后泄露未释放的 ObjectURL
  loadSeq += 1;
  if (objectUrl.value) {
    URL.revokeObjectURL(objectUrl.value);
    objectUrl.value = '';
  }
  currentBlob.value = null;
  detectedType.value = '';
  zoom.value = 1;
  loading.value = false;
}

async function loadPreview(): Promise<void> {
  revokePreviewUrl();
  errorMsg.value = '';
  if (!props.fileId || !props.modelValue) {
    return;
  }
  const seq = ++loadSeq;
  loading.value = true;
  try {
    const res = await infraApi.previewFile(props.fileId);
    const resolvedMime = (res.contentType || res.blob.type || props.contentType || '')
      .split(';')[0]!
      .trim()
      .toLowerCase();
    // 强制以规范化安全 MIME 重建预览 Blob，杜绝 text/html 等可执行 MIME 在同源 blob: iframe 渲染
    const safeBlob =
      resolvedMime === 'application/pdf'
        ? new Blob([res.blob], { type: 'application/pdf' })
        : SAFE_RASTER_IMAGE_MIMES.has(resolvedMime)
          ? new Blob([res.blob], { type: resolvedMime })
          : new Blob([res.blob], { type: 'application/octet-stream' });
    const nextUrl = URL.createObjectURL(safeBlob);
    if (seq !== loadSeq || !props.modelValue) {
      URL.revokeObjectURL(nextUrl);
      return;
    }
    currentBlob.value = res.blob;
    detectedType.value = resolvedMime;
    objectUrl.value = nextUrl;
  } catch (err) {
    if (seq !== loadSeq) return;
    errorMsg.value = err instanceof Error ? err.message : t('components.imagePreview.loadFailed');
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function handleDownload(): void {
  if (currentBlob.value) {
    triggerBrowserDownload(currentBlob.value, props.fileName || `file-${props.fileId}`);
  } else if (props.fileId) {
    void infraApi.downloadFile(props.fileId, props.fileName || `file-${props.fileId}`);
  }
}

function zoomIn(): void {
  zoom.value = Math.min(3, Number((zoom.value + 0.25).toFixed(2)));
}

function zoomOut(): void {
  zoom.value = Math.max(0.25, Number((zoom.value - 0.25).toFixed(2)));
}

watch(
  () => [props.modelValue, props.fileId] as const,
  ([open, id]) => {
    if (open && id) {
      void loadPreview();
    } else if (!open) {
      revokePreviewUrl();
    }
  },
  { immediate: true },
);

onBeforeUnmount(revokePreviewUrl);
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="fileName || t('components.imagePreview.title')"
    width="860px"
    top="5vh"
    destroy-on-close
  >
    <div v-loading="loading" class="min-h-[320px] flex flex-col gap-3">
      <div v-if="errorMsg" class="py-12 text-center space-y-3">
        <div class="text-sm text-rose-500">{{ errorMsg }}</div>
        <el-button size="small" @click="loadPreview">{{ t('common.refresh') }}</el-button>
      </div>

      <template v-else-if="objectUrl">
        <div
          v-if="isImage"
          class="space-y-3"
        >
          <div class="flex items-center justify-between gap-2 pb-2 border-b" style="border-color: var(--bf-border-subtle);">
            <div class="flex items-center gap-1.5">
              <el-button size="small" plain @click="zoomOut">
                <ZoomOut class="w-3.5 h-3.5" />
              </el-button>
              <span class="text-xs font-mono px-2" style="color: var(--bf-text-secondary);">
                {{ Math.round(zoom * 100) }}%
              </span>
              <el-button size="small" plain @click="zoomIn">
                <ZoomIn class="w-3.5 h-3.5" />
              </el-button>
              <el-button size="small" plain @click="zoom = 1">
                <RotateCcw class="w-3.5 h-3.5" />
              </el-button>
            </div>
            <el-button size="small" type="primary" plain @click="handleDownload">
              <Download class="w-3.5 h-3.5 mr-1" />
              {{ t('common.download') }}
            </el-button>
          </div>
          <div
            class="max-h-[68vh] overflow-auto rounded-xl border p-4 flex items-center justify-center"
            style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
          >
            <img
              :src="objectUrl"
              :alt="fileName || 'preview'"
              class="max-w-full rounded-lg shadow-sm transition-transform duration-150 origin-center"
              :style="{ transform: `scale(${zoom})` }"
            />
          </div>
        </div>

        <div v-else-if="isPdf" class="space-y-2">
          <div class="flex justify-end">
            <el-button size="small" type="primary" plain @click="handleDownload">
              <Download class="w-3.5 h-3.5 mr-1" />
              {{ t('common.download') }}
            </el-button>
          </div>
          <iframe
            :src="objectUrl"
            :title="fileName || 'pdf-preview'"
            class="w-full h-[70vh] rounded-xl border"
            style="border-color: var(--bf-border-subtle);"
          />
        </div>

        <div v-else class="py-14 text-center space-y-3">
          <FileText class="w-10 h-10 mx-auto" style="color: var(--bf-text-muted);" />
          <div class="text-sm" style="color: var(--bf-text-secondary);">
            {{ t('components.imagePreview.unsupportedType', { mime: effectiveMime || 'binary' }) }}
          </div>
          <el-button type="primary" @click="handleDownload">
            <Download class="w-4 h-4 mr-1.5" />
            {{ t('common.download') }}
          </el-button>
        </div>
      </template>
    </div>
  </el-dialog>
</template>
