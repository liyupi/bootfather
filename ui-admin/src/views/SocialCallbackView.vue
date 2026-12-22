<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { ElMessage } from 'element-plus';
import { AlertTriangle, ArrowLeft, CheckCircle2, Loader2 } from '@lucide/vue';
import { authApi } from '@/api/auth';
import { pluginsApi } from '@/api/plugins';
import { BRAND_CONFIG } from '@/config/brand';
import { sanitizeRedirectPath } from '@/router';
import { useAuthStore } from '@/stores/auth';
import { getStoredTenantId, getStoredToken } from '@/utils/http';

defineOptions({ name: 'SocialCallbackView' });

const SOCIAL_PENDING_PROVIDER_KEY = 'bf_social_pending_provider';
const SOCIAL_PENDING_REDIRECT_KEY = 'bf_social_pending_redirect';
const SOCIAL_PENDING_PROVIDER_CTX_KEY = 'bf_social_pending_provider_ctx';
const SOCIAL_PENDING_TTL_MS = 10 * 60 * 1000;

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();

type CallbackState = 'processing' | 'success' | 'error';

const status = ref<CallbackState>('processing');
const errorMessage = ref('');
const statusHint = ref('');

function firstQueryValue(raw: unknown): string {
  if (typeof raw === 'string') return raw.trim();
  if (Array.isArray(raw) && typeof raw[0] === 'string') return raw[0].trim();
  return '';
}

function goBackToLogin(): void {
  void router.replace('/login');
}

function readPendingContextFromLocalStorage(): { provider: string; redirect: string; intent: string } {
  try {
    const raw = localStorage.getItem(SOCIAL_PENDING_PROVIDER_CTX_KEY);
    if (!raw) return { provider: '', redirect: '', intent: '' };
    const parsed = JSON.parse(raw) as {
      provider?: unknown;
      redirect?: unknown;
      intent?: unknown;
      ts?: unknown;
    };
    const ts = typeof parsed.ts === 'number' ? parsed.ts : 0;
    if (!ts || Date.now() - ts > SOCIAL_PENDING_TTL_MS) {
      return { provider: '', redirect: '', intent: '' };
    }
    return {
      provider: typeof parsed.provider === 'string' ? parsed.provider.trim() : '',
      redirect: typeof parsed.redirect === 'string' ? parsed.redirect.trim() : '',
      intent: typeof parsed.intent === 'string' ? parsed.intent.trim() : '',
    };
  } catch {
    return { provider: '', redirect: '', intent: '' };
  }
}

