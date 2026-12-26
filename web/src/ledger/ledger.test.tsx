import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Encounter } from '../../target/generated/billing'
import type { Entry, EntryRow, Period } from '../../target/generated/ledger'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'

const API = '/api/ledger/v1'
const ME = 'GET /api/billing/v1/me'
const finance = { ...BILLER, roles: ['FINANCE_MANAGER' as const], permissions: ['posting.read', 'period.read', 'period.approve', 'encounter.read'], practices: [QFP] } as typeof BILLER
const CHARGE: EntryRow = { id: 'e-1', kind: 'CHARGE', effectiveOn: '2026-12-20', postedAt: '2026-12-20T15:00:00Z', debitCents: 15_000, receivableCents: 15_000 }
const PAID: EntryRow = { id: 'e-2', kind: 'REMITTANCE', effectiveOn: '2026-12-26', postedAt: '2026-12-26T15:00:00Z', debitCents: 13_000, receivableCents: -13_000 }
const NOVEMBER: Period = { id: 'm-11', version: 0, month: '2026-11-01', state: 'OPEN', mayClose: true }
const DECEMBER: Period = { id: 'm-12', version: 0, month: '2026-12-01', state: 'OPEN', mayClose: false }

const cells = (row: HTMLElement) => within(row).getAllByRole('cell').map(({ textContent }) => textContent)

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('an entry shows each amount on its own side and that both sides are equal', async () => {
  const entry: Entry = {
    id: 'e-1',
    kind: 'CHARGE',
    effectiveOn: '2026-12-01',
    originalDate: '2026-11-30',
    postedAt: '2026-12-20T15:00:00Z',
    practiceId: QFP.id,
    encounterId: 'v-1',
    reversedByEntryId: 'e-9',
    lines: [
      { account: 'AR_INSURANCE', code: 1100, cents: 15_000, payerName: 'Zorblatt Mutual (DEMO)', serviceDate: '2026-11-30' },
      { account: 'CHARGES', code: 4000, cents: -15_000 },
    ],
  }
  serve({ [ME]: [200, finance], [`GET ${API}/entries/e-1`]: [200, entry] })
  openApp('/ledger/entries/e-1')

  const [, first, second] = within(await screen.findByRole('table', { name: 'Lines' })).getAllByRole('row') as [HTMLElement, HTMLElement, HTMLElement]
  expect(cells(first)).toEqual(['1100 Open at insurers', 'Zorblatt Mutual (DEMO)', 'Nov 30, 2026', '$150.00', '–'])
  expect(cells(second)).toEqual(['4000 Charges', '–', '–', '–', '$150.00'])
  expect(screen.getByText(/Debit less credit/).textContent).toBe('Debit less credit $0.00')
  expect(screen.getByText('Moved from')).toBeDefined()
  expect(screen.getByRole('link', { name: 'taken back by a second one' }).getAttribute('href')).toBe('/ledger/entries/e-9')
  expect(screen.getByRole('link', { name: 'Open visit' }).getAttribute('href')).toBe('/encounters/v-1')
})

test('the journal is narrowed by account and day', async () => {
  const wanted = `${API}/entries?practiceId=${QFP.id}`
  const calls = serve({ [ME]: [200, finance], [`GET ${wanted}`]: [200, { items: [CHARGE] }], [`GET ${wanted}&account=BANK&from=2026-12-01`]: [200, { items: [] }] })
  openApp('/ledger/entries')
  expect((await screen.findByRole('link', { name: 'Dec 20, 2026' })).getAttribute('href')).toBe('/ledger/entries/e-1')
  cleanup()

  openApp('/ledger/entries?account=BANK&from=2026-12-01')
  expect(await screen.findByText('Nothing matches these filters')).toBeDefined()
  expect(calls.at(-1)?.url).toBe(`${wanted}&account=BANK&from=2026-12-01`)
})

test('a month that is over is closed, and one that runs is not offered', async () => {
  const months = `GET ${API}/periods?practiceId=${QFP.id}`
  let november = NOVEMBER
  const calls = serve({
    [ME]: [200, finance],
    [months]: () => [200, { items: [DECEMBER, november] }],
    [`POST ${API}/periods/m-11/close`]: () => {
      november = { ...NOVEMBER, version: 1, state: 'CLOSED', mayClose: false, closedAt: '2026-12-26T10:00:00Z' }
      return [200, november]
    },
  })
  openApp('/ledger/periods?open=m-12')
  expect(await screen.findByText('This month can be closed when it is over.')).toBeDefined()
  cleanup()

  openApp('/ledger/periods?open=m-11')
  await userEvent.click(await screen.findByRole('button', { name: 'Close month' }))
  expect(await screen.findByText('Close month: November 2026')).toBeDefined()
  const effect = await screen.findByText(/counts for the first day of the next open month/)
  await userEvent.click(within(effect.closest<HTMLElement>('[role="dialog"]') ?? document.body).getByRole('button', { name: 'Close month' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.headers.get('If-Match')).toBe('"0"')
  })
  expect(await screen.findByRole('button', { name: 'Open again' })).toBeDefined()
})

