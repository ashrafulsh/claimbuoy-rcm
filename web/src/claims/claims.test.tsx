import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Claim, ClaimBatch, ClaimRow, ClaimStatusInquiry } from '../../target/generated/billing'
import type { OutboundBatch } from '../../target/generated/edi'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'
import { stationTimes } from '../ui'
import { fixOf } from './rejects'
import { CLAIM_STATES, happened, whyHeld } from './words'

const ME = 'GET /api/billing/v1/me'
const API = '/api/billing/v1'
const OUTBOUND = '/api/edi/v1/outbound-batches'
const ROW: ClaimRow = {
  id: 'c-1',
  state: 'READY',
  stateAt: '2026-12-01T15:00:00Z',
  serviceDate: '2026-11-30',
  encounterId: 'v-1',
  patientId: 'p-1',
  patientNumber: 'QFP-000007',
  firstName: 'Wobble',
  lastName: 'Testerson',
  payerName: 'Zorblatt Mutual (DEMO)',
  chargeCents: 28_500,
  dueOn: '2026-12-05',
  deadline: 'OPEN',
}
const OTHER: ClaimRow = { ...ROW, id: 'c-2', firstName: 'Perdita', expectedCents: 9_000 }
const CLAIM: Claim = {
  head: ROW,
  version: 4,
  practiceId: QFP.id,
  coverageId: 'k-1',
  payerId: 'y-1',
  lines: [{ id: 'l-1', chargeLineId: 'g-1', lineNo: 1, code: 'ZZ101', modifiers: ['25'], units: 1, chargeCents: 28_500, price: { reason: 'NO_TERM', steps: [] } as unknown as Claim['lines'][number]['price'] }],
  submissions: [],
  events: [
    { at: '2026-12-01T14:59:00Z', kind: 'BUILT', to: 'DRAFT' },
    { at: '2026-12-01T15:00:00Z', kind: 'CHECKED', to: 'READY' },
  ],
  deadlines: [{ kind: 'FILING_ORIGINAL', dueOn: '2026-12-05', state: 'OPEN', from: '2026-11-30', unit: 'DAY', value: 5 }],
  changedSince: false,
}
const BATCH: ClaimBatch = {
  id: 'b-1',
  practiceId: QFP.id,
  payerId: 'y-1',
  payerName: ROW.payerName,
  state: 'SENT',
  stateAt: '2026-12-01T18:00:00Z',
  claims: 1,
  createdAt: '2026-12-01T18:00:00Z',
  sentAt: '2026-12-01T18:00:01Z',
  queued: 0,
  submitted: 1,
  omitted: 0,
  accepted: 0,
  rejected: 0,
}
const FILE = { id: 'b-1', state: 'SENT', fileId: 'f-1', controlNumber: 12, maySendAgain: false, mayBeMarkedNotSent: false } as OutboundBatch
const writer = { ...BILLER, permissions: ['claim.read', 'claim.write', 'edi.file.read'] } as typeof BILLER
const list = (view: string) => `GET ${API}/claims?practiceId=${QFP.id}&view=${view}`
const BASE = {
  [ME]: [200, writer],
  [list('READY')]: [200, { items: [ROW, OTHER] }],
  [`GET ${API}/claims/c-1`]: [200, CLAIM],
  [`GET ${API}/claim-batches/b-1`]: [200, BATCH],
  [`GET ${OUTBOUND}/b-1`]: [200, FILE],
} satisfies Parameters<typeof serve>[0]

const claimIn = (state: ClaimRow['state'], more: Partial<Claim> = {}): Claim => ({ ...CLAIM, ...more, head: { ...ROW, state } })

