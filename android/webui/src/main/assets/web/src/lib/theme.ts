import { theme as antdTheme, type ThemeConfig } from 'antd'
import type { PluginTheme } from '@ble-peripheral/plugin-core'

const THEME_STORAGE_KEY = 'ble-peripheral.webui.theme'
const THEME_COOKIE_KEY = 'ble_peripheral_theme'
const BACKGROUND = { light: '#faf7f7', dark: '#151112' }

export function readThemeMode(): PluginTheme {
  const cookieValue = document.cookie
    .split(';')
    .map((part) => part.trim())
    .find((part) => part.startsWith(`${THEME_COOKIE_KEY}=`))
    ?.slice(THEME_COOKIE_KEY.length + 1)
  if (cookieValue === 'light' || cookieValue === 'dark') return cookieValue

  try {
    return localStorage.getItem(THEME_STORAGE_KEY) === 'dark' ? 'dark' : 'light'
  } catch {
    return 'light'
  }
}

export function applyThemeMode(mode: PluginTheme): void {
  document.documentElement.dataset.theme = mode
  document.documentElement.style.colorScheme = mode
  document
    .querySelector('meta[name="theme-color"]')
    ?.setAttribute('content', BACKGROUND[mode])
}

export function persistThemeMode(mode: PluginTheme): void {
  document.cookie = `${THEME_COOKIE_KEY}=${mode}; Path=/; Max-Age=31536000; SameSite=Lax`
  try {
    localStorage.setItem(THEME_STORAGE_KEY, mode)
  } catch {
    // Theme switching still works when browser storage is unavailable.
  }
}

export function createAppTheme(mode: PluginTheme): ThemeConfig {
  const palette =
    mode === 'dark'
      ? {
          colorPrimary: '#ff959b',
          colorInfo: '#86c8ff',
          colorSuccess: '#64d69a',
          colorWarning: '#f6bd60',
          colorError: '#ff7a7a',
          colorBgContainer: '#21191b',
          colorBgElevated: '#2b2022',
          colorBorder: '#49363a',
          colorBorderSecondary: '#38292b',
          colorText: '#f6eeee',
          colorTextSecondary: '#c4b1b4',
        }
      : {
          colorPrimary: '#ed000c',
          colorInfo: '#305f92',
          colorSuccess: '#1f8957',
          colorWarning: '#955d0a',
          colorError: '#bd2732',
          colorBgContainer: '#ffffff',
          colorBgElevated: '#ffffff',
          colorBorder: '#e3d2d4',
          colorBorderSecondary: '#eadcdd',
          colorText: '#241a1b',
          colorTextSecondary: '#6e5e60',
        }

  return {
    algorithm: mode === 'dark' ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
    token: {
      ...palette,
      colorBgBase: BACKGROUND[mode],
      borderRadius: 12,
      borderRadiusLG: 16,
      fontSize: 12,
      fontSizeSM: 11,
      fontSizeHeading1: 18,
      fontSizeHeading2: 16,
      fontSizeHeading3: 15,
      fontSizeHeading4: 14,
      fontSizeHeading5: 13,
      controlHeight: 32,
      controlHeightSM: 26,
      fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif',
    },
    components: {
      Layout: {
        headerBg: 'transparent',
        bodyBg: 'transparent',
        footerBg: 'transparent',
      },
      Card: {
        headerBg: 'transparent',
      },
      Button: {
        fontWeight: 600,
      },
    },
  }
}
