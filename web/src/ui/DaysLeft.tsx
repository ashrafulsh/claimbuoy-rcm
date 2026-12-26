import { useSettings } from './settings'
import { StatusTag, type StateMap } from './StatusTag'
import { When } from './When'

const DAY_MILLIS = 86_400_000
const NEAR = 30

export type DayState = 'OPEN' | 'MET' | 'MISSED' | 'CANCELLED'

const counted = (days: number, what: string) => `${String(days)} ${days === 1 ? 'day' : 'days'} ${what}`

function shown(state: DayState, days: number): StateMap[string] {
  if (state === 'MET') return { word: 'in time', tone: 'good' }
  if (state === 'CANCELLED') return { word: 'counts no more', tone: 'quiet' }
  if (days < 0) return { word: counted(-days, 'late'), tone: 'late' }
  if (state === 'MISSED') return { word: 'missed', tone: 'late' }
  if (days === 0) return { word: 'last day today', tone: 'late' }
  return { word: counted(days, 'left'), tone: days <= NEAR ? 'late' : 'waiting' }
}

export function DaysLeft({ due, state, dated = false }: { due: string; state: DayState; dated?: boolean }) {
  const { zone } = useSettings()
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: zone }).format(new Date())
  const days = Math.round((Date.parse(due) - Date.parse(today)) / DAY_MILLIS)
  const tag = <StatusTag state={state} states={{ [state]: shown(state, days) }} />
  return dated ? (
    <span className="cb-days">
      <When at={due} /> {tag}
    </span>
  ) : (
    tag
  )
}
