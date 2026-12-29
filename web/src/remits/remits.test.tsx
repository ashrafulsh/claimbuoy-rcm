import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Remittance, RemittanceClaim, RemittanceDetail } from '../../target/generated/edi'
import { ADMIN, openApp, QFP, serve } from '../testing'

const API = '/api/edi/v1/remittances'
const PAID: Remittance = {
  id: 'r-1',
  practiceId: QFP.id,
  payerId: 'p-1',
  fileId: 'f-1',
  payerName: 'ZORBLATT MUTUAL',
  payerCode: 'ZZPAY01',
  payeeName: 'QUILLFEATHER FAMILY PRACTICE',
  payeeNpi: '9000000015',
  trace: 'ZZT0000000070001',
  paymentDate: '2026-12-22',
  method: 'ACH',
  totalCents: 23125,
  claimsCents: 27000,
  providerCents: 3875,
  claimCount: 2,
  heldCount: 1,
  state: 'RELEASED',
  receivedAt: '2026-12-22T10:15:00Z',
  stateAt: '2026-12-22T10:16:00Z',
}
const CLAIM: RemittanceClaim = {
  position: 1,
  pcn: 'PCN18',
  payerClaimNumber: 'ZZICN18',
  patientName: 'TESTERSON, WOBBLE',
  status: '1',
  chargeCents: 15000,
  paidCents: 7500,
  patientCents: 2000,
  held: true,
  issues: [{ code: 'LINE_UNBALANCED', line: 1, expectedCents: 8000, foundCents: 7500 }],
  adjustments: [],
  lines: [
    {
      lineNumber: 1,
      code: 'ZZ101',
      modifiers: ['Z1'],
      chargeCents: 15000,
      paidCents: 7500,
      remarks: [],
      adjustments: [{ group: 'CO', reason: 'ZZ001', amountCents: 5000 }],
    },
  ],
}
const detail = (change: Partial<Remittance> = {}, more: Partial<RemittanceDetail> = {}): RemittanceDetail => ({
  remittance: { ...PAID, ...change },
  providerAdjustments: [
    { id: 'a-1', reason: 'L6', reference: 'ZZ1', fiscalPeriodEnd: '2026-12-31', amountCents: -125 },
    { id: 'a-2', reason: 'WO', reference: 'ZZ2', fiscalPeriodEnd: '2026-12-31', amountCents: 4000 },
  ],
  issues: [],
  ...more,
})
const poster = { ...ADMIN, permissions: ['remittance.read', 'remittance.write', 'edi.file.read', 'reference.read'] } as typeof ADMIN
const reader = { ...ADMIN, permissions: ['remittance.read'] } as typeof ADMIN
const base = (one: RemittanceDetail, me = poster) =>
  ({
    'GET /api/billing/v1/me': [200, me],
    'GET /api/billing/v1/payers?limit=100': [200, { items: [{ id: 'p-1', name: 'Zorblatt Mutual (DEMO)' }] }],
    [`GET ${API}`]: [200, { items: [one.remittance] }],
    [`GET ${API}/r-1`]: [200, one],
    [`GET ${API}/r-1/claims`]: [200, { items: [CLAIM] }],
    [`GET ${API}/r-1/twin`]: [200, { remittance: { ...PAID, id: 'r-0', totalCents: 23125 }, sameClaims: 2 }],
  }) satisfies Parameters<typeof serve>[0]

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('a payment shows how its claims make the sum', async () => {
  serve(base(detail()))
  openApp('/remits')
  await userEvent.click(await screen.findByRole('link', { name: PAID.trace }))

  const sum = await screen.findByLabelText('How it adds up')
  expect(sum.textContent.replaceAll(/\s+/g, ' ')).toBe('Claims $270.00 − provider level $38.75 = payment $231.25')
  const entries = screen.getByRole('table', { name: 'Provider level entries' })
  expect(within(entries).getByText('-$1.25')).toBeTruthy()
  expect(screen.queryByRole('button', { name: /Discard/ })).toBeNull()
})

test('a claim that does not add up says where', async () => {
  serve(base(detail()))
  openApp('/remits/r-1')
  await userEvent.click(await screen.findByText('PCN18'))

  const claim = await screen.findByRole('dialog')
  expect(claim.textContent).toContain('Line 1: the figures give $80.00, the file says $75.00')
  expect(claim.textContent).toContain('CO ZZ001')
})

