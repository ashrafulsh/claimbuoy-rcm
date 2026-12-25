import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Coverage, EligibilityCheck, PlannedVisit } from '../../target/generated/billing'
import { BILLER, MGO, openApp, QFP, serve } from '../testing'
import { meaningOf, suggestedEnd } from './words'

const API = '/api/billing/v1'
const COVERAGE: Coverage = {
  head: { id: 'c-1', version: 5 },
  payerName: 'Zorblatt Mutual (DEMO)',
  content: { payerId: 'p-1', order: 1, relationship: 'SELF', memberId: 'ZZM0000001', firstDay: '2020-01-01' },
  status: 'ACTIVE',
}
const CHECK: EligibilityCheck = {
  id: 'e-1',
  coverageId: 'c-1',
  coverageVersion: 5,
  serviceType: 'ZA',
  onDate: '2026-12-25',
  state: 'ACTIVE',
  source: 'PERSON',
  requestedAt: '2026-12-25T12:00:00Z',
  answeredAt: '2026-12-25T12:00:01Z',
  copayCents: 2000,
  coinsurance: 0.2,
  deductibleTotalCents: 50_000,
  deductibleLeftCents: 10_000,
  otherMember: false,
  texts: false,
  refusals: [],
  benefits: [{ kind: 'B', covered: '', serviceTypes: ['ZA'], period: '', cents: 2000, inNetwork: 'Y', procedure: '' }],
}
const desk = {
  ...BILLER,
  roles: ['FRONT_DESK' as const],
  permissions: ['patient.read', 'coverage.read', 'coverage.write', 'eligibility.read', 'eligibility.write'],
  practices: [QFP, MGO],
} as typeof BILLER
const BASE = {
  [`GET ${API}/me`]: [200, desk],
  [`GET ${API}/payers`]: [200, { items: [] }],
  [`GET ${API}/patients/w-1`]: [
    200,
    {
      head: { id: 'w-1', number: 'P00000001', version: 3 },
      practiceId: QFP.id,
      practiceCode: 'QFP',
      details: { firstName: 'Wobble', lastName: 'Testerson', birthDate: '1980-02-29', sex: 'U' },
      status: 'ACTIVE',
    },
  ],
  [`GET ${API}/patients/w-1/coverages`]: [200, { items: [COVERAGE] }],
  [`GET ${API}/coverages/c-1/eligibility-checks?limit=10`]: [200, { items: [] }],
} satisfies Parameters<typeof serve>[0]
const PAGE = '/patients/w-1/coverages/c-1'

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('an earlier last day of the payer is suggested, a later or impossible one is not', () => {
  const ended = (endedOn?: string) => ({ ...CHECK, ...(endedOn ? { endedOn } : {}) })
  const known = (lastDay?: string) => ({ ...COVERAGE, content: { ...COVERAGE.content, ...(lastDay ? { lastDay } : {}) } })
  expect(suggestedEnd(ended('2026-11-30'), known())).toBe('2026-11-30')
  expect(suggestedEnd(ended('2026-11-30'), known('2026-11-30'))).toBeUndefined()
  expect(suggestedEnd(ended('2019-11-30'), known())).toBeUndefined()
  expect(suggestedEnd(ended(), known())).toBeUndefined()
  expect(meaningOf({ ...CHECK, state: 'REJECTED', refusals: ['72', '75'] })).toContain('72, 75')
})

