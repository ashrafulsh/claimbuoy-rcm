import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Coverage, Patient, PatientCoverages } from '../../target/generated/billing'
import { BILLER, MGO, openApp, QFP, refusal, serve } from '../testing'
import { coverageFrom, coverageState, detailsFrom, detailValues } from './values'

const API = '/api/billing/v1'
const PAYER = { id: 'p-1', electronicId: 'ZZPAY01', name: 'Zorblatt Mutual (DEMO)', kind: 'COMMERCIAL', claimFilingIndicator: 'ZC', supportsAttachments: true, status: 'ACTIVE', version: 0 }
const PATIENT: Patient = {
  head: { id: 'w-1', number: 'P00000001', version: 3 },
  practiceId: QFP.id,
  practiceCode: 'QFP',
  details: { firstName: 'Wobble', lastName: 'Testerson', birthDate: '1980-02-29', sex: 'U' },
  status: 'ACTIVE',
}
const COVERAGE: Coverage = {
  head: { id: 'c-1', version: 5 },
  payerName: PAYER.name,
  content: { payerId: 'p-1', order: 1, relationship: 'SELF', memberId: 'ZZM0000001', firstDay: '2020-01-01' },
  status: 'ACTIVE',
}
const COVERED: PatientCoverages = { items: [COVERAGE] }
const desk = { ...BILLER, roles: ['FRONT_DESK' as const], permissions: ['patient.read', 'patient.write', 'coverage.read', 'coverage.write', 'reference.read'], practices: [QFP] } as typeof BILLER
const biller = { ...desk, permissions: ['patient.read', 'coverage.read', 'coverage.write', 'reference.read'] } as typeof BILLER
const BASE = {
  [`GET ${API}/me`]: [200, desk],
  [`GET ${API}/payers`]: [200, { items: [PAYER] }],
  [`GET ${API}/patients/w-1`]: [200, PATIENT],
  [`GET ${API}/patients/w-1/coverages`]: [200, COVERED],
} satisfies Parameters<typeof serve>[0]

async function pick(label: string, option: string) {
  await userEvent.click(screen.getByRole('combobox', { name: label }))
  await userEvent.click(await waitFor(() => document.querySelector<HTMLElement>(`.ant-select-item-option[title="${option}"]`) ?? Promise.reject(new Error(option))))
}

async function type(label: string, text: string) {
  await userEvent.type(await screen.findByLabelText(label, { selector: 'input[type="text"], input[type="date"], input:not([role="combobox"], [type])' }), text)
}

async function fillCoverage(at: number) {
  const part = within(screen.getByRole('group', { name: `Coverage ${String(at + 1)}` }))
  await userEvent.click(part.getByRole('combobox', { name: 'Payer' }))
  const option = await waitFor(() => document.querySelectorAll<HTMLElement>('.ant-select-item-option[title^="Zorblatt"]')[at] ?? Promise.reject(new Error('not open')))
  await userEvent.click(option)
  await userEvent.type(part.getByLabelText('Member id'), 'ZZM1')
  await userEvent.type(part.getByLabelText('Valid from'), '2026-01-01')
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('what is empty is not sent, and what is read and saved again stays the same', () => {
  const whole = {
    ...PATIENT.details,
    phone: '5555550100',
    address: { line1: '1 Invented Road', city: 'Demoville', state: 'ZZ', postalCode: '00000' },
    guarantor: { firstName: 'Greta', lastName: 'Testerson' },
  }
  expect(detailsFrom(detailValues(PATIENT.details))).toEqual(PATIENT.details)
  expect(detailsFrom(detailValues(whole))).toEqual(whole)
  expect(detailsFrom({ firstName: ' Zoë ', phone: '(555) 555-0100', email: ' ' })).toEqual({ firstName: 'Zoë', phone: '5555550100' })
  expect(coverageFrom({ ...COVERAGE.content, lastDay: undefined, subscriber: { firstName: 'Left', lastName: 'Over' } })).toEqual(COVERAGE.content)
})

test('a coverage is valid on its last day', () => {
  const ending: Coverage = { ...COVERAGE, content: { ...COVERAGE.content, lastDay: '2026-06-30' } }
  expect([coverageState(ending, '2026-06-30'), coverageState(ending, '2026-07-01'), coverageState({ ...ending, status: 'INACTIVE' }, '2026-06-30')]).toEqual(['now', 'past', 'off'])
})

test('a look-up keeps the name out of the address', async () => {
  const found = { id: 'w-1', practiceId: QFP.id, practiceCode: 'QFP', number: 'P00000001', firstName: 'Wobble', lastName: 'Testerson', birthYear: 1980, status: 'ACTIVE' }
  const calls = serve({ ...BASE, [`POST ${API}/patients/lookup`]: [200, { items: [found] }] })
  const app = openApp('/patients')
  await screen.findByRole('heading', { name: 'Patients' })
  await type('Last name', 'Testerson')
  await type('Birth date', '1980-02-29')
  await userEvent.click(screen.getByRole('button', { name: 'Look up' }))

  const link = await screen.findByRole('link', { name: 'Testerson, Wobble' })
  expect(app.address()).toBe('/patients')
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ lastName: 'Testerson', birthDate: '1980-02-29' })
  await userEvent.click(link)
  expect(await screen.findByRole('heading', { name: 'Wobble Testerson' })).toBeTruthy()
  expect(app.address()).toBe('/patients/w-1')
})

