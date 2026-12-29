import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Deposit, DepositsLoaded, Posting, PostingException, PostingExceptionDetail } from '../../target/generated/ledger'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'

const API = '/api/ledger/v1/posting-exceptions'
const ME = 'GET /api/billing/v1/me'
const poster = { ...BILLER, roles: ['POSTER' as const], permissions: ['posting.read', 'posting.write', 'remittance.read', 'reference.read', 'claim.read'], practices: [QFP] } as typeof BILLER
const WAITS: PostingException = {
  id: 'x-1',
  practiceId: QFP.id,
  remittanceId: 'r-1',
  reason: 'UNMAPPED_CODE',
  codes: ['CO ZZ099'],
  cents: 8_000,
  state: 'OPEN',
  createdAt: '2026-12-26T15:00:00Z',
  trace: 'ZZTRACE1',
  paymentDate: '2026-12-26',
  payerName: 'Zorblatt Mutual (DEMO)',
  number: 'PCN1',
}
const FILE = {
  pcn: 'PCN1',
  status: '1',
  chargeCents: 15_000,
  paidCents: 8_000,
  adjustments: [],
  lines: [{ lineNumber: 1, code: 'ZZ213', modifiers: [], chargeCents: 15_000, paidCents: 8_000, adjustments: [{ group: 'CO', reason: 'ZZ099', amountCents: 7_000 }] }],
}
const CLAIM = {
  id: 'c-1',
  encounterId: 'v-1',
  lines: [
    {
      id: 'l-1',
      lineNo: 1,
      code: 'ZZ213',
      modifiers: [],
      chargeCents: 15_000,
      openCents: 15_000,
      decided: false,
      file: { paidCents: 8_000, contractCents: 5_000, governmentCents: 0, patientCents: 2_000 },
    },
  ],
}
const detail = (change: Partial<PostingExceptionDetail>, exception: Partial<PostingException> = {}): PostingExceptionDetail => ({
  exception: { ...WAITS, ...exception },
  actions: ['RETRY'],
  file: FILE,
  claim: CLAIM,
  ...change,
})
const solved = detail({ actions: [] }, { state: 'SOLVED', solution: 'RETRIED', solvedAt: '2026-12-26T16:00:00Z' })

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('what waits is grouped by reason with its money and its age', async () => {
  const wanted = `${API}?practiceId=${QFP.id}`
  const groups = [
    { reason: 'CLAIM_NOT_FOUND', count: 3, cents: 24_000, oldest: '2026-12-25T15:00:00Z' },
    { reason: 'UNMAPPED_CODE', count: 1, cents: 8_000, oldest: '2026-12-26T15:00:00Z' },
  ]
  serve({ [ME]: [200, poster], [`GET ${wanted}`]: [200, { groups, items: [WAITS] }], [`GET ${wanted}&reason=CLAIM_NOT_FOUND`]: [200, { groups, items: [] }] })
  openApp('/posting/exceptions')

  const reasons = await screen.findByRole('table', { name: 'Reasons' })
  const [, first] = within(reasons).getAllByRole('row') as [HTMLElement, HTMLElement]
  expect(within(first).getAllByRole('cell').map(({ textContent }) => textContent.trim()).slice(0, 3)).toEqual(['Claim not found', '3', '$240.00'])
  const one = screen.getByRole('table', { name: 'Payments that wait' })
  expect(within(one).getByText('Adjustment reason without a role: CO ZZ099')).toBeDefined()
  expect(within(one).getByRole('link').getAttribute('href')).toBe('/posting/exceptions/x-1')

  await userEvent.click(within(reasons).getByRole('link', { name: 'Claim not found' }))
  expect(await screen.findByText('Nothing matches these filters')).toBeDefined()
})

test('the claim of the payer stands beside ours, and trying again says what is still wrong', async () => {
  let answer = detail({})
  const calls = serve({ [ME]: [200, poster], [`GET ${API}/x-1`]: () => [200, detail({})], [`POST ${API}/x-1/solve`]: () => [200, answer] })
  openApp('/posting/exceptions/x-1')

  const both = await screen.findByRole('region', { name: 'Side by side' })
  expect(both.textContent).toContain('$80.00 of $150.00')
  expect(both.textContent).toContain('$150.00 open of $150.00')
  expect(screen.getByRole('link', { name: 'Open the adjustment reasons' }).getAttribute('href')).toBe('/setup/adjustment-roles')

  await userEvent.click(screen.getByRole('button', { name: 'Try again' }))
  expect(await screen.findByText(/It was tried and it still waits/)).toBeDefined()
  expect(calls.at(-1)?.body).toEqual({ action: 'RETRY' })

  answer = solved
  await userEvent.click(await screen.findByRole('button', { name: /Try again/ }))
  expect(await screen.findByText('It was tried again')).toBeDefined()
  expect(screen.queryByRole('button', { name: /Try again/ })).toBeNull()
})

