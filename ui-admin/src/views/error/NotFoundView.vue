<script setup lang="ts">
import { useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { ArrowLeft, Compass, Home } from '@lucide/vue';

defineOptions({ name: 'NotFoundView' });

const { t } = useI18n();
const router = useRouter();
</script>

<template>
  <div class="min-h-[68vh] flex items-center justify-center p-6">
    <div class="bf-card max-w-lg w-full p-8 text-center space-y-5">
      <div
        class="w-16 h-16 rounded-2xl mx-auto flex items-center justify-center"
        style="background: var(--bf-accent-soft); color: var(--bf-accent);"
      >
        <Compass class="w-8 h-8" />
      </div>
      <div class="space-y-1.5">
        <div class="text-4xl font-bold font-mono tracking-tight" style="color: var(--bf-text-primary);">
          404
        </div>
        <h1 class="text-lg font-semibold" style="color: var(--bf-text-primary);">
          {{ t('errorPages.notFoundTitle') }}
        </h1>
        <p class="text-sm leading-relaxed" style="color: var(--bf-text-secondary);">
          {{ t('errorPages.notFoundDesc') }}
        </p>
      </div>
      <div class="flex items-center justify-center gap-3 pt-2">
        <el-button plain @click="router.back()">
          <ArrowLeft class="w-4 h-4 mr-1.5" />
          {{ t('errorPages.goBack') }}
        </el-button>
        <el-button type="primary" @click="router.push('/')">
          <Home class="w-4 h-4 mr-1.5" />
          {{ t('errorPages.backHome') }}
        </el-button>
      </div>
    </div>
  </div>
</template>