test('a wrong number is refused before it is asked, and nobody found is said', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/patients/lookup`]: [200, { items: [] }] })
  openApp('/patients')
  await screen.findByRole('heading', { name: 'Patients' })
  await pick('Look up by', 'Patient number')
  await type('Patient number', 'P12')
  await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
  expect(await screen.findByText('Write P and 8 digits, such as P00000012.')).toBeTruthy()
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)

  await type('Patient number', '345678')
  await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
  expect(await screen.findByText('Nobody found')).toBeTruthy()
})

test('somebody who looks known is created only with a reason', async () => {
  const same = 'P00000001, W. T. born 1980.'
  const calls = serve({
    ...BASE,
    [`POST ${API}/patients`]: ({ body }) =>
      (body as { anywayBecause?: string }).anywayBecause
        ? [201, PATIENT.head]
        : refusal(422, 'possible-duplicate', 'This person may be registered already.', [{ pointer: '#/anywayBecause', detail: same }]),
  })
  const app = openApp('/patients/new')
  await screen.findByRole('heading', { name: 'Register patient' })
  await type('First name', 'Wobble')
  await type('Last name', 'Testerson')
  await type('Birth date', '1980-02-29')
  await pick('Sex as a claim says it', 'Unknown')
  await pick('Payer', 'Zorblatt Mutual (DEMO) (ZZPAY01)')
  await type('Member id', 'ZZM0000001')
  await type('Valid from', '2026-01-01')
  await userEvent.click(screen.getByRole('button', { name: 'Register patient' }))

  expect((await screen.findByRole('alert')).textContent).toContain(same)
  await type('Why this is another person, kept with the record', 'father and son')
  await userEvent.click(screen.getByRole('button', { name: 'Create anyway' }))
  await waitFor(() => {
    expect(app.address()).toBe('/patients/w-1')
  })
  expect(calls.findLast(({ url }) => url === `${API}/patients`)?.body).toEqual({
    practiceId: QFP.id,
    details: PATIENT.details,
    coverages: [{ ...COVERAGE.content, firstDay: '2026-01-01' }],
    anywayBecause: 'father and son',
  })
}, 20_000)

test('a fault of the server stands at the field of the second coverage', async () => {
  serve({ ...BASE, [`POST ${API}/patients`]: refusal(422, 'not-valid', 'Check the marked fields.', [{ pointer: '#/coverages/1/memberId', detail: 'Not like this.' }]) })
  openApp('/patients/new')
  await screen.findByRole('heading', { name: 'Register patient' })
  await type('First name', 'Wobble')
  await type('Last name', 'Testerson')
  await type('Birth date', '1980-02-29')
  await pick('Sex as a claim says it', 'Unknown')
  await userEvent.click(screen.getByRole('button', { name: 'Add coverage' }))
  await fillCoverage(0)
  await fillCoverage(1)
  await userEvent.click(screen.getByRole('button', { name: 'Register patient' }))

  const second = await screen.findByRole('group', { name: 'Coverage 2' })
  expect(await within(second).findByText('Not like this.')).toBeTruthy()
  expect(within(second).getByText('Second')).toBeTruthy()
}, 20_000)

test('an address is whole or empty', async () => {
  serve(BASE)
  openApp('/patients/w-1')
  await screen.findByRole('heading', { name: 'Patient' })
  await type('City', 'Demoville')
  await userEvent.click(screen.getByRole('button', { name: 'Save patient' }))
  expect(await screen.findByText('Write the street, or leave the whole address empty.')).toBeTruthy()
  expect(screen.getByText('Write 5 or 9 digits.')).toBeTruthy()
})

test('the estimate is offered to a patient who pays alone, saved and cleared', async () => {
  const estimated: Patient = { ...PATIENT, head: { ...PATIENT.head, version: 4 }, estimateCents: 12050, estimateDate: '2026-12-01' }
  const calls = serve({
    ...BASE,
    [`GET ${API}/patients/w-1/coverages`]: [200, { items: [] }],
    [`PUT ${API}/patients/w-1/estimate`]: ({ body }) => [200, (body as { date?: string }).date ? estimated : { ...PATIENT, head: { ...PATIENT.head, version: 5 } }],
  })
  openApp('/patients/w-1')
  await screen.findByRole('heading', { name: 'Good faith estimate' })
  await type('Estimate, empty for none', '120.50')
  await userEvent.click(screen.getByRole('button', { name: 'Save estimate' }))
  expect(await screen.findByText('Write the day, or empty both fields.')).toBeTruthy()
  await type('Given to the patient on', '2026-12-01')
  await userEvent.click(screen.getByRole('button', { name: 'Save estimate' }))
  expect(await screen.findByText('Estimate saved')).toBeTruthy()
  await userEvent.clear(screen.getByLabelText('Estimate, empty for none'))
  await userEvent.clear(screen.getByLabelText('Given to the patient on'))
  await userEvent.click(screen.getByRole('button', { name: 'Save estimate' }))
  await waitFor(() => {
    expect(calls.filter(({ method }) => method === 'PUT').map(({ body, headers }) => [body, headers.get('if-match')])).toEqual([
      [{ amountCents: 12050, date: '2026-12-01' }, '"3"'],
      [{}, '"4"'],
    ])
  })
})

test('a covered patient sees no estimate, and both hints are only hints', async () => {
  serve({ ...BASE, [`GET ${API}/patients/w-1/coverages`]: [200, { items: [COVERAGE], firstDayWithoutAnEarlierOne: '2026-07-01', firstByBirthday: 'c-1' }] })
  openApp('/patients/w-1')
  expect(await screen.findByText(/a later place in the order is taken/)).toBeTruthy()
  expect(screen.getByText(/By the birthday rule Zorblatt Mutual \(DEMO\) usually pays first/)).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Good faith estimate' })).toBeNull()
})

test('a new member id follows the coverage that was read', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/coverages/c-1/successor`]: [201, { id: 'c-2', version: 0 }] })
  const app = openApp('/patients/w-1/coverages/c-1')
  await userEvent.click(await screen.findByRole('link', { name: 'New member id' }))
  await screen.findByRole('heading', { name: 'New member id with Zorblatt Mutual (DEMO)' })
  await type('Member id', 'ZZM0000009')
  await type('Valid from', '2026-07-01')
  await userEvent.click(screen.getByRole('button', { name: 'Add coverage' }))
  await waitFor(() => {
    expect(app.address()).toBe('/patients/w-1')
  })
  const sent = calls.find(({ method }) => method === 'POST')
  expect(sent?.body).toEqual({ ...COVERAGE.content, memberId: 'ZZM0000009', firstDay: '2026-07-01' })
  expect(sent?.headers.get('if-match')).toBe('"5"')
})

