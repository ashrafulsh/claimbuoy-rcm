import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { ExchangedFile, FileDetail, Partner } from '../../target/generated/edi'
import { ADMIN, openApp, refusal, serve } from '../testing'
import { SHOWN_BYTES } from './raw'
import { sizeOf } from './words'

const ME = 'GET /api/billing/v1/me'
const API = '/api/edi/v1'
const FILE: ExchangedFile = {
  id: 'f-1',
  partnerId: 'n-1',
  partnerName: 'Tidewater Clearing (DEMO)',
  direction: 'IN',
  name: '999-000000007.txt',
  sha256: 'ab'.repeat(32),
  bytes: 412,
  state: 'QUARANTINED',
  reason: 'CONTROL_NUMBER_REUSED',
  waived: [],
  issueCount: 0,
  receivedAt: '2026-12-25T10:15:00Z',
}
const DETAIL: FileDetail = {
  file: FILE,
  envelopes: [{ id: 'e-1', senderId: 'PAYERSIM', receiverId: 'CLAIMBUOY', controlNumber: 7, day: '2026-12-25', accepted: true }],
  transactions: [{ envelopeId: 'e-1', groupControl: 1, setControl: '0001', type: '999', state: 'REJECTED', issues: ['WRONG_COUNT 4 instead of 6 @SE'] }],
  answers: [{ kind: '999', aboutControlNumber: 1, aboutSetControl: '0001', matched: false, code: 'A', issues: [] }],
}
const PARTNER: Partner = {
  id: 'n-1',
  name: 'Tidewater Clearing (DEMO)',
  payerIds: ['p-1'],
  senderId: 'CLAIMBUOY',
  receiverId: 'PAYERSIM',
  address: 'http://payersim:21414/mailbox/demo',
  pollSeconds: 60,
  status: 'ACTIVE',
  trouble: 'the partner answered with 503',
  version: 3,
}
const admin = { ...ADMIN, permissions: ['edi.file.read', 'edi.file.write', 'edi.partner.read', 'edi.partner.write', 'reference.read'] } as typeof ADMIN
const poster = { ...ADMIN, permissions: ['edi.file.read', 'edi.partner.read'], allPractices: false } as typeof ADMIN
const BASE = {
  [ME]: [200, admin],
  [`GET ${API}/files`]: [200, { items: [FILE] }],
  [`GET ${API}/files/f-1`]: [200, DETAIL],
  [`GET ${API}/partners`]: [200, { items: [PARTNER] }],
  [`GET ${API}/partners/n-1`]: [200, PARTNER],
  [`GET ${API}/partners?limit=100`]: [200, { items: [PARTNER] }],
  ['GET /api/billing/v1/payers?limit=100']: [200, { items: [{ id: 'p-1', name: 'Zorblatt Mutual (DEMO)' }] }],
} satisfies Parameters<typeof serve>[0]

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('a file that is held says why and is released with a reason', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/files/f-1/release`]: [200, { ...FILE, state: 'RECEIVED' }] })
  const app = openApp('/edi/files')
  expect(await screen.findByText('Number used before')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: FILE.name }))

  expect(await screen.findByRole('heading', { name: 'Number used before' })).toBeTruthy()
  expect(app.address()).toBe('/edi/files/f-1')
  expect(screen.getByText('WRONG_COUNT 4 instead of 6 @SE')).toBeTruthy()
  expect(screen.getByText(/We sent nothing with this number/)).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'Release' }))
  const asked = await screen.findByRole('dialog')
  await userEvent.type(within(asked).getByRole('textbox'), 'The partner confirmed both files')
  await userEvent.click(within(asked).getByRole('button', { name: 'Release' }))

  await waitFor(() => {
    expect(calls.find(({ method }) => method === 'POST')?.body).toEqual({ reason: 'The partner confirmed both files' })
  })
})

test('the text of a file is loaded only on request and as plain text', async () => {
  serve(BASE)
  openApp('/edi/files/f-1')
  const show = await screen.findByRole('button', { name: 'Show the text' })
  const asked = vi.fn(() => Promise.resolve(new Response(`<script>1</script>${'x'.repeat(SHOWN_BYTES)}END`)))
  vi.stubGlobal('fetch', asked)

  await userEvent.click(show)

  const text = await screen.findByLabelText('Text of the file')
  expect(asked).toHaveBeenCalledWith(`${API}/files/f-1/content`)
  expect(text.textContent).toHaveLength(SHOWN_BYTES)
  expect(text.textContent.startsWith('<script>1</script>')).toBe(true)
  expect(screen.getByRole('link', { name: 'Download the whole file' }).getAttribute('href')).toBe(`${API}/files/f-1/content`)
})

test('a refused look at the text says why', async () => {
  serve(BASE)
  openApp('/edi/files/f-1')
  const show = await screen.findByRole('button', { name: 'Show the text' })
  vi.stubGlobal('fetch', () => Promise.resolve(new Response(JSON.stringify({ detail: 'Not for you.' }), { status: 403 })))

  await userEvent.click(show)

  expect((await screen.findByRole('alert')).textContent).toContain('Not for you.')
})

test('a person of some practices sees the file but not its text and no way to change it', async () => {
  serve({ ...BASE, [ME]: [200, poster] })
  openApp('/edi/files/f-1')

  expect(await screen.findByText(/only a person with access to all practices/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Show the text' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Release' })).toBeNull()
  cleanup()
  openApp('/setup/partners/n-1')
  expect(await screen.findByText('every 60 seconds')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Test' })).toBeNull()
  expect(screen.queryByRole('button', { name: 'Save partner' })).toBeNull()
})

test('a file handed in goes to the partner that is chosen', async () => {
  const calls = serve({ ...BASE, [`POST ${API}/files?partnerId=n-1&name=by-hand.txt`]: [200, { ...FILE, state: 'RECEIVED' }] })
  const app = openApp('/edi/files/new')

  await userEvent.upload(await screen.findByLabelText('X12 file, up to 50 MB'), new File(['ISA'], 'by-hand.txt'))
  await userEvent.click(screen.getByRole('button', { name: 'Hand in' }))

  await waitFor(() => {
    expect(app.address()).toBe('/edi/files/f-1')
  })
  expect(calls.filter(({ method }) => method === 'POST')).toHaveLength(1)
})

test('the test of a partner tells how long it took or what is wrong', async () => {
  let answers = 0
  serve({
    ...BASE,
    [`POST ${API}/partners/n-1/test`]: () => [200, answers++ === 0 ? { reached: true, milliseconds: 12 } : { reached: false, milliseconds: 30, trouble: 'the partner refused with 401' }],
  })
  openApp('/setup/partners')
  expect(await screen.findByText('the partner answered with 503')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: PARTNER.name }))

  await userEvent.click(await screen.findByRole('button', { name: 'Test' }))
  expect(await screen.findByText('Reached in 12 ms.')).toBeTruthy()
  await userEvent.click(await screen.findByRole('button', { name: /Test$/ }))
  expect(await screen.findByText('Not reached: the partner refused with 401.')).toBeTruthy()
})

test('a partner is saved with its version, and an empty key is not sent', async () => {
  const calls = serve({ ...BASE, [`PUT ${API}/partners/n-1`]: [200, { ...PARTNER, name: 'Tidewater', version: 4 }] })
  openApp('/setup/partners/n-1')
  const name = await screen.findByRole('textbox', { name: 'Name' })

  await userEvent.clear(name)
  await userEvent.type(name, 'Tidewater')
  await userEvent.click(screen.getByRole('button', { name: 'Save partner' }))

  expect(await screen.findByText('Partner saved')).toBeTruthy()
  const saved = calls.find(({ method }) => method === 'PUT')
  expect(saved?.headers.get('If-Match')).toBe('"3"')
  expect(saved?.body).toEqual({
    name: 'Tidewater',
    payerIds: ['p-1'],
    senderId: 'CLAIMBUOY',
    receiverId: 'PAYERSIM',
    address: PARTNER.address,
    pollSeconds: 60,
    status: 'ACTIVE',
  })
})

test('a new partner needs a right key, and the refused address is shown at its field', async () => {
  const detail = 'This address is not on the list of allowed partners.'
  const calls = serve({ ...BASE, [`POST ${API}/partners`]: refusal(422, 'fields-invalid', 'Some fields are wrong.', [{ pointer: '#/address', detail }]) })
  openApp('/setup/partners/new')

  await userEvent.type(await screen.findByLabelText('Name'), 'Tidewater')
  await userEvent.type(screen.getByLabelText('Address of our mailbox'), 'http://10.0.0.1/x')
  await userEvent.type(screen.getByLabelText('Key that signs both ways'), 'short')
  await userEvent.type(screen.getByLabelText('Our id in the envelope'), 'CLAIMBUOY')
  await userEvent.type(screen.getByLabelText('Id of the partner'), 'PAYERSIM')
  await userEvent.click(screen.getByRole('button', { name: 'Add partner' }))
  expect(await screen.findByText('Write 16 to 200 signs without a space.')).toBeTruthy()
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)

  await userEvent.type(screen.getByLabelText('Key that signs both ways'), '-and-now-long-enough')
  await userEvent.click(screen.getByRole('button', { name: 'Add partner' }))
  expect(await screen.findByText(detail)).toBeTruthy()
})

test('sizes read as people say them', () => {
  expect([sizeOf(0), sizeOf(1023), sizeOf(1536), sizeOf(50 * 1024 * 1024)]).toEqual(['0 bytes', '1023 bytes', '1.5 KB', '50.0 MB'])
})