beforeEach(() => {
  localStorage.clear()
  vi.useFakeTimers({ now: new Date('2026-12-01T15:30:00Z'), toFake: ['Date'] })
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('the chosen claims are sent and their batch opens', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/claim-batches`]: [200, { batches: [BATCH], skipped: [] }] })
  const app = openApp('/claims')

  expect(await screen.findAllByText('4 days left')).toHaveLength(2)
  expect(screen.getAllByRole('img', { name: 'At scrubbed, station 1 of 5' })).toHaveLength(2)
  expect(screen.getByRole('button', { name: 'Submit' })).toHaveProperty('disabled', true)
  await userEvent.click(screen.getByRole('checkbox', { name: 'Choose Testerson, Perdita, 2026-11-30' }))
  await userEvent.click(screen.getByRole('button', { name: 'Submit 1 claim' }))

  await waitFor(() => {
    expect(app.address()).toBe('/claims/batches/b-1')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ practiceId: QFP.id, claimIds: ['c-2'] })
  expect(await screen.findByText('The clearinghouse has the file.')).toBeTruthy()
  expect((await screen.findByRole('link', { name: 'Number 12' })).getAttribute('href')).toBe('/edi/files/f-1')
})

test('all on the page are chosen at once and what was skipped is said', async () => {
  const second = { ...BATCH, id: 'b-2', payerName: 'Quibble Health (DEMO)', claims: 2 }
  const calls = serve({ ...BASE, [`POST ${API}/claim-batches`]: [200, { batches: [BATCH, second], skipped: ['c-9'] }] })
  const app = openApp('/claims')

  await userEvent.click(await screen.findByRole('checkbox', { name: 'All on this page' }))
  await userEvent.click(screen.getByRole('button', { name: 'Submit 2 claims' }))

  const said = await screen.findByText(/1 claim not sent/)
  expect(said).toBeTruthy()
  expect(screen.getByRole('link', { name: '2 claims to Quibble Health (DEMO)' }).getAttribute('href')).toBe('/claims/batches/b-2')
  expect(app.address()).toBe('/claims')
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ practiceId: QFP.id, claimIds: ['c-1', 'c-2'] })
})

test('nothing is said to be on its way when every claim was skipped', async () => {
  serve({ ...BASE, [`POST ${API}/claim-batches`]: [200, { batches: [], skipped: ['c-2'] }] })
  openApp('/claims')

  await userEvent.click(await screen.findByRole('checkbox', { name: 'Choose Testerson, Perdita, 2026-11-30' }))
  await userEvent.click(screen.getByRole('button', { name: 'Submit 1 claim' }))

  expect(await screen.findByText(/1 claim not sent/)).toBeTruthy()
  expect(screen.queryByText(/on their way/)).toBeNull()
})

test('all that are ready leave only after a yes', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/claim-batches`]: [200, { batches: [BATCH], skipped: [] }] })
  openApp('/claims')

  await userEvent.click(await screen.findByRole('button', { name: 'Submit all that are ready' }))
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Submit all that are ready' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ practiceId: QFP.id, allReady: true })
  })
})

