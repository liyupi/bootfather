<script setup lang="ts">
import { ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { ExternalLink, RotateCcw, Sparkles, X } from '@lucide/vue';
import { BRAND_CONFIG } from '@/config/brand';

const { t } = useI18n();
const dismissed = ref(false);

function handleReset(): void {
  localStorage.removeItem('bf_access_token');
  localStorage.removeItem('bf_token_expires_at');
  window.location.reload();
}
</script>

<template>
  <div
    v-if="!dismissed"
    role="status"
    class="sticky top-0 z-[9999] flex flex-wrap items-center justify-between gap-2 border-b border-amber-200/80 bg-amber-50/95 px-3 py-1.5 text-xs text-amber-950 backdrop-blur-md"
  >
    <div class="flex min-w-0 items-center gap-2">
      <span class="inline-flex shrink-0 items-center gap-1 rounded-full bg-amber-500/15 px-2 py-0.5 font-semibold text-amber-800">
        <Sparkles class="h-3 w-3" />
        <span>{{ t('staticDemo.badge') }}</span>
      </span>
      <span class="truncate text-amber-900/90">{{ t('staticDemo.hint') }}</span>
    </div>

    <div class="flex shrink-0 items-center gap-2">
      <button
        type="button"
        class="inline-flex items-center gap-1 rounded-md border border-amber-300/80 bg-white/80 px-2 py-0.5 font-medium text-amber-900 transition-colors hover:bg-amber-100/70"
        @click="handleReset"
      >
        <RotateCcw class="h-3 w-3" />
        <span>{{ t('staticDemo.reset') }}</span>
      </button>

      <a
        v-if="BRAND_CONFIG.showCommunityLinks"
        :href="BRAND_CONFIG.homepage"
        target="_blank"
        rel="noopener noreferrer"
        class="inline-flex items-center gap-1 rounded-md bg-slate-900 px-2.5 py-0.5 font-semibold text-amber-200 transition-opacity hover:opacity-90"
      >
        <span>{{ t('staticDemo.sourceLink') }}</span>
        <ExternalLink class="h-3 w-3" />
      </a>

      <button
        type="button"
        :aria-label="t('staticDemo.close')"
        class="rounded p-0.5 text-amber-800/70 transition-colors hover:bg-amber-200/50 hover:text-amber-950"
        @click="dismissed = true"
      >
        <X class="h-3.5 w-3.5" />
      </button>
    </div>
  </div>
</template>
