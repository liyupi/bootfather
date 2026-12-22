<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { ElMessage, type FormInstance, type FormRules } from 'element-plus';
import {
  ArrowRight,
  Building,
  ExternalLink,
  KeyRound,
  Languages,
  Lock,
  Moon,
  ShieldCheck,
  Sparkles,
  Sun,
  UserCheck,
  Users,
} from '@lucide/vue';
import { authApi } from '@/api/auth';
import { pluginsApi } from '@/api/plugins';
import GithubIcon from '@/components/GithubIcon.vue';
import SocialBrandIcon from '@/components/SocialBrandIcon.vue';
import { BRAND_CONFIG } from '@/config/brand';
import { sanitizeRedirectPath } from '@/router';
import { useAppStore } from '@/stores/app';
import { useAuthStore } from '@/stores/auth';
import type { CaptchaChallenge } from '@/types/iam';
import type { PublicTenantOption } from '@/types/infra';
import type { PublicSocialProvider } from '@/types/plugins';
import { getStoredTenantId, setStoredTenantId } from '@/utils/http';

defineOptions({ name: 'LoginView' });

interface DemoAccount {
  username: string;
  password: string;
  roleLabelKey: string;
  scopeLabelKey: string;
}

const { t, te } = useI18n();
const route = useRoute();
const router = useRouter();
const appStore = useAppStore();
const authStore = useAuthStore();

// Fail-Closed：生产构建（pnpm build）默认彻底剥离演示凭据，仅本地 dev 或显式 VITE_DEMO_MODE=true 时展示
const demoModeEnabled =
  import.meta.env.VITE_DEMO_MODE === 'true'
  || (import.meta.env.DEV && import.meta.env.VITE_DEMO_MODE !== 'false');

const formRef = ref<FormInstance>();
const submitting = ref(false);
const captcha = ref<CaptchaChallenge | null>(null);
const tenantOptions = ref<PublicTenantOption[]>([]);
const socialProviders = ref<PublicSocialProvider[]>([]);

const rawSavedTenant = getStoredTenantId().trim();
const form = reactive<{
  tenantId: number | string;
  username: string;
  password: string;
  captchaCode: string;
}>({
  tenantId: /^\d+$/.test(rawSavedTenant)
    ? rawSavedTenant.length <= 15
      ? Number(rawSavedTenant)
      : rawSavedTenant
    : 0,
  username: '',
  password: '',
  captchaCode: '',
});

const rules = computed<FormRules>(() => ({
  username: [{ required: true, message: t('auth.usernameRequired'), trigger: 'blur' }],
  password: [{ required: true, message: t('auth.passwordRequired'), trigger: 'blur' }],
  captchaCode: captcha.value?.enabled
    ? [{ required: true, message: t('auth.captchaRequired'), trigger: 'blur' }]
    : [],
}));

async function loadCaptcha(): Promise<void> {
  try {
    captcha.value = await authApi.getCaptcha(form.tenantId);
    form.captchaCode = '';
  } catch {
    captcha.value = null;
  }
}

async function loadPublicOptions(): Promise<void> {
  const [tenantsRes, socialRes] = await Promise.allSettled([
    authApi.listPublicTenants(),
    authApi.listPublicSocialProviders(),
  ]);
  if (tenantsRes.status === 'fulfilled' && Array.isArray(tenantsRes.value)) {
    tenantOptions.value = tenantsRes.value;
    if (tenantOptions.value.length > 0) {
      const matched = tenantOptions.value.find(
        (item) => String(item.id) === String(form.tenantId),
      );
      if (matched) {
        form.tenantId = matched.id;
      } else {
        form.tenantId = tenantOptions.value[0].id;
        setStoredTenantId(String(form.tenantId));
      }
    }
  }
  if (socialRes.status === 'fulfilled' && Array.isArray(socialRes.value)) {
    socialProviders.value = socialRes.value;
  }
}

const pendingSocialBindToken = ref('');
const pendingSocialProvider = ref('');
const pendingSocialNickname = ref('');

function firstQueryString(raw: unknown): string {
  if (typeof raw === 'string') return raw.trim();
  if (Array.isArray(raw) && typeof raw[0] === 'string') return raw[0].trim();
  return '';
}

function hydratePendingSocialBind(): void {
  const token = firstQueryString(route.query.socialBindToken);
  if (token) {
    pendingSocialBindToken.value = token;
    pendingSocialProvider.value = firstQueryString(route.query.socialProvider);
    pendingSocialNickname.value = firstQueryString(route.query.socialNickname);
  }
}

