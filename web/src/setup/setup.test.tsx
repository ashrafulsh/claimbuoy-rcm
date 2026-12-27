import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { AdjustmentRole, CodeSet, Payer, PayerRule, Provider } from '../../target/generated/billing'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'
import { dayIn, filingLimit, phaseOf, timelineOf } from './rules'

const API = '/api/billing/v1'
const PAYER: Payer = { id: 'p-1', electronicId: 'ZZPAY01', name: 'Zorblatt Mutual (DEMO)', kind: 'COMMERCIAL', claimFilingIndicator: 'ZC', supportsAttachments: true, status: 'ACTIVE', version: 4 }
const RULE: PayerRule = {
  id: 'r-2',
  firstDay: '2026-07-01',
  filingUnit: 'DAY',
  filingValue: 90,
  secondaryFilingBasis: 'PRIMARY_REMIT_DATE',
  correctedClaimPolicy: 'FREQ_7_8',
  correctedFilingDays: 180,
  priorAuthRoute: 'FHIR',
  authRequiredFor: ['ZZ3*'],
  authUrgentHours: 72,
  appealLevels: [{ days: 180, basis: 'SENT' }],
  noticePresumedDays: 0,
  fileAnswerHours: 24,
  claimAnswerDays: 3,
  decisionDays: 21,
  omitsPatientShareInReversal: false,
}
const OLDER: PayerRule = { ...RULE, id: 'r-1', firstDay: '2025-01-01', lastDay: '2026-05-31', filingUnit: 'YEAR', filingValue: 1, overpaymentDays: 60 }
const SET: CodeSet = { id: 'c-1', kind: 'PROCEDURE', name: 'Demo procedures', version: 'v2', firstDay: '2026-01-01', source: 'Invented', attestedBy: 'Eveline Strand', attestedAt: '2026-12-24T10:00:00Z', status: 'UPLOADED', rows: 0, badRows: [] }
const PROVIDER: Provider = { id: 'd-1', practiceId: QFP.id, npi: '9000000056', firstName: 'Ottoline', lastName: 'Brackwater', status: 'ACTIVE', version: 1 }
const ROLE: AdjustmentRole = { id: 'a-1', group: 'PROVIDER', reasonCode: 'ZZ001', role: 'CONTRACTUAL', version: 2 }
const manager = { ...BILLER, roles: ['BILLING_MANAGER' as const], permissions: ['reference.read', 'reference.write'] } as typeof BILLER
const reader = { ...manager, permissions: ['reference.read'] } as typeof BILLER
const BASE = {
  [`GET ${API}/me`]: [200, manager],
  [`GET ${API}/payers`]: [200, { items: [PAYER] }],
  [`GET ${API}/payers/p-1`]: [200, PAYER],
  [`GET ${API}/payers/p-1/rules`]: [200, { items: [RULE, OLDER] }],
  [`GET ${API}/code-sets`]: [200, { items: [SET] }],
  [`GET ${API}/code-sets/c-1`]: [200, SET],
  [`GET ${API}/providers`]: [200, { items: [PROVIDER] }],
  [`GET ${API}/providers/d-1`]: [200, PROVIDER],
  [`GET ${API}/adjustment-roles`]: [200, { items: [ROLE] }],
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

test('days without a rule stand between the rules', () => {
  expect(timelineOf([RULE, OLDER])).toEqual([OLDER, { firstDay: '2026-06-01', lastDay: '2026-06-30' }, RULE])
  expect(timelineOf([RULE, { ...OLDER, lastDay: '2026-06-30' }])).toHaveLength(2)
})

test('the last day still belongs to a rule', () => {
  expect(phaseOf(OLDER, '2026-05-31')).toBe('now')
  expect(phaseOf(OLDER, '2026-06-01')).toBe('past')
  expect(phaseOf(RULE, '2026-06-30')).toBe('later')
  expect([filingLimit(RULE), filingLimit(OLDER)]).toEqual(['90 days', '1 year'])
})

test('the payer page shows its rules over time and what is missing', async () => {
  serve(BASE)
  const app = openApp('/setup/payers')
  await userEvent.click(await screen.findByRole('link', { name: 'Zorblatt Mutual (DEMO)' }))

  const list = await screen.findByRole('list', { name: 'Rules over time' })
  expect(app.address()).toBe('/setup/payers/p-1')
  expect(within(list).getAllByRole('listitem')).toHaveLength(3)
  expect(list.textContent).toContain('Claims of these days have no deadline')
})

test('a reader sees a payer and its rule but no way to change them', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, reader] })
  openApp('/setup/payers/p-1/rules/r-1')

  expect(await screen.findByText('goes back within 60 days')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save rule' })).toBeNull()
  cleanup()
  openApp('/setup/payers/p-1')
  await screen.findByRole('list', { name: 'Rules over time' })
  expect(screen.queryByRole('button', { name: 'Save payer' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'Add rule' })).toBeNull()
})

