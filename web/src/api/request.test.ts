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
