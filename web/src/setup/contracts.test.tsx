import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Contract, ContractTerm, FeeSchedule, PriceQuote } from '../../target/generated/billing'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'
import { contentOf, reductionsOf, stepWords, valuesOf } from './prices'

const API = '/api/billing/v1'
const PAYER = { id: 'p-1', electronicId: 'ZZPAY01', name: 'Zorblatt Mutual (DEMO)', kind: 'COMMERCIAL', claimFilingIndicator: 'ZC', supportsAttachments: true, status: 'ACTIVE', version: 0 }
const SCHEDULE: FeeSchedule = { id: 's-1', payerId: 'p-1', payerName: PAYER.name, name: 'Demo fees', version: '2026', firstDay: '2026-01-01', status: 'UPLOADED', rows: 0, badRows: [] }
const FEES: ContractTerm = { priority: 10, codes: ['ZZ1*'], method: 'FEE_SCHEDULE', feeScheduleId: 's-1', percent: '110', lesserOfCharge: true, multipleProcedureGroup: 'A' }
const FLAT: ContractTerm = { priority: 20, codes: ['ZZ301', 'ZZ302'], method: 'FLAT', flatCents: 1250, lesserOfCharge: false }
const DRAFT: Contract = {
  head: { id: 'k-1', practiceId: QFP.id, practiceCode: 'QFP', payerId: 'p-1', payerName: PAYER.name, name: 'QFP-ZZPAY01', version: 2, firstDay: '2026-07-01', status: 'DRAFT', revision: 3 },
  reductions: ['100', '50'],
  terms: [FEES, FLAT],
  feeScheduleNames: { 's-1': 'Demo fees 2026' },
}
const ACTIVE: Contract = { ...DRAFT, head: { ...DRAFT.head, status: 'ACTIVE', revision: 4 } }
const QUOTE: PriceQuote = {
  contractId: 'k-1',
  lines: [
    {
      expectedCents: 22000,
      steps: [
        { kind: 'CONTRACT', inputs: ['QFP-ZZPAY01', '2', 'k-1'] },
        { kind: 'TERM', inputs: ['10', 'FEE_SCHEDULE', '110', 's-1'] },
        { kind: 'FEE', inputs: ['ZZ101', '', ''], result: '100.00' },
        { kind: 'BASE', inputs: ['100', '1.1', '2'], result: '220' },
        { kind: 'ROUNDED', inputs: ['220'], result: '220.00' },
        { kind: 'CHARGE', inputs: ['300.00', '220.00'], result: '220.00' },
      ],
    },
    { reason: 'NO_TERM', steps: [{ kind: 'CONTRACT', inputs: ['QFP-ZZPAY01', '2', 'k-1'] }] },
  ],
}
const manager = { ...BILLER, roles: ['BILLING_MANAGER' as const], permissions: ['reference.read', 'contract.read', 'contract.write', 'feeschedule.read', 'feeschedule.write'] } as typeof BILLER
const reader = { ...manager, permissions: ['contract.read', 'feeschedule.read'] } as typeof BILLER
const LISTS = `${API}/contracts?practiceId=${QFP.id}&payerId=p-1&limit=100`
const BASE = {
  [`GET ${API}/me`]: [200, manager],
  [`GET ${API}/payers`]: [200, { items: [PAYER] }],
  [`GET ${API}/contracts`]: [200, { items: [DRAFT.head] }],
  [`GET ${API}/contracts/k-1`]: [200, DRAFT],
  [`GET ${LISTS}`]: [200, { items: [DRAFT.head] }],
  [`GET ${API}/fee-schedules`]: [200, { items: [SCHEDULE] }],
  [`GET ${API}/fee-schedules?limit=100&payerId=p-1`]: [200, { items: [SCHEDULE] }],
  [`GET ${API}/fee-schedules/s-1`]: [200, SCHEDULE],
} satisfies Parameters<typeof serve>[0]

