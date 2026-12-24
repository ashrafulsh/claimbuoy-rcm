import 'antd/dist/reset.css'
import './fonts.css'
import './ui.css'
import { App, ConfigProvider } from 'antd'
import { useMemo, useSyncExternalStore, type ReactNode } from 'react'
import { UiContext, type UiSettings } from './settings'
import { antTheme, themeVariables } from './theme'

function browserSettings(): UiSettings {
  const { locale, timeZone } = Intl.DateTimeFormat().resolvedOptions()
  return { locale, zone: timeZone, user: 'nobody' }
}

const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)')

function watchMotion(tell: () => void) {
  const wish = reducedMotion()
  wish.addEventListener('change', tell)
  return () => {
    wish.removeEventListener('change', tell)
  }
}

export function UiProvider({ children, ...given }: Partial<UiSettings> & { children: ReactNode }) {
  const still = useSyncExternalStore(watchMotion, () => reducedMotion().matches)
  const theme = useMemo(() => antTheme(!still), [still])
  return (
    <UiContext value={{ ...browserSettings(), ...given }}>
      <style href="claimbuoy-theme" precedence="theme">
        {themeVariables}
      </style>
      <ConfigProvider theme={theme} wave={{ disabled: true }}>
        <App>{children}</App>
      </ConfigProvider>
    </UiContext>
  )
}
