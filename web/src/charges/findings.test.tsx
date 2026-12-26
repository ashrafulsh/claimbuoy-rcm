import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Encounter, ScrubFinding, ScrubRun } from '../../target/generated/billing'
import { BILLER, openApp, QFP, refusal, serve } from '../testing'
import { inOrder, repairOf, verdictOf } from './findings'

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
  diagnoses: ['ZZD01'],
  lines: [
    { id: 'l-1', code: 'ZZ101', modifiers: [], units: 1, chargeCents: 7_500, pointers: [1], priceChanged: false, authorized: false },
    { id: 'l-2', code: 'ZZ301', modifiers: [], units: 1, chargeCents: 9_000, pointers: [], priceChanged: false, authorized: false },
  ],
  selfPay: false,
}
const finding = (id: string, more: Partial<ScrubFinding>): ScrubFinding => ({
  id,
  code: 'AUTH-001',
  name: 'Authorization there and valid',
  severity: 'ERROR',
  inputs: [{ field: 'line.auth', value: 'MISSING' }],
  message: 'Line 2: ZZ301 needs an authorization.',
  fix: 'Ask the payer.',
  target: 'AUTHORIZATION',
  overridden: false,
  ...more,
})
const AUTH = finding('f-1', { lineNo: 2 })
const POINTER = finding('f-2', { lineNo: 2, code: 'BASE-002', message: 'Line 2: ZZ301 points to no diagnosis.', target: 'LINE' })
const SOON = finding('f-3', { code: 'TIME-002', severity: 'WARNING', message: 'Four days are left.', target: 'VISIT' })
const RUN: ScrubRun = { id: 'u-1', encounterId: 'v-1', patientId: 'w-1', ruleSetId: 's-1', setNumber: 1, firstPass: false, latest: true, at: '2026-12-20T10:00:00Z', findings: [SOON, AUTH, POINTER] }
const manager = {
  ...BILLER,
  permissions: ['patient.read', 'encounter.read', 'encounter.write', 'reference.read', 'priorauth.write', 'scrub.finding.read', 'scrub.finding.write', 'scrub.rule.read', 'scrub.rule.approve'],
  practices: [QFP],
} as typeof BILLER
const reader = { ...manager, permissions: ['encounter.read', 'scrub.finding.read'] } as typeof BILLER
const BASE = {
  [`GET ${API}/me`]: [200, manager],
  [`GET ${API}/encounters/v-1`]: [200, VISIT],
  [`GET ${API}/encounters/v-1/scrub`]: [200, RUN],
  [`GET ${API}/providers?practiceId=${QFP.id}`]: [200, { items: [] }],
  [`GET ${API}/encounters/often?providerId=d-1`]: [200, { items: [] }],
  [`POST ${API}/encounters/notes`]: [200, { prices: [], notes: [] }],
} satisfies Parameters<typeof serve>[0]

const check = async () => within(await screen.findByRole('region', { name: 'Check of the claim' }))

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('what stops the claim comes first, what was accepted last', () => {
  const accepted = { ...AUTH, id: 'f-4', overridden: true }
  expect(inOrder([accepted, SOON, AUTH]).map(({ id }) => id)).toEqual(['f-1', 'f-3', 'f-4'])
  expect(verdictOf([AUTH, POINTER])).toBe('2 findings stop this claim.')
  expect(verdictOf([accepted, SOON])).toBe('Nothing stops this claim, but look at the warnings.')
  expect(verdictOf([accepted])).toBe('Nothing stops this claim.')
})

test('a repair is offered where the reader may make it', () => {
  const place = { encounterId: 'v-1', patientId: 'w-1', state: 'OPEN' as const }
  const all = () => true
  expect(repairOf({ ...place, target: 'LINE', lineNo: 2 }, all)?.to).toBe('/encounters/v-1#lines_1_code')
  expect(repairOf({ ...place, target: 'LINE' }, all)).toBeUndefined()
  expect(repairOf({ ...place, target: 'LINE', lineNo: 2, state: 'FINALIZED' }, all)).toBeUndefined()
  expect(repairOf({ ...place, target: 'AUTHORIZATION' }, all)?.label).toBe('Request authorization')
  expect(repairOf({ ...place, target: 'AUTHORIZATION' }, () => false)?.to).toBe('/patients/w-1')
})

