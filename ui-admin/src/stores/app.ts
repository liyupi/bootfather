import { defineStore } from 'pinia';
import { ref, watch } from 'vue';
import { i18n, type SupportedLocale } from '@/i18n';
import { syncDocumentTitle } from '@/router';

export type AccentThemeKey = 'blue' | 'indigo' | 'emerald' | 'violet';

export interface AccentThemePreset {
  key: AccentThemeKey;
  light: string;
  dark: string;
  softLight: string;
  softDark: string;
  light3: string;
  dark2: string;
}

export const ACCENT_PRESETS: readonly AccentThemePreset[] = [
  {
    key: 'blue',
    light: '#2563eb',
    dark: '#3b82f6',
    softLight: 'rgba(37, 99, 235, 0.09)',
    softDark: 'rgba(59, 130, 246, 0.16)',
    light3: '#60a5fa',
    dark2: '#1d4ed8',
  },
  {
    key: 'indigo',
    light: '#4f46e5',
    dark: '#6366f1',
    softLight: 'rgba(79, 70, 229, 0.09)',
    softDark: 'rgba(99, 102, 241, 0.16)',
    light3: '#818cf8',
    dark2: '#4338ca',
  },
  {
    key: 'emerald',
    light: '#059669',
    dark: '#10b981',
    softLight: 'rgba(5, 150, 105, 0.09)',
    softDark: 'rgba(16, 185, 129, 0.16)',
    light3: '#34d399',
    dark2: '#047857',
  },
  {
    key: 'violet',
    light: '#7c3aed',
    dark: '#8b5cf6',
    softLight: 'rgba(124, 58, 237, 0.09)',
    softDark: 'rgba(139, 92, 246, 0.16)',
    light3: '#a78bfa',
    dark2: '#6d28d9',
  },
] as const;

const ACCENT_STORAGE_KEY = 'bf_accent_theme';

function loadSavedAccent(): AccentThemeKey {
  const raw = localStorage.getItem(ACCENT_STORAGE_KEY);
  if (raw === 'blue' || raw === 'indigo' || raw === 'emerald' || raw === 'violet') {
    return raw;
  }
  return 'blue';
}

/**
 * 全局应用偏好状态（暗黑模式、主题强调色预设、国际化语言）。
 */
export const useAppStore = defineStore('app', () => {
  const darkMode = ref<boolean>(localStorage.getItem('bf_theme') === 'dark');
  const accentTheme = ref<AccentThemeKey>(loadSavedAccent());
  const locale = ref<SupportedLocale>(
    (localStorage.getItem('bf_locale') as SupportedLocale) || 'zh-CN',
  );

  function applyThemeVars(): void {
    const isDark = darkMode.value;
    document.documentElement.classList.toggle('dark', isDark);
    localStorage.setItem('bf_theme', isDark ? 'dark' : 'light');

    const preset = ACCENT_PRESETS.find((p) => p.key === accentTheme.value) ?? ACCENT_PRESETS[0];
    const primary = isDark ? preset.dark : preset.light;
    const soft = isDark ? preset.softDark : preset.softLight;
    const mixSurface = isDark ? '#0f172a' : '#ffffff';
    const rootStyle = document.documentElement.style;
    rootStyle.setProperty('--bf-accent', primary);
    rootStyle.setProperty('--bf-accent-soft', soft);
    rootStyle.setProperty('--el-color-primary', primary);
    rootStyle.setProperty('--el-color-primary-light-3', isDark ? `color-mix(in srgb, ${primary} 70%, ${mixSurface})` : preset.light3);
    rootStyle.setProperty('--el-color-primary-light-5', `color-mix(in srgb, ${primary} 50%, ${mixSurface})`);
    rootStyle.setProperty('--el-color-primary-light-7', `color-mix(in srgb, ${primary} 30%, ${mixSurface})`);
    rootStyle.setProperty('--el-color-primary-light-8', `color-mix(in srgb, ${primary} 20%, ${mixSurface})`);
    rootStyle.setProperty('--el-color-primary-light-9', `color-mix(in srgb, ${primary} ${isDark ? 14 : 10}%, ${mixSurface})`);
    rootStyle.setProperty('--el-color-primary-dark-2', isDark ? `color-mix(in srgb, ${primary} 82%, #ffffff)` : preset.dark2);
    localStorage.setItem(ACCENT_STORAGE_KEY, preset.key);
  }

  function toggleDarkMode(): void {
    darkMode.value = !darkMode.value;
  }

  function setDarkMode(next: boolean): void {
    darkMode.value = next;
  }

  function setAccentTheme(next: AccentThemeKey): void {
    accentTheme.value = next;
  }

  function setLocale(next: SupportedLocale): void {
    locale.value = next;
    i18n.global.locale.value = next;
    localStorage.setItem('bf_locale', next);
    syncDocumentTitle();
  }

  watch([darkMode, accentTheme], applyThemeVars, { immediate: true });

  return {
    darkMode,
    accentTheme,
    locale,
    toggleDarkMode,
    setDarkMode,
    setAccentTheme,
    setLocale,
  };
});