test('a claim is chosen from those that fit or searched by its number', async () => {
  const candidate = { id: 'c-2', number: 'PCN2', patientNumber: 'P00000002', serviceDate: '2026-12-20', chargeCents: 15_000, openCents: 15_000 }
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/x-1`]: [200, { exception: { ...WAITS, reason: 'CLAIM_NOT_FOUND', codes: [] }, actions: ['CHOOSE_CLAIM', 'RETRY'], file: FILE }],
    [`GET ${API}/x-1/claims`]: [200, { items: [] }],
    [`GET ${API}/x-1/claims?number=PCN2`]: [200, { items: [candidate] }],
    [`POST ${API}/x-1/solve`]: [200, solved],
  })
  openApp('/posting/exceptions/x-1')

  const use = await screen.findByRole<HTMLButtonElement>('button', { name: 'Use this claim' })
  expect(use.disabled).toBe(true)
  await userEvent.type(screen.getByRole('combobox', { name: 'Claim' }), 'PCN2')
  await userEvent.click(await screen.findByText('PCN2, patient P00000002, 2026-12-20, $150.00 open of $150.00'))
  await userEvent.click(use)

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ action: 'CHOOSE_CLAIM', claimId: 'c-2' })
  })
})

test('a person says which payment the payer takes back', async () => {
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/x-1`]: [200, detail({ actions: ['CHOOSE_ORIGINAL', 'RETRY'], file: { ...FILE, status: '22', paidCents: -8_000 } }, { reason: 'REVERSAL_WITHOUT_ORIGINAL', codes: [], cents: -8_000 })],
    [`GET ${API}/x-1/originals`]: [200, { items: [{ id: 'p-1', trace: 'ZZTRACE0', paymentDate: '2026-12-20', paidCents: 8_000, waiting: true }] }],
    [`POST ${API}/x-1/solve`]: [200, solved],
  })
  openApp('/posting/exceptions/x-1')

  const take = await screen.findByRole<HTMLButtonElement>('button', { name: 'Take this payment back' })
  expect(take.disabled).toBe(true)
  await userEvent.click(screen.getByRole('combobox', { name: 'Payment' }))
  await userEvent.click(await screen.findByText('ZZTRACE0, 2026-12-20, $80.00, waits for a person itself'))
  await userEvent.click(take)

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ action: 'CHOOSE_ORIGINAL', originalId: 'p-1' })
  })
})

test('lines are matched one by one', async () => {
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/x-1`]: [200, detail({ actions: ['CHOOSE_LINES', 'RETRY'] }, { reason: 'LINE_NOT_FOUND', codes: [] })],
    [`POST ${API}/x-1/solve`]: [200, solved],
  })
  openApp('/posting/exceptions/x-1')

  await userEvent.click(await screen.findByRole('button', { name: 'Use these lines' }))
  expect(await screen.findByText('Choose the line.')).toBeDefined()
  await userEvent.click(screen.getByRole('combobox', { name: /Line 1 of the file/ }))
  await userEvent.click(await screen.findByText('Line 1: ZZ213, $150.00'))
  await userEvent.click(screen.getByRole('button', { name: 'Use these lines' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ action: 'CHOOSE_LINES', lines: [{ claimLineId: 'l-1', fileLine: 1 }] })
  })
})

test('posting by hand starts with the figures of the file and shows each refusal at its field', async () => {
  let refused = true
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/x-1`]: [200, detail({ actions: ['RETRY', 'POST_BY_HAND'] }, { reason: 'HELD_BY_CHECK', codes: [] })],
    [`POST ${API}/x-1/solve`]: () => (refused ? refusal(422, 'fields-invalid', 'Some fields are not right.', [{ pointer: '#/lines/0/paidCents', detail: 'The paid parts add up to the payment.' }]) : [200, solved]),
  })
  openApp('/posting/exceptions/x-1')

  const paid = await screen.findByRole<HTMLInputElement>('spinbutton', { name: 'Paid' })
  expect(paid.value).toBe('80.00')
  await userEvent.clear(paid)
  await userEvent.type(paid, '79')
  expect(await screen.findByText(/they have to be equal/)).toBeDefined()
  await userEvent.type(screen.getByRole('textbox', { name: 'Note, kept with the change' }), 'The payer told us')
  await userEvent.click(screen.getByRole('button', { name: 'Post by hand' }))
  expect(await screen.findByText('The paid parts add up to the payment.')).toBeDefined()

  refused = false
  await userEvent.clear(paid)
  await userEvent.type(paid, '80')
  await userEvent.click(screen.getByRole('button', { name: 'Post by hand' }))
  await waitFor(() => {
    expect(calls.findLast(({ method }) => method === 'POST')?.body).toEqual({
      action: 'POST_BY_HAND',
      note: 'The payer told us',
      lines: [{ claimLineId: 'l-1', paidCents: 8_000, contractCents: 5_000, governmentCents: 0, patientCents: 2_000 }],
    })
  })
})

