<script setup lang="ts">
import { computed } from 'vue';

/**
 * 国内主流企业社交与单点登录渠道矢量品牌图标。
 * 采用单一根 <svg> 承载不同渠道 <g> 分支，保证外部 class（如 w-4 h-4）100% 透传生效。
 */
const props = defineProps<{
  provider?: string | null;
}>();

const normalized = computed(() => {
  const code = (props.provider || '').toUpperCase().trim();
  if (code.includes('DING')) return 'DINGTALK';
  if (code.includes('FEISHU') || code.includes('LARK')) return 'FEISHU';
  if (code.includes('WECOM') || code.includes('WXWORK') || code.includes('WEWORK')) return 'WECOM';
  if (code.includes('WECHAT') || code.includes('WEIXIN')) return 'WECHAT';
  return 'DEFAULT';
});
</script>

<template>
  <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
    <!-- 钉钉 DingTalk -->
    <g v-if="normalized === 'DINGTALK'">
      <circle cx="12" cy="12" r="11" fill="#0089FF" />
      <path
        d="M17.3 9.2c-.35-.18-2.4-.92-4.65-1.56-1.45-.42-3.68-.86-4.73-1.02-.52-.08-.95.29-.84.8.24 1.12 1.18 2.9 2.38 3.87l-1.52-.23c-.45-.07-.77.38-.54.78.66 1.13 1.98 2.18 3.63 2.52l-1.08 2.66c-.16.4.29.78.64.52l3.84-2.88 1.56-2.55c.56-.92 1.85-2.62 1.31-2.91Z"
        fill="#FFFFFF"
      />
    </g>

    <!-- 飞书 Feishu / Lark -->
    <g v-else-if="normalized === 'FEISHU'">
      <path
        d="M5.4 4.2c-.3-.22-.72.02-.67.39l1.04 7.72c.08.62.45 1.17.99 1.49l5.97 3.53c.26.15.58-.03.58-.33v-4.2c0-.58-.3-1.12-.8-1.42L5.4 4.2Z"
        fill="#00D6B9"
      />
      <path
        d="M19.2 6.8c.26-.25.05-.69-.31-.64l-7.24 1.01c-.61.09-1.14.47-1.42 1.02l-2.85 5.6 5.93 3.5c.46.27 1.05.23 1.46-.11l4.43-3.68V6.8Z"
        fill="#3370FF"
      />
      <path
        d="M7.38 13.79l5.35 3.16c.42.25.95.22 1.34-.08l4.98-3.83c.3-.23.16-.72-.22-.75l-5.73-.44c-.56-.04-1.1.18-1.49.59l-4.23 1.35Z"
        fill="#1456F0"
      />
    </g>

    <!-- 微信 WeChat -->
    <g v-else-if="normalized === 'WECHAT'">
      <path
        d="M9.6 4.5C5.68 4.5 2.5 7.16 2.5 10.45c0 1.88 1.04 3.56 2.67 4.66l-.66 2.02c-.08.24.17.45.39.32l2.31-1.31c.75.2 1.55.31 2.39.31.33 0 .66-.02.98-.06-.21-.56-.33-1.16-.33-1.79 0-3.09 2.91-5.6 6.5-5.6.25 0 .49.01.73.04-.71-2.61-3.44-4.54-7.88-4.54Z"
        fill="#07C160"
      />
      <circle cx="7.2" cy="9.4" r="1.05" fill="#FFFFFF" />
      <circle cx="11.9" cy="9.4" r="1.05" fill="#FFFFFF" />
      <path
        d="M16.25 10.4c-3.18 0-5.75 2.13-5.75 4.76 0 2.63 2.57 4.76 5.75 4.76.67 0 1.31-.1 1.91-.27l1.88 1.07c.18.1.38-.07.31-.26l-.53-1.63c1.32-.89 2.18-2.2 2.18-3.67 0-2.63-2.57-4.76-5.75-4.76Z"
        fill="#07C160"
      />
      <circle cx="14.3" cy="14.5" r="0.9" fill="#FFFFFF" />
      <circle cx="18.2" cy="14.5" r="0.9" fill="#FFFFFF" />
    </g>

    <!-- 企业微信 WeCom -->
    <g v-else-if="normalized === 'WECOM'">
      <rect x="2" y="2" width="20" height="20" rx="6" fill="#2B7BFB" />
      <path
        d="M12.2 6.4c-3.35 0-6.05 2.28-6.05 5.08 0 1.63.92 3.08 2.35 4.01l-.55 1.72c-.07.22.16.41.36.29l2-1.13c.6.13 1.24.2 1.89.2 3.35 0 6.05-2.28 6.05-5.09 0-2.8-2.7-5.08-6.05-5.08Z"
        fill="#FFFFFF"
      />
      <circle cx="10" cy="11.1" r="1.05" fill="#2B7BFB" />
      <circle cx="14.4" cy="11.1" r="1.05" fill="#2B7BFB" />
      <circle cx="17.8" cy="16.8" r="2.7" fill="#07C160" stroke="#FFFFFF" stroke-width="1.3" />
    </g>

    <!-- 通用 SSO 兜底图标 -->
    <g v-else>
      <circle cx="12" cy="12" r="10" fill="var(--bf-accent-soft)" />
      <path
        d="M12 7a3 3 0 1 0 0 6 3 3 0 0 0 0-6Zm0 8c-2.67 0-5 1.34-5 3v1h10v-1c0-1.66-2.33-3-5-3Z"
        fill="var(--bf-accent)"
      />
    </g>
  </svg>
</template>