function clearPendingSocialBind(): void {
  pendingSocialBindToken.value = '';
  pendingSocialProvider.value = '';
  pendingSocialNickname.value = '';
}

onMounted(async () => {
  hydratePendingSocialBind();
  await loadPublicOptions();
  await loadCaptcha();
});

const brandSubtitle = computed(() =>
  appStore.locale === 'zh-CN' ? BRAND_CONFIG.subtitleZh : BRAND_CONFIG.subtitleEn,
);

const securityHighlights = computed(() => [
  { icon: Lock, text: t('auth.securityHighlights.saToken') },
  { icon: ShieldCheck, text: t('auth.securityHighlights.smCrypto') },
  { icon: Users, text: t('auth.securityHighlights.dataScope') },
  { icon: Sparkles, text: t('auth.securityHighlights.zeroTelemetry') },
]);

const demoAccounts: DemoAccount[] = demoModeEnabled
  ? [
      {
        username: 'admin',
        password: 'Admin@2026!',
        roleLabelKey: 'auth.demoAdminRole',
        scopeLabelKey: 'dataScope.ALL',
      },
      {
        username: 'eng_lead',
        password: 'Lead@2026!',
        roleLabelKey: 'auth.demoLeadRole',
        scopeLabelKey: 'dataScope.DEPT_AND_CHILDREN',
      },
      {
        username: 'fin_staff',
        password: 'Staff@2026!',
        roleLabelKey: 'auth.demoStaffRole',
        scopeLabelKey: 'dataScope.SELF_ONLY',
      },
    ]
  : [];

function shortSocialLabel(provider: PublicSocialProvider): string {
  const code = (provider.providerCode || '').toUpperCase().trim();
  const normalized = code === 'WECHAT_MP' ? 'WECHAT' : code;
  const key = `auth.socialShortNames.${normalized}`;
  return te(key) ? t(key) : provider.displayName;
}

function toggleLocale(): void {
  appStore.setLocale(appStore.locale === 'zh-CN' ? 'en-US' : 'zh-CN');
}

function applyDemoAccount(account: DemoAccount): void {
  const prevTenant = String(form.tenantId ?? 0);
  form.tenantId = 0;
  setStoredTenantId('0');
  form.username = account.username;
  form.password = account.password;
  if (prevTenant !== '0') {
    void loadCaptcha();
  }
  formRef.value?.clearValidate();
  void nextTick(() => {
    formRef.value?.clearValidate();
  });
}

function handleTenantChange(tenantId: number | string): void {
  setStoredTenantId(String(tenantId ?? 0));
  void loadCaptcha();
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value || submitting.value) {
    return;
  }
  // 同步抢占提交锁，避免表单 submit 事件与键盘回车产生并发重复登录竞态
  submitting.value = true;
  try {
    const valid = await formRef.value.validate().catch(() => false);
    if (!valid) {
      return;
    }
    setStoredTenantId(String(form.tenantId ?? 0));
    const res = await authStore.login({
      username: form.username.trim(),
      password: form.password,
      deviceType: 'WEB',
      tenantId: form.tenantId,
      ...(captcha.value?.enabled
        ? { captchaId: captcha.value.captchaId, captchaCode: form.captchaCode.trim() }
        : {}),
    });
    ElMessage.success(t('auth.loginSuccess', { name: res.subject.displayName || res.subject.username }));
    // 若携带未绑定社交账号的一次性临时票据，登录后立即自动调用 bind-ticket 完成一键绑定
    if (pendingSocialBindToken.value) {
      try {
        const bound = await pluginsApi.bindSocialTicket({
          tempBindToken: pendingSocialBindToken.value,
        });
        ElMessage.success(
          t('auth.socialBindAutoSuccess', {
            provider: bound.providerCode || pendingSocialProvider.value || 'SSO',
          }),
        );
      } catch {
        ElMessage.warning(t('auth.socialBindAutoFailed'));
      } finally {
        clearPendingSocialBind();
      }
    }
    const target = sanitizeRedirectPath(route.query.redirect);
    await router.replace(target);
  } catch {
    // 无论初始是否启用验证码，登录失败后均重新拉取目标租户最新验证码态（兼容热开启与切换租户场景）
    void loadCaptcha();
  } finally {
    submitting.value = false;
  }
}

