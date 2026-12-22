import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { authApi } from '@/api/auth';
import type { AuthSubject, PermissionNode, SignInCommand, SignInResult } from '@/types/iam';
import { getStoredTenantId, getStoredToken, setStoredTenantId, setStoredToken, setTokenExpiry } from '@/utils/http';
import { useDictStore } from '@/stores/dict';

function isMaskedValue(val?: string | null): boolean {
  return Boolean(val && val.includes('*'));
}

/**
 * 匹配 Sa-Token 风格的精确或后缀通配权限码（如 `*`、`iam:*`、`iam:user:*`）。
 */
function matchesPermission(owned: string, required: string): boolean {
  if (owned === '*' || owned === required) {
    return true;
  }
  if (owned.endsWith(':*')) {
    return required.startsWith(owned.slice(0, -1));
  }
  return false;
}

/**
 * 全局认证与 RBAC 权限状态管理。
 *
 * 负责维护 Sa-Token 访问令牌、认证主体快照、动态菜单树以及细粒度按钮权限判定。
 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(getStoredToken());
  const subject = ref<AuthSubject | null>(null);
  const menuTree = ref<PermissionNode[]>([]);
  const hydrated = ref<boolean>(false);
  const loading = ref<boolean>(false);
  const profileEmail = ref<string>('');

  function emailCacheKey(s: AuthSubject | null): string | null {
    if (!s) return null;
    return `bf_profile_email_${s.tenantId ?? 0}_${s.userId}`;
  }

  function setProfileEmail(email: string): void {
    const cleaned = email.trim();
    // 禁止将脱敏值（含 *）缓存或回写个人邮箱，防止污染数据库真实邮箱
    if (isMaskedValue(cleaned)) {
      return;
    }
    profileEmail.value = cleaned;
    const key = emailCacheKey(subject.value);
    if (key) {
      if (cleaned) {
        sessionStorage.setItem(key, cleaned);
      } else {
        sessionStorage.removeItem(key);
      }
    }
  }

  function syncEmailFromSubject(sub: AuthSubject | null): void {
    if (!sub?.email) return;
    const raw = sub.email.trim();
    if (raw && !isMaskedValue(raw)) {
      setProfileEmail(raw);
    }
  }

  /**
   * 从 `/api/v1/auth/me` 主体快照安全读取当前用户的未脱敏邮箱（不再请求 `/system/users` 避免回填脱敏掩码）。
   */
  async function resolveCurrentUserEmail(): Promise<string> {
    const sub = subject.value;
    if (!sub) return '';
    if (sub.email && !isMaskedValue(sub.email)) {
      setProfileEmail(sub.email);
      return sub.email.trim();
    }
    if (profileEmail.value && !isMaskedValue(profileEmail.value)) {
      return profileEmail.value;
    }
    const key = emailCacheKey(sub);
    if (key) {
      const cached = sessionStorage.getItem(key);
      if (cached && !isMaskedValue(cached)) {
        profileEmail.value = cached;
        return cached;
      }
      if (cached && isMaskedValue(cached)) {
        sessionStorage.removeItem(key);
      }
    }
    // 尝试静默刷新一次 /auth/me 以获取最新未脱敏个人邮箱
    try {
      const fresh = await authApi.me(true);
      if (fresh) {
        subject.value = fresh;
        if (fresh.email && !isMaskedValue(fresh.email)) {
          setProfileEmail(fresh.email);
          return fresh.email.trim();
        }
      }
    } catch {
      // 网络或权限异常时降级为空，由表单提交逻辑省略未改动的 email 字段
    }
    return '';
  }

  // 合并并发 hydrate / refresh 请求，避免路由守卫与页面挂载同时重复拉取或续期风暴
  let inflightHydrate: Promise<boolean> | null = null;
  let inflightRefresh: Promise<string | null> | null = null;

  const isAuthenticated = computed(() => Boolean(token.value?.trim()));
  const roles = computed(() => subject.value?.roles ?? []);
  const permissions = computed(() => subject.value?.permissions ?? []);
  const isPlatformSuperAdmin = computed(
    () => String(subject.value?.tenantId ?? '') === '0' && roles.value.includes('SUPER_ADMIN'),
  );

  /**
   * 同步本地存储的当前工作租户：
   * - 显式登录（`forceReset = true`）时始终切回登录主体的归属租户；
   * - 刷新水合或静默续期时，平台超级管理员（tenantId=0 + SUPER_ADMIN）允许保留其在顶栏切换后的目标巡检租户。
   */
  function syncStoredTenant(sub: AuthSubject, forceReset = false): void {
    const isSuper = String(sub.tenantId ?? '') === '0' && (sub.roles ?? []).includes('SUPER_ADMIN');
    if (forceReset || !isSuper || !getStoredTenantId().trim()) {
      setStoredTenantId(String(sub.tenantId ?? 0));
    }
  }

  function clearSession(): void {
    setStoredToken(null);
    token.value = null;
    subject.value = null;
    menuTree.value = [];
    profileEmail.value = '';
    hydrated.value = false;
    useDictStore().invalidate();
  }

  /**
   * 写入外部认证方式（如社交 SSO 免密登录）签发的会话令牌与主体快照并加载动态菜单。
   */
  async function applyExternalSession(
    accessToken: string,
    authSubject: AuthSubject,
    expiresInSeconds?: number | null,
  ): Promise<void> {
    setStoredToken(accessToken);
    setTokenExpiry(expiresInSeconds);
    token.value = accessToken;
    profileEmail.value = '';
    useDictStore().invalidate();
    subject.value = authSubject;
    syncEmailFromSubject(authSubject);
    setStoredTenantId(String(authSubject.tenantId ?? 0));
    try {
      menuTree.value = await authApi.myRoutes(true);
    } catch {
      menuTree.value = [];
    }
    hydrated.value = true;
  }

  /**
   * 单飞续期当前 Sa-Token 会话并同步刷新主体权限快照（供 HTTP 拦截器无感续期或主动调用）。
   */
  async function refreshSession(): Promise<string | null> {
    const activeToken = getStoredToken();
    if (!activeToken) {
      return null;
    }
    if (inflightRefresh) {
      return inflightRefresh;
    }
    const task = (async (): Promise<string | null> => {
      try {
        const res = await authApi.refresh(true);
        if (!res?.accessToken) {
          return null;
        }
        setStoredToken(res.accessToken);
        setTokenExpiry(res.expiresInSeconds);
        token.value = res.accessToken;
        if (res.subject) {
          subject.value = res.subject;
          syncEmailFromSubject(res.subject);
          syncStoredTenant(res.subject, false);
        }
        return res.accessToken;
      } catch {
        return null;
      } finally {
        inflightRefresh = null;
      }
    })();
    inflightRefresh = task;
    return task;
  }

  /**
   * 账号密码登录，签发会话并立即加载当前用户授权菜单树。
   */
  async function login(command: SignInCommand): Promise<SignInResult> {
    loading.value = true;
    try {
      const result = await authApi.login({
        ...command,
        deviceType: command.deviceType || 'WEB',
      });
      setStoredToken(result.accessToken);
      setTokenExpiry(result.expiresInSeconds);
      token.value = result.accessToken;
      profileEmail.value = '';
      useDictStore().invalidate();
      subject.value = result.subject;
      syncEmailFromSubject(result.subject);
      setStoredTenantId(String(result.subject.tenantId ?? 0));

      try {
        menuTree.value = await authApi.myRoutes(true);
      } catch {
        menuTree.value = [];
      }
      hydrated.value = true;
      return result;
    } finally {
      loading.value = false;
    }
  }

  /**
   * 从后端同步当前登录主体与动态菜单树（刷新页面或权限变更后调用）。
   *
   * @param force 为 true 时忽略本地已水合缓存，强制重新拉取最新权限
   * @returns 会话有效返回 true；令牌缺失或已失效返回 false 并清空本地态
   */
  async function hydrate(force = false): Promise<boolean> {
    const activeToken = getStoredToken();
    if (!activeToken) {
      if (token.value || subject.value || hydrated.value) {
        clearSession();
      }
      return false;
    }
    token.value = activeToken;

    if (hydrated.value && !force && subject.value) {
      return true;
    }

    if (inflightHydrate && !force) {
      return inflightHydrate;
    }

    const task = (async (): Promise<boolean> => {
      try {
        // 先校验当前会话主体，避免令牌失效时并发请求 my-routes 产生多余 401 噪音
        const me = await authApi.me(true, { skipUnauthorizedRedirect: true });
        const routes = await authApi.myRoutes(true);
        subject.value = me;
        syncEmailFromSubject(me);
        menuTree.value = routes;
        syncStoredTenant(me, false);
        hydrated.value = true;
        return true;
      } catch {
        // 若平台超管此前切入的子租户已被停用或过期，回退到平台租户 0 重试一次，避免误踢登出
        const currentTenant = getStoredTenantId().trim();
        if (currentTenant && currentTenant !== '0') {
          setStoredTenantId('0');
          try {
            const me = await authApi.me(true, { skipUnauthorizedRedirect: true });
            const routes = await authApi.myRoutes(true);
            subject.value = me;
            syncEmailFromSubject(me);
            menuTree.value = routes;
            syncStoredTenant(me, true);
            hydrated.value = true;
            return true;
          } catch {
            // 回退租户 0 仍失败则确认会话失效
          }
        }
        clearSession();
        return false;
      } finally {
        inflightHydrate = null;
      }
    })();

    inflightHydrate = task;
    return task;
  }

  /**
   * 退出当前会话并通知后端注销 Sa-Token，随后清空本地认证快照。
   */
  async function logout(): Promise<void> {
    if (token.value) {
      try {
        await authApi.logout();
      } catch {
        // 即使服务端令牌已过期或被踢出，仍保证本地状态干净重置
      }
    }
    clearSession();
  }

  /**
   * 判定当前主体是否具备指定权限码（传入数组时任一命中即放行）。
   */
  function hasPermission(code: string | string[]): boolean {
    if (!subject.value) {
      return false;
    }
    const requiredList = (Array.isArray(code) ? code : [code]).filter(Boolean);
    if (requiredList.length === 0) {
      return true;
    }
    if (
      String(subject.value.tenantId ?? '') === '0' &&
      subject.value.roles.includes('SUPER_ADMIN') &&
      subject.value.permissions.length === 0
    ) {
      return true;
    }
    return requiredList.some((required) =>
      subject.value!.permissions.some((owned) => matchesPermission(owned, required)),
    );
  }

  function hasRole(roleCode: string | string[]): boolean {
    if (!subject.value) {
      return false;
    }
    const candidates = Array.isArray(roleCode) ? roleCode : [roleCode];
    return candidates.some((role) => subject.value!.roles.includes(role));
  }

  return {
    token,
    subject,
    menuTree,
    hydrated,
    loading,
    profileEmail,
    isAuthenticated,
    isPlatformSuperAdmin,
    roles,
    permissions,
    login,
    applyExternalSession,
    refreshSession,
    hydrate,
    logout,
    clearSession,
    setProfileEmail,
    resolveCurrentUserEmail,
    hasPermission,
    hasRole,
  };
});
