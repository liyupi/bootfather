import { createApp } from 'vue';
import { createPinia } from 'pinia';
import ElementPlus from 'element-plus';
import App from './App.vue';
import { router } from './router';
import { i18n } from './i18n';
import { permissionDirective } from './directives/permission';
import { useAuthStore } from './stores/auth';
import { registerTokenRefreshHandler, registerUnauthorizedHandler } from './utils/http';
import './styles/main.css';

const app = createApp(App);
const pinia = createPinia();

app.use(pinia);
app.use(i18n);
app.use(ElementPlus);
app.directive('permission', permissionDirective);

registerTokenRefreshHandler(() => {
  const authStore = useAuthStore(pinia);
  return authStore.refreshSession();
});

registerUnauthorizedHandler(() => {
  const authStore = useAuthStore(pinia);
  authStore.clearSession();
  const current = router.currentRoute.value;
  if (current.path !== '/login' && current.path !== '/auth/social/callback') {
    void router.replace({
      path: '/login',
      query: current.fullPath !== '/' ? { redirect: current.fullPath } : undefined,
    });
  }
});

async function bootstrap(): Promise<void> {
  if (import.meta.env.VITE_STATIC_DEMO === 'true') {
    const { startStaticDemoMock } = await import('./mocks/browser');
    await startStaticDemoMock();
  }
  app.use(router);
  await router.isReady();
  app.mount('#app');
}

void bootstrap();
