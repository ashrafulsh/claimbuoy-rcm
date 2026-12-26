import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Rule, RuleSet, RuleTest } from '../../target/generated/billing'
import { BILLER, openApp, refusal, serve } from '../testing'
import { differencesOf, ruleOf, ruleValuesOf } from './claimRules'
import { conditionOf, simpleOf, textOf } from './conditions'

const API = '/api/billing/v1'
const AUTH: Rule = {
  code: 'AUTH-001',
  name: 'Authorization there and valid',
  severity: 'ERROR',
  payers: [],
  practices: [],
  condition: { where: { in: ['line.auth', ['MISSING', 'EXPIRED']] }, forEach: 'lines' },
  message: 'Line {line.no}: {line.code} needs an authorization.',
  fix: 'Ask the payer.',
  target: 'AUTHORIZATION',
}
const TIME: Rule = { ...AUTH, code: 'TIME-002', name: 'Filing limit close', severity: 'WARNING', condition: { lt: ['claim.filingDaysLeft', 10] }, message: 'Soon.', target: 'VISIT' }
const FIRST: RuleSet = {
  head: { id: 's-1', number: 1, state: 'PUBLISHED', effectiveFrom: '2000-01-01', ruleCount: 2, publishedAt: '2026-12-01T10:00:00Z', version: 1 },
  rules: [
    { id: 'r-1', rule: AUTH },
    { id: 'r-2', rule: TIME },
  ],
}
const DRAFT: RuleSet = {
  head: { id: 's-2', number: 2, state: 'DRAFT', ruleCount: 2, version: 3 },
  rules: [
    { id: 'r-3', rule: AUTH },
    { id: 'r-4', rule: { ...TIME, condition: { lt: ['claim.filingDaysLeft', 20] } } },
  ],
}
const TEST: RuleTest = {
  id: 't-1',
  state: 'DONE',
  setVersion: 3,
  visits: 10,
  results: [{ code: 'TIME-002', severity: 'WARNING', total: 4, added: 1, lost: 0, addedVisits: [{ encounterId: 'v-1', serviceDate: '2026-12-01', patientNumber: 'P00000001' }], lostVisits: [] }],
  requestedAt: '2026-12-02T10:00:00Z',
  finishedAt: '2026-12-02T10:00:05Z',
}
const FIELDS = [
  { name: 'payer.id', list: 'CLAIM', type: 'TEXT', choices: [] },
  { name: 'claim.filingDaysLeft', list: 'CLAIM', type: 'NUMBER', choices: [] },
  { name: 'line.charge', list: 'LINES', type: 'MONEY', choices: [] },
  { name: 'line.code', list: 'LINES', type: 'TEXT', choices: [] },
  { name: 'line.auth', list: 'LINES', type: 'TEXT', choices: ['MISSING', 'EXPIRED', 'OK'] },
]
const manager = { ...BILLER, roles: ['BILLING_MANAGER' as const], permissions: ['scrub.rule.read', 'scrub.rule.write', 'scrub.rule.approve', 'reference.read'] } as typeof BILLER
const reader = { ...manager, permissions: ['scrub.rule.read'] } as typeof BILLER
const NO_TEST = refusal(404, 'not-found', 'There is no such entry.')
const BASE = {
  [`GET ${API}/me`]: [200, manager],
  [`GET ${API}/payers?limit=100`]: [200, { items: [] }],
  [`GET ${API}/rule-sets`]: [200, { items: [DRAFT.head, FIRST.head] }],
  [`GET ${API}/rule-sets?limit=100`]: [200, { items: [DRAFT.head, FIRST.head] }],
  [`GET ${API}/rule-sets/fields`]: [200, { items: FIELDS }],
  [`GET ${API}/rule-sets/s-1`]: [200, FIRST],
  [`GET ${API}/rule-sets/s-2`]: [200, DRAFT],
  [`GET ${API}/rule-sets/s-2/test-run`]: NO_TEST,
} satisfies Parameters<typeof serve>[0]

