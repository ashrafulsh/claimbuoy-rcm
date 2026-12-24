import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { DeadLetter } from '../../target/generated/billing'
import { OPERATOR, openApp, refusal, serve } from '../testing'

const PAGE = '/platform/dead-letters'
const SERVICES = ['billing', 'edi', 'ledger', 'insight']
const listOf = (service: string) => `/api/${service}/v1/platform/dead-letters`
const NOTHING = Object.fromEntries(SERVICES.map((service) => [`GET ${listOf(service)}`, [200, { items: [] }] as [number, unknown]]))
const BASE = { 'GET /api/billing/v1/me': [200, OPERATOR] as [number, unknown], ...NOTHING }

const EVENT: DeadLetter = {
  id: 'event:ledger-reference:01943000-0000-7000-8000-00000000e001',
  kind: 'EVENT',
  source: 'cb.billing.reference.v1',
  reader: 'ledger-reference',
  type: 'PracticeChanged',
  messageId: '01943000-0000-7000-8000-00000000e001',
  tenantId: '01943000-0000-7000-8000-0000000000ff',
  at: '2026-12-24T09:00:00Z',
  attempts: 4,
  error: 'IllegalStateException',
  state: 'PARKED',
}
const JOB: DeadLetter = {
  id: 'job:cb.edi.process-file:01943000-0000-7000-8000-00000000e002',
  kind: 'JOB',
  source: 'cb.edi.process-file',
  reader: 'edi',
  type: 'ProcessFile',
  at: '2026-12-24T10:00:00Z',
  attempts: 4,
  error: 'delivery_limit',
  state: 'PARKED',
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('the messages of all services stand in one list, the newest first', async () => {
  serve({ ...BASE, [`GET ${listOf('ledger')}`]: [200, { items: [EVENT] }], [`GET ${listOf('edi')}`]: [200, { items: [JOB] }] })
  openApp(PAGE)

  await screen.findByRole('row', { name: /PracticeChanged/ })
  await screen.findByRole('row', { name: /ProcessFile/ })
  const [, first, second] = screen.getAllByRole('row')
  expect(first?.textContent).toContain('ProcessFile')
  expect(first?.textContent).toContain('Partner exchange')
  expect(second?.textContent).toContain('PracticeChanged')
  expect(second?.textContent).toContain('Ledger')
  expect(screen.queryByRole('alert')).toBeNull()
})

test('without a dead letter the page says so', async () => {
  serve(BASE)
  openApp(PAGE)

  expect(await screen.findByText('Every message was handled')).toBeTruthy()
})

test('a service that does not answer is named and the others are shown', async () => {
  serve({ ...BASE, [`GET ${listOf('ledger')}`]: [200, { items: [EVENT] }], [`GET ${listOf('insight')}`]: refusal(403, 'forbidden', 'Not here.') })
  openApp(PAGE)

  expect(await screen.findByRole('row', { name: /PracticeChanged/ })).toBeTruthy()
  expect((await screen.findByRole('alert')).textContent).toContain('Reports does not answer')
})

test('one service is read page by page', async () => {
  const calls = serve({
    ...BASE,
    [`GET ${listOf('ledger')}`]: [200, { items: [EVENT], next: 'later' }],
    [`GET ${listOf('ledger')}?cursor=later`]: [200, { items: [{ ...EVENT, id: 'event:ledger-reference:x', type: 'TenantChanged' }] }],
  })
  openApp(`${PAGE}?service=ledger`)

  await userEvent.click(await screen.findByRole('button', { name: 'Next page' }))
  expect(await screen.findByRole('row', { name: /TenantChanged/ })).toBeTruthy()
  expect(calls.some(({ url }) => url.includes('/api/edi/'))).toBe(false)
})

test('more than one page of several services asks for the choice of one', async () => {
  serve({ ...BASE, [`GET ${listOf('ledger')}`]: [200, { items: [EVENT], next: 'later' }] })
  openApp(PAGE)

  expect(await screen.findByText(/Ledger has more/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Next page' })).toBeNull()
})

test('a replay goes to the service that keeps the message', async () => {
  const replay = `${listOf('ledger')}/${encodeURIComponent(EVENT.id)}/replay`
  const calls = serve({ ...BASE, [`GET ${listOf('ledger')}`]: [200, { items: [EVENT] }], [`POST ${replay}`]: [202] })
  openApp(PAGE)
  await userEvent.click(await screen.findByRole('row', { name: /PracticeChanged/ }))
  const details = await screen.findByRole('dialog')
  expect(details.textContent).toContain('ledger-reference')
  await userEvent.click(within(details).getByRole('button', { name: 'Replay' }))

  expect(await within(details).findByText(/The replay has begun/)).toBeTruthy()
  expect(calls.filter(({ url }) => url === replay)).toHaveLength(1)
})

test('a message is discarded with a reason and leaves the list', async () => {
  let left = [EVENT]
  const discard = `${listOf('ledger')}/${encodeURIComponent(EVENT.id)}/discard`
  const calls = serve({
    ...BASE,
    [`GET ${listOf('ledger')}`]: () => [200, { items: left }],
    [`POST ${discard}`]: () => {
      left = []
      return [204]
    },
  })
  const { address } = openApp(PAGE)
  await userEvent.click(await screen.findByRole('row', { name: /PracticeChanged/ }))
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Discard' }))
  await userEvent.type(await screen.findByRole('textbox'), 'sent twice by a test')
  await userEvent.click(screen.getAllByRole('button', { name: 'Discard' }).at(-1) as HTMLElement)

  expect(await screen.findByText('Every message was handled')).toBeTruthy()
  expect(calls.find(({ url }) => url === discard)?.body).toEqual({ reason: 'sent twice by a test' })
  await waitFor(() => {
    expect(address()).toBe(PAGE)
  })
})

test('a replay that is refused says why and can be tried again', async () => {
  const replay = `${listOf('ledger')}/${encodeURIComponent(EVENT.id)}/replay`
  serve({ ...BASE, [`GET ${listOf('ledger')}`]: [200, { items: [EVENT] }], [`POST ${replay}`]: refusal(409, 'conflict', 'Somebody replays this message now.') })
  openApp(PAGE)
  await userEvent.click(await screen.findByRole('row', { name: /PracticeChanged/ }))
  const details = await screen.findByRole('dialog')
  await userEvent.click(within(details).getByRole('button', { name: 'Replay' }))

  expect((await within(details).findByRole('alert')).textContent).toContain('Somebody replays this message now.')
  expect(await within(details).findByRole('button', { name: /Replay/ })).toBeTruthy()
  expect(within(details).queryByText(/The replay has begun/)).toBeNull()
})

test('a person who may only read gets no action on an open message', async () => {
  serve({
    ...BASE,
    'GET /api/billing/v1/me': [200, { ...OPERATOR, permissions: ['platform.queue.read'] }],
    [`GET ${listOf('ledger')}`]: [200, { items: [EVENT] }],
  })
  openApp(PAGE)
  await userEvent.click(await screen.findByRole('row', { name: /PracticeChanged/ }))

  const details = await screen.findByRole('dialog')
  expect(details.textContent).toContain('ledger-reference')
  expect(within(details).queryByRole('button', { name: 'Replay' })).toBeNull()
  expect(within(details).queryByRole('button', { name: 'Discard' })).toBeNull()
})

test('what is over offers no action', async () => {
  const over = { ...EVENT, state: 'DISCARDED' } satisfies DeadLetter
  serve({
    ...BASE,
    [`GET ${listOf('ledger')}?state=DISCARDED`]: [200, { items: [over] }],
  })
  openApp(`${PAGE}?service=ledger&state=DISCARDED`)
  await userEvent.click(await screen.findByRole('row', { name: /PracticeChanged/ }))

  const details = await screen.findByRole('dialog')
  await waitFor(() => {
    expect(details.textContent).toContain('discarded')
  })
  expect(within(details).queryByRole('button', { name: 'Replay' })).toBeNull()
})