test('a finding leads to its field and shows what the rule read', async () => {
  serve(BASE)
  openApp('/encounters/v-1')
  const panel = await check()
  expect(panel.getByText('2 findings stop this claim.')).toBeTruthy()
  expect(panel.getByRole('link', { name: 'Request authorization' }).getAttribute('href')).toBe('/patients/w-1/prior-auths/new')
  expect(panel.getByRole('link', { name: 'AUTH-001' }).getAttribute('href')).toBe('/setup/rules/s-1/AUTH-001')
  expect(panel.getAllByText('MISSING')).toHaveLength(3)
  const [toLine] = panel.getAllByRole('link', { name: 'Go to the field' })
  await userEvent.click(toLine as HTMLElement)
  await waitFor(() => {
    expect(document.activeElement?.id).toBe('lines_1_code')
  })
})

test('a manager accepts an error with a reason', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/scrub-findings/f-1/override`]: [200, { ...RUN, findings: [{ ...AUTH, overridden: true, overrideReason: 'The payer agreed by phone' }] }] })
  openApp('/encounters/v-1')
  const panel = await check()
  await userEvent.click(panel.getAllByRole('button', { name: 'Accept anyway' })[0] as HTMLElement)
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.type(dialog.getByRole('textbox'), 'The payer agreed by phone')
  await userEvent.click(dialog.getByRole('button', { name: 'Accept anyway' }))
  expect(await panel.findByText('Accepted because: The payer agreed by phone')).toBeTruthy()
  expect(panel.getByText('Nothing stops this claim.')).toBeTruthy()
  expect(calls.find(({ url }) => url.endsWith('/override'))?.body).toEqual({ reason: 'The payer agreed by phone' })
})

test('a visit that was never checked says so and can be checked', async () => {
  serve({ ...BASE, [`GET ${API}/encounters/v-1/scrub`]: refusal(404, 'not-found', 'There is no such entry.'), [`POST ${API}/encounters/v-1/scrub`]: [200, { ...RUN, findings: [] }] })
  openApp('/encounters/v-1')
  const panel = await check()
  expect(panel.getByText(/was not checked against the rules yet/)).toBeTruthy()
  await userEvent.click(panel.getByRole('button', { name: 'Check now' }))
  expect(await panel.findByText('Nothing stops this claim.')).toBeTruthy()
})

test('a reader sees findings and no way to change them', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, reader], [`GET ${API}/encounters/v-1`]: [200, { ...VISIT, state: 'FINALIZED' }] })
  openApp('/encounters/v-1')
  const panel = await check()
  expect(panel.queryByRole('button')).toBeNull()
  expect(panel.queryByRole('link', { name: 'AUTH-001' })).toBeNull()
})

test('the worklist is grouped by rule and one rule can be picked', async () => {
  const row = { id: 'f-1', encounterId: 'v-1', patientId: 'w-1', firstName: 'Wobble', lastName: 'Testerson', payerName: 'Zorblatt Mutual (DEMO)', serviceDate: '2026-12-20', state: 'FINALIZED', severity: 'ERROR', message: AUTH.message, fix: AUTH.fix, target: 'AUTHORIZATION' }
  const calls = serve({
    ...BASE,
    [`GET ${API}/scrub-findings/groups?practiceId=${QFP.id}`]: [200, { items: [{ code: 'AUTH-001', name: AUTH.name, severity: 'ERROR', count: 1 }] }],
    [`GET ${API}/scrub-findings?practiceId=${QFP.id}`]: [200, { items: [row] }],
    [`GET ${API}/scrub-findings?practiceId=${QFP.id}&code=AUTH-001`]: [200, { items: [row] }],
  })
  const app = openApp('/scrub')
  await userEvent.click(within(await screen.findByRole('table', { name: 'Rules with findings' })).getByRole('link', { name: 'AUTH-001' }))
  expect(app.address()).toBe('/scrub?rule=AUTH-001')
  expect(await screen.findByRole('heading', { name: 'Findings of AUTH-001' })).toBeTruthy()
  await waitFor(() => {
    expect(calls.some(({ url }) => url.endsWith('&code=AUTH-001'))).toBe(true)
  })
  await userEvent.click(await screen.findByText(AUTH.message))
  expect((await screen.findByRole('link', { name: 'Request authorization' })).getAttribute('href')).toBe('/patients/w-1/prior-auths/new')
})
