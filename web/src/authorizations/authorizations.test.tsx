import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Coverage, PriorAuth } from '../../target/generated/billing'
import { BILLER, MGO, openApp, QFP, refusal, serve } from '../testing'
import { meaningOf, servicesText, shownState } from './words'

const API = '/api/billing/v1'
const COVERAGE: Coverage = {
  head: { id: 'c-1', version: 5 },
  payerName: 'Quibble Health (DEMO)',
  content: { payerId: 'p-1', order: 1, relationship: 'SELF', memberId: 'ZZM0000001', firstDay: '2020-01-01' },
  status: 'ACTIVE',
}
const REQUEST: PriorAuth = {
  id: 'a-1',
  version: 1,
  practiceId: QFP.id,
  patientId: 'w-1',
  patientNumber: 'P00000001',
  firstName: 'Wobble',
  lastName: 'Testerson',
  coverageId: 'c-1',
  payerName: COVERAGE.payerName,
  providerId: 'd-1',
  providerName: 'Demo Zzdoctor',
  urgency: 'STANDARD',
  sentBy: 'X12_278',
  state: 'DRAFT',
  createdAt: '2026-12-25T12:00:00Z',
  late: false,
  rounds: 0,
  texts: false,
  lines: [{ code: 'ZZ301', requestedUnits: 2, wantedFrom: '2027-01-04', wantedTo: '2027-03-31', usedUnits: 0 }],
}
const APPROVED: PriorAuth = {
  ...REQUEST,
  version: 3,
  state: 'APPROVED',
  sentAt: '2026-12-25T12:01:00Z',
  number: 'ZZA77',
  lines: [{ code: 'ZZ301', requestedUnits: 2, wantedFrom: '2027-01-04', wantedTo: '2027-03-31', usedUnits: 0, approvedUnits: 2, validFrom: '2027-01-04', validTo: '2027-03-31' }],
}
const desk = {
  ...BILLER,
  roles: ['FRONT_DESK' as const],
  permissions: ['patient.read', 'coverage.read', 'priorauth.read', 'priorauth.write', 'reference.read'],
  practices: [QFP, MGO],
} as typeof BILLER
const BASE = {
  [`GET ${API}/me`]: [200, desk],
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
  [`GET ${API}/providers?practiceId=${QFP.id}`]: [
    200,
    {
      items: [
        { id: 'd-1', practiceId: QFP.id, npi: '9000000056', firstName: 'Demo', lastName: 'Zzdoctor', status: 'ACTIVE', version: 0 },
        { id: 'd-2', practiceId: QFP.id, npi: '9000000064', firstName: 'Gone', lastName: 'Zzdoctor', status: 'INACTIVE', version: 0 },
      ],
    },
  ],
} satisfies Parameters<typeof serve>[0]
const detail = (request: PriorAuth, answers: object[] = []) => [200, { request, answers }] as [number, unknown]

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('each state has its own words and a late request says so', () => {
  expect(shownState({ ...REQUEST, state: 'PENDED', late: true })).toBe('LATE')
  expect(meaningOf({ ...REQUEST, state: 'PENDED', late: true })).toContain('time that this payer has is over')
  expect(meaningOf({ ...REQUEST, sentBy: 'MANUAL' })).toContain('by phone')
  expect(meaningOf({ ...REQUEST, state: 'FAILED', trouble: 'NO_NUMBER' })).toContain('gave no number')
  expect(servicesText(REQUEST.lines)).toBe('ZZ301 × 2')
})

