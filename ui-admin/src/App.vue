<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import en from 'element-plus/es/locale/lang/en';
import { useAppStore } from '@/stores/app';

const appStore = useAppStore();
const elementLocale = computed(() => (appStore.locale === 'zh-CN' ? zhCn : en));
const isStaticDemo = import.meta.env.VITE_STATIC_DEMO === 'true';
const StaticDemoBanner = isStaticDemo
  ? defineAsyncComponent(() => import('@/components/common/StaticDemoBanner.vue'))
  : null;
</script>

<template>
  <el-config-provider :locale="elementLocale">
    <component :is="StaticDemoBanner" v-if="StaticDemoBanner" />
    <router-view />
  </el-config-provider>
</template>
