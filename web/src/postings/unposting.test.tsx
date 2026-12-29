import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { ApprovalRequest, ClaimPosting, LedgerTask, ProviderAdjustment } from '../../target/generated/ledger'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'

const API = '/api/ledger/v1'
const ME = 'GET /api/billing/v1/me'
const NOTE = 'The payer told us on the phone'
const person = (...permissions: string[]) => ({ ...BILLER, permissions, practices: [QFP] }) as typeof BILLER
const poster = person('posting.read', 'posting.write', 'unpost.read', 'unpost.write', 'remittance.read', 'claim.read')
const manager = person('posting.read', 'unpost.read', 'unpost.write', 'unpost.approve', 'remittance.read')
const REQUEST: ApprovalRequest = {
  id: 'q-1',
  practiceId: QFP.id,
  kind: 'UNPOST_FILE',
  subjectId: 'r-1',
  remittanceId: 'r-1',
  trace: 'ZZTRACE1',
  paymentDate: '2026-12-26',
  payerName: 'Zorblatt Mutual (DEMO)',
  amountCents: 8_000,
  reason: 'It came twice from the payer',
  state: 'OPEN',
  requestedBy: 'poster.di',
  requestedAt: '2026-12-28T15:00:00Z',
  mine: false,
  mayDecide: true,
}

async function confirm(action: string, reason?: string) {
  await userEvent.click(await screen.findByRole('button', { name: action }))
  const asked = (await screen.findByText(new RegExp(`^${action}: `))).closest<HTMLElement>('[role="dialog"]') ?? document.body
  if (reason) await userEvent.type(within(asked).getByRole('textbox'), reason)
  await userEvent.click(within(asked).getByRole('button', { name: action }))
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('a second person sees what is asked, agrees, and sees what came of it', async () => {
  let state: ApprovalRequest['state'] = 'OPEN'
  const calls = serve({
    [ME]: [200, manager],
    [`GET ${API}/approval-requests?practiceId=${QFP.id}`]: () => [200, { items: state === 'OPEN' ? [REQUEST] : [] }],
    [`POST ${API}/approval-requests/q-1/approve`]: () => {
      state = 'STALE'
      return [200, { ...REQUEST, state, mayDecide: false }]
    },
  })
  openApp('/approvals')

  await userEvent.click(await screen.findByText('Unpost a whole payment'))
  const drawer = await screen.findByRole('dialog')
  expect(within(drawer).getByText(REQUEST.reason)).toBeDefined()
  expect(within(drawer).getByRole('link', { name: 'ZZTRACE1' }).getAttribute('href')).toBe('/remits/r-1')
  await confirm('Agree')

  expect(await screen.findByText(/It had changed since the question, so nothing was done/)).toBeDefined()
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({})
  expect(screen.queryByRole('button', { name: 'Agree' })).toBeNull()
})

test('an old sign-in is told to sign in again, and comes back to the same request', async () => {
  serve({
    [ME]: [200, manager],
    [`GET ${API}/approval-requests?practiceId=${QFP.id}`]: [200, { items: [REQUEST] }],
    [`POST ${API}/approval-requests/q-1/approve`]: refusal(401, 'step-up-required', 'An approval needs a sign-in of the last 10 minutes. Sign in again.'),
  })
  openApp('/approvals')

  await userEvent.click(await screen.findByText('Unpost a whole payment'))
  await confirm('Agree')

  const again = await screen.findByRole('link', { name: 'Sign in again and come back here' })
  expect(again.getAttribute('href')).toBe(`/auth/login?return=${encodeURIComponent(location.pathname + location.search)}`)
})

test('whoever asked is told that somebody else decides, and no needs a reason', async () => {
  serve({ [ME]: [200, manager], [`GET ${API}/approval-requests?practiceId=${QFP.id}`]: [200, { items: [{ ...REQUEST, mine: true, mayDecide: false }] }] })
  openApp('/approvals?open=q-1')
  expect(await screen.findByText('You asked for this. Somebody else has to decide.')).toBeDefined()
  expect(screen.queryByRole('button', { name: 'Agree' })).toBeNull()
  cleanup()

  const calls = serve({
    [ME]: [200, manager],
    [`GET ${API}/approval-requests?practiceId=${QFP.id}`]: [200, { items: [{ ...REQUEST, kind: 'ACCEPT_TAKEBACK', amountCents: 50_001, mayDecide: false }] }],
    [`POST ${API}/approval-requests/q-1/refuse`]: refusal(422, 'fields-invalid', 'Some fields are not right.', [{ pointer: '#/note', detail: 'Write at least 10 characters.' }]),
  })
  openApp('/approvals?open=q-1')
  expect(await screen.findByText('This is more than you can agree to. A finance manager can.')).toBeDefined()
  await confirm('Refuse', 'no')
  expect(await screen.findByText('Write at least 10 characters.')).toBeDefined()
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ note: 'no' })
})

