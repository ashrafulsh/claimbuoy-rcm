import { DaysLeft, type DayState } from './DaysLeft'
import { When } from './When'

const STATIONS = ['scrubbed', 'sent', 'accepted', 'answered', 'posted'] as const

interface Standing {
  reached: number
  stopped?: true
  word?: string
}

const STANDINGS: Record<string, Standing> = {
  DRAFT: { reached: 0 },
  SCRUB_FAILED: { reached: 0, stopped: true },
  READY: { reached: 1 },
  QUEUED: { reached: 1 },
  SUBMITTED: { reached: 2 },
  ACCEPTED_BY_CLEARINGHOUSE: { reached: 3 },
  ACCEPTED_BY_PAYER: { reached: 3 },
  REJECTED: { reached: 2, stopped: true },
  ADJUDICATED_PAID: { reached: 4 },
  ADJUDICATED_PARTIAL: { reached: 4 },
  ADJUDICATED_DENIED: { reached: 3, stopped: true, word: 'denied' },
  CLOSED: { reached: 5 },
}

const STILL_COUNTS: DayState[] = ['OPEN', 'MISSED']

export interface Passage {
  state: string
  due?: string | undefined
  deadline?: DayState | undefined
}

function look(place: number, { reached, stopped }: Standing) {
  if (stopped && place === reached) return 'stopped'
  if (place >= reached) return 'ahead'
  return place === reached - 1 && !stopped ? 'here' : 'done'
}

function said(state: string, { reached, stopped }: Standing) {
  if (state === 'VOIDED') return 'Taken back'
  const next = STATIONS[reached]
  if (stopped && next) return `Stopped before ${next}`
  const last = STATIONS[reached - 1]
  return last ? `At ${last}, station ${String(reached)} of ${String(STATIONS.length)}` : `Before ${STATIONS[0]}`
}

export function ClaimPassage({ state, due, deadline, times }: Passage & { times?: Partial<Record<(typeof STATIONS)[number], string>> }) {
  const standing = STANDINGS[state] ?? { reached: 0 }
  const days = due && deadline && STILL_COUNTS.includes(deadline) ? <DaysLeft due={due} state={deadline} dated={times !== undefined} /> : null
  if (!times) {
    return (
      <span className="cb-passage">
        <span role="img" aria-label={said(state, standing)} title={said(state, standing)} className="cb-stations">
          {STATIONS.map((name, place) => (
            <span key={name} className={`cb-station cb-station-${look(place, standing)}`} />
          ))}
        </span>
        {days}
      </span>
    )
  }
  return (
    <div className="cb-passage cb-passage-large">
      <ol aria-label={said(state, standing)} className="cb-stations">
        {STATIONS.map((name, place) => {
          const seen = look(place, standing)
          const at = times[name]
          return (
            <li key={name} aria-current={seen === 'here' ? 'step' : undefined} className={`cb-station cb-station-${seen}`}>
              <span className="cb-station-name">
                {seen === 'stopped' ? (standing.word ?? `not ${name}`) : name}
              </span>
              {at && place < standing.reached ? <When at={at} plain /> : null}
            </li>
          )
        })}
      </ol>
      {days}
    </div>
  )
}

export const stationTimes = (events: { at: string; to?: string }[]) => {
  const times: Partial<Record<(typeof STATIONS)[number], string>> = {}
  for (const { at, to } of events) {
    const { reached = 0, stopped } = (to && STANDINGS[to]) || {}
    const name = STATIONS[reached - 1]
    if (name && !stopped) times[name] ??= at
  }
  return times
}
