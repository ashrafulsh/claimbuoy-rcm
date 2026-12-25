import { Link } from 'react-router'
import type { PayerRule } from '../../target/generated/billing'
import { StatusTag, When, type StateMap } from '../ui'
import { filingLimit, isRule, phaseOf, timelineOf, type Gap } from './rules'

const PHASES: StateMap = {
  past: { word: 'ended', tone: 'quiet' },
  now: { word: 'in force', tone: 'good' },
  later: { word: 'to come', tone: 'waiting' },
}
const GAP: StateMap = { gap: { word: 'no rule', tone: 'attention' } }

function Days({ part: { firstDay, lastDay } }: { part: PayerRule | Gap }) {
  return (
    <span className="cb-rule-days">
      <When at={firstDay} /> {lastDay ? <>to <When at={lastDay} /></> : 'on'}
    </span>
  )
}

export function RuleTimeline({ payer, rules, today }: { payer: string; rules: PayerRule[]; today: string }) {
  return (
    <ol className="cb-rules" aria-label="Rules over time">
      {timelineOf(rules).map((part) =>
        isRule(part) ? (
          <li key={part.id} className={`cb-rule cb-rule-${phaseOf(part, today)}`}>
            <StatusTag state={phaseOf(part, today)} states={PHASES} />
            <Link to={`/setup/payers/${payer}/rules/${part.id}`}>
              <Days part={part} />
            </Link>
            <span>Claims within {filingLimit(part)}</span>
          </li>
        ) : (
          <li key={part.firstDay} className="cb-rule cb-rule-gap">
            <StatusTag state="gap" states={GAP} />
            <Days part={part} />
            <span>Claims of these days have no deadline</span>
          </li>
        ),
      )}
    </ol>
  )
}