test('a new payer is saved and opened', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/payers`]: [201, PAYER] })
  const app = openApp('/setup/payers/new')
  await userEvent.type(await screen.findByLabelText(/Electronic id/), 'ZZPAY01')
  await userEvent.type(screen.getByLabelText('Name'), 'Zorblatt Mutual (DEMO)')
  await pick('Kind', 'Commercial')
  await userEvent.type(screen.getByLabelText('Claim filing indicator'), 'ZC')
  await userEvent.click(screen.getByRole('button', { name: 'Add payer' }))

  await waitFor(() => {
    expect(app.address()).toBe('/setup/payers/p-1')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ electronicId: 'ZZPAY01', name: 'Zorblatt Mutual (DEMO)', kind: 'COMMERCIAL', claimFilingIndicator: 'ZC', supportsAttachments: false })
})

test('a new rule takes the terms of the newest one, and the version of the payer', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/payers/p-1/rules`]: [201, RULE] })
  openApp('/setup/payers/p-1/rules/new')
  fireEvent.change(await screen.findByLabelText('First day of service'), { target: { value: '2027-01-01' } })
  await userEvent.click(screen.getByRole('button', { name: 'Add appeal level' }))
  await userEvent.click(screen.getByRole('button', { name: 'Add rule' }))

  await waitFor(() => {
    expect(calls.some(({ method }) => method === 'POST')).toBe(true)
  })
  const sent = calls.find(({ method }) => method === 'POST')
  expect(sent?.headers.get('If-Match')).toBe('"4"')
  expect(sent?.body).toMatchObject({ firstDay: '2027-01-01', filingValue: 90, appealLevels: [{ days: 180, basis: 'SENT' }, { days: 180, basis: 'SENT' }] })
  expect(sent?.body).not.toHaveProperty('lastDay')
})

test('an appeal without its days is not saved', async () => {
  const calls = serve(BASE)
  openApp('/setup/payers/p-1/rules/new')
  fireEvent.change(await screen.findByLabelText('First day of service'), { target: { value: '2027-01-01' } })
  const days = within(screen.getByRole('group', { name: 'Appeal 1' })).getByLabelText<HTMLInputElement>('Days')
  await userEvent.clear(days)
  await userEvent.click(screen.getByRole('button', { name: 'Add rule' }))

  expect(await screen.findByText('Write the days of every appeal.')).toBeTruthy()
  expect(days.value).toBe('')
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
})

test('a rule over days that are taken is refused at its first day', async () => {
  const taken = 'Another rule of this payer is valid on some of these days.'
  serve({ ...BASE, [`PUT ${API}/payers/p-1/rules/r-2`]: refusal(422, 'rule-overlaps', taken, [{ pointer: '#/firstDay', detail: taken }]) })
  openApp('/setup/payers/p-1/rules/r-2')
  const first = await screen.findByLabelText('First day of service')
  fireEvent.change(first, { target: { value: '2026-05-01' } })
  await userEvent.click(screen.getByRole('button', { name: 'Save rule' }))

  expect((await screen.findAllByText(taken)).length).toBeGreaterThan(0)
  expect(first.getAttribute('aria-invalid')).toBe('true')
})

test('a list without a licence is not sent', async () => {
  const calls = serve(BASE)
  openApp('/setup/codes/new')
  await userEvent.click(await screen.findByRole('button', { name: 'Go on to the file' }))

  expect((await screen.findAllByText('Confirm the licence, or do not load this list.')).length).toBeGreaterThan(0)
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
})

test('a file is loaded, its wrong rows are named, and a right one is put in use', async () => {
  let right = false
  serve({
    ...BASE,
    [`POST ${API}/code-sets/c-1/file`]: () => [200, right ? { ...SET, status: 'CHECKED', rows: 5 } : { ...SET, status: 'REFUSED', badRows: [{ line: 8, detail: 'code needs capital letters.' }] }],
    [`POST ${API}/code-sets/c-1/activate`]: [200, { ...SET, status: 'ACTIVE', rows: 5 }],
  })
  openApp('/setup/codes/c-1')
  const load = async () => {
    await userEvent.upload(await screen.findByLabelText(/CSV in UTF-8/), new File(['code'], 'codes.csv', { type: 'text/csv' }))
    await userEvent.click(await screen.findByRole('button', { name: /Load and check/ }))
  }
  await load()
  expect(await screen.findByText('Line 8')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Use this list' })).toBeNull()

  right = true
  await load()
  await userEvent.click(await screen.findByRole('button', { name: 'Use this list' }))
  expect(await screen.findByText('in use')).toBeTruthy()
  expect(screen.queryByRole('button', { name: /Load and check/ })).toBeNull()
})

test('a code is looked up in the lists that are in use', async () => {
  const today = dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone)
  serve({ ...BASE, [`GET ${API}/codes?kind=PROCEDURE&q=ZZ1&day=${today}`]: [200, { items: [{ code: 'ZZ101', description: 'Demo visit, short' }] }] })
  openApp('/setup/codes?code.q=ZZ1')

  expect((await screen.findByLabelText('Codes found')).textContent).toContain('ZZ101Demo visit, short')
})

