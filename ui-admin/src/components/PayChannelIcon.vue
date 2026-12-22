<script setup lang="ts">
import { computed } from 'vue';

/**
 * 支付渠道矢量品牌图标（微信支付、支付宝、Stripe 及通用兜底）。
 * 采用单一根 <svg> 承载不同渠道 <g> 分支，保证外部尺寸类名稳定透传。
 */
const props = defineProps<{
  channel?: string | null;
}>();

const normalized = computed(() => {
  const code = (props.channel || '').toUpperCase().trim();
  if (code.includes('WECHAT') || code.includes('WX')) return 'WECHAT_PAY';
  if (code.includes('ALI')) return 'ALIPAY';
  if (code.includes('STRIPE')) return 'STRIPE';
  return 'DEFAULT';
});
</script>

<template>
  <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
    <!-- 微信支付 WeChat Pay -->
    <g v-if="normalized === 'WECHAT_PAY'">
      <rect x="2" y="2" width="20" height="20" rx="6" fill="#07C160" />
      <path
        d="M16.9 9.1c-.28-.26-.72-.24-.98.04l-4.55 4.86-2.1-1.95a.7.7 0 0 0-.96 1.02l2.6 2.42c.28.26.72.24.98-.04l5.05-5.38a.7.7 0 0 0-.04-.97Z"
        fill="#FFFFFF"
      />
    </g>

    <!-- 支付宝 Alipay -->
    <g v-else-if="normalized === 'ALIPAY'">
      <rect x="2" y="2" width="20" height="20" rx="6" fill="#1677FF" />
      <path
        d="M7.2 8.2h9.6v1.4h-4.1v1.7h3.2v1.3c-.45 1.18-1.1 2.2-1.92 3.04 1.35.56 2.75 1 4.02 1.24l-.45 1.46c-1.56-.34-3.16-.9-4.7-1.64-1.58 1.15-3.44 1.72-5.45 1.72-1.78 0-2.95-.95-2.95-2.34 0-1.54 1.33-2.55 3.35-2.55 1.3 0 2.55.34 3.74.94.68-.66 1.22-1.44 1.6-2.37H7.9v-1.3h3.4V9.6H7.2V8.2Zm.88 6.66c-1.08 0-1.78.44-1.78 1.16 0 .66.58 1.07 1.56 1.07 1.26 0 2.44-.4 3.5-1.2-1.08-.68-2.2-1.03-3.28-1.03Z"
        fill="#FFFFFF"
      />
    </g>

    <!-- Stripe -->
    <g v-else-if="normalized === 'STRIPE'">
      <rect x="2" y="2" width="20" height="20" rx="6" fill="#635BFF" />
      <path
        d="M11.6 9.85c0-.68.56-.95 1.48-.95 1.32 0 2.98.4 4.3 1.11V6.65c-1.44-.57-2.86-.8-4.3-.8-3.52 0-5.86 1.84-5.86 4.91 0 4.79 6.6 4.03 6.6 6.09 0 .8-.7 1.06-1.68 1.06-1.45 0-3.3-.6-4.77-1.4v3.4c1.62.7 3.26 1 4.77 1 3.6 0 6.08-1.78 6.08-4.9 0-5.17-6.62-4.25-6.62-6.16Z"
        fill="#FFFFFF"
      />
    </g>

    <!-- 默认兜底 -->
    <g v-else>
      <rect x="2" y="2" width="20" height="20" rx="6" fill="var(--bf-accent-soft)" />
      <rect x="6" y="8" width="12" height="8" rx="1.5" stroke="var(--bf-accent)" stroke-width="1.6" />
      <path d="M6 11h12" stroke="var(--bf-accent)" stroke-width="1.6" />
    </g>
  </svg>
</template>