test('who may only look closes nothing', async () => {
  serve({ [ME]: [200, { ...finance, permissions: ['period.read'] }], [`GET ${API}/periods?practiceId=${QFP.id}`]: [200, { items: [NOVEMBER] }] })
  openApp('/ledger/periods?open=m-11')
  expect(await screen.findByText(/A finance manager closes a month/)).toBeDefined()
  expect(screen.queryByRole('button', { name: 'Close month' })).toBeNull()
})

const VISIT: Encounter = {
  id: 'v-1',
  version: 4,
  state: 'FINALIZED',
  practiceId: QFP.id,
  patientId: 'w-1',
  patientNumber: 'P00000001',
  firstName: 'Wobble',
  lastName: 'Testerson',
  providerId: 'd-1',
  providerName: 'Mira Quillfeather',
  serviceDate: '2026-12-20',
  placeOfService: '11',
  diagnoses: ['ZZD01'],
  lines: [],
  selfPay: false,
}
const OF_VISIT = `practiceId=${QFP.id}&encounterId=v-1`
const balances = (account: string) => `GET ${API}/balances?practiceId=${QFP.id}&encounterId=v-1&account=${account}&limit=100`

test('the balance of a visit runs from its first entry to now', async () => {
  serve({
    [ME]: [200, finance],
    ['GET /api/billing/v1/encounters/v-1']: [200, VISIT],
    [`GET ${API}/entries?${OF_VISIT}&limit=100`]: [200, { items: [PAID, CHARGE] }],
    [balances('AR_INSURANCE')]: [200, { items: [500, 1_500].map((cents) => ({ account: 'AR_INSURANCE', cents, payerName: 'Zorblatt Mutual (DEMO)' })) }],
    [balances('AR_PATIENT')]: [200, { items: [] }],
  })
  openApp('/encounters/v-1')
  await userEvent.click(await screen.findByText('Balance'))

  const [, first, second] = within(await screen.findByRole('table', { name: 'Balance of the visit' })).getAllByRole('row') as [HTMLElement, HTMLElement, HTMLElement]
  expect(cells(first)).toEqual(['Dec 20, 2026', 'Charge', '$150.00', '–', '$150.00'])
  expect(cells(second)).toEqual(['Dec 26, 2026', 'Remittance', '–', '$130.00', '$20.00'])
  expect(screen.getByText(/Open now/).textContent).toBe('Open now $20.00')
  expect((await screen.findByText('Zorblatt Mutual (DEMO)')).nextElementSibling?.textContent).toBe('$20.00')
})

test('a part of the entries is not summed up', async () => {
  serve({
    [ME]: [200, finance],
    ['GET /api/billing/v1/encounters/v-1']: [200, VISIT],
    [`GET ${API}/entries?${OF_VISIT}&limit=100`]: [200, { items: [PAID], next: 'n' }],
    [balances('AR_INSURANCE')]: [200, { items: [] }],
    [balances('AR_PATIENT')]: [200, { items: [] }],
  })
  openApp('/encounters/v-1?part=balance')
  expect(await screen.findByText(/there is no running balance/)).toBeDefined()
  expect(within(screen.getByRole('table', { name: 'Balance of the visit' })).queryByRole('columnheader', { name: 'Balance' })).toBeNull()
  expect(screen.queryByText(/Open now/)).toBeNull()
})

test('a coder sees no balance, and a failure is said', async () => {
  serve({ [ME]: [200, { ...finance, permissions: ['encounter.read'] }], ['GET /api/billing/v1/encounters/v-1']: [200, VISIT] })
  openApp('/encounters/v-1?part=balance')
  expect(await screen.findByText('Who gave the service')).toBeDefined()
  expect(screen.queryByRole('radio', { name: 'Balance' })).toBeNull()
  cleanup()

  serve({ [ME]: [200, finance], ['GET /api/billing/v1/encounters/v-1']: [200, VISIT], [`GET ${API}/entries?${OF_VISIT}&limit=100`]: refusal(404, 'not-found', 'Not found.') })
  openApp('/encounters/v-1?part=balance')
  expect(await screen.findByText('The balance of the visit could not be loaded')).toBeDefined()
})