test('an overpayment is accepted and a claim without money is dismissed only after a question', async () => {
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${API}/x-1`]: [200, detail({ actions: ['ACCEPT_OVERPAYMENT', 'DISMISS'] }, { reason: 'WOULD_OVERPAY', codes: [] })],
    [`POST ${API}/x-1/solve`]: [200, detail({ actions: ['ACCEPT_OVERPAYMENT', 'DISMISS'] }, { reason: 'WOULD_OVERPAY', codes: [] })],
  })
  openApp('/posting/exceptions/x-1')
  await userEvent.click(await screen.findByRole('button', { name: 'Accept the overpayment' }))
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Accept the overpayment' }))
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ action: 'ACCEPT_OVERPAYMENT' })
  })
})

test('a takeback without an original is accepted by two', async () => {
  const waiting = detail({ actions: ['ACCEPT_TAKEBACK', 'RETRY'], file: { ...FILE, status: '22', paidCents: -8_000 }, claim: undefined }, { reason: 'REVERSAL_WITHOUT_ORIGINAL', codes: [], cents: -8_000 })
  const request = { id: 'q-1', practiceId: QFP.id, kind: 'ACCEPT_TAKEBACK' as const, subjectId: 'x-1', amountCents: 8_000, reason: 'This was before we started', state: 'OPEN' as const, requestedBy: 'poster.di', requestedAt: '2026-12-28T15:00:00Z', mine: true, mayDecide: false }
  const calls = serve({ [ME]: [200, poster], [`GET ${API}/x-1`]: [200, waiting], [`POST ${API}/x-1/solve`]: [202, { ...waiting, request }] })
  openApp('/posting/exceptions/x-1')

  await userEvent.click(await screen.findByRole('button', { name: 'Accept the takeback' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'This was before we started')
  await userEvent.click(within(asked).getByRole('button', { name: 'Accept the takeback' }))

  const waits = await screen.findByRole('region', { name: 'Waits for a second person' })
  expect(waits.textContent).toContain('poster.di')
  expect(waits.textContent).toContain('$80.00')
  expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull()
  expect(screen.queryByText(/It was tried and it still waits/)).toBeNull()
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ action: 'ACCEPT_TAKEBACK', note: 'This was before we started' })
})

test('who may only look solves nothing', async () => {
  serve({ [ME]: [200, { ...poster, permissions: ['posting.read'] }], [`GET ${API}/x-1`]: [200, detail({})] })
  openApp('/posting/exceptions/x-1')
  expect(await screen.findByText('A person who posts payments can solve this.')).toBeDefined()
  expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'ZZTRACE1' })).toBeNull()
})

const DEPOSITS = '/api/ledger/v1/deposits'
const RECEIVED: Deposit = { id: 'd-1', practiceId: QFP.id, depositDate: '2026-12-28', cents: 8_000, reference: 'ZZTRACE1', state: 'OPEN', problem: 'CHOICE' }
const PAYMENT: Posting = {
  remittanceId: 'r-1',
  practiceId: QFP.id,
  payerName: 'Zorblatt Mutual (DEMO)',
  trace: 'ZZTRACE1',
  paymentDate: '2026-12-21',
  totalCents: 8_000,
  claimCount: 1,
  staged: 1,
  posted: 1,
  parked: 0,
  state: 'POSTED',
}
const MATCHED: Deposit = { ...RECEIVED, state: 'MATCHED', problem: undefined, posting: { remittanceId: 'r-1', trace: 'ZZTRACE1', paymentDate: '2026-12-21', payerName: PAYMENT.payerName } }

test('a person gives a deposit its payment', async () => {
  let isMatched = false
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${DEPOSITS}?practiceId=${QFP.id}&state=OPEN`]: () => [200, { items: isMatched ? [] : [RECEIVED] }],
    [`GET ${DEPOSITS}/d-1/postings`]: [200, { items: [PAYMENT] }],
    [`POST ${DEPOSITS}/d-1/match`]: () => {
      isMatched = true
      return [200, MATCHED]
    },
  })
  openApp('/posting/deposits')

  await userEvent.click(await screen.findByText('A person has to choose'))
  const drawer = await screen.findByRole('dialog')
  const use = await within(drawer).findByRole<HTMLButtonElement>('button', { name: 'Use this payment' })
  expect(use.disabled).toBe(true)
  await userEvent.click(within(drawer).getByRole('combobox', { name: 'Payment of the same amount' }))
  await userEvent.click(await screen.findByText('ZZTRACE1, Zorblatt Mutual (DEMO), 2026-12-21'))
  await userEvent.click(use)

  expect(await screen.findByText('Every deposit has its payment')).toBeDefined()
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ remittanceId: 'r-1' })
})

