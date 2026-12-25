import type { PriorAuth, PriorAuthLine, PriorAuthSentBy, PriorAuthTrouble, PriorAuthUrgency } from '../../target/generated/billing'
import type { Column, StateMap } from '../ui'

export const AUTH_STATES: StateMap = {
  DRAFT: { word: 'not sent', tone: 'quiet' },
  SENT: { word: 'waiting', tone: 'waiting' },
  PENDED: { word: 'payer decides later', tone: 'waiting' },
  LATE: { word: 'late', tone: 'late' },
  APPROVED: { word: 'approved', tone: 'good' },
  PARTIAL: { word: 'approved in part', tone: 'attention' },
  DENIED: { word: 'denied', tone: 'danger' },
  FAILED: { word: 'no usable answer', tone: 'danger' },
  EXPIRED: { word: 'ended', tone: 'quiet' },
  USED_UP: { word: 'used up', tone: 'quiet' },
  CANCELLED: { word: 'cancelled', tone: 'quiet' },
}

export const URGENCIES: Record<PriorAuthUrgency, string> = { STANDARD: 'Standard', URGENT: 'Urgent' }

export const ROUTES: Record<PriorAuthSentBy, string> = {
  FHIR: 'Online interface (FHIR)',
  X12_278: 'X12 278 message',
  MANUAL: 'A person asks the payer',
}

const TROUBLES: Record<PriorAuthTrouble, string> = {
  NO_ANSWER: 'The payer did not answer, although it was asked many times. Call the payer, or write a new request.',
  NO_PARTNER: 'No active partner exchanges files with this payer. An administrator can add one under Setup, Partners. Then write a new request.',
  NOT_WRITABLE: 'A name or the member id has a sign that this request cannot carry. Correct it and write a new request.',
  REFUSED: 'The payer refused the request and did not decide on it. Correct what it names and write a new request.',
  UNCLEAR: 'The answer does not say clearly what was approved. Call the payer.',
  NO_NUMBER: 'The payer approved, but gave no number. A claim would be denied without it, so call the payer.',
  TWO_NUMBERS: 'The payer gave two different numbers. Call the payer and ask which one counts.',
}

export const shownState = ({ state, late }: PriorAuth) => (late ? 'LATE' : state)

export const MOST_ROUNDS = 60

export const isOpen = ({ state }: PriorAuth) => state === 'SENT' || state === 'PENDED'

export const mayAskAgain = (request: PriorAuth) => isOpen(request) && request.sentBy !== 'MANUAL' && request.rounds < MOST_ROUNDS

export function meaningOf(request: PriorAuth) {
  const { state, late, sentBy, trouble } = request
  switch (state) {
    case 'DRAFT':
      return sentBy === 'MANUAL' ? 'This payer takes no requests from here. Ask by phone or on its page, then record the answer below.' : 'The payer was not asked yet.'
    case 'SENT':
    case 'PENDED':
      return `${state === 'SENT' ? 'The request is on its way.' : 'The payer has the request and decides later.'} ${mayAskAgain(request) ? 'We ask again every 6 hours.' : 'We do not ask again by ourselves. Call the payer and record the answer below.'}${late ? ' The time that this payer has is over.' : ''}`
    case 'APPROVED':
      return 'The payer approved what was asked.'
    case 'PARTIAL':
      return 'The payer approved less than was asked. Compare the units and the days before the service.'
    case 'DENIED':
      return 'The payer denied the request.'
    case 'FAILED':
      return trouble ? TROUBLES[trouble] : 'There is no answer that can be used.'
    case 'EXPIRED':
      return 'The last day of this authorization has passed.'
    case 'USED_UP':
      return 'All approved units are used.'
    case 'CANCELLED':
      return 'This authorization was cancelled here.'
  }
}

export const servicesText = (lines: PriorAuthLine[]) => lines.map(({ code, requestedUnits }) => `${code} × ${String(requestedUnits)}`).join(', ')

export const LIST_COLUMNS: Column<PriorAuth>[] = [
  { name: 'state', title: 'State', type: 'state', width: 190, value: shownState, states: AUTH_STATES },
  { name: 'services', title: 'Services', type: 'text', width: 190, value: ({ lines }) => servicesText(lines), to: ({ id }) => `/prior-auths/${id}` },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'authNumber', title: 'Number of the payer', type: 'text', width: 180, value: ({ number }) => number },
  { name: 'due', title: 'Answer due', type: 'time', width: 210, value: ({ dueAt }) => dueAt },
  { name: 'ends', title: 'Ends on', type: 'time', width: 130, value: ({ endsOn }) => endsOn },
]
