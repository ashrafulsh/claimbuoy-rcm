import type { PayerRule, PayerRuleTerms } from '../../target/generated/billing'

export const ROUTES: Record<PayerRuleTerms['priorAuthRoute'], string> = { FHIR: 'Online interface (FHIR)', X12_278: 'X12 278 message', NONE: 'Does not take requests' }
export const BASES: Record<PayerRuleTerms['secondaryFilingBasis'], string> = { PRIMARY_REMIT_DATE: 'the answer of the first payer', SERVICE_DATE: 'the date of service' }
export const POLICIES: Record<PayerRuleTerms['correctedClaimPolicy'], string> = { FREQ_7_8: 'Replaces or voids the first claim', NEW_CLAIM_ONLY: 'Takes only a new claim' }
export const LETTER_BASES: Record<PayerRuleTerms['appealLevels'][number]['basis'], string> = { SENT: 'the letter was sent', RECEIVED: 'the letter was received' }

export function termsOf(rule: PayerRule): PayerRuleTerms {
  return Object.fromEntries(Object.entries(rule).filter(([name]) => name !== 'id')) as unknown as PayerRuleTerms
}

export const inDays = (days: number) => `${String(days)} ${days === 1 ? 'day' : 'days'}`

export const filingLimit = ({ filingUnit, filingValue }: PayerRuleTerms) =>
  filingUnit === 'DAY' ? inDays(filingValue) : `${String(filingValue)} ${filingValue === 1 ? 'year' : 'years'}`

export type RulePhase = 'past' | 'now' | 'later'

export function phaseOf({ firstDay, lastDay }: Pick<PayerRule, 'firstDay' | 'lastDay'>, today: string): RulePhase {
  if (firstDay > today) return 'later'
  return lastDay && lastDay < today ? 'past' : 'now'
}

export interface Gap {
  firstDay: string
  lastDay: string
}

function shifted(day: string, days: number) {
  const time = new Date(`${day}T00:00:00Z`)
  time.setUTCDate(time.getUTCDate() + days)
  return time.toISOString().slice(0, 10)
}

export function timelineOf(rules: PayerRule[]): (PayerRule | Gap)[] {
  const byDay = rules.toSorted((one, other) => (one.firstDay < other.firstDay ? -1 : 1))
  return byDay.flatMap((rule, index) => {
    const end = byDay[index - 1]?.lastDay
    if (!end) return [rule]
    const free = shifted(end, 1)
    return free < rule.firstDay ? [{ firstDay: free, lastDay: shifted(rule.firstDay, -1) }, rule] : [rule]
  })
}

export const isRule = (part: PayerRule | Gap): part is PayerRule => 'id' in part

export function dayIn(zone = Intl.DateTimeFormat().resolvedOptions().timeZone) {
  return new Intl.DateTimeFormat('en-CA', { timeZone: zone }).format(new Date())
}