async function processCallback(): Promise<void> {
  const code = firstQueryValue(route.query.code) || firstQueryValue(route.query.auth_code);
  const state = firstQueryValue(route.query.state);
  const queryProvider =
    firstQueryValue(route.query.provider) || firstQueryValue(route.query.providerCode);
  const sessionProvider = sessionStorage.getItem(SOCIAL_PENDING_PROVIDER_KEY) || '';
  const sessionRedirect = sessionStorage.getItem(SOCIAL_PENDING_REDIRECT_KEY) || '';
  const localCtx = readPendingContextFromLocalStorage();
  const providerCode = (queryProvider || sessionProvider || localCtx.provider).trim().toUpperCase();
  const pendingRedirect = sessionRedirect || localCtx.redirect;

  sessionStorage.removeItem(SOCIAL_PENDING_PROVIDER_KEY);
  sessionStorage.removeItem(SOCIAL_PENDING_REDIRECT_KEY);
  try {
    localStorage.removeItem(SOCIAL_PENDING_PROVIDER_CTX_KEY);
  } catch {
    // Ignore storage restrictions
  }

  if (!code || !providerCode) {
    status.value = 'error';
    errorMessage.value = t('auth.socialCallbackMissingParams');
    return;
  }

  statusHint.value = state
    ? t('auth.socialCallbackExchangingWithState', { provider: providerCode, state })
    : t('auth.socialCallbackExchanging', { provider: providerCode });

  try {
    const rawTenantId = getStoredTenantId().trim();
    const tenantId = /^\d+$/.test(rawTenantId)
      ? rawTenantId.length <= 15
        ? Number(rawTenantId)
        : rawTenantId
      : 0;
    const res = await authApi.publicSocialLogin({
      providerCode,
      authCode: code,
      ...(state ? { state } : {}),
      deviceType: 'WEB',
      tenantId,
      redirectUri: `${window.location.origin}/auth/social/callback`,
    });

    const hasExistingSession = Boolean(getStoredToken());
    const isBindIntent = localCtx.intent === 'bind' || pendingRedirect === '/plugins/social';

    if (res.status === 'AUTHENTICATED' && res.accessToken && res.subject) {
      // 若已登录用户在社交绑定页主动发起绑定，切勿静默覆盖当前有效登录会话；若原令牌在 OAuth 往返中已过期则平滑登录新会话
      if (hasExistingSession && isBindIntent) {
        const hydrated = authStore.hydrated ? Boolean(authStore.subject) : await authStore.hydrate().catch(() => false);
        if (hydrated && authStore.subject) {
          if (String(authStore.subject.userId) !== String(res.subject.userId)) {
            status.value = 'error';
            errorMessage.value = t('auth.socialCallbackBindConflict', {
              provider: res.providerCode || providerCode,
            });
            return;
          }
          status.value = 'success';
          ElMessage.success(
            t('auth.socialCallbackAlreadyBoundSelf', {
              provider: res.providerCode || providerCode,
            }),
          );
          await router.replace(sanitizeRedirectPath(pendingRedirect || '/plugins/social'));
          return;
        }
      }

      status.value = 'success';
      await authStore.applyExternalSession(res.accessToken, res.subject, res.expiresInSeconds);
      ElMessage.success(
        t('auth.loginSuccess', { name: res.subject.displayName || res.subject.username }),
      );
      await router.replace(sanitizeRedirectPath(pendingRedirect || '/'));
      return;
    }

    if (res.status === 'UNBOUND' && res.tempBindToken) {
      // 已登录态直接消费一次性绑定票据完成绑定，避免跳转 /login 被已登录路由守卫吞掉 socialBindToken
      if (hasExistingSession) {
        const hydrated = authStore.hydrated ? Boolean(authStore.subject) : await authStore.hydrate();
        if (hydrated) {
          await pluginsApi.bindSocialTicket({ tempBindToken: res.tempBindToken });
          status.value = 'success';
          ElMessage.success(
            t('auth.socialCallbackBoundSuccess', {
              provider: res.providerCode || providerCode,
            }),
          );
          await router.replace(sanitizeRedirectPath(pendingRedirect || '/plugins/social'));
          return;
        }
      }

      ElMessage.warning(
        t('auth.socialCallbackUnboundRedirect', {
          provider: res.providerCode || providerCode,
        }),
      );
      await router.replace({
        path: '/login',
        query: {
          socialBindToken: res.tempBindToken,
          socialProvider: res.providerCode || providerCode,
          ...(res.externalNickname ? { socialNickname: res.externalNickname } : {}),
          ...(pendingRedirect ? { redirect: sanitizeRedirectPath(pendingRedirect) } : {}),
        },
      });
      return;
    }

    status.value = 'error';
    errorMessage.value = t('auth.socialUnboundHint', {
      provider: res.providerCode || providerCode,
      openId: res.openId || '-',
    });
  } catch (err) {
    status.value = 'error';
    errorMessage.value = err instanceof Error ? err.message : t('auth.socialCallbackFailed');
  }
}

onMounted(() => {
  void processCallback();
});
</script>

<template>
  <div
    class="min-h-screen flex flex-col items-center justify-center px-6 py-10"
    style="background: var(--bf-bg-canvas); color: var(--bf-text-primary);"
  >
    <div class="bf-card w-full max-w-md p-8 text-center space-y-5 shadow-sm">
      <div class="flex items-center justify-center gap-2.5">
        <img src="/logo.png" :alt="BRAND_CONFIG.name" class="w-9 h-9 rounded-xl object-cover" />
        <span class="font-semibold text-base tracking-tight">{{ BRAND_CONFIG.name }}</span>
      </div>

      <div v-if="status === 'processing'" class="space-y-3 py-4">
        <Loader2 class="w-10 h-10 mx-auto animate-spin" style="color: var(--bf-accent);" />
        <h1 class="text-base font-semibold">{{ t('auth.socialCallbackTitle') }}</h1>
        <p class="text-xs leading-relaxed" style="color: var(--bf-text-secondary);">
          {{ statusHint || t('auth.socialCallbackProcessing') }}
        </p>
      </div>

      <div v-else-if="status === 'success'" class="space-y-3 py-4">
        <CheckCircle2 class="w-10 h-10 mx-auto text-emerald-500" />
        <h1 class="text-base font-semibold">{{ t('auth.socialCallbackSuccess') }}</h1>
        <p class="text-xs" style="color: var(--bf-text-secondary);">
          {{ t('auth.socialCallbackRedirecting') }}
        </p>
      </div>

      <div v-else class="space-y-4 py-2">
        <AlertTriangle class="w-10 h-10 mx-auto text-amber-500" />
        <h1 class="text-base font-semibold">{{ t('auth.socialCallbackFailed') }}</h1>
        <p
          class="text-xs leading-relaxed px-3 py-2.5 rounded-xl border"
          style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
        >
          {{ errorMessage }}
        </p>
        <el-button type="primary" class="w-full" @click="goBackToLogin">
          <ArrowLeft class="w-4 h-4 mr-1.5" />
          {{ t('auth.backToLogin') }}
        </el-button>
      </div>

      <div
        class="pt-3 border-t text-center text-[11px]"
        style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted);"
      >
        {{ BRAND_CONFIG.copyright }}
      </div>
    </div>
  </div>
</template>