async function pick(label: string, option: string) {
  await userEvent.click(screen.getByRole('combobox', { name: label }))
  await userEvent.click(await waitFor(() => document.querySelector<HTMLElement>(`.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option[title="${option}"]`) ?? Promise.reject(new Error(option))))
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test.each([
  [{ forEach: 'lines', where: { in: ['line.auth', ['MISSING']] } }],
  [{ forAny: 'diagnoses', where: { any: [{ eq: ['diagnosis.valid', false] }, { missing: 'diagnosis.code' }] } }],
  [{ forEach: 'lines', where: { all: [{ eq: ['line.code', 'ZZ201'] }, { not: { eq: ['line.modifiers', 'Z1'] } }] } }],
  [{ forEach: 'lines', where: { pairConflict: 'line' } }],
  [{ any: [{ eq: ['patient.hasAddress', false] }] }],
  [{ lt: ['claim.filingDaysLeft', 0] }],
])('checks become the same condition again: %j', (condition) => {
  const simple = simpleOf(condition)
  expect(simple && conditionOf(simple)).toEqual(condition)
})

test.each([
  [{ all: [{ exists: 'payer.id' }, { any: [{ missing: 'payer.id' }] }] }],
  [{ not: { gt: ['line.units', 1] } }],
  [{ count: ['lines', 'gt', 3] }],
  [{ forEach: 'lines', where: { eq: ['line.code', 'A'] }, more: 1 }],
  [{ eq: ['a', 'b', 'c'] }],
  [{ notEq: ['a', 'b'] }],
  [{ in: ['a', 'b'] }],
  [[]],
  [null],
])('a condition with more in it than checks is left as JSON: %j', (condition) => {
  expect(simpleOf(condition)).toBeUndefined()
})

test('a rule that is read and sent again stays the same', () => {
  expect(ruleOf(ruleValuesOf(AUTH))).toEqual(AUTH)
  expect(textOf(AUTH.condition).indexOf('forEach')).toBeLessThan(textOf(AUTH.condition).indexOf('where'))
  expect(() => ruleOf({ ...ruleValuesOf(AUTH), condition: '{' })).toThrow('not valid JSON')
})

test('two sets differ by what was added, removed and changed, not by the order of keys', () => {
  const turned = { ...AUTH, condition: { forEach: 'lines', where: { in: ['line.auth', ['MISSING', 'EXPIRED']] } } }
  expect(differencesOf([{ id: 'a', rule: AUTH }], [{ id: 'b', rule: turned }])).toEqual([])
  expect(differencesOf(FIRST.rules, [...DRAFT.rules.slice(1), { id: 'n', rule: { ...AUTH, code: 'NEW-001' } }]).map(({ code, kind, parts }) => [code, kind, parts.length])).toEqual([
    ['AUTH-001', 'REMOVED', 8],
    ['NEW-001', 'ADDED', 8],
    ['TIME-002', 'CHANGED', 1],
  ])
})

test('a published set is only read, and the next one starts from it', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/rule-sets`]: [201, DRAFT] })
  const app = openApp('/setup/rules')
  await userEvent.click(await screen.findByRole('link', { name: 'Set 1' }))
  expect(await screen.findByRole('table', { name: 'Rules' })).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Add rule' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Publish' })).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Start next set from this one' }))
  await waitFor(() => {
    expect(app.address()).toBe('/setup/rules/s-2')
  })
  expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ fromId: 's-1' })
  expect(await screen.findByRole('button', { name: 'Run test' })).toBeTruthy()
})

test('the text of a rule can be read in an old set', async () => {
  serve({ ...BASE, [`GET ${API}/me`]: [200, reader] })
  openApp('/setup/rules/s-1/AUTH-001')
  expect(await screen.findByRole('heading', { level: 1, name: 'AUTH-001 Authorization there and valid' })).toBeTruthy()
  expect(screen.getByText(/"line\.auth"/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save rule' })).toBeNull()
})

test('checks are changed by choosing, and the JSON beside them says the same', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/rule-sets/s-2/rules/r-4`]: [200, DRAFT] })
  const app = openApp('/setup/rules/s-2/TIME-002')
  const json = await screen.findByRole('textbox', { name: /The same as JSON/ })
  await pick('How', 'is at most')
  expect((json as HTMLTextAreaElement).value).toContain('"lte"')
  await userEvent.click(screen.getByRole('button', { name: 'Add check' }))
  await pick('Finds something when', 'one of the checks is true')
  const second = within(screen.getByRole('group', { name: 'Check 2' }))
  await userEvent.click(second.getByRole('combobox', { name: 'What' }))
  await userEvent.click(await waitFor(() => document.querySelector<HTMLElement>('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option[title="payer.id"]') ?? Promise.reject(new Error('payer.id'))))
  await userEvent.type(second.getByRole('textbox', { name: 'Value' }), 'ZZPAY01')
  await userEvent.click(screen.getByRole('button', { name: 'Save rule' }))
  await waitFor(() => {
    expect(app.address()).toBe('/setup/rules/s-2')
  })
  const sent = calls.find(({ method }) => method === 'PUT')
  expect(sent?.headers.get('If-Match')).toBe('"3"')
  expect((sent?.body as Rule).condition).toEqual({ any: [{ lte: ['claim.filingDaysLeft', 20] }, { eq: ['payer.id', 'ZZPAY01'] }] })
})

test('JSON that cannot be read is said at once and is not sent, and a refused part is named', async () => {
  const calls = serve({
    ...BASE,
    [`PUT ${API}/rule-sets/s-2/rules/r-3`]: refusal(422, 'invalid-input', 'Some fields need a change.', [{ pointer: '#/condition/where/in/0', detail: 'Use one of these fields: line.auth.' }]),
  })
  openApp('/setup/rules/s-2/AUTH-001')
  const json = await screen.findByRole('textbox', { name: /The same as JSON/ })
  fireEvent.change(json, { target: { value: '{"forEach"' } })
  await userEvent.click(screen.getByRole('button', { name: 'Save rule' }))
  expect(await screen.findByText('This is not valid JSON.')).toBeTruthy()
  expect(calls.some(({ method }) => method === 'PUT')).toBe(false)
  fireEvent.change(json, { target: { value: '{"forEach":"lines","where":{"in":["line.aut",["MISSING"]]}}' } })
  await userEvent.click(screen.getByRole('button', { name: 'Save rule' }))
  expect(await screen.findByText('At where/in/0: Use one of these fields: line.auth.')).toBeTruthy()
})

