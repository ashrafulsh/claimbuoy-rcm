import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { SystemCheck } from '../../target/generated/billing'
import { show as showPart } from '../ui/testing'
import { SystemCheckPage } from './SystemCheckPage'

const server = vi.fn<typeof fetch>()
const id = '019430c2-7a00-7000-8000-000000000001'
const passed: SystemCheck = {
  id,
  status: 'PASSED',
  startedAt: '2026-12-24T08:00:00Z',
  tiers: [
    { tier: 'POSTGRES', state: 'ANSWERED', milliseconds: 3 },
    { tier: 'KAFKA', state: 'ANSWERED', milliseconds: 30 },
    { tier: 'RABBIT', state: 'ANSWERED', milliseconds: 41 },
    { tier: 'REDIS', state: 'ANSWERED', milliseconds: 0 },
    { tier: 'SEARCH', state: 'OFF' },
  ],
}
const running: SystemCheck = {
  ...passed,
  status: 'RUNNING',
  tiers: passed.tiers.map((row) => (row.tier === 'RABBIT' ? { tier: 'RABBIT', state: 'WAITING' } : row)),
}
const failed: SystemCheck = {
  ...passed,
  status: 'FAILED',
  tiers: passed.tiers.map((row) => (row.tier === 'RABBIT' ? { tier: 'RABBIT', state: 'MISSING' } : row)),
}

function answer(status: number, content: unknown) {
  const type = status < 400 ? 'application/json' : 'application/problem+json'
  return Promise.resolve(new Response(JSON.stringify(content), { status, headers: { 'content-type': type } }))
}

function serve(check: SystemCheck) {
  server.mockImplementation((_url, options) => (options?.method === 'POST' ? answer(202, { id }) : answer(200, check)))
}

function show() {
  showPart(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SystemCheckPage />
    </QueryClientProvider>,
  )
}

async function run() {
  show()
  await userEvent.click(screen.getByRole('button', { name: 'Run check' }))
}

async function row(name: RegExp) {
  return within(await screen.findByRole('row', { name }))
}

beforeEach(() => {
  vi.stubGlobal('fetch', server)
})

afterEach(() => {
  cleanup()
  server.mockReset()
})

test('says so when no check has run', () => {
  show()
  expect(screen.getByText('No check has run yet')).toBeTruthy()
  expect(server).not.toHaveBeenCalled()
})

test('shows which part is still waiting, then that every part answered', async () => {
  serve(running)
  await run()
  expect(await screen.findByText('Check is running')).toBeTruthy()
  expect((await row(/RabbitMQ and partner/)).getByText('waiting')).toBeTruthy()
  serve(passed)
  expect(await screen.findByText('Every part answered', undefined, { timeout: 3000 })).toBeTruthy()
  expect((await row(/RabbitMQ and partner/)).getByText('41 ms')).toBeTruthy()
  expect((await row(/Redis/)).getByText('0 ms')).toBeTruthy()
  expect((await row(/Search/)).getByText('off in this profile')).toBeTruthy()
})

test('stops reading when the check is over', async () => {
  serve(passed)
  await run()
  await screen.findByText('Every part answered')
  const calls = server.mock.calls.length
  await new Promise((resolve) => setTimeout(resolve, 1200))
  expect(server.mock.calls.length).toBe(calls)
})

const noAnswer = () => answer(503, { status: 503, detail: 'This part of ClaimBuoy does not answer.' })

async function expectReadingStopped() {
  expect(await screen.findByText('The check could not be read', undefined, { timeout: 3000 })).toBeTruthy()
  const calls = server.mock.calls.length
  await new Promise((resolve) => setTimeout(resolve, 1200))
  expect(server.mock.calls.length).toBe(calls)
  expect(screen.queryByText('Check is running')).toBeNull()
}

test('gives up when the first read fails', async () => {
  server.mockImplementation((_url, options) => (options?.method === 'POST' ? answer(202, { id }) : noAnswer()))
  await run()
  await expectReadingStopped()
})

test('gives up when billing stops answering during a check', async () => {
  serve(running)
  await run()
  await screen.findByText('Check is running')
  server.mockImplementation(noAnswer)
  await expectReadingStopped()
})

test('names the part that did not answer', async () => {
  serve(failed)
  await run()
  expect(await screen.findByText('No answer from RabbitMQ and partner')).toBeTruthy()
  expect((await row(/RabbitMQ and partner/)).getByText('no answer')).toBeTruthy()
})

test('shows the reason and the trace id when the check cannot start', async () => {
  server.mockImplementation(() => answer(503, { status: 503, detail: 'The database cannot be reached.' }))
  await run()
  expect(await screen.findByText('The check did not start')).toBeTruthy()
  expect(screen.getByText('The database cannot be reached.')).toBeTruthy()
  const sent = new Headers(server.mock.calls[0]?.[1]?.headers).get('traceparent')
  expect(sent).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/)
  expect(screen.getByText(`Trace id: ${sent?.split('-')[1] ?? ''}`)).toBeTruthy()
})

test('explains a server that does not answer', async () => {
  server.mockImplementation(() => Promise.reject(new TypeError('Failed to fetch')))
  await run()
  expect(await screen.findByText('The server cannot be reached. Try again in a moment.')).toBeTruthy()
})
