import { useSettings } from './settings'

export function useMonth() {
  const { locale } = useSettings()
  return (day: string) => new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(day))
}
