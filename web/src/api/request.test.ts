import { afterEach, expect, test, vi } from 'vitest'
import { request, RequestFailed } from './request'

function answer(status: number, content: string, type = 'application/problem+json') {
  vi.stubGlobal('fetch', () => Promise.resolve(new Response(content, { status, headers: { 'content-type': type } })))
}

afterEach(() => {
  vi.unstubAllGlobals()
})

test('the faults of a refused form reach the form', async () => {
  const errors = [{ pointer: '#/member', detail: 'No member has this number.' }]
  answer(422, JSON.stringify({ status: 422, detail: 'One field needs a change.', errors }))

  const failure = await request('/api/billing/coverages', { method: 'POST' }).catch((thrown: unknown) => thrown)

  expect(failure).toBeInstanceOf(RequestFailed)
  expect(failure).toMatchObject({ message: 'One field needs a change.', status: 422, faults: errors })
})

test('a failure without a problem document still names the status', async () => {
  answer(502, '<h1>Bad gateway</h1>', 'text/html')
  await expect(request('/api/billing/coverages', {})).rejects.toMatchObject({ message: 'The server answered 502.', status: 502, faults: undefined })
})

function serveWrites(...answers: (Response | Error)[]) {
  const sent: Headers[] = []
  let token = 0
  vi.stubGlobal('fetch', (url: string, options: RequestInit) => {
    if (url === '/auth/session') {
      token += 1
      return Promise.resolve(Response.json({ csrf: `token-${String(token)}` }))
    }
    sent.push(new Headers(options.headers))
    const next = answers.shift() ?? Response.json({})
    return next instanceof Error ? Promise.reject(next) : Promise.resolve(next)
  })
  return sent
}

const NOT_OURS = () => Response.json({ type: 'urn:claimbuoy:problem:request-not-ours', status: 403 }, { status: 403, headers: { 'content-type': 'application/problem+json' } })
const keys = (sent: Headers[]) => sent.map((headers) => headers.get('Idempotency-Key'))
const post = (body: string) => request('/api/billing/v1/users', { method: 'POST', body })

test('a write carries the token of the page, and a new one after a new sign-in', async () => {
  const sent = serveWrites(NOT_OURS())
  await post('{"a":1}')

  expect(sent.length).toBe(2)
  const [first, second] = sent.map((headers) => headers.get('X-CB-CSRF'))
  expect(second).toBeTruthy()
  expect(second).not.toBe(first)
  expect(keys(sent)[1]).toBe(keys(sent)[0])
})

test('a write that stays refused ends', async () => {
  serveWrites(NOT_OURS(), NOT_OURS())
  await expect(post('{"a":2}')).rejects.toMatchObject({ status: 403 })
})

test('the same write without an answer is repeated with the same key', async () => {
  const sent = serveWrites(new TypeError('gone'), new Response(null, { status: 503 }))
  await expect(post('{"a":3}')).rejects.toBeInstanceOf(RequestFailed)
  await expect(post('{"a":3}')).rejects.toMatchObject({ status: 503 })
  await post('{"a":3}')
  await post('{"a":3}')
  await post('{"a":4}')

  const [one, two, three, four, five] = keys(sent)
  expect(new Set([one, two, three]).size).toBe(1)
  expect(new Set([three, four, five]).size).toBe(3)
})

test('a write that is still running is asked for again with the same key', async () => {
  const sent = serveWrites(new TypeError('gone'), Response.json({ type: 'urn:claimbuoy:problem:in-progress' }, { status: 409 }))
  await expect(post('{"a":6}')).rejects.toBeInstanceOf(RequestFailed)
  await expect(post('{"a":6}')).rejects.toMatchObject({ status: 409 })
  await post('{"a":6}')

  expect(new Set(keys(sent)).size).toBe(1)
})

test('a refused write gets a new key', async () => {
  const sent = serveWrites(Response.json({}, { status: 422 }))
  await expect(post('{"a":5}')).rejects.toMatchObject({ status: 422 })
  await post('{"a":5}')

  expect(new Set(keys(sent)).size).toBe(2)
})

test.each([
  ['/api/billing/v1/coverages/c-1/eligibility-checks', 30_000],
  ['/api/billing/v1/claims/c-1/status-inquiries', 30_000],
  ['/api/billing/v1/claims/c-1/void', 15_000],
])('a question to a payer may take longer than any other write: %s', async (url, longest) => {
  serveWrites()
  const limits = vi.spyOn(AbortSignal, 'timeout')
  await request(url, { method: 'POST' })

  expect(limits).toHaveBeenLastCalledWith(longest)
  limits.mockRestore()
})