async function pick(label: string, option: string) {
  await userEvent.click(screen.getByRole('combobox', { name: label }))
  await userEvent.click(await waitFor(() => document.querySelector<HTMLElement>(`.ant-select-item-option[title="${option}"]`) ?? Promise.reject(new Error(option))))
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('a contract that is read and saved again stays the same', () => {
  const { name, firstDay } = DRAFT.head
  expect(contentOf(valuesOf(DRAFT))).toEqual({ name, firstDay, reductions: ['100', '50'], terms: DRAFT.terms })
  expect(contentOf({ ...valuesOf(DRAFT), reductions: ' 100,50  25 ' }).reductions).toEqual(['100', '50', '25'])
})

test('every step is told in words', () => {
  expect(stepWords({ kind: 'TERM', inputs: ['20', 'FLAT', '12.50'] })).toBe('Term 20: 12.50 for each unit')
  expect(stepWords({ kind: 'TERM', inputs: ['30', 'PERCENT_OF_CHARGE', '62.5'] })).toBe('Term 30: 62.5% of the charge')
  expect(stepWords({ kind: 'FEE', inputs: ['ZZ101', 'Z1', '11'] })).toBe('Fee of ZZ101 with modifier Z1 at place 11')
  expect(stepWords({ kind: 'REDUCTION', inputs: ['90', '0.5', '2'] })).toBe('Number 2 by amount in its group: 90 × 0.5')
  expect([reductionsOf(['100']), reductionsOf(['100', '50', '25'])]).toEqual(['100% for every procedure', '100% for the first, 50%, then 25% for the ones after it'])
})

test('a contract shows its terms, and a draft is put in use over the version that was read', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/contracts/k-1/activate`]: [200, ACTIVE] })
  const app = openApp('/setup/contracts')
  await userEvent.click(await screen.findByRole('link', { name: 'QFP-ZZPAY01' }))

  const terms = await screen.findByRole('table', { name: 'Terms' })
  expect(app.address()).toBe('/setup/contracts/k-1')
  expect(within(terms).getByText('110% of Demo fees 2026')).toBeTruthy()
  expect(within(terms).getByText('12.50 for each unit')).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Try a price' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Use this contract' }))

  expect(await screen.findByRole('link', { name: 'Try a price' })).toBeTruthy()
  expect(calls.find(({ method }) => method === 'POST')?.headers.get('if-match')).toBe('"3"')
  expect(screen.queryByRole('button', { name: 'Save draft' })).toBeNull()
})

test('what was typed into one draft never reaches another one', async () => {
  const other: Contract = { ...DRAFT, head: { ...DRAFT.head, id: 'k-2', name: 'Other draft', version: 3 } }
  serve({ ...BASE, [`GET ${API}/contracts/k-2`]: [200, other], [`GET ${LISTS}`]: [200, { items: [other.head, DRAFT.head] }] })
  openApp('/setup/contracts/k-1')
  await userEvent.click(await screen.findByRole('link', { name: 'Other draft' }))
  await screen.findByRole('heading', { name: 'Other draft' })
  await userEvent.click(await screen.findByRole('link', { name: 'QFP-ZZPAY01' }))
  await screen.findByRole('heading', { name: 'QFP-ZZPAY01' })
  await userEvent.type(screen.getByLabelText('Name of the contract'), ' typed')
  await userEvent.click(await screen.findByRole('link', { name: 'Other draft' }))

  await screen.findByRole('heading', { name: 'Other draft' })
  expect(screen.getByLabelText<HTMLInputElement>('Name of the contract').value).toBe('Other draft')
})

test('a schedule outside the list is told by its name', async () => {
  serve({ ...BASE, [`GET ${API}/fee-schedules?limit=100&payerId=p-1`]: [200, { items: [] }] })
  openApp('/setup/contracts/k-1')

  const first = within(await screen.findByRole('group', { name: 'Term 1' }))
  expect(await first.findByText('Demo fees 2026')).toBeTruthy()
})

test('without any price there is no sum', async () => {
  serve({ ...BASE, [`GET ${API}/contracts/k-1`]: [200, ACTIVE], [`POST ${API}/pricing/quote`]: [200, { lines: [{ reason: 'NO_CONTRACT', steps: [] }] }] })
  openApp('/setup/contracts/k-1/try')
  await userEvent.type(await screen.findByLabelText('Code'), 'ZZ101')
  fireEvent.change(screen.getByLabelText('Charge of the line'), { target: { value: '10' } })
  await userEvent.click(screen.getByRole('button', { name: 'Show the price' }))

  const answer = await screen.findByRole('region', { name: 'Expected price' })
  expect(answer.textContent).toContain('No price: no contract is valid on this day.')
  expect(answer.textContent).not.toContain('$')
})

test('a reader sees a contract and cannot change it', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, reader] })
  openApp('/setup/contracts/k-1')

  await screen.findByRole('table', { name: 'Terms' })
  expect(screen.queryByRole('button', { name: 'Use this contract' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Save draft' })).toBeNull()
})

test('a draft is written with a term of each kind', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/contracts`]: [201, DRAFT] })
  const app = openApp('/setup/contracts/new')
  await screen.findByRole('heading', { name: 'Add contract' })
  await pick('Practice, stays for good', 'QFP Quillfeather Family Practice')
  await pick('Payer, stays for good', 'Zorblatt Mutual (DEMO) (ZZPAY01)')
  await userEvent.type(screen.getByLabelText('Name of the contract'), 'QFP-ZZPAY01')
  fireEvent.change(screen.getByLabelText('First day of service'), { target: { value: '2026-07-01' } })
  await pick('Fee schedule', 'Demo fees 2026')
  await userEvent.click(screen.getByRole('button', { name: 'Add term' }))
  const second = screen.getByRole('group', { name: 'Term 2' })
  fireEvent.mouseDown(within(second).getByRole('combobox', { name: 'Pays' }))
  const options = await waitFor(() => {
    const found = document.querySelectorAll<HTMLElement>('.ant-select-item-option[title="Fixed amount for each unit"]')
    return found.length > 0 ? found : Promise.reject(new Error('no option'))
  })
  await userEvent.click([...options].at(-1) as HTMLElement)
  fireEvent.change(await within(second).findByLabelText('Amount for each unit'), { target: { value: '12.50' } })
  await userEvent.click(screen.getByRole('button', { name: 'Save as draft' }))

  await waitFor(() => {
    expect(app.address()).toBe('/setup/contracts/k-1')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({
    practiceId: QFP.id,
    payerId: 'p-1',
    name: 'QFP-ZZPAY01',
    firstDay: '2026-07-01',
    reductions: ['100', '50'],
    terms: [
      { priority: 10, codes: ['*'], method: 'FEE_SCHEDULE', feeScheduleId: 's-1', percent: '100', lesserOfCharge: true },
      { priority: 20, codes: ['*'], method: 'FLAT', flatCents: 1250, lesserOfCharge: true },
    ],
  })
}, 20_000)