test('a coverage held by somebody else asks who that is', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/coverages/c-1`]: [200, { id: 'c-1', version: 6 }] })
  openApp('/patients/w-1/coverages/c-1')
  await screen.findByRole('button', { name: 'Save coverage' })
  await pick('Who holds the insurance', 'A parent of the patient')
  await userEvent.click(screen.getByRole('button', { name: 'Save coverage' }))
  expect(await screen.findByText('Write the first name.')).toBeTruthy()
  expect(calls.some(({ method }) => method === 'PUT')).toBe(false)
  await pick('Who holds the insurance', 'The patient')
  await userEvent.click(screen.getByRole('button', { name: 'Save coverage' }))
  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'PUT')?.body).toEqual({ content: COVERAGE.content, status: 'ACTIVE' })
  })
})

test('a biller changes coverage and reads the patient', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, { ...biller, practices: [QFP, MGO] }], [`GET ${API}/patients/w-1/coverages`]: [200, { items: [] }] })
  openApp('/patients/w-1')
  expect(await screen.findByRole('link', { name: 'Add coverage' })).toBeTruthy()
  expect(screen.getByText('No estimate yet.')).toBeTruthy()
  expect(screen.getByText('Feb 29, 1980', { selector: 'dd *' })).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save patient' })).toBeNull()
})

test('a reason that was given for one person is not sent for another', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/patients`]: refusal(422, 'possible-duplicate', 'This person may be registered already.', [{ pointer: '#/anywayBecause', detail: 'P00000001' }]) })
  openApp('/patients/new')
  await screen.findByRole('heading', { name: 'Register patient' })
  await userEvent.click(screen.getByRole('button', { name: 'Remove' }))
  await type('First name', 'Wobble')
  await type('Last name', 'Testerson')
  await type('Birth date', '1980-02-29')
  await pick('Sex as a claim says it', 'Unknown')
  await userEvent.click(screen.getByRole('button', { name: 'Register patient' }))
  await type('Why this is another person, kept with the record', 'father and son')
  await type('Last name', 'Else')
  await userEvent.click(screen.getByRole('button', { name: 'Create anyway' }))
  await waitFor(() => {
    expect(calls.filter(({ url }) => url === `${API}/patients`)).toHaveLength(2)
  })
  expect(calls.findLast(({ url }) => url === `${API}/patients`)?.body).toEqual({ practiceId: QFP.id, details: { ...PATIENT.details, lastName: 'TestersonElse' }, coverages: [] })
})

