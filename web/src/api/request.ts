import type { Problem } from '../../target/generated/billing'

const TIME_LIMIT = 15_000
const FILE_TIME_LIMIT = 600_000
const PAYER_TIME_LIMIT = 30_000
const ASKS_A_PAYER = /\/(eligibility-checks|status-inquiries)$/

const READING = ['GET', 'HEAD']
const STILL_RUNNING = 'urn:claimbuoy:problem:in-progress'
const NOT_OURS = 'urn:claimbuoy:problem:request-not-ours'

export class RequestFailed extends Error {
  readonly traceId: string
  readonly status: number | undefined
  readonly faults: Problem['errors']
  readonly type: string | undefined

  constructor(message: string, traceId: string, status?: number, problem?: Problem) {
    super(message)
    this.traceId = traceId
    this.status = status
    this.faults = problem?.errors
    this.type = problem?.type
  }
}

const unanswered = new Map<string, string>()
let pageToken: Promise<string> | undefined

function randomHex(bytes: number) {
  return Array.from(crypto.getRandomValues(new Uint8Array(bytes)), (byte) => byte.toString(16).padStart(2, '0')).join('')
}

function limitOf(url: string, { body, method }: RequestInit) {
  if (body instanceof Blob) return FILE_TIME_LIMIT
  return method === 'POST' && ASKS_A_PAYER.test(url) ? PAYER_TIME_LIMIT : TIME_LIMIT
}

async function send<T>(url: string, options: RequestInit): Promise<T> {
  const traceId = randomHex(16)
  const timeLimit = AbortSignal.timeout(limitOf(url, options))
  const signal = options.signal ? AbortSignal.any([options.signal, timeLimit]) : timeLimit
  const response = await fetch(url, { ...options, signal, headers: { ...options.headers, traceparent: `00-${traceId}-${randomHex(8)}-01` } }).catch((failure: unknown) => {
    if (options.signal?.aborted) throw failure
    throw new RequestFailed('The server cannot be reached. Try again in a moment.', traceId)
  })
  const isJson = response.headers.get('content-type')?.includes('json') ?? false
  const content: unknown = isJson ? await response.json() : undefined
  if (!response.ok) {
    const problem = content as Problem | undefined
    throw new RequestFailed(problem?.detail ?? `The server answered ${String(response.status)}.`, traceId, response.status, problem)
  }
  return content as T
}

function askForToken() {
  const asked = send<{ csrf: string }>('/auth/session', {}).then(({ csrf }) => csrf)
  asked.catch(() => {
    pageToken = undefined
  })
  return asked
}

async function write<T>(url: string, options: RequestInit, key: string): Promise<T> {
  const attempt = async () => {
    pageToken ??= askForToken()
    return send<T>(url, { ...options, headers: { 'Idempotency-Key': key, ...options.headers, 'X-CB-CSRF': await pageToken } })
  }
  try {
    return await attempt()
  } catch (failure) {
    if (!(failure instanceof RequestFailed) || failure.type !== NOT_OURS) throw failure
    pageToken = undefined
    return attempt()
  }
}

export async function request<T>(url: string, options: RequestInit): Promise<T> {
  if (READING.includes(options.method ?? 'GET')) return send<T>(url, options)
  const { body } = options
  const action = JSON.stringify([options.method, url, body instanceof File ? [body.name, body.size, body.lastModified] : body])
  const key = unanswered.get(action) ?? randomHex(16)
  unanswered.set(action, key)
  try {
    const answer = await write<T>(url, options, key)
    unanswered.delete(action)
    return answer
  } catch (failure) {
    const decided = failure instanceof RequestFailed && failure.status !== undefined && failure.status < 500 && failure.type !== STILL_RUNNING
    if (decided) unanswered.delete(action)
    throw failure
  }
}