test('a payment that does not add up can be put aside, never released', async () => {
  const held = detail(
    { state: 'HELD', reason: 'TOTAL_UNBALANCED', totalCents: 24125 },
    { issues: [{ code: 'TOTAL_UNBALANCED', expectedCents: 23125, foundCents: 24125 }] },
  )
  const calls = serve({ ...base(held), [`POST ${API}/r-1/discard`]: [200, detail({ state: 'DISCARDED' })] })
  openApp('/remits/r-1')

  expect((await screen.findByLabelText('How it adds up')).textContent).toContain('but the payment says $241.25')
  expect(screen.queryByRole('button', { name: 'It is a different payment' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Discard' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'The payer sends a corrected file')
  await userEvent.click(within(asked).getByRole('button', { name: 'Discard' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ reason: 'The payer sends a corrected file' })
  })
})

test('a suspect stands beside the one it may repeat', async () => {
  const suspect = detail({ state: 'DUPLICATE_SUSPECT', twinId: 'r-0' })
  const calls = serve({ ...base(suspect), [`POST ${API}/r-1/release`]: [200, detail({ state: 'CHECKED' })] })
  openApp('/remits/r-1')

  expect(await screen.findByText('Same claims: 2 of 2')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Open the earlier one' }).getAttribute('href')).toBe('/remits/r-0')
  await userEvent.click(screen.getByRole('button', { name: 'It is a different payment' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'The payer confirmed two payments')
  await userEvent.click(within(asked).getByRole('button', { name: 'It is a different payment' }))

  await waitFor(() => {
    expect(calls.some(({ method, url }) => method === 'POST' && url.endsWith('/release'))).toBe(true)
  })
})

test('who only reads sees no button', async () => {
  serve(base(detail({ state: 'DUPLICATE_SUSPECT', twinId: 'r-0' }), reader))
  openApp('/remits/r-1')

  expect(await screen.findByText('Same claims: 2 of 2')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Discard' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'It is a different payment' })).toBeNull()
})

test('an administrator says whose payment it is', async () => {
  const unknown = detail({ state: 'HELD', reason: 'PAYEE_UNKNOWN', practiceId: undefined }, { issues: [{ code: 'PAYEE_UNKNOWN' }] })
  const both = { ...ADMIN, permissions: ['remittance.read', 'edi.partner.write'] } as typeof ADMIN
  const calls = serve({ ...base(unknown, both), [`POST ${API}/r-1/assign`]: [200, detail({ state: 'CHECKED' })] })
  openApp('/remits/r-1')

  await userEvent.click(await screen.findByRole('combobox', { name: 'Practice' }))
  await userEvent.click(await screen.findByText(QFP.name))
  await userEvent.click(screen.getByRole('button', { name: 'Assign' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'The new number of this practice')
  await userEvent.click(within(asked).getByRole('button', { name: 'Assign' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ practiceId: QFP.id, reason: 'The new number of this practice' })
  })
})

test('a payment that got its practice no longer asks for one', async () => {
  serve(base(detail({}, { issues: [{ code: 'PAYEE_UNKNOWN' }] })))
  openApp('/remits/r-1')

  expect(await screen.findByText('Every claim went to the ledger once.')).toBeTruthy()
  expect(screen.queryByText('Payee not known.')).toBeNull()
})

test('the list is searched by the exact amount', async () => {
  const calls = serve({ ...base(detail()), [`GET ${API}?totalCents=23125`]: [200, { items: [PAID] }] })
  openApp('/remits?amount=231.25')
  expect(await screen.findByRole('link', { name: PAID.trace })).toBeTruthy()
  expect(calls.some(({ url }) => url === `${API}?totalCents=23125`)).toBe(true)
  cleanup()

  openApp('/remits?amount=many')
  expect((await screen.findByRole('alert')).textContent).toBe('Write an amount like 1234.50.')
})

test('a released payment says how far the ledger is', async () => {
  const me = { ...ADMIN, permissions: ['remittance.read', 'posting.read'] } as typeof ADMIN
  const posting = { remittanceId: 'r-1', practiceId: QFP.id, trace: PAID.trace, paymentDate: PAID.paymentDate, totalCents: 23125, claimCount: 2, staged: 2, posted: 1, parked: 1, state: 'POSTED_WITH_EXCEPTIONS' }
  serve({ ...base(detail(), me), 'GET /api/ledger/v1/postings/r-1': [200, posting] })
  openApp('/remits/r-1')

  const bar = await screen.findByRole<HTMLProgressElement>('progressbar', { name: '1 of 2 claims booked' })
  expect([bar.value, bar.max]).toEqual([1, 2])
  expect(screen.getByRole('link', { name: '1 claim waits for a person' }).getAttribute('href')).toBe('/posting/exceptions')
  expect(screen.getByText('No deposit is known yet.')).toBeTruthy()
})

const inLedger = (state: string, more: object = {}) => ({ remittanceId: 'r-1', practiceId: QFP.id, trace: PAID.trace, paymentDate: PAID.paymentDate, totalCents: 23125, claimCount: 2, staged: 2, posted: 2, parked: 0, state, ...more })

test('a whole payment leaves the ledger only when a second person agrees', async () => {
  const me = { ...ADMIN, permissions: ['remittance.read', 'posting.read', 'unpost.read', 'unpost.write'] } as typeof ADMIN
  const calls = serve({ ...base(detail(), me), 'GET /api/ledger/v1/postings/r-1': [200, inLedger('POSTED')], 'POST /api/ledger/v1/postings/r-1/unpost': [202, {}] })
  openApp('/remits/r-1')

  await userEvent.click(await screen.findByRole('button', { name: 'Unpost the payment' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'It came twice from the payer')
  await userEvent.click(within(asked).getByRole('button', { name: 'Unpost the payment' }))
  expect(await screen.findByText(/a second person has to agree/)).toBeTruthy()
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ reason: 'It came twice from the payer' })
})

test.each([
  ['UNPOSTING', 'This payment is being taken out of the ledger.'],
  ['UNPOSTED', 'This payment was taken out of the ledger. Nothing of it counts any more.'],
])('a payment that is %s says so and waits for no deposit', async (state, words) => {
  const me = { ...ADMIN, permissions: ['remittance.read', 'posting.read', 'unpost.write'] } as typeof ADMIN
  serve({ ...base(detail(), me), 'GET /api/ledger/v1/postings/r-1': [200, inLedger(state, { parked: 1 })] })
  openApp('/remits/r-1')
  expect(await screen.findByText(words)).toBeTruthy()
  expect(screen.queryByText('No deposit is known yet.')).toBeNull()
  expect(screen.queryByRole('progressbar')).toBeNull()
  expect(screen.queryByRole('link', { name: '1 claim waits for a person' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Unpost the payment' })).toBeNull()
})
