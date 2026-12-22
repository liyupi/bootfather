import { http } from '@/utils/http';
import type {
  AuthSubject,
  CaptchaChallenge,
  OnlineSessionSummary,
  PermissionNode,
  SignInCommand,
  SignInResult,
} from '@/types/iam';
import type { PublicTenantOption } from '@/types/infra';
import type {
  PublicSocialLoginRequest,
  PublicSocialProvider,
  SocialAuthorizeUrlResult,
  SocialLoginView,
} from '@/types/plugins';

/**
 * 认证与会话管理接口封装（对应 `/api/v1/auth/*` 与当前用户动态菜单）。
 */
export const authApi = {
  getCaptcha(tenantId?: number | string): Promise<CaptchaChallenge> {
    return http.get<CaptchaChallenge>('/auth/captcha', {
      params: tenantId !== undefined ? { tenantId } : undefined,
      headers: { 'X-Silent-Error': '1' },
    });
  },

  login(command: SignInCommand): Promise<SignInResult> {
    return http.post<SignInResult>('/auth/login', {
      username: command.username,
      password: command.password,
      deviceType: command.deviceType || 'WEB',
      ...(command.tenantId !== undefined ? { tenantId: command.tenantId } : {}),
      ...(command.captchaId ? { captchaId: command.captchaId, captchaCode: command.captchaCode } : {}),
    });
  },

  changePassword(payload: { currentPassword: string; newPassword: string }): Promise<void> {
    return http.put<void>('/auth/password', payload);
  },

  updateProfile(payload: { displayName: string; email?: string }): Promise<AuthSubject> {
    return http.put<AuthSubject>('/auth/profile', payload);
  },

  logout(): Promise<void> {
    return http.post<void>('/auth/logout', undefined, {
      headers: { 'X-Silent-Error': '1' },
      _skipAuthRefresh: true,
    });
  },

  refresh(silent = true): Promise<SignInResult> {
    return http.post<SignInResult>('/auth/refresh', undefined, {
      ...(silent ? { headers: { 'X-Silent-Error': '1' } } : {}),
      _skipAuthRefresh: true,
    });
  },

  me(silent = false, options?: { skipUnauthorizedRedirect?: boolean }): Promise<AuthSubject> {
    if (!silent && !options?.skipUnauthorizedRedirect) {
      return http.get<AuthSubject>('/auth/me');
    }
    return http.get<AuthSubject>('/auth/me', {
      ...(silent ? { headers: { 'X-Silent-Error': '1' } } : {}),
      ...(options?.skipUnauthorizedRedirect ? { _skipUnauthorizedRedirect: true } : {}),
    });
  },

  myRoutes(silent = false): Promise<PermissionNode[]> {
    return http.get<PermissionNode[]>(
      '/system/permissions/my-routes',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  listSessions(): Promise<OnlineSessionSummary[]> {
    return http.get<OnlineSessionSummary[]>('/auth/sessions');
  },

  kickSession(userId: number): Promise<void> {
    return http.post<void>(`/auth/sessions/${userId}/kick`);
  },

  listPublicTenants(): Promise<PublicTenantOption[]> {
    return http.get<PublicTenantOption[]>('/public/tenants/options', {
      headers: { 'X-Silent-Error': '1' },
    });
  },

  listPublicSocialProviders(): Promise<PublicSocialProvider[]> {
    return http.get<PublicSocialProvider[]>('/public/social/providers', {
      headers: { 'X-Silent-Error': '1' },
    });
  },

  buildPublicSocialAuthorizeUrl(payload: {
    providerCode: string;
    redirectUri: string;
    state?: string;
  }): Promise<SocialAuthorizeUrlResult> {
    return http.post<SocialAuthorizeUrlResult>('/public/social/authorize-url', payload);
  },

  publicSocialLogin(payload: PublicSocialLoginRequest): Promise<SocialLoginView> {
    return http.post<SocialLoginView>('/public/social/login', payload);
  },
};
