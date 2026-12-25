import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Encounter, EncounterContent, Patient } from '../../target/generated/billing'
import { BILLER, openApp, QFP, refusal, serve, type Call } from '../testing'
import { contentOf, modifierFault, noteText, pointerFault, questionOf, valuesOf } from './words'

const API = '/api/billing/v1'
const VISIT: Encounter = {
  id: 'v-1',
  version: 4,
  state: 'OPEN',
  practiceId: QFP.id,
  patientId: 'w-1',
  patientNumber: 'P00000001',
  firstName: 'Wobble',
  lastName: 'Testerson',
  providerId: 'd-1',
  providerName: 'Mira Quillfeather',
  serviceDate: '2026-12-20',
  placeOfService: '11',
  diagnoses: ['ZZD01', 'ZZD02'],
  lines: [{ id: 'l-1', code: 'ZZ101', modifiers: ['25'], units: 1, chargeCents: 7_500, pointers: [2], listedCents: 7_500, priceChanged: false, authorized: false }],
  selfPay: false,
}
const PATIENT: Patient = {
  head: { id: 'w-1', number: 'P00000001', version: 3 },
  practiceId: QFP.id,
  practiceCode: 'QFP',
  details: { firstName: 'Wobble', lastName: 'Testerson', birthDate: '1980-02-29', sex: 'U' },
  status: 'ACTIVE',
}
const coder = { ...BILLER, roles: ['CODER' as const], permissions: ['patient.read', 'encounter.read', 'encounter.write', 'encounter.void.write', 'reference.read'], practices: [QFP] } as typeof BILLER

function prices({ body }: Call): [number, unknown] {
  const { content } = body as { content: EncounterContent }
  return [200, { payerName: 'Zorblatt Mutual (DEMO)', prices: content.lines.map(({ units }, place) => ({ place, cents: 7_500 * units })), notes: [{ kind: 'TOO_MANY_UNITS', place: 0, code: 'ZZ101', limit: 1 }] }]
}

const BASE = {
  [`GET ${API}/me`]: [200, coder],
  [`GET ${API}/encounters/v-1`]: [200, VISIT],
  [`GET ${API}/providers?practiceId=${QFP.id}`]: [200, { items: [] }],
  [`GET ${API}/encounters/often?providerId=d-1`]: [200, { items: [{ code: 'ZZ102', description: 'Invented visit' }] }],
  [`POST ${API}/encounters/notes`]: prices,
} satisfies Parameters<typeof serve>[0]

const sent = (calls: Call[], method: string, path: string) => calls.filter((call) => call.method === method && call.url === `${API}/${path}`)
const line = async (place: number) => within(await screen.findByRole('group', { name: `Line ${String(place)}` }))

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

test('a line points to a diagnosis and not to a place', () => {
  const values = valuesOf(VISIT)
  expect(contentOf(values).lines[0]?.pointers).toEqual([2])
  expect(contentOf({ ...values, diagnoses: ['ZZD03', 'ZZD01', 'ZZD02'] }).lines[0]?.pointers).toEqual([3])
  expect(pointerFault(['ZZD02'], ['ZZD01'])).toContain('not on the visit')
  expect(pointerFault(undefined, undefined)).toBeUndefined()
})

test('modifiers are read as people write them', () => {
  expect(contentOf({ ...valuesOf(VISIT), lines: [{ code: ' zz101 ', modifiers: '25, lt', units: 1, chargeCents: 1 }] }).lines[0]).toMatchObject({ code: 'ZZ101', modifiers: ['25', 'LT'] })
  expect(modifierFault('25 25')).toBeDefined()
  expect(modifierFault('A1 A2 A3 A4 A5')).toBeDefined()
  expect(modifierFault('')).toBeUndefined()
})

test('only whole lines are asked about and keep their place', () => {
  const values = valuesOf(VISIT)
  const question = questionOf({ ...values, lines: [{ code: 'Z Z' }, { code: 'ZZ101', units: 1 }] })
  expect(question?.places).toEqual([1])
  expect(question?.uncharged).toEqual([1])
  expect(questionOf({ ...values, serviceDate: '' })).toBeUndefined()
})

test('a note says what to do in words', () => {
  expect(noteText({ kind: 'AUTHORIZATION_SHORT', place: 0, code: 'ZZ301', limit: 1 })).toBe('The authorization for ZZ301 has only 1 unit left.')
})