test('a look-up asks for the client in view, and forgets its answer when that changes', async () => {
  const calls = serve({ ...BASE, [`GET ${API}/me`]: [200, { ...desk, practices: [QFP, MGO] }], [`POST ${API}/patients/lookup`]: [200, { items: [] }] })
  openApp('/patients')
  await screen.findByRole('heading', { name: 'Patients' })
  await type('Last name', 'Testerson')
  await type('Birth date', '1980-02-29')
  await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
  await screen.findByText('Nobody found')
  await pick('Client in view', `${MGO.name} (${MGO.code})`)
  expect(screen.queryByText('Nobody found')).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
  await screen.findByText('Nobody found')
  expect(calls.filter(({ method }) => method === 'POST').map(({ body }) => (body as { practiceId?: string }).practiceId)).toEqual([undefined, MGO.id])
})

test('who may not read coverage still reads the patient', async () => {
  const calls = serve({ ...BASE, [`GET ${API}/me`]: [200, { ...biller, permissions: ['patient.read'] }] })
  openApp('/patients/w-1')
  expect(await screen.findByRole('heading', { name: 'Wobble Testerson' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Coverage' })).toBeNull()
  expect(calls.some(({ url }) => url.endsWith('/coverages'))).toBe(false)
})

test('a patient of another practice is not found', async () => {
  serve({ ...BASE, [`GET ${API}/patients/w-1`]: refusal(404, 'not-found', 'Not found.'), [`GET ${API}/patients/w-1/coverages`]: refusal(404, 'not-found', 'Not found.') })
  openApp('/patients/w-1')
  expect(await screen.findByText(/This patient does not exist, or it is not open to you/)).toBeTruthy()
})
