import type { Coverage, EligibilityBenefit, EligibilityCheck, EligibilityTrouble } from '../../target/generated/billing'
import type { StateMap } from '../ui'

export const CHECK_STATES: StateMap = {
  NONE: { word: 'not checked', tone: 'attention' },
  REQUESTED: { word: 'waiting', tone: 'waiting' },
  PENDING: { word: 'waiting', tone: 'waiting' },
  ACTIVE: { word: 'active', tone: 'good' },
  INACTIVE: { word: 'not active', tone: 'danger' },
  NOT_FOUND: { word: 'person not found', tone: 'danger' },
  REJECTED: { word: 'question refused', tone: 'attention' },
  UNCLEAR: { word: 'unclear answer', tone: 'attention' },
  FAILED: { word: 'no answer', tone: 'danger' },
}

const TROUBLES: Record<EligibilityTrouble, string> = {
  NO_ANSWER: 'The payer did not answer, although it was asked several times. Check again later, or call the payer.',
  NO_PARTNER: 'No active partner exchanges files with this payer. An administrator can add one under Setup, Partners.',
  NOT_WRITABLE: 'A name or the member id has a sign that this question cannot carry. Correct it and check again.',
}

export const isOpen = ({ state }: EligibilityCheck) => state === 'REQUESTED' || state === 'PENDING'

export function meaningOf({ state, trouble, refusals }: EligibilityCheck) {
  switch (state) {
    case 'REQUESTED':
    case 'PENDING':
      return 'The payer is slow. We keep asking.'
    case 'ACTIVE':
      return 'The payer says that the coverage is active on this day.'
    case 'INACTIVE':
      return 'The payer says that the coverage is not active on this day.'
    case 'NOT_FOUND':
      return 'The payer does not know this person. Compare the member id, the name and the birth date with the card.'
    case 'REJECTED':
      return `The payer refused the question${refusals.length > 0 ? ` with the reason ${refusals.join(', ')}` : ''}.`
    case 'UNCLEAR':
      return 'The answer does not say clearly whether the coverage is active. Call the payer before the visit.'
    case 'FAILED':
      return trouble ? TROUBLES[trouble] : 'There is no answer.'
  }
}

export function suggestedEnd({ endedOn }: EligibilityCheck, { content: { firstDay, lastDay } }: Coverage) {
  return endedOn && endedOn >= firstDay && (!lastDay || endedOn < lastDay) ? endedOn : undefined
}

export const shareText = (share: number) => `${String(Math.round(share * 10_000) / 100)} %`

export function benefitText({ kind, serviceTypes, period, procedure, inNetwork, covered }: EligibilityBenefit) {
  return [kind, serviceTypes.join(' '), covered, period, procedure, inNetwork].filter(Boolean).join(' / ')
}