test('the charge follows the price list until somebody types another one', async () => {
  serve(BASE)
  openApp('/encounters/v-1')
  const first = await line(1)
  const units = first.getByLabelText('Units')
  const charge = first.getByLabelText<HTMLInputElement>('Charge')
  await userEvent.clear(units)
  await userEvent.type(units, '3')
  await waitFor(() => {
    expect(charge.value).toBe('225.00')
  })
  expect(screen.getByText('Payers usually pay at most 1 unit of ZZ101.')).toBeTruthy()

  await userEvent.clear(charge)
  await userEvent.type(charge, '80')
  await userEvent.clear(units)
  await userEvent.type(units, '2')
  await new Promise((done) => setTimeout(done, 700))
  expect(Number(charge.value)).toBe(80)
})

test('a price of another number of units or another code is never saved', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/encounters/notes`]: [200, { prices: [], notes: [] }] })
  openApp('/encounters/v-1')
  const first = await line(1)
  const units = first.getByLabelText('Units')
  const charge = first.getByLabelText<HTMLInputElement>('Charge')
  expect(charge.value).toBe('75.00')
  await userEvent.clear(units)
  await userEvent.type(units, '4')
  expect(charge.value).toBe('')
  await userEvent.click(screen.getByRole('button', { name: 'Save and finalize' }))
  expect(await screen.findByText('Write an amount.')).toBeTruthy()
  await userEvent.type(charge, '80')
  await userEvent.type(first.getByLabelText('Modifiers'), ' LT')
  expect(Number(charge.value)).toBe(80)
  expect(sent(calls, 'PUT', 'encounters/v-1')).toHaveLength(0)
})

test('a charge from a day without a price list stays when a list comes later', async () => {
  serve({ ...BASE, [`GET ${API}/encounters/v-1`]: [200, { ...VISIT, lines: VISIT.lines.map(({ listedCents, ...kept }) => ({ ...kept, chargeCents: (listedCents ?? 0) + 2_400 })) }] })
  openApp('/encounters/v-1')
  const first = await line(1)
  await screen.findByText('Payers usually pay at most 1 unit of ZZ101.')
  await new Promise((done) => setTimeout(done, 100))
  expect(first.getByLabelText<HTMLInputElement>('Charge').value).toBe('99.00')
})

test('the diagnosis that was picked first stays the first reason', () => {
  const values = valuesOf(VISIT)
  expect(contentOf({ ...values, lines: [{ code: 'ZZ101', units: 1, chargeCents: 1, pointers: ['ZZD02', 'ZZD01'] }] }).lines[0]?.pointers).toEqual([2, 1])
})

test('a new visit starts with the day that it is at the practice', async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-26T02:00:00Z') })
  serve({ ...BASE, [`GET ${API}/patients/w-1`]: [200, PATIENT] })
  openApp('/patients/w-1/encounters/new')
  expect((await screen.findByLabelText<HTMLInputElement>('Date of service')).value).toBe('2026-12-25')
})

test('a late charge starts with the day, the place and the provider of its visit', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${API}/patients/w-1`]: [200, PATIENT],
    [`GET ${API}/encounters/v-1`]: [200, { ...VISIT, state: 'FINALIZED', placeOfService: '22' }],
    [`POST ${API}/encounters`]: [201, { id: 'v-1', version: 0, state: 'OPEN', voidAsked: false }],
  })
  openApp('/patients/w-1/encounters/new?parent=v-1')
  await userEvent.click(await screen.findByRole('button', { name: 'Open visit' }))

  await waitFor(() => {
    expect(sent(calls, 'POST', 'encounters').map(({ body }) => body)).toEqual([
      { practiceId: QFP.id, patientId: 'w-1', parentId: 'v-1', content: { providerId: 'd-1', serviceDate: '2026-12-20', placeOfService: '22', diagnoses: [], lines: [] } },
    ])
  })
})