test('a person who only reads sees the claims and no way to send them', async () => {
  serve({ ...BASE, [ME]: [200, BILLER] })
  openApp('/claims')
  expect(await screen.findByRole('link', { name: 'Testerson, Wobble' })).toBeTruthy()
  expect(screen.queryByRole('checkbox', { name: 'All on this page' })).toBeNull()
  expect(screen.queryByRole('button', { name: /Submit/ })).toBeNull()
  cleanup()
  openApp('/claims/c-1')
  expect(await screen.findByText('No price: no term of the contract covers this code.')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Submit' })).toBeNull()
  expect(screen.queryByText('Balance')).toBeNull()
})

const NOT_FOUND: ClaimRow = {
  ...ROW,
  state: 'REJECTED',
  reject: { stage: 'FRONT_DOOR', codes: ['ZZA3:ZZS01:IL'], reason: 'Demo rejected (ZZA3): Demo member not found (ZZS01)' },
}
const REJECTS = `GET ${API}/claim-rejects?practiceId=${QFP.id}`

test('rejected claims are grouped by reason, and one reason shows only its claims', async () => {
  const group = { stage: 'FRONT_DOOR', code: 'ZZA3:ZZS01:IL', reason: 'Member not found', claims: 2, chargeCents: 57_000 }
  serve({
    ...BASE,
    [list('REJECTED')]: [200, { items: [NOT_FOUND, { ...NOT_FOUND, id: 'c-2', firstName: 'Perdita' }] }],
    [`${list('REJECTED')}&rejectCode=ZZA3%3AZZS01%3AIL`]: [200, { items: [NOT_FOUND] }],
    [REJECTS]: [200, { items: [group] }],
  })
  const app = openApp('/claims?view=REJECTED')

  expect(await screen.findByText(/A rejected claim was never judged/)).toBeTruthy()
  expect(await screen.findAllByRole('link', { name: 'Open coverage of the patient' })).toHaveLength(2)
  expect(screen.getAllByText('4 days left')).toHaveLength(2)
  await userEvent.click(screen.getByRole('link', { name: 'Member not found' }))

  expect(await screen.findByRole('heading', { name: 'Claims with this reason' })).toBeTruthy()
  await waitFor(() => {
    expect(screen.getAllByRole('link', { name: 'Open coverage of the patient' })).toHaveLength(1)
  })
  await userEvent.click(screen.getByRole('button', { name: 'Show all' }))
  expect(app.address()).toBe('/claims?view=REJECTED')
})

test('a rejected claim says where it was turned away and is checked again', async () => {
  let isChecked = false
  const calls = serve({
    ...BASE,
    [`GET ${API}/claims/c-1`]: () => [200, isChecked ? CLAIM : { ...CLAIM, head: NOT_FOUND }],
    [`POST ${API}/claims/c-1/scrub`]: () => {
      isChecked = true
      return [204]
    },
  })
  openApp('/claims/c-1')

  expect(await screen.findByRole('heading', { name: 'Rejected: front door' })).toBeTruthy()
  expect(screen.getByText(/Demo member not found/)).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Open coverage of the patient' }).getAttribute('href')).toBe('/patients/p-1')
  await userEvent.click(screen.getByRole('button', { name: 'Check again' }))

  expect(await screen.findByRole('button', { name: 'Submit' })).toBeTruthy()
  expect(calls.filter(({ method }) => method === 'POST')).toHaveLength(1)
})

test('the fix leads to the record that the reject is about', () => {
  const to = (stage: NonNullable<ClaimRow['reject']>['stage'], code: string) => fixOf({ ...ROW, reject: { stage, codes: [code], reason: '' } }, () => true)?.to
  expect(to('FRONT_DOOR', 'ZZA3:ZZS01:QC')).toBe('/patients/p-1')
  expect(to('FRONT_DOOR', 'ZZA3:ZZS01')).toBe('/encounters/v-1')
  expect(to('FILE', 'priorAuthorization:TOO_LONG')).toBe('/patients/p-1/prior-auths/new')
  expect(to('FILE', 'lines[0].code:DELIMITER')).toBe('/encounters/v-1')
  expect(to('ENVELOPE', '006')).toBeUndefined()
  expect(fixOf(ROW, () => true)).toBeUndefined()
})

test('rejected and denied differ in word, colour and picture', () => {
  const { REJECTED, ADJUDICATED_DENIED } = CLAIM_STATES
  expect(REJECTED.word).not.toBe(ADJUDICATED_DENIED.word)
  expect(REJECTED.tone).not.toBe(ADJUDICATED_DENIED.tone)
  expect(REJECTED.icon).toBeDefined()
  expect(REJECTED.icon).not.toBe(ADJUDICATED_DENIED.icon)
})

test('a claim that waits for a person says why and is closed against its version', async () => {
  const waiting: Claim = { ...claimIn('SUBMITTED', { taskReason: 'File 12 arrived after all' }) }
  waiting.head.task = 'ARRIVED_LATE'
  const calls = serve({
    ...BASE,
    [list('NEEDS_PERSON')]: [200, { items: [waiting.head] }],
    [`GET ${API}/claims/c-1`]: [200, waiting],
    [`POST ${API}/claims/c-1/task/close`]: [204],
  })
  openApp('/claims?view=NEEDS_PERSON')
  expect(await screen.findByText('This claim may be there twice')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Testerson, Wobble' }))
  expect(await screen.findByText('File 12 arrived after all')).toBeTruthy()

  await userEvent.click(screen.getByRole('button', { name: 'I have seen this' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'Called the payer')
  await userEvent.click(within(asked).getByRole('button', { name: 'I have seen this' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.headers.get('if-match')).toBe('"4"')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ note: 'Called the payer' })
})

test('the payer is asked about a claim and its answer is followed', async () => {
  const sent = claimIn('ACCEPTED_BY_CLEARINGHOUSE', { submissions: [{ id: 's-1', batchId: 'b-1', at: '2026-12-01T18:00:00Z', frequency: '1', state: 'ACCEPTED', controlNumber: 'N1' } as Claim['submissions'][number]] })
  const asked: ClaimStatusInquiry = { id: 'q-1', submissionId: 's-1', state: 'QUEUED', source: 'PERSON', requestedAt: '2026-12-20T15:00:00Z' }
  const answers: ClaimStatusInquiry[] = [{ ...asked, id: 'q-0', state: 'FAILED', source: 'WATCH', trouble: 'NO_ANSWER', answeredAt: '2026-12-19T15:00:00Z' }]
  let reads = 0
  const calls = serve({
    ...BASE,
    [`GET ${API}/claims/c-1`]: [200, sent],
    [`GET ${API}/claims/c-1/answers`]: () => {
      reads++
      return [200, { items: reads > 2 ? answers.map((one) => (one.id === 'q-1' ? { ...one, state: 'IN_PROCESS', reason: 'Demo pending', paidCents: 0 } : one)) : answers }]
    },
    [`POST ${API}/claims/c-1/status-inquiries`]: () => {
      answers.unshift(asked)
      return [202, asked]
    },
  })
  openApp('/claims/c-1')
  expect(await screen.findByText(/did not answer, although it was asked several times/)).toBeTruthy()

  await userEvent.click(screen.getByRole('button', { name: 'Ask the payer' }))

  expect(await screen.findByText('waits for an answer')).toBeTruthy()
  expect((await screen.findByRole<HTMLButtonElement>('button', { name: /Ask the payer/ })).disabled).toBe(true)
  const before = calls.filter(({ url }) => url === `${API}/claims/c-1`).length
  expect(await screen.findByText('Demo pending', undefined, { timeout: 5_000 })).toBeTruthy()
  await waitFor(() => {
    expect(calls.filter(({ url }) => url === `${API}/claims/c-1`).length).toBeGreaterThan(before)
  })
}, 10_000)

test('a claim that is decided keeps its answers and is not asked about', async () => {
  const submissions = [{ id: 's-1', batchId: 'b-1', at: '2026-12-01T18:00:00Z', frequency: '1', state: 'ACCEPTED', controlNumber: 'N1' } as Claim['submissions'][number]]
  serve({ ...BASE, [`GET ${API}/claims/c-1`]: [200, claimIn('ADJUDICATED_PAID', { submissions })], [`GET ${API}/claims/c-1/answers`]: [200, { items: [] }] })
  openApp('/claims/c-1')

  expect(await screen.findByText('The payer was not asked yet')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Ask the payer' })).toBeNull()
})

test('a claim that was never sent has no answers', async () => {
  serve(BASE)
  openApp('/claims/c-1')

  expect(await screen.findByText('Sent to the payer')).toBeTruthy()
  expect(screen.queryByText('What the payer says')).toBeNull()
})

test('a new claim is offered only after the payer turned out to take no corrections', async () => {
  let refused = false
  const calls = serve({
    ...BASE,
    [`GET ${API}/claims/c-1`]: [200, claimIn('ADJUDICATED_DENIED')],
    [`POST ${API}/claims/c-1/correct`]: () => {
      if (refused) return [200, BATCH]
      refused = true
      return refusal(409, 'appeal-instead', 'This payer takes no corrected claims.')
    },
  })
  const app = openApp('/claims/c-1')
  const passage = await screen.findByRole('list', { name: 'Stopped before answered' })
  expect(passage).toBeTruthy()
  expect(passage.textContent).toContain('denied')
  expect(passage.textContent).not.toContain('not answered')
  expect(screen.queryByRole('button', { name: 'Send as a new claim' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Send corrected' }))
  let asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'Wrong units')
  await userEvent.click(within(asked).getByRole('button', { name: 'Send corrected' }))
  expect((await within(asked).findByRole('alert')).textContent).toContain('takes no corrected claims')
  await userEvent.click(within(asked).getByRole('button', { name: 'Go back' }))

  await userEvent.click(await screen.findByRole('button', { name: 'Send as a new claim' }))
  asked = (await screen.findByText(/Only when the payer asked/)).closest<HTMLElement>('[role=dialog]') ?? asked
  await userEvent.type(within(asked).getByRole('textbox'), 'Asked by phone')
  await userEvent.click(within(asked).getByRole('button', { name: 'Send as a new claim' }))

  await waitFor(() => {
    expect(app.address()).toBe('/claims/batches/b-1')
  })
  expect(calls.filter(({ method }) => method === 'POST').map(({ body }) => body)).toEqual([{ reason: 'Wrong units' }, { reason: 'Asked by phone', payerAskedForNewClaim: true }])
})

test('a batch that is sent shows its file as soon as the exchange tells it', async () => {
  let isKnown = false
  serve({ ...BASE, [`GET ${OUTBOUND}/b-1`]: () => (isKnown ? [200, FILE] : [200, { ...FILE, state: 'SENDING', fileId: undefined, controlNumber: undefined }]) })
  openApp('/claims/batches/b-1')

  expect(await screen.findByText('The clearinghouse has the file.')).toBeTruthy()
  expect(screen.queryByText('File')).toBeNull()
  isKnown = true

  expect(await screen.findByRole('link', { name: 'Number 12' }, { timeout: 5_000 })).toBeTruthy()
}, 10_000)

test('a held batch says why and can be sent again or given up', async () => {
  const held: ClaimBatch = { ...BATCH, state: 'HELD', code: 'NO_PARTNER', queued: 1, submitted: 0 }
  const calls = serve({
    ...BASE,
    [`GET ${API}/claim-batches/b-1`]: [200, held],
    [`GET ${OUTBOUND}/b-1`]: [200, { ...FILE, state: 'HELD', maySendAgain: true, mayBeMarkedNotSent: true }],
    [`POST ${OUTBOUND}/b-1/send-again`]: [200, FILE],
    [`POST ${OUTBOUND}/b-1/mark-not-sent`]: [200, FILE],
  })
  openApp('/claims/batches/b-1')
  expect(await screen.findByText(/No active partner takes the claims/)).toBeTruthy()

  await userEvent.click(await screen.findByRole('button', { name: 'Send again' }))
  await userEvent.click(screen.getByRole('button', { name: 'Mark as not sent' }))
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Mark as not sent' }))

  await waitFor(() => {
    expect(calls.filter(({ method }) => method === 'POST').map(({ url }) => url)).toEqual([`${OUTBOUND}/b-1/send-again`, `${OUTBOUND}/b-1/mark-not-sent`])
  })
})

test('a batch that may still arrive cannot be given up yet', async () => {
  serve({
    ...BASE,
    [`GET ${API}/claim-batches/b-1`]: [200, { ...BATCH, state: 'UNKNOWN', submitted: 0, queued: 1 }],
    [`GET ${OUTBOUND}/b-1`]: [200, { ...FILE, state: 'UNKNOWN' }],
  })
  openApp('/claims/batches/b-1')
  expect(await screen.findByText(/10 minutes after the last try/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Mark as not sent' })).toBeNull()
})

test('a batch or claim of somebody else is not there', async () => {
  const gone = refusal(404, 'not-found', 'There is no such entry.')
  serve({ ...BASE, [`GET ${API}/claims/c-9`]: gone, [`GET ${API}/claim-batches/b-9`]: gone })
  openApp('/claims/c-9')
  expect(await screen.findByText(/claim/i, { selector: 'h1, h2, p' })).toBeTruthy()
  cleanup()
  openApp('/claims/batches/b-9')
  expect(await screen.findByText(/batch/i, { selector: 'h1, h2, p' })).toBeTruthy()
})

test('each station has the time it was reached first', () => {
  const at = (hour: number, to?: string) => ({ at: `2026-12-01T0${String(hour)}:00:00Z`, ...(to ? { to } : {}) })
  expect(stationTimes([at(1, 'DRAFT'), at(2, 'READY'), at(3, 'SUBMITTED'), at(4, 'REJECTED'), at(5), at(6, 'SUBMITTED'), at(7, 'ACCEPTED_BY_PAYER')])).toEqual({
    scrubbed: at(2).at,
    sent: at(3).at,
    accepted: at(7).at,
  })
})

test('codes become sentences', () => {
  expect(whyHeld('HTTP_401')).toContain('signature')
  expect(whyHeld('HTTP_422')).toBe('The clearinghouse answered with 422.')
  expect(whyHeld('NEVER_SEEN')).toBe('The clearinghouse said NEVER_SEEN.')
  expect(happened({ at: '', kind: 'CHECKED', to: 'READY' })).toBe('Ready to send')
  expect(happened({ at: '', kind: 'ARRIVED_LATE' })).toContain('arrived')
})