test('a request is written for a provider in use and opened', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/prior-auths`]: [201, { id: 'a-1', version: 0, state: 'DRAFT' }], [`GET ${API}/prior-auths/a-1`]: detail(REQUEST) })
  const { address } = openApp('/patients/w-1/prior-auths/new')
  await userEvent.click(await screen.findByLabelText('Who gives the service'))
  expect(await screen.findByText('Zzdoctor, Demo (9000000056)')).toBeTruthy()
  expect(screen.queryByText('Zzdoctor, Gone (9000000064)')).toBeNull()
  await userEvent.click(screen.getByText('Zzdoctor, Demo (9000000056)'))
  await userEvent.type(screen.getByLabelText('Code'), 'zz301')
  await userEvent.type(screen.getByLabelText('Units'), '2')
  await userEvent.type(screen.getByLabelText('From'), '2027-01-04')
  await userEvent.type(screen.getByLabelText('Last day'), '2027-03-31')
  await userEvent.click(screen.getByRole('button', { name: 'Write request' }))
  await waitFor(() => {
    expect(address()).toBe('/prior-auths/a-1')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({
    coverageId: 'c-1',
    providerId: 'd-1',
    urgency: 'STANDARD',
    lines: [{ code: 'ZZ301', units: 2, firstDay: '2027-01-04', lastDay: '2027-03-31' }],
  })
})

test('a sent request is read again until the answer is there', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  try {
    let request = REQUEST
    let reads = 0
    serve({
      ...BASE,
      [`POST ${API}/prior-auths/a-1/send`]: () => {
        request = { ...REQUEST, state: 'SENT', version: 2 }
        return [202, { id: 'a-1', version: 2, state: 'SENT' }]
      },
      [`GET ${API}/prior-auths/a-1`]: () => {
        const shown = request.state === 'SENT' && ++reads > 1 ? APPROVED : request
        return detail(shown, shown === APPROVED ? [{ at: '2026-12-25T12:01:05Z', state: 'APPROVED', number: 'ZZA77', byPerson: false, counted: true }] : [])
      },
    })
    openApp('/prior-auths/a-1')
    ;(await screen.findByRole('button', { name: 'Send' })).click()
    expect(await screen.findByText(/The request is on its way/)).toBeTruthy()
    await vi.advanceTimersByTimeAsync(5_500)
    expect(await screen.findByText('The payer approved what was asked.')).toBeTruthy()
    expect(screen.getByText('Number of the payer', { selector: 'dt' }).nextSibling?.textContent).toBe('ZZA77')
    expect(screen.queryByRole('button', { name: 'Record answer' })).toBeNull()
  } finally {
    vi.useRealTimers()
  }
})

test('a pended request that is asked again is read until the payer answers', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  try {
    const pended: PriorAuth = { ...REQUEST, state: 'PENDED', version: 2, sentAt: '2026-12-25T12:01:00Z' }
    let asked = false
    let reads = 0
    serve({
      ...BASE,
      [`POST ${API}/prior-auths/a-1/send`]: () => {
        asked = true
        return [202, { id: 'a-1', version: 2, state: 'PENDED' }]
      },
      [`GET ${API}/prior-auths/a-1`]: () => detail(asked && ++reads > 1 ? APPROVED : pended, []),
    })
    openApp('/prior-auths/a-1')
    ;(await screen.findByRole('button', { name: 'Ask again now' })).click()
    await waitFor(() => {
      expect(reads).toBe(1)
    })
    await vi.advanceTimersByTimeAsync(5_500)
    expect(await screen.findByText('The payer approved what was asked.')).toBeTruthy()
  } finally {
    vi.useRealTimers()
  }
})

test('a request that was asked sixty times is not asked again', async () => {
  serve({ ...BASE, [`GET ${API}/prior-auths/a-1`]: () => detail({ ...REQUEST, state: 'PENDED', rounds: 60 }, []) })
  openApp('/prior-auths/a-1')

  expect(await screen.findByText(/We do not ask again by ourselves. Call the payer/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Ask again now' })).toBeNull()
  expect(screen.getByRole('button', { name: 'Record answer' })).toBeTruthy()
})

test('a person records less than was asked, or a denial without units', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${API}/prior-auths/a-1`]: detail({ ...REQUEST, sentBy: 'MANUAL' }),
    [`POST ${API}/prior-auths/a-1/record`]: [200, { id: 'a-1', version: 2, state: 'PARTIAL' }],
  })
  openApp('/prior-auths/a-1')
  expect(await screen.findByText(/This payer takes no requests from here/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Send' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Record answer' }))
  expect(await screen.findByText('Write the number.')).toBeTruthy()
  await userEvent.type(screen.getByLabelText('Number that the payer gave'), 'ZZA5')
  await userEvent.clear(screen.getByLabelText('Approved units, 0 when none'))
  await userEvent.type(screen.getByLabelText('Approved units, 0 when none'), '1')
  await userEvent.click(screen.getByRole('button', { name: 'Record answer' }))
  await waitFor(() => {
    expect(calls.filter(({ method }) => method === 'POST')).toHaveLength(1)
  })
  const [first] = calls.filter(({ method }) => method === 'POST')
  expect(first?.body).toEqual({ state: 'APPROVED', number: 'ZZA5', lines: [{ code: 'ZZ301', units: 1, firstDay: '2027-01-04', lastDay: '2027-03-31' }] })
  expect(first?.headers.get('If-Match')).toBe('"1"')

  await userEvent.click(screen.getByLabelText('The payer'))
  await userEvent.click(await screen.findByText('Denied', { selector: '.ant-select-item-option-content' }))
  expect(screen.queryByLabelText('Number that the payer gave')).toBeNull()
  await userEvent.type(screen.getByLabelText(/Reason code of the payer/), '0f')
  await userEvent.click(screen.getByRole('button', { name: 'Record answer' }))
  await waitFor(() => {
    expect(calls.filter(({ method }) => method === 'POST').at(1)?.body).toEqual({ state: 'DENIED', reasonCode: '0F' })
  })
})

test('an approved authorization is cancelled only after a question', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${API}/prior-auths/a-1`]: detail({ ...APPROVED, texts: true }),
    [`GET ${API}/prior-auths/a-1/words`]: [200, { texts: ['ZZ CALL THE PLAN'] }],
    [`POST ${API}/prior-auths/a-1/cancel`]: refusal(409, 'changed-meanwhile', 'Somebody changed it. Load the page again.'),
  })
  openApp('/prior-auths/a-1')
  expect(await screen.findByText('ZZ CALL THE PLAN')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Cancel authorization' }))
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel authorization' }))
  expect(await screen.findByText('Somebody changed it. Load the page again.')).toBeTruthy()
})

test('the list shows what waits first and the other tabs on request', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${API}/prior-auths?practiceId=${QFP.id}&tab=WAITING`]: [200, { items: [{ ...REQUEST, state: 'PENDED', late: true }] }],
    [`GET ${API}/prior-auths?practiceId=${QFP.id}&tab=DENIED`]: [200, { items: [] }],
  })
  const { address } = openApp('/prior-auths')
  const row = await screen.findByRole('row', { name: /ZZ301 × 2/ })
  expect(within(row).getByText('late')).toBeTruthy()
  expect(within(row).getByRole('link', { name: 'Testerson, Wobble' }).getAttribute('href')).toBe('/patients/w-1')
  await userEvent.click(screen.getByText('Denied'))
  expect(await screen.findByText('No request was denied')).toBeTruthy()
  expect(address()).toBe('/prior-auths?tab=DENIED')
  expect(calls.filter(({ url }) => url.includes('prior-auths'))).toHaveLength(2)
})

test('a reader sees a request and cannot change it', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, { ...desk, permissions: ['priorauth.read'] }], [`GET ${API}/prior-auths/a-1`]: detail(REQUEST) })
  openApp('/prior-auths/a-1')
  expect(await screen.findByText('The payer was not asked yet.')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Send' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Record answer' })).toBeNull()
})