test('after a line is removed the next one has the focus', async () => {
  serve({ ...BASE, [`GET ${API}/encounters/v-1`]: [200, { ...VISIT, lines: ['l-1', 'l-2'].map((id) => ({ ...VISIT.lines[0], id })) }] })
  openApp('/encounters/v-1')
  await userEvent.click((await line(1)).getByRole('button', { name: 'Remove' }))
  expect(screen.queryByRole('group', { name: 'Line 2' })).toBeNull()
  expect(document.activeElement).toBe((await line(1)).getByLabelText('Code'))
  await userEvent.click((await line(1)).getByRole('button', { name: 'Remove' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Add line' }))
})

test('Enter adds a line with one unit that points to the main diagnosis', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/encounters/v-1`]: [200, { id: 'v-1', version: 5, state: 'OPEN', voidAsked: false }] })
  openApp('/encounters/v-1')
  await userEvent.type((await line(1)).getByLabelText('Code'), '{Enter}')
  const second = await line(2)
  expect(document.activeElement).toBe(second.getByLabelText('Code'))
  await userEvent.keyboard('zz102')
  await waitFor(() => {
    expect(second.getByLabelText<HTMLInputElement>('Charge').value).toBe('75.00')
  })
  expect(sent(calls, 'PUT', 'encounters/v-1')).toHaveLength(0)
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))

  await waitFor(() => {
    expect(sent(calls, 'PUT', 'encounters/v-1')).toHaveLength(1)
  })
  const [saved] = sent(calls, 'PUT', 'encounters/v-1')
  expect((saved?.body as EncounterContent).lines[1]).toEqual({ code: 'ZZ102', modifiers: [], units: 1, chargeCents: 7_500, pointers: [1] })
})

test('Enter after a whole code goes on, also when the suggestion for it is open', async () => {
  serve({ ...BASE, [`GET ${API}/codes?kind=PROCEDURE&q=ZZ102&day=2026-12-20`]: [200, { items: [{ code: 'ZZ102', description: 'Invented visit' }] }] })
  openApp('/encounters/v-1')
  const code = (await line(1)).getByLabelText<HTMLInputElement>('Code')
  await userEvent.clear(code)
  await userEvent.type(code, 'ZZ102')
  await waitFor(() => {
    expect(document.querySelector('.ant-select-item-option')?.textContent).toBe('ZZ102  Invented visit')
  })
  await userEvent.keyboard('{Enter}')

  expect(document.activeElement).toBe((await line(2)).getByLabelText('Code'))
  expect(code.value).toBe('ZZ102')
})

test('a visit that cannot be final yet stays saved and is saved again with its new version', async () => {
  let version = 4
  const calls = serve({
    ...BASE,
    [`PUT ${API}/encounters/v-1`]: () => [200, { id: 'v-1', version: ++version, state: 'OPEN', voidAsked: false }],
    [`POST ${API}/encounters/v-1/finalize`]: refusal(422, 'not-valid', 'Some fields are wrong.', [{ pointer: '#/lines/0/code', detail: 'This code is not valid on the date of service.' }]),
  })
  openApp('/encounters/v-1')
  await line(1)
  await userEvent.click(screen.getByRole('button', { name: 'Save and finalize' }))
  expect((await screen.findAllByText('This code is not valid on the date of service.')).length).toBeGreaterThan(0)
  await userEvent.click(screen.getByRole('button', { name: 'Save' }))

  await waitFor(() => {
    expect(sent(calls, 'PUT', 'encounters/v-1').map(({ headers }) => headers.get('If-Match'))).toEqual(['"4"', '"5"'])
  })
  expect(sent(calls, 'POST', 'encounters/v-1/finalize').map(({ headers }) => headers.get('If-Match'))).toEqual(['"5"'])
})

test('a final visit is read only and can be taken back with a reason', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${API}/encounters/v-1`]: [200, { ...VISIT, state: 'FINALIZED', finalizedAt: '2026-12-20T12:00:00Z' }],
    [`POST ${API}/encounters/v-1/void`]: [200, { id: 'v-1', version: 5, state: 'VOIDED', voidAsked: false }],
  })
  openApp('/encounters/v-1')
  await userEvent.click(await screen.findByRole('button', { name: 'Take back visit' }))
  expect(screen.queryByRole('button', { name: 'Save' })).toBeNull()
  expect(screen.getByRole('link', { name: 'Add a late charge' }).getAttribute('href')).toBe('/patients/w-1/encounters/new?parent=v-1')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.type(dialog.getByRole('textbox'), 'Wrong patient')
  await userEvent.click(dialog.getByRole('button', { name: 'Take back visit' }))

  await waitFor(() => {
    expect(sent(calls, 'POST', 'encounters/v-1/void').map(({ body }) => body)).toEqual([{ reason: 'Wrong patient' }])
  })
})

test('the one who asked for a void cannot agree to it', async () => {
  const manager = { ...coder, permissions: ['encounter.read', 'encounter.void.write', 'encounter.void.approve'] } as typeof BILLER
  const asked = (askedByMe: boolean) => ({ ...VISIT, state: 'FINALIZED', voiding: { reason: 'Billed twice', askedByMe } })
  serve({ ...BASE, [`GET ${API}/me`]: [200, manager], [`GET ${API}/encounters/v-1`]: [200, asked(true)] })
  openApp('/encounters/v-1')
  expect(await screen.findByText(/You asked for it yourself/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: /take back/i })).toBeNull()
  cleanup()

  serve({ ...BASE, [`GET ${API}/me`]: [200, manager], [`GET ${API}/encounters/v-1`]: [200, asked(false)] })
  openApp('/encounters/v-1')
  expect(await screen.findByRole('button', { name: 'Agree and take back' })).toBeTruthy()
})