// --- Public Social SSO Quick Login Dialog ---
const SOCIAL_PENDING_PROVIDER_KEY = 'bf_social_pending_provider';
const SOCIAL_PENDING_REDIRECT_KEY = 'bf_social_pending_redirect';
const SOCIAL_PENDING_PROVIDER_CTX_KEY = 'bf_social_pending_provider_ctx';

const socialDialogVisible = ref(false);
const socialLoading = ref(false);
const activeSocialProvider = ref<PublicSocialProvider | null>(null);
const socialAuthorizeUrl = ref('');
const socialState = ref('');
const socialAuthCode = ref('');
const socialUnboundMessage = ref('');

function clearPendingSocialContext(): void {
  sessionStorage.removeItem(SOCIAL_PENDING_PROVIDER_KEY);
  sessionStorage.removeItem(SOCIAL_PENDING_REDIRECT_KEY);
  try {
    localStorage.removeItem(SOCIAL_PENDING_PROVIDER_CTX_KEY);
  } catch {
    // Ignore storage restrictions in private browsing modes
  }
}

async function openSocialLogin(provider: PublicSocialProvider): Promise<void> {
  activeSocialProvider.value = provider;
  socialAuthCode.value = '';
  socialAuthorizeUrl.value = '';
  socialState.value = '';
  socialUnboundMessage.value = '';
  socialDialogVisible.value = true;
  const pendingRedirect =
    typeof route.query.redirect === 'string' ? route.query.redirect.trim() : '';
  sessionStorage.setItem(SOCIAL_PENDING_PROVIDER_KEY, provider.providerCode);
  if (pendingRedirect) {
    sessionStorage.setItem(SOCIAL_PENDING_REDIRECT_KEY, pendingRedirect);
  } else {
    sessionStorage.removeItem(SOCIAL_PENDING_REDIRECT_KEY);
  }
  try {
    localStorage.setItem(
      SOCIAL_PENDING_PROVIDER_CTX_KEY,
      JSON.stringify({
        provider: provider.providerCode,
        ...(pendingRedirect ? { redirect: pendingRedirect } : {}),
        ts: Date.now(),
      }),
    );
  } catch {
    // Ignore storage restrictions in private browsing modes
  }
  try {
    const res = await authApi.buildPublicSocialAuthorizeUrl({
      providerCode: provider.providerCode,
      redirectUri: `${window.location.origin}/auth/social/callback`,
    });
    socialAuthorizeUrl.value = res.authorizeUrl || res.url || '';
    socialState.value = res.state || '';
  } catch {
    socialAuthorizeUrl.value = '';
    socialState.value = '';
  }
}

