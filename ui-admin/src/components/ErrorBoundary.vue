<script setup lang="ts">
import { onErrorCaptured, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import axios from 'axios';
import { AlertTriangle, Home, RotateCcw } from '@lucide/vue';
import { ApiClientError } from '@/utils/http';

const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const capturedError = ref<string | null>(null);
const retryKey = ref(0);

// 路由切换时自动清除已捕获的错误态，避免单个视图异常导致整个侧边栏切页被永久锁死
watch(
  () => route.fullPath,
  () => {
    if (capturedError.value !== null) {
      capturedError.value = null;
    }
  },
);

onErrorCaptured((err: unknown) => {
  // 业务接口错误（ApiClientError / AxiosError，已由全局 http.ts 拦截器提示）与弹窗取消操作属于预期交互反馈，
  // 绝不能销毁当前业务页面弹出渲染崩溃页；仅拦截真正的模板/脚本运行时崩溃。
  if (err instanceof ApiClientError || axios.isAxiosError(err) || err === 'cancel' || err === 'close') {
    return false;
  }
  capturedError.value = err instanceof Error ? err.message : String(err);
  // 阻断向上冒泡至全局未捕获异常，保留外壳导航可用
  return false;
});

function handleRetry(): void {
  capturedError.value = null;
  retryKey.value += 1;
}

function goHome(): void {
  capturedError.value = null;
  retryKey.value += 1;
  void router.push('/');
}
</script>

<template>
  <div v-if="capturedError" class="bf-card p-8 max-w-xl mx-auto my-10 text-center space-y-4">
    <div class="w-12 h-12 rounded-2xl mx-auto flex items-center justify-center bg-rose-500/10 text-rose-500">
      <AlertTriangle class="w-6 h-6" />
    </div>
    <div class="space-y-1.5">
      <h3 class="text-base font-semibold" style="color: var(--bf-text-primary);">
        {{ t('components.errorBoundary.title') }}
      </h3>
      <p class="text-xs font-mono break-all px-3 py-2 rounded-lg" style="background: var(--bf-bg-subtle); color: var(--bf-text-secondary);">
        {{ capturedError }}
      </p>
    </div>
    <div class="flex items-center justify-center gap-2 pt-2">
      <el-button type="primary" @click="handleRetry">
        <RotateCcw class="w-4 h-4 mr-1.5" />
        {{ t('components.errorBoundary.retry') }}
      </el-button>
      <el-button plain @click="goHome">
        <Home class="w-4 h-4 mr-1.5" />
        {{ t('components.errorBoundary.backHome') }}
      </el-button>
    </div>
  </div>
  <div v-else :key="retryKey">
    <slot />
  </div>
</template>