test('the next version copies the terms and asks for its first day', async () => {
  const calls = serve({ ...BASE, [`GET ${API}/contracts/k-1`]: [200, ACTIVE], [`POST ${API}/contracts`]: [201, DRAFT] })
  openApp('/setup/contracts/new?from=k-1')
  await screen.findByRole('heading', { name: 'Next version of QFP-ZZPAY01' })
  await userEvent.click(screen.getByRole('button', { name: 'Save as draft' }))
  expect((await screen.findAllByText('Write the first day.')).length).toBeGreaterThan(0)
  fireEvent.change(screen.getByLabelText('First day of service'), { target: { value: '2027-01-01' } })
  await userEvent.click(screen.getByRole('button', { name: 'Save as draft' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toMatchObject({ practiceId: QFP.id, payerId: 'p-1', firstDay: '2027-01-01', terms: DRAFT.terms })
  })
})

test('a refused term is marked at its own field', async () => {
  serve({ ...BASE, [`PUT ${API}/contracts/k-1`]: refusal(422, 'fields-invalid', 'Some fields are not right.', [{ pointer: '#/terms/1/flatCents', detail: 'Write an amount from 0 to 99999999.99.' }]) })
  openApp('/setup/contracts/k-1')
  await userEvent.click(await screen.findByRole('button', { name: 'Save draft' }))

  const second = await screen.findByRole('group', { name: 'Term 2' })
  expect(await within(second).findByText('Write an amount from 0 to 99999999.99.')).toBeTruthy()
})

test('a contract in use gets its last day', async () => {
  const calls = serve({ ...BASE, [`GET ${API}/contracts/k-1`]: [200, ACTIVE], [`POST ${API}/contracts/k-1/end`]: [200, { ...ACTIVE, head: { ...ACTIVE.head, lastDay: '2026-12-31', revision: 5 } }] })
  openApp('/setup/contracts/k-1')
  fireEvent.change(await screen.findByLabelText('Last day of service that it pays'), { target: { value: '2026-12-31' } })
  await userEvent.click(screen.getByRole('button', { name: 'Set the last day' }))

  expect(await screen.findByText('Last day saved')).toBeTruthy()
  const sent = calls.find(({ method }) => method === 'POST')
  expect([sent?.body, sent?.headers.get('if-match')]).toEqual([{ lastDay: '2026-12-31' }, '"4"'])
})

test('a price is shown with every step, and a line without one says why', async () => {
  const calls = serve({ ...BASE, [`GET ${API}/contracts/k-1`]: [200, ACTIVE], [`POST ${API}/pricing/quote`]: [200, QUOTE] })
  openApp('/setup/contracts/k-1/try')
  fireEvent.change(await screen.findByLabelText('Date of service'), { target: { value: '2026-07-01' } })
  await userEvent.type(screen.getByLabelText('Code'), 'ZZ101')
  fireEvent.change(screen.getByLabelText('Units'), { target: { value: '2' } })
  fireEvent.change(screen.getByLabelText('Charge of the line'), { target: { value: '300.00' } })
  await userEvent.click(screen.getByRole('button', { name: 'Add line' }))
  const second = within(screen.getByRole('group', { name: 'Line 2' }))
  await userEvent.type(second.getByLabelText('Code'), 'ZZ901')
  fireEvent.change(second.getByLabelText('Charge of the line'), { target: { value: '10' } })
  await userEvent.click(screen.getByRole('button', { name: 'Show the price' }))

  const answer = await screen.findByRole('region', { name: 'Expected price' })
  expect(answer.textContent).toContain('Expected $220.00')
  expect(answer.textContent).toContain('One line has no price and is not in this sum.')
  expect(answer.textContent).toContain('100 × 1.1 × 2')
  expect(answer.textContent).toContain('No price: no term of the contract covers this code.')
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({
    practiceId: QFP.id,
    payerId: 'p-1',
    serviceDate: '2026-07-01',
    lines: [
      { code: 'ZZ101', units: 2, chargeCents: 30000, modifiers: [] },
      { code: 'ZZ901', units: 1, chargeCents: 1000, modifiers: [] },
    ],
  })
})

test('a fee schedule is added, and its file is loaded and checked', async () => {
  const refused = { ...SCHEDULE, status: 'REFUSED' as const, badRows: [{ line: 4, detail: 'The same row is in the file twice.' }] }
  const answers = [refused, { ...SCHEDULE, status: 'CHECKED' as const, rows: 3 }]
  serve({ ...BASE, [`POST ${API}/fee-schedules`]: [201, SCHEDULE], [`POST ${API}/fee-schedules/s-1/file`]: () => [200, answers.shift()] })
  const app = openApp('/setup/fee-schedules')
  await userEvent.click(await screen.findByRole('link', { name: 'Add fee schedule' }))
  await screen.findByLabelText('Name')
  await pick('Payer, stays for good', 'Zorblatt Mutual (DEMO) (ZZPAY01)')
  await userEvent.type(screen.getByLabelText('Name'), 'Demo fees')
  await userEvent.type(screen.getByLabelText('Version'), '2026')
  fireEvent.change(screen.getByLabelText('First day of service'), { target: { value: '2026-01-01' } })
  await userEvent.click(screen.getByRole('button', { name: 'Go on to the file' }))

  await userEvent.upload(await screen.findByLabelText(/CSV in UTF-8/), new File(['x'], 'fees.csv', { type: 'text/csv' }))
  expect(app.address()).toBe('/setup/fee-schedules/s-1')
  await userEvent.click(await screen.findByRole('button', { name: /Load and check/ }))
  expect(await screen.findByText('Line 4')).toBeTruthy()
  await userEvent.click(await screen.findByRole('button', { name: /Load and check/ }))
  expect(await screen.findByText(/Every fee is right/)).toBeTruthy()
})