async function handleSocialCodeSubmit(): Promise<void> {
  if (!activeSocialProvider.value || !socialAuthCode.value.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  socialLoading.value = true;
  socialUnboundMessage.value = '';
  try {
    setStoredTenantId(String(form.tenantId ?? 0));
    const res = await authApi.publicSocialLogin({
      providerCode: activeSocialProvider.value.providerCode,
      authCode: socialAuthCode.value.trim(),
      state: socialState.value || undefined,
      deviceType: 'WEB',
      tenantId: form.tenantId,
      redirectUri: `${window.location.origin}/auth/social/callback`,
    });
    if (res.status === 'AUTHENTICATED' && res.accessToken && res.subject) {
      clearPendingSocialContext();
      await authStore.applyExternalSession(res.accessToken, res.subject, res.expiresInSeconds);
      socialDialogVisible.value = false;
      ElMessage.success(
        t('auth.loginSuccess', { name: res.subject.displayName || res.subject.username }),
      );
      await router.replace(sanitizeRedirectPath(route.query.redirect));
    } else if (res.status === 'UNBOUND' && res.tempBindToken) {
      clearPendingSocialContext();
      pendingSocialBindToken.value = res.tempBindToken;
      pendingSocialProvider.value = res.providerCode || activeSocialProvider.value.displayName;
      pendingSocialNickname.value = res.externalNickname || '';
      socialDialogVisible.value = false;
      ElMessage.warning(
        t('auth.socialUnboundBindReady', {
          provider: activeSocialProvider.value.displayName,
        }),
      );
    } else {
      socialUnboundMessage.value = t('auth.socialUnboundHint', {
        provider: activeSocialProvider.value.displayName,
        openId: res.openId || '-',
      });
    }
  } finally {
    socialLoading.value = false;
  }
}
</script>

<template>
  <div
    class="min-h-screen flex flex-col relative overflow-hidden"
    style="background: var(--bf-bg-canvas); color: var(--bf-text-primary);"
  >
    <div
      class="pointer-events-none absolute -top-40 left-1/2 -translate-x-1/2 w-[900px] h-[420px] rounded-full blur-3xl opacity-30"
      style="background: radial-gradient(circle, var(--bf-accent) 0%, transparent 70%);"
    />

    <!-- Top utility bar -->
    <header class="relative z-10 h-14 px-5 sm:px-6 flex items-center justify-between max-w-6xl w-full mx-auto">
      <div class="flex items-center gap-2.5">
        <img
          src="/logo.png"
          :alt="BRAND_CONFIG.name"
          class="w-8 h-8 rounded-xl shadow-sm object-cover"
        />
        <div class="flex items-baseline gap-2">
          <div class="font-semibold text-sm tracking-tight">{{ BRAND_CONFIG.name }}</div>
          <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">
            v{{ BRAND_CONFIG.specVersion }}
          </div>
        </div>
      </div>

      <div class="flex items-center gap-1.5 sm:gap-2">
        <a
          v-if="BRAND_CONFIG.showCommunityLinks"
          :href="BRAND_CONFIG.githubUrl"
          target="_blank"
          rel="noopener noreferrer"
          class="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium border transition-colors hover:border-[var(--bf-accent)]"
          style="border-color: var(--bf-border-subtle); color: var(--bf-text-secondary); background: var(--bf-bg-surface);"
          :title="t('layout.githubRepo')"
        >
          <GithubIcon class="w-3.5 h-3.5 shrink-0" />
          <span class="hidden sm:inline">GitHub</span>
        </a>
        <a
          v-if="BRAND_CONFIG.showCommunityLinks"
          :href="BRAND_CONFIG.homepage"
          target="_blank"
          rel="noopener noreferrer"
          class="hidden sm:inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium border transition-colors hover:border-[var(--bf-accent)]"
          style="border-color: var(--bf-border-subtle); color: var(--bf-text-secondary); background: var(--bf-bg-surface);"
        >
          <span>{{ BRAND_CONFIG.homepage.replace(/^https?:\/\//, '') }}</span>
          <ExternalLink class="w-3.5 h-3.5" />
        </a>
        <el-button text circle :title="t('common.language')" @click="toggleLocale">
          <Languages class="w-4 h-4" />
        </el-button>
        <el-button
          text
          circle
          :title="appStore.darkMode ? t('common.lightMode') : t('common.darkMode')"
          @click="appStore.toggleDarkMode"
        >
          <Sun v-if="appStore.darkMode" class="w-4 h-4" />
          <Moon v-else class="w-4 h-4" />
        </el-button>
      </div>
    </header>

    <!-- Main two-column enterprise login workspace -->
    <main class="relative z-10 flex-1 flex items-center justify-center px-5 sm:px-6 py-4 sm:py-6">
      <div class="w-full max-w-5xl grid grid-cols-1 lg:grid-cols-12 gap-8 items-center">
        <!-- Left brand & capability showcase -->
        <section class="lg:col-span-6 space-y-5 hidden lg:block pr-4">
          <span
            class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-medium"
            style="background: var(--bf-accent-soft); color: var(--bf-accent);"
          >
            <Sparkles class="w-3.5 h-3.5" />
            {{ t('auth.workspaceBadge') }}
          </span>

          <div class="space-y-2.5">
            <h1 class="text-3xl font-bold tracking-tight leading-tight">
              {{ BRAND_CONFIG.name }}
            </h1>
            <p class="text-base font-medium" style="color: var(--bf-text-secondary);">
              {{ brandSubtitle }}
            </p>
            <p class="text-sm leading-relaxed" style="color: var(--bf-text-muted);">
              {{ t('auth.loginSubtitle') }}
            </p>
          </div>

          <div class="space-y-2.5 pt-1">
            <div
              v-for="item in securityHighlights"
              :key="item.text"
              class="flex items-center gap-3 px-4 py-3 rounded-xl border text-sm"
              style="background: var(--bf-bg-surface); border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);"
            >
              <div
                class="w-7 h-7 rounded-lg flex items-center justify-center shrink-0"
                style="background: var(--bf-accent-soft); color: var(--bf-accent);"
              >
                <component :is="item.icon" class="w-3.5 h-3.5" />
              </div>
              <span>{{ item.text }}</span>
            </div>
          </div>
        </section>

        <!-- Right authentication card -->
        <section class="lg:col-span-6 w-full max-w-md mx-auto lg:max-w-none">
          <div class="bf-card p-6 sm:p-7 shadow-sm space-y-4">
            <div class="space-y-1">
              <h2 class="text-xl font-bold tracking-tight">
                {{ t('auth.welcomeBack') }}
              </h2>
              <p class="text-xs leading-relaxed lg:hidden" style="color: var(--bf-text-secondary);">
                {{ brandSubtitle }}
              </p>
            </div>

            <el-alert
              v-if="pendingSocialBindToken"
              type="info"
              show-icon
              :title="t('auth.socialPendingBindBannerTitle')"
              :description="
                t('auth.socialPendingBindBannerDesc', {
                  provider: pendingSocialProvider || 'SSO',
                  nickname: pendingSocialNickname || '-',
                })
              "
              @close="clearPendingSocialBind"
            />

            <el-form
              ref="formRef"
              :model="form"
              :rules="rules"
              :validate-on-rule-change="false"
              label-position="top"
              class="bf-login-form"
              @submit.prevent="handleSubmit"
            >
              <!-- Public Multi-Tenant Selector -->
              <el-form-item v-if="tenantOptions.length > 0" :label="t('auth.tenantSelectLabel')">
                <el-select
                  v-model="form.tenantId"
                  size="large"
                  class="w-full"
                  filterable
                  @change="handleTenantChange"
                >
                  <template #prefix>
                    <Building class="w-4 h-4" style="color: var(--bf-text-muted);" />
                  </template>
                  <el-option
                    v-for="item in tenantOptions"
                    :key="item.id"
                    :label="`${item.tenantName} (${item.tenantCode})`"
                    :value="item.id"
                  />
                </el-select>
              </el-form-item>

              <el-form-item :label="t('auth.username')" prop="username">
                <el-input
                  v-model="form.username"
                  size="large"
                  :placeholder="t('auth.usernamePlaceholder')"
                  autocomplete="username"
                  clearable
                >
                  <template #prefix>
                    <UserCheck class="w-4 h-4" style="color: var(--bf-text-muted);" />
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item :label="t('auth.password')" prop="password">
                <el-input
                  v-model="form.password"
                  size="large"
                  type="password"
                  show-password
                  :placeholder="t('auth.passwordPlaceholder')"
                  autocomplete="current-password"
                >
                  <template #prefix>
                    <Lock class="w-4 h-4" style="color: var(--bf-text-muted);" />
                  </template>
                </el-input>
              </el-form-item>

              <el-form-item
                v-if="captcha?.enabled"
                :label="t('auth.captcha')"
                prop="captchaCode"
              >
                <div class="flex items-center gap-2.5 w-full">
                  <el-input
                    v-model="form.captchaCode"
                    size="large"
                    :placeholder="t('auth.captchaPlaceholder')"
                    autocomplete="off"
                  />
                  <img
                    v-if="captcha.imageBase64"
                    :src="captcha.imageBase64"
                    :alt="t('auth.captcha')"
                    :title="t('auth.captchaRefresh')"
                    class="h-[40px] w-[136px] rounded-lg border shrink-0 cursor-pointer"
                    style="border-color: var(--bf-border-subtle);"
                    @click="loadCaptcha"
                  />
                </div>
              </el-form-item>

              <el-button
                type="primary"
                native-type="submit"
                class="w-full mt-1"
                size="large"
                :loading="submitting"
              >
                <span class="inline-flex items-center gap-2 font-medium">
                  {{ submitting ? t('auth.signingIn') : t('auth.signIn') }}
                  <ArrowRight v-if="!submitting" class="w-4 h-4" />
                </span>
              </el-button>
            </el-form>

            <!-- Social SSO Quick Login Row with Brand Icons -->
            <div
              v-if="socialProviders.length > 0"
              class="pt-3.5 border-t space-y-2.5"
              style="border-color: var(--bf-border-subtle);"
            >
              <div class="text-xs font-medium text-center" style="color: var(--bf-text-muted);">
                {{ t('auth.socialLoginTitle') }}
              </div>
              <div class="grid grid-cols-2 gap-2">
                <button
                  v-for="provider in socialProviders"
                  :key="provider.providerCode"
                  type="button"
                  class="flex items-center justify-center gap-2 px-3 py-2 rounded-lg border text-xs font-medium transition-all cursor-pointer hover:border-[var(--bf-accent)] hover:bg-[var(--bf-bg-subtle)]"
                  style="border-color: var(--bf-border-subtle); background: var(--bf-bg-surface); color: var(--bf-text-primary);"
                  :title="provider.displayName"
                  @click="openSocialLogin(provider)"
                >
                  <SocialBrandIcon :provider="provider.providerCode" class="w-4 h-4 shrink-0" />
                  <span class="truncate">{{ shortSocialLabel(provider) }}</span>
                </button>
              </div>
            </div>

            <!-- Quick demo credential cards (strictly gated by VITE_DEMO_MODE) -->
            <div
              v-if="demoModeEnabled"
              class="pt-3.5 border-t space-y-2"
              style="border-color: var(--bf-border-subtle);"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-1.5 text-xs font-semibold" style="color: var(--bf-text-primary);">
                  <KeyRound class="w-3.5 h-3.5" style="color: var(--bf-accent);" />
                  <span>{{ t('auth.demoAccountsTitle') }}</span>
                </div>
                <span class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ t('auth.demoAccountsShortHint') }}
                </span>
              </div>

              <div class="grid grid-cols-1 sm:grid-cols-3 gap-2">
                <button
                  v-for="acc in demoAccounts"
                  :key="acc.username"
                  type="button"
                  class="text-left px-3 py-2 rounded-xl border transition-all cursor-pointer space-y-1 hover:border-[var(--bf-accent)]"
                  :style="
                    form.username === acc.username
                      ? 'border-color: var(--bf-accent); background: var(--bf-accent-soft);'
                      : 'border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);'
                  "
                  @click="applyDemoAccount(acc)"
                >
                  <div class="flex items-center justify-between gap-1">
                    <span class="text-xs font-semibold truncate" style="color: var(--bf-text-primary);">
                      {{ t(acc.roleLabelKey) }}
                    </span>
                  </div>
                  <div class="font-mono text-[11px] truncate" style="color: var(--bf-accent);">
                    {{ acc.username }}
                  </div>
                  <div class="text-[10px] truncate" style="color: var(--bf-text-muted);">
                    {{ t(acc.scopeLabelKey) }}
                  </div>
                </button>
              </div>
            </div>
          </div>
        </section>
      </div>
    </main>

    <!-- Social SSO OAuth Code Login Modal -->
    <el-dialog
      v-model="socialDialogVisible"
      :title="activeSocialProvider ? `${t('auth.socialLoginTitle')} · ${activeSocialProvider.displayName}` : t('auth.socialLoginTitle')"
      width="460px"
      destroy-on-close
    >
      <div class="space-y-4">
        <div v-if="socialAuthorizeUrl" class="space-y-1.5">
          <div class="text-xs font-medium" style="color: var(--bf-text-secondary);">
            {{ t('auth.socialAuthorizeUrlLabel') }}
          </div>
          <a
            :href="socialAuthorizeUrl"
            class="inline-flex items-center gap-1.5 text-xs break-all hover:underline"
            style="color: var(--bf-accent);"
          >
            {{ socialAuthorizeUrl }}
            <ExternalLink class="w-3.5 h-3.5 shrink-0" />
          </a>
        </div>

        <el-form label-position="top">
          <el-form-item :label="t('auth.socialAuthCodeLabel')" required>
            <el-input
              v-model="socialAuthCode"
              :placeholder="t('auth.socialAuthCodePlaceholder')"
              @keyup.enter="handleSocialCodeSubmit"
            />
          </el-form-item>
        </el-form>

        <el-alert
          v-if="socialUnboundMessage"
          :title="socialUnboundMessage"
          type="warning"
          show-icon
          :closable="false"
        />
      </div>
      <template #footer>
        <el-button @click="socialDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="socialLoading" @click="handleSocialCodeSubmit">
          {{ t('auth.signIn') }}
        </el-button>
      </template>
    </el-dialog>

    <footer class="relative z-10 py-3 px-6 text-center text-xs" style="color: var(--bf-text-muted);">
      {{ BRAND_CONFIG.copyright }}
    </footer>
  </div>
</template>

<style scoped>
.bf-login-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.bf-login-form :deep(.el-form-item__label) {
  margin-bottom: 5px;
  font-size: 12px;
  font-weight: 500;
}
</style>