test('a rule that fires often has to be agreed to before the set is published', async () => {
  const published = { ...DRAFT, head: { ...DRAFT.head, state: 'PUBLISHED' as const, version: 4, effectiveFrom: '2026-12-03' } }
  const calls = serve({ ...BASE, [`GET ${API}/rule-sets/s-2/test-run`]: [200, TEST], [`POST ${API}/rule-sets/s-2/publish`]: [200, published] })
  openApp('/setup/rules/s-2')
  const result = await screen.findByRole('table', { name: 'Result of the test' })
  expect(within(result).getByText('40 %')).toBeTruthy()
  await userEvent.click(within(result).getByText('TIME-002'))
  expect(await screen.findByRole('link', { name: 'P00000001' })).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Close' }))
  await userEvent.click(await screen.findByRole('checkbox', { name: /TIME-002 \(40 %\) is meant to fire that often/ }))
  await userEvent.click(screen.getByRole('button', { name: 'Publish' }))
  await waitFor(() => {
    expect(screen.queryByRole('button', { name: 'Publish' })).toBeNull()
  })
  const sent = calls.find(({ method }) => method === 'POST')
  expect(sent?.body).toEqual({ oftenAccepted: true })
  expect(sent?.headers.get('If-Match')).toBe('"3"')
})

test('a test that ran before the last change asks for another one', async () => {
  serve({ ...BASE, [`GET ${API}/rule-sets/s-2/test-run`]: [200, { ...TEST, setVersion: 2 }] })
  openApp('/setup/rules/s-2')
  expect(await screen.findByText(/changed after this test/)).toBeTruthy()
  expect(screen.queryByRole('checkbox')).toBeNull()
})

test('two sets are compared', async () => {
  serve(BASE)
  openApp('/setup/rules/s-2')
  await screen.findByRole('combobox', { name: 'Compare with' })
  await pick('Compare with', 'Set 1')
  const table = await screen.findByRole('table', { name: 'Differences' })
  expect(within(table).getAllByRole('row')).toHaveLength(2)
  await userEvent.click(within(table).getByText('TIME-002'))
  const drawer = await screen.findByRole('dialog')
  expect(drawer.textContent).toContain('10')
  expect(drawer.textContent).toContain('20')
})

test('amounts in a list are typed in dollars and kept in cents', async () => {
  const charge: RuleSet = { ...DRAFT, rules: [{ id: 'r-5', rule: { ...AUTH, condition: { forEach: 'lines', where: { in: ['line.charge', [15_050]] } } } }] }
  serve({ ...BASE, [`GET ${API}/rule-sets/s-2`]: [200, charge] })
  openApp('/setup/rules/s-2/AUTH-001')
  const json = await screen.findByRole('textbox', { name: /The same as JSON/ })
  expect(await screen.findByText('150.50')).toBeTruthy()
  await userEvent.type(screen.getByRole('combobox', { name: 'Value' }), '310,')
  expect((JSON.parse((json as HTMLTextAreaElement).value) as { where: unknown }).where).toEqual({ in: ['line.charge', [15_050, 31_000]] })
  expect(screen.getByText('310.00')).toBeTruthy()
})

test('a test that never came back can be started again', async () => {
  serve({ ...BASE, [`GET ${API}/rule-sets/s-2/test-run`]: [200, { ...TEST, state: 'RUNNING', requestedAt: new Date(Date.now() - 11 * 60_000).toISOString() }] })
  openApp('/setup/rules/s-2')
  expect(await screen.findByText(/The last test broke off/)).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Run test' })).toBeTruthy()
})

test('a test that just began is waited for', async () => {
  serve({ ...BASE, [`GET ${API}/rule-sets/s-2/test-run`]: [200, { ...TEST, state: 'RUNNING', requestedAt: new Date().toISOString() }] })
  openApp('/setup/rules/s-2')
  expect(await screen.findByText(/The test is running/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Run test' })).toBeNull()
})

test('publishing names a set that waits for its day', async () => {
  const waiting = { ...FIRST.head, id: 's-9', number: 9, effectiveFrom: '2999-01-01' }
  serve({ ...BASE, [`GET ${API}/rule-sets?limit=100`]: [200, { items: [DRAFT.head, waiting, FIRST.head] }] })
  openApp('/setup/rules/s-2')
  expect(await screen.findByText(/set 9 is never used/)).toBeTruthy()
  expect(screen.queryByText(/set 1 is never used/)).toBeNull()
})