test('a poster sees what waits and is not offered to agree', async () => {
  serve({ [ME]: [200, poster], [`GET ${API}/approval-requests?practiceId=${QFP.id}`]: [200, { items: [{ ...REQUEST, mayDecide: true }] }] })
  openApp('/approvals?open=q-1')
  expect(await screen.findByText('A billing manager or a finance manager decides.')).toBeDefined()
  expect(screen.queryByRole('button', { name: 'Agree' })).toBeNull()
})

const TASK: LedgerTask = { id: 't-1', practiceId: QFP.id, kind: 'WAIT_CORRECTION', state: 'OPEN', payerName: 'Zorblatt Mutual (DEMO)', number: 'PCN1', claimId: 'c-1', createdAt: '2026-12-10T15:00:00Z', dueOn: '2026-12-24' }

test('a task leads to its claim and is closed with a note', async () => {
  let items = [TASK]
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/tasks?practiceId=${QFP.id}`]: () => [200, { items }],
    [`GET ${API}/tasks?practiceId=${QFP.id}&kind=WRITE_OFF_BACK`]: [200, { items: [] }],
    [`POST ${API}/tasks/t-1/close`]: () => {
      items = []
      return [200, { ...TASK, state: 'DONE', note: NOTE }]
    },
  })
  openApp('/posting/tasks')

  await userEvent.click(await screen.findByText('Waits for the corrected answer'))
  const drawer = await screen.findByRole('dialog')
  expect(within(drawer).getByRole('link', { name: 'PCN1' }).getAttribute('href')).toBe('/claims/c-1?part=balance')
  await confirm('Close task', NOTE)
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ note: NOTE })
  })
  expect(await within(drawer).findByText('done')).toBeDefined()
  expect(within(drawer).getByText(NOTE)).toBeDefined()
  expect(within(drawer).queryByRole('button', { name: 'Close task' })).toBeNull()
  cleanup()

  openApp('/posting/tasks?kind=WRITE_OFF_BACK')
  expect(await screen.findByText('Nothing matches these filters')).toBeDefined()
})

const ENTRY: ProviderAdjustment = { id: 'a-1', practiceId: QFP.id, remittanceId: 'r-1', trace: 'ZZTRACE1', paymentDate: '2026-12-26', payerName: 'Zorblatt Mutual (DEMO)', reason: 'WO', reference: 'ZZX', cents: 4_000, state: 'OPEN' }

test('money that was kept back gets its claim, and an unknown number is said at the field', async () => {
  let answer: Parameters<typeof serve>[0][string] = refusal(422, 'fields-invalid', 'Some fields are not right.', [{ pointer: '#/payerClaimNumber', detail: 'This payer has taken back no claim with this number.' }])
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/provider-adjustments?practiceId=${QFP.id}`]: [200, { items: [ENTRY] }],
    [`POST ${API}/provider-adjustments/a-1/link`]: () => answer as [number, unknown],
  })
  openApp('/posting/provider-level?open=a-1')

  const drawer = await screen.findByRole('dialog')
  const number = within(drawer).getByRole('textbox', { name: 'Number of the payer for the claim' })
  await userEvent.type(number, 'NOBODY')
  await userEvent.click(within(drawer).getByRole('button', { name: 'Use this claim' }))
  expect(await screen.findByText('This payer has taken back no claim with this number.')).toBeDefined()

  answer = [200, { ...ENTRY, state: 'LINKED', number: 'PCN1', claimId: 'c-1' }]
  await userEvent.clear(number)
  await userEvent.type(number, ' ZZICN1 ')
  await userEvent.click(within(drawer).getByRole('button', { name: 'Use this claim' }))
  await waitFor(() => {
    expect(calls.findLast(({ method }) => method === 'POST')?.body).toEqual({ payerClaimNumber: 'ZZICN1' })
  })
})

