import { Tooltip } from 'antd'
import { useSettings } from './settings'

const DAY: Intl.DateTimeFormatOptions = { day: 'numeric', month: 'short', year: 'numeric' }
const SHORT: Intl.DateTimeFormatOptions = { ...DAY, hour: '2-digit', minute: '2-digit', timeZoneName: 'short' }
const EXACT: Intl.DateTimeFormatOptions = { ...SHORT, weekday: 'long', month: 'long', second: '2-digit', fractionalSecondDigits: 3, timeZoneName: 'longOffset' }
const ONLY_A_DAY = /^\d{4}-\d{2}-\d{2}$/

export function When({ at, plain = false }: { at: string; plain?: boolean }) {
  const { locale, zone } = useSettings()
  const time = new Date(at)
  if (Number.isNaN(time.getTime())) return <span>{at}</span>
  const show = (options: Intl.DateTimeFormatOptions, timeZone = zone) => new Intl.DateTimeFormat(locale, { ...options, timeZone }).format(time)
  const isDay = ONLY_A_DAY.test(at)
  const exact = `${show(EXACT)}, ${zone}`
  if (isDay || plain) {
    return (
      <time className="cb-figures" dateTime={at} title={isDay ? undefined : exact}>
        {isDay ? show(DAY, 'UTC') : show(SHORT)}
      </time>
    )
  }
  return (
    <Tooltip title={exact} trigger={['hover', 'focus']}>
      <time className="cb-figures cb-when" dateTime={at} tabIndex={0}>
        {show(SHORT)}
      </time>
    </Tooltip>
  )
}