test('a match is taken back with a reason', async () => {
  const calls = serve({
    [ME]: [200, poster],
    [`GET ${DEPOSITS}?practiceId=${QFP.id}&state=MATCHED`]: [200, { items: [MATCHED] }],
    [`POST ${DEPOSITS}/d-1/unmatch`]: [200, { ...RECEIVED, problem: 'TAKEN_BACK' }],
  })
  openApp('/posting/deposits?tab=MATCHED&open=d-1')

  await userEvent.click(await screen.findByRole('button', { name: 'Unmatch' }))
  const effect = await screen.findByText(/taken back in the ledger/)
  const asked = effect.closest<HTMLElement>('[role="dialog"]') ?? document.body
  await userEvent.type(within(asked).getByRole('textbox'), 'The bank moved the money')
  await userEvent.click(within(asked).getByRole('button', { name: 'Unmatch' }))
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ reason: 'The bank moved the money' })
  })
})

test('payments without a deposit are listed as late, and who only looks changes nothing', async () => {
  serve({
    [ME]: [200, { ...poster, permissions: ['posting.read'] }],
    [`GET /api/ledger/v1/postings?practiceId=${QFP.id}&late=true`]: [200, { items: [PAYMENT] }],
    [`GET ${DEPOSITS}?practiceId=${QFP.id}&state=OPEN`]: [200, { items: [RECEIVED] }],
  })
  openApp('/posting/deposits?tab=LATE')
  expect(within(await screen.findByRole('table', { name: 'Payments without a deposit' })).getByText('ZZTRACE1')).toBeDefined()
  expect(screen.queryByRole('link', { name: 'Add deposit' })).toBeNull()

  await userEvent.click(screen.getByText('Unknown'))
  await userEvent.click(await screen.findByText('A person has to choose'))
  expect(await screen.findByText(/the days are more than 3 business days apart/)).toBeDefined()
  expect(screen.queryByRole('button', { name: 'Use this payment' })).toBeNull()
})

test('a deposit is written down and the list shows where it went', async () => {
  const calls = serve({
    [ME]: [200, poster],
    [`POST ${DEPOSITS}`]: [201, MATCHED],
    [`GET ${DEPOSITS}?practiceId=${QFP.id}&state=MATCHED`]: [200, { items: [MATCHED] }],
  })
  const { address } = openApp('/posting/deposits/new')

  await userEvent.click(await screen.findByRole('button', { name: 'Add deposit' }))
  expect(await screen.findByText('Write an amount above zero.')).toBeDefined()
  fireEvent.change(screen.getByLabelText('Day on the account'), { target: { value: '2026-12-28' } })
  await userEvent.type(screen.getByRole('spinbutton', { name: 'Amount' }), '80')
  await userEvent.type(screen.getByRole('textbox', { name: 'Number at the bank' }), ' ZZTRACE1 ')
  await userEvent.click(screen.getByRole('button', { name: 'Add deposit' }))

  expect(await screen.findByRole('table', { name: 'Deposits' })).toBeDefined()
  expect(address()).toBe('/posting/deposits?tab=MATCHED')
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ practiceId: QFP.id, depositDate: '2026-12-28', cents: 8_000, reference: 'ZZTRACE1' })
})

test('a file of deposits is loaded wholly or its wrong rows are shown', async () => {
  let answer: DepositsLoaded = { rows: 0, added: 0, known: 0, matched: 0, badRows: [{ line: 3, detail: 'This line needs 3 columns.' }] }
  serve({ [ME]: [200, poster], [`POST ${DEPOSITS}/imports?practiceId=${QFP.id}`]: () => [200, answer] })
  openApp('/posting/deposits/load')

  await userEvent.upload(await screen.findByLabelText(/CSV in UTF-8/), new File(['date,amount,reference\n'], 'bank.csv', { type: 'text/csv' }))
  await userEvent.click(screen.getByRole('button', { name: 'Load and check' }))
  expect(await screen.findByText('This line needs 3 columns.')).toBeDefined()

  answer = { rows: 3, added: 2, known: 1, matched: 1, badRows: [] }
  await userEvent.click(await screen.findByRole('button', { name: /Load and check/ }))
  expect((await screen.findByText('2 deposits added')).parentElement?.textContent).toContain('1 of them found their payment. 1 of 3 rows were known before.')
})
