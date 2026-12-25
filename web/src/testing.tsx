import { render } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { vi } from 'vitest'
import type { Me } from '../target/generated/billing'
import { App, routes } from './App'

export const QFP = { id: '01943000-0000-7000-8000-0000000000a1', code: 'QFP', name: 'Quillfeather Family Practice', timeZone: 'America/Chicago' }
export const MGO = { id: '01943000-0000-7000-8000-0000000000a2', code: 'MGO', name: 'Marrowgate Orthopaedics', timeZone: 'America/Los_Angeles' }

export const BILLER: Me = {
  id: '01943000-0000-7000-8000-000000000001',
  name: 'Cyprian Blackwell',
  tenant: { id: '01943000-0000-7000-8000-0000000000ff', name: 'Zephyrine Billing Cooperative (DEMO)' },
  roles: ['BILLER'],
  permissions: ['claim.read'],
  allPractices: false,
  practices: [QFP, MGO],
}
export const ADMIN: Me = {
  ...BILLER,
  id: '01943000-0000-7000-8000-000000000002',
  name: 'Gilda Marchetti',
  roles: ['TENANT_ADMIN'],
  permissions: ['user.read', 'user.write', 'practice.read', 'practice.write'],
  allPractices: true,
}
export const OPERATOR: Me = {
  id: '01943000-0000-7000-8000-000000000003',
  name: 'Kit Solberg',
  roles: ['PLATFORM_ADMIN'],
  permissions: ['platform.queue.read', 'platform.queue.write', 'tenant.read'],
  allPractices: false,
  practices: [],
}

export interface Call {
  method: string
  url: string
  body: unknown
  headers: Headers
}

type Answer = [status: number, content?: unknown]

export function refusal(status: number, code: string, detail: string, errors?: { pointer: string; detail: string }[]): Answer {
  return [status, { type: `urn:claimbuoy:problem:${code}`, status, detail, ...(errors ? { errors } : {}) }]
}

export function serve(answers: Record<string, Answer | ((call: Call) => Answer)>) {
  const calls: Call[] = []
  const known: typeof answers = { 'GET /auth/session': [200, { csrf: 'page-token' }], ...answers }
  vi.stubGlobal('fetch', (url: string, options: RequestInit = {}) => {
    const body = typeof options.body === 'string' ? (JSON.parse(options.body) as unknown) : undefined
    const call = { method: options.method ?? 'GET', url, body, headers: new Headers(options.headers) }
    calls.push(call)
    const answer = known[`${call.method} ${url}`]
    if (!answer) return Promise.reject(new TypeError(`Nobody answers ${call.method} ${url}`))
    const [status, content] = typeof answer === 'function' ? answer(call) : answer
    const type = status < 400 ? 'application/json' : 'application/problem+json'
    return Promise.resolve(new Response(content === undefined ? null : JSON.stringify(content), { status, headers: content === undefined ? {} : { 'content-type': type } }))
  })
  return calls
}

export function openApp(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<App router={router} />)
  return { address: () => router.state.location.pathname + router.state.location.search }
}
