import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { ADMIN, BILLER, openApp, OPERATOR, QFP, refusal, serve } from '../testing'
import { leaveTo } from './leave'

vi.mock('./leave', () => ({ leaveTo: vi.fn() }))

const ME = 'GET /api/billing/v1/me'
const SIGN_IN_FIRST = refusal(401, 'sign-in-required', 'Sign in first.')

beforeEach(() => {
  localStorage.clear()
  vi.mocked(leaveTo).mockClear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test('a person who is not signed in goes to the sign-in and comes back to the page', async () => {
  serve({ [ME]: SIGN_IN_FIRST })
  openApp('/admin/users?cursor=abc')

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('/auth/login?return=%2Fadmin%2Fusers%3Fcursor%3Dabc')
  })
})

test('a session that ends while a page is open leads to the sign-in', async () => {
  let signedIn = true
  serve({ [ME]: () => (signedIn ? [200, ADMIN] : SIGN_IN_FIRST), 'GET /api/billing/v1/practices': SIGN_IN_FIRST })
  signedIn = true
  openApp('/')
  await screen.findByRole('link', { name: 'Practices' })
  signedIn = false
  await userEvent.click(screen.getByRole('link', { name: 'Practices' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('/auth/login?return=%2Fadmin%2Fpractices')
  })
})

test.each([
  ['signed-out', 'You are signed out'],
  ['failed', 'The sign-in was not finished'],
  ['limited', 'Too many sign-ins from this network'],
  ['unavailable', 'The sign-in service does not answer'],
  ['sessions', 'ClaimBuoy cannot keep you signed in right now'],
  ['constructor', 'Sign in to ClaimBuoy'],
])('the reason %s is explained and nothing starts by itself', async (reason, title) => {
  openApp(`/signin?reason=${reason}&return=%2Fadmin%2Fusers`)

  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Sign in' }).getAttribute('href')).toBe('/auth/login?return=%2Fadmin%2Fusers')
  expect(leaveTo).not.toHaveBeenCalled()
})

test('who cannot open ClaimBuoy can still sign out', async () => {
  serve({ [ME]: refusal(403, 'no-access', 'This account is closed.'), 'POST /auth/logout': [204] })
  openApp('/')
  await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('/signin?reason=signed-out')
  })
})

test('the menu shows only what the roles allow', async () => {
  serve({ [ME]: [200, { ...BILLER, permissions: [] }] })
  openApp('/')

  expect(await screen.findByRole('heading', { level: 1, name: 'Nothing to do here yet' })).toBeTruthy()
  expect(screen.queryByRole('link', { name: 'Users' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'System check' })).toBeNull()
})

test('an address without the permission says which one is missing', async () => {
  serve({ [ME]: [200, BILLER] })
  const app = openApp('/admin/users')

  expect(await screen.findByText('You may not open this page')).toBeTruthy()
  expect(screen.getByText('user.read')).toBeTruthy()
  expect(app.address()).toBe('/no-access?permission=user.read')
})

test('one client can be brought into view, and stays there', async () => {
  serve({ [ME]: [200, BILLER] })
  openApp('/')
  const choice = await screen.findByRole('combobox', { name: 'Client in view' })
  expect(screen.getByText('All my clients')).toBeTruthy()

  await userEvent.click(choice)
  expect((await screen.findAllByRole('option')).length).toBe(3)
  await userEvent.click(within(document.querySelector('.ant-select-dropdown') as HTMLElement).getByText(`${QFP.name} (QFP)`))
  cleanup()
  openApp('/')

  expect(await screen.findByTitle(`${QFP.name} (QFP)`)).toBeTruthy()
})

test('a client that was taken away is not in view any more', async () => {
  localStorage.setItem(`cb.practice.${BILLER.id}`, JSON.stringify(['gone']))
  serve({ [ME]: [200, BILLER] })
  openApp('/')

  expect(await screen.findByTitle('All my clients')).toBeTruthy()
})

test.each([
  ['the only client is named', { ...BILLER, practices: [QFP] }, QFP.name],
  ['a person without a client is told so', { ...BILLER, practices: [] }, 'No client is assigned to you'],
])('%s', async (_name, me, words) => {
  serve({ [ME]: [200, me] })
  openApp('/')

  expect(await screen.findByText(words)).toBeTruthy()
  expect(screen.queryByRole('combobox')).toBeNull()
})

test('an operator of the platform has no client in the header', async () => {
  serve({ [ME]: [200, OPERATOR] })
  openApp('/system-check')

  await screen.findByRole('heading', { level: 1, name: 'System check' })
  expect(screen.queryByText('No client is assigned to you')).toBeNull()
})

test('signing out ends the session and leaves the application', async () => {
  const calls = serve({ [ME]: [200, BILLER], 'POST /auth/logout': [204] })
  openApp('/')
  await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))

  await waitFor(() => {
    expect(leaveTo).toHaveBeenCalledWith('/signin?reason=signed-out')
  })
  expect(calls.find(({ url }) => url === '/auth/logout')?.headers.get('X-CB-CSRF')).toBe('page-token')
})

test('a failed sign-out is said', async () => {
  serve({ [ME]: [200, BILLER], 'POST /auth/logout': refusal(503, 'sessions-unavailable', 'Try again in a moment.') })
  openApp('/')
  await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }))

  expect(await screen.findByText('Not signed out. Try again in a moment.')).toBeTruthy()
  expect(leaveTo).not.toHaveBeenCalled()
})

test('a server that does not answer can be asked again', async () => {
  let up = false
  serve({ [ME]: () => (up ? [200, BILLER] : refusal(403, 'account-closed', 'This account is closed.')) })
  openApp('/')

  expect(await screen.findByText('This account is closed.')).toBeTruthy()
  up = true
  await userEvent.click(screen.getByRole('button', { name: 'Try again' }))

  expect(await screen.findByRole('button', { name: 'Sign out' })).toBeTruthy()
})
