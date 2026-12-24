import { createContext, use, type ReactNode } from 'react'

export interface UiSettings {
  locale: string
  zone: string
  user: string
}

export const UiContext = createContext<UiSettings>({ locale: 'en-US', zone: 'UTC', user: 'nobody' })

export function useSettings() {
  return use(UiContext)
}

export function ForUser({ user, children }: { user: string; children: ReactNode }) {
  const settings = useSettings()
  return <UiContext value={{ ...settings, user }}>{children}</UiContext>
}