test('an entry that nobody knows is looked at once', async () => {
  let items: ProviderAdjustment[] = [{ ...ENTRY, reason: 'ZZ', state: 'REVIEW' }]
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/provider-adjustments?practiceId=${QFP.id}&state=REVIEW`]: () => [200, { items }],
    [`POST ${API}/provider-adjustments/a-1/review`]: () => {
      items = []
      return [200, { ...ENTRY, reason: 'ZZ', state: 'DONE' }]
    },
  })
  openApp('/posting/provider-level?state=REVIEW&open=a-1')
  await confirm('I have looked at it', NOTE)
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ note: NOTE })
  })
  expect(await screen.findByText('Nothing matches these filters')).toBeDefined()
  expect(within(screen.getByRole('dialog')).queryByRole('button', { name: 'I have looked at it' })).toBeNull()
})

const HEAD = { id: 'c-1', state: 'ADJUDICATED_PAID', stateAt: '2026-12-28T15:00:00Z', serviceDate: '2026-12-20', encounterId: 'v-1', patientId: 'p-1', patientNumber: 'QFP-000007', firstName: 'Tilda', lastName: 'Dummond', payerName: 'Zorblatt Mutual (DEMO)', chargeCents: 15_000 }
const CLAIM = { head: HEAD, version: 4, practiceId: QFP.id, coverageId: 'k-1', payerId: 'y-1', lines: [], submissions: [], events: [], deadlines: [], changedSince: false }
const block = (change: Partial<ClaimPosting>): ClaimPosting => ({
  id: 'b-1',
  remittanceId: 'r-1',
  trace: 'ZZTRACE1',
  paymentDate: '2026-12-26',
  role: 'DECISION',
  state: 'REVERSED',
  paidCents: 8_000,
  adjustments: [{ group: 'CO', reason: 'ZZ001', amountCents: 5_000 }],
  ...change,
})
const BLOCKS = [
  block({}),
  block({ id: 'b-2', remittanceId: 'r-2', trace: 'ZZTRACE2', role: 'REVERSAL', state: 'POSTED', paidCents: -8_000 }),
  block({ id: 'b-3', remittanceId: 'r-2', trace: 'ZZTRACE2', role: 'CORRECTION', state: 'POSTED', paidCents: 6_000 }),
]
const balance = (items: ClaimPosting[], me = poster) =>
  ({
    [ME]: [200, me],
    'GET /api/billing/v1/claims/c-1': [200, CLAIM],
    [`GET ${API}/claim-postings?practiceId=${QFP.id}&claimId=c-1`]: [200, { items }],
    [`GET ${API}/entries?practiceId=${QFP.id}&encounterId=v-1&limit=100`]: [200, { items: [] }],
    ...Object.fromEntries(['AR_INSURANCE', 'AR_PATIENT'].map((account) => [`GET ${API}/balances?practiceId=${QFP.id}&encounterId=v-1&account=${account}&limit=100`, [200, { items: [] }]])),
  }) as Parameters<typeof serve>[0]

test('the balance of a claim shows the answer, the takeback and the correction', async () => {
  serve(balance(BLOCKS))
  openApp('/claims/c-1?part=balance')
  const all = await screen.findByRole('region', { name: 'What the payer decided' })
  const titles = within(all).getAllByRole('heading', { level: 3 }).map(({ textContent }) => textContent)
  expect(titles).toEqual(['Answer of the payer', 'Taken back', 'Corrected answer'])
  expect(within(all).getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual(['/remits/r-1', '/remits/r-2', '/remits/r-2'])
  expect(all.textContent).toContain('CO ZZ001')
  expect(within(all).getAllByRole('button', { name: 'Unpost' })).toHaveLength(2)
})

test('a posting is undone at once, or the page says that a second person is needed', async () => {
  const one = [block({ state: 'POSTED' })]
  const calls = serve({ ...balance(one), [`POST ${API}/claim-postings/b-1/unpost`]: [204] })
  openApp('/claims/c-1?part=balance')
  await confirm('Unpost', NOTE)
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ reason: NOTE })
  })
  expect(screen.queryByText(/a second person has to agree/)).toBeNull()
  cleanup()

  serve({ ...balance(one), [`POST ${API}/claim-postings/b-1/unpost`]: [202, { ...REQUEST, kind: 'UNPOST_CLAIM' }] })
  openApp('/claims/c-1?part=balance')
  await confirm('Unpost', NOTE)
  expect(await screen.findByText(/a second person has to agree/)).toBeDefined()
  expect(screen.getByRole('link', { name: 'Open the approvals' }).getAttribute('href')).toBe('/approvals')
})

test('who may not unpost sees the blocks only, and a claim that nobody decided says so', async () => {
  serve(balance(BLOCKS, person('posting.read', 'claim.read')))
  openApp('/claims/c-1?part=balance')
  const all = await screen.findByRole('region', { name: 'What the payer decided' })
  expect(within(all).queryByRole('button')).toBeNull()
  expect(within(all).queryByRole('link')).toBeNull()
  cleanup()

  serve(balance([]))
  openApp('/claims/c-1?part=balance')
  expect(await screen.findByText('No payer has decided about this claim yet.')).toBeDefined()
})