test('a check shows the answer at once and asks again past the kept one', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/coverages/c-1/eligibility-checks`]: [200, CHECK] })
  openApp(PAGE)
  expect(await screen.findByText('The payer was not asked about this coverage yet.')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Check' }))

  expect(await screen.findByText('The payer says that the coverage is active on this day.')).toBeTruthy()
  expect(screen.getByText('Copayment', { selector: 'dt' }).nextSibling?.textContent).toBe('$20.00')
  expect(screen.getByText('Deductible left', { selector: 'dt' }).nextSibling?.textContent).toBe('$100.00 of $500.00')
  await userEvent.click(await screen.findByRole('button', { name: /Check again/ }))
  await waitFor(() => {
    expect(calls.filter(({ method }) => method === 'POST').map(({ body }) => body)).toEqual([{}, { again: true }])
  })
})

test('a slow payer is read again until it answers', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  try {
    const pending: EligibilityCheck = { ...CHECK, state: 'PENDING', benefits: [] }
    let reads = 0
    serve({
      ...BASE,
      [`POST ${API}/coverages/c-1/eligibility-checks`]: [202, pending],
      [`GET ${API}/eligibility-checks/e-1`]: () => [200, ++reads < 2 ? pending : CHECK],
    })
    openApp(PAGE)
    ;(await screen.findByRole('button', { name: 'Check' })).click()
    expect(await screen.findByText('The payer is slow. We keep asking.')).toBeTruthy()
    await vi.advanceTimersByTimeAsync(5_500)
    expect(await screen.findByText('The payer says that the coverage is active on this day.')).toBeTruthy()
    expect(reads).toBe(2)
  } finally {
    vi.useRealTimers()
  }
})

test('the list of checks is read again until the answer is written', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  try {
    let answered = false
    let lists = 0
    serve({
      ...BASE,
      [`POST ${API}/coverages/c-1/eligibility-checks`]: () => {
        answered = true
        return [200, CHECK]
      },
      [`GET ${API}/coverages/c-1/eligibility-checks?limit=10`]: () => [200, { items: answered ? [++lists < 2 ? { ...CHECK, state: 'REQUESTED' } : CHECK] : [] }],
    })
    openApp(PAGE)
    ;(await screen.findByRole('button', { name: 'Check' })).click()
    expect(await screen.findByRole('cell', { name: 'waiting' })).toBeTruthy()
    await vi.advanceTimersByTimeAsync(5_500)
    expect(await screen.findByRole('cell', { name: 'active' })).toBeTruthy()
    await vi.advanceTimersByTimeAsync(11_000)
    expect(lists).toBe(2)
  } finally {
    vi.useRealTimers()
  }
})

test('another member id is shown and applied', async () => {
  const other: EligibilityCheck = { ...CHECK, otherMember: true, texts: true }
  const calls = serve({
    ...BASE,
    [`GET ${API}/coverages/c-1/eligibility-checks?limit=10`]: [200, { items: [other] }],
    [`GET ${API}/eligibility-checks/e-1/words`]: [200, { memberId: 'ZZMNEW01', texts: ['Call us'] }],
    [`POST ${API}/eligibility-checks/e-1/apply`]: [200, { id: 'c-1', version: 6 }],
  })
  openApp(PAGE)
  expect(await screen.findByText('ZZMNEW01')).toBeTruthy()
  expect(screen.getByText('Call us')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Apply to the coverage' }))
  await waitFor(() => {
    expect(calls.some(({ url }) => url.endsWith('/apply'))).toBe(true)
  })
})

test('an answer about an older version of the coverage is not shown as its state', async () => {
  serve({ ...BASE, [`GET ${API}/coverages/c-1/eligibility-checks?limit=10`]: [200, { items: [{ ...CHECK, coverageVersion: 4, endedOn: '2026-11-30' }] }] })
  openApp(PAGE)
  expect(await screen.findByText(/This coverage was changed after the last check/)).toBeTruthy()
  expect(screen.queryByText('The payer says that the coverage is active on this day.')).toBeNull()
  expect(screen.queryByRole('button', { name: 'Apply to the coverage' })).toBeNull()
})

test('planned visits show the problem and one can be removed', async () => {
  const visit: PlannedVisit = {
    id: 'v-1',
    patientId: 'w-1',
    patientNumber: 'P00000001',
    firstName: 'Wobble',
    lastName: 'Testerson',
    coverageId: 'c-1',
    payerName: COVERAGE.payerName,
    visitDate: '2026-12-26',
  }
  const calls = serve({
    ...BASE,
    [`GET ${API}/planned-visits?practiceId=${QFP.id}&date=2026-12-26`]: [200, { items: [visit, { ...visit, id: 'v-2', patientNumber: 'P00000002', check: CHECK }] }],
    [`DELETE ${API}/planned-visits/v-1`]: [204, undefined],
  })
  openApp('/eligibility?date=2026-12-26')
  const row = await screen.findByRole('row', { name: /P00000001/ })
  expect(within(row).getByText('not checked')).toBeTruthy()
  expect(within(screen.getByRole('row', { name: /P00000002/ })).getByText('active')).toBeTruthy()
  expect(calls.find(({ url }) => url.includes('planned-visits'))?.url).toContain(`practiceId=${QFP.id}&date=2026-12-26`)
  await userEvent.click(row)
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Remove visit' }))
  const effect = await screen.findByText(/The visit leaves this list/)
  await userEvent.click(within(effect.closest<HTMLElement>('[role="dialog"]') ?? document.body).getByRole('button', { name: 'Remove visit' }))
  await waitFor(() => {
    expect(calls.some(({ method }) => method === 'DELETE')).toBe(true)
  })
})

test('a loaded list says what was planned and names the wrong rows', async () => {
  serve({
    ...BASE,
    [`POST ${API}/planned-visits/imports`]: [200, { rows: 3, planned: 1, known: 1, refused: 1, badRows: [{ line: 4, detail: 'No patient has this number.' }] }],
  })
  openApp('/eligibility/load')
  await userEvent.upload(await screen.findByLabelText(/CSV in UTF-8, up to 5,000 rows/), new File(['x'], 'list.csv', { type: 'text/csv' }))
  await userEvent.click(screen.getByRole('button', { name: 'Load and check' }))
  expect(await screen.findByRole('heading', { name: '1 visit planned' })).toBeTruthy()
  expect(screen.getByText('No patient has this number.')).toBeTruthy()
})