test('a wrong check digit is shown at the NPI', async () => {
  const wrong = 'The check digit is wrong.'
  serve({ ...BASE, [`POST ${API}/providers`]: refusal(422, 'invalid', 'Some fields are wrong.', [{ pointer: '#/npi', detail: wrong }]) })
  openApp('/setup/providers')
  await userEvent.click(await screen.findByRole('link', { name: 'Add provider' }))
  await screen.findByLabelText(/^NPI/)
  await pick('Practice, stays for good', QFP.name)
  await userEvent.type(screen.getByLabelText(/^NPI/), '9000000014')
  await userEvent.type(screen.getByLabelText('First name'), 'Ottoline')
  await userEvent.type(screen.getByLabelText('Last name'), 'Brackwater')
  await userEvent.click(screen.getByRole('button', { name: 'Add provider' }))

  expect((await screen.findAllByText(wrong)).length).toBeGreaterThan(0)
})

test('a changed provider is saved over the version that was read', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/providers/d-1`]: [200, { ...PROVIDER, lastName: 'Brack', version: 2 }] })
  openApp('/setup/providers/d-1')
  const last = await screen.findByLabelText('Last name')
  await userEvent.clear(last)
  await userEvent.type(last, 'Brack')
  await userEvent.click(screen.getByRole('button', { name: 'Save provider' }))

  expect(await screen.findByRole('heading', { name: 'Ottoline Brack' })).toBeTruthy()
  expect(calls.find(({ method }) => method === 'PUT')?.headers.get('If-Match')).toBe('"1"')
})

test('the meaning of a reason is changed in its drawer', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/adjustment-roles/a-1`]: [200, { ...ROLE, role: 'DENIAL', version: 3 }] })
  openApp('/setup/adjustment-roles')
  await userEvent.click(await screen.findByRole('row', { name: /ZZ001/ }))
  await screen.findByRole('dialog')
  await pick('Counts as', 'Denial, needs work')
  await userEvent.click(screen.getByRole('button', { name: 'Save meaning' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'PUT')?.body).toEqual({ role: 'DENIAL' })
  })
})

test('a meaning that somebody else changed is loaded before it is changed again', async () => {
  let stored = ROLE
  serve({
    ...BASE,
    [`GET ${API}/adjustment-roles`]: () => [200, { items: [stored] }],
    [`PUT ${API}/adjustment-roles/a-1`]: ({ headers }) => (headers.get('If-Match') === '"3"' ? [200, { ...stored, version: 4 }] : refusal(412, 'stale', 'Load the newer version.')),
  })
  openApp('/setup/adjustment-roles')
  await userEvent.click(await screen.findByRole('row', { name: /ZZ001/ }))
  await screen.findByRole('dialog')
  stored = { ...ROLE, role: 'DENIAL', version: 3 }
  await userEvent.click(screen.getByRole('button', { name: 'Save meaning' }))
  await userEvent.click(await screen.findByRole('button', { name: 'Load the newer version' }))
  await waitFor(() => {
    expect(within(screen.getByRole('dialog')).queryAllByText('Denial, needs work')).not.toHaveLength(0)
  })
  await userEvent.click(screen.getByRole('button', { name: 'Save meaning' }))

  expect(await screen.findByText('Meaning saved')).toBeTruthy()
})

test('a new reason counts for every payer when none is chosen', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/adjustment-roles`]: [201, ROLE] })
  openApp('/setup/adjustment-roles/new')
  await screen.findByLabelText('Reason')
  await pick('Group', 'CO, the practice carries it')
  await userEvent.type(screen.getByLabelText('Reason'), 'ZZ001')
  await pick('Counts as', 'Agreed discount')
  await userEvent.click(screen.getByRole('button', { name: 'Add reason' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ group: 'PROVIDER', reasonCode: 'ZZ001', role: 'CONTRACTUAL' })
  })
})
