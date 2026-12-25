import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { Practice, RoleBook, User } from '../../target/generated/billing'
import { ADMIN, BILLER, MGO, openApp, QFP, refusal, serve } from '../testing'

const ME = 'GET /api/billing/v1/me'
const USERS = '/api/billing/v1/users'
const PRACTICES = '/api/billing/v1/practices'
const DI: User = {
  id: '01943000-0000-7000-8000-000000000010',
  username: 'poster.di',
  name: 'Dilys Achterberg',
  email: 'poster.di@example.test',
  status: 'ACTIVE',
  roles: ['POSTER'],
  allPractices: false,
  practiceIds: [QFP.id],
  version: 3,
}
const BOOK: RoleBook = {
  roles: [
    { role: 'BILLER', secondFactor: false },
    { role: 'POSTER', secondFactor: true },
    { role: 'FINANCE_MANAGER', secondFactor: true },
  ],
  neverTogether: [['POSTER', 'FINANCE_MANAGER']],
}
const MARROWGATE: Practice = { ...MGO, npi: '9000000023', timeZone: 'America/Chicago', status: 'ACTIVE', version: 7 }
const BASE = { [ME]: [200, ADMIN], 'GET /api/billing/v1/roles': [200, BOOK], [`GET ${USERS}/${DI.id}`]: [200, DI], [`GET ${PRACTICES}/${MGO.id}`]: [200, MARROWGATE], [`GET ${PRACTICES}/${MGO.id}/tax-id`]: [200, { masked: '*****0042' }] } satisfies Parameters<typeof serve>[0]

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

test('the list says who works here, as what and for whom', async () => {
  serve({ ...BASE, [`GET ${USERS}`]: [200, { items: [DI, { ...DI, id: 'x', name: 'Gilda Marchetti', roles: ['TENANT_ADMIN'], allPractices: true, practiceIds: [], status: 'DEACTIVATED' }] }] })
  const app = openApp('/admin/users')

  const row = await screen.findByRole('row', { name: /Dilys Achterberg/ })
  expect(row.textContent).toContain('Payment poster')
  expect(row.textContent).toContain('QFP')
  expect(row.textContent).toContain('active')
  const other = screen.getByRole('row', { name: /Gilda Marchetti/ })
  expect(other.textContent).toContain('All')
  expect(other.textContent).toContain('deactivated')
  await userEvent.click(screen.getByRole('link', { name: 'Dilys Achterberg' }))
  await waitFor(() => {
    expect(app.address()).toBe(`/admin/users/${DI.id}`)
  })
})

test('a pair of roles that nobody may hold is named before saving', async () => {
  serve(BASE)
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Finance manager' }))

  expect(screen.getByText('One person may not be Payment poster and Finance manager.')).toBeTruthy()
})

test('the server decides about the pair, and its words are shown', async () => {
  serve({ ...BASE, [`PUT ${USERS}/${DI.id}/roles`]: refusal(422, 'toxic-role-pair', 'POSTER and FINANCE_MANAGER may not be held by one person.') })
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Finance manager' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))

  expect(await screen.findByText('POSTER and FINANCE_MANAGER may not be held by one person.')).toBeTruthy()
})

test('changed roles are saved over the version that was read', async () => {
  const calls = serve({ ...BASE, [`PUT ${USERS}/${DI.id}/roles`]: [200, { ...DI, roles: ['POSTER', 'BILLER'], version: 4 }], [`PUT ${USERS}/${DI.id}/practices`]: [200, { ...DI, version: 5 }] })
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Biller' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))
  await screen.findByText('Roles saved. This person signs in again to use them.')
  await userEvent.click(screen.getByRole('checkbox', { name: 'All practices, new ones too' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save practices' }))
  await screen.findByText('Practices saved')

  const saved = calls.filter(({ method }) => method === 'PUT')
  expect(saved.map(({ headers }) => headers.get('If-Match'))).toEqual(['"3"', '"4"'])
  expect(saved.map(({ body }) => body)).toEqual([{ roles: ['BILLER', 'POSTER'] }, { allPractices: true, practiceIds: [] }])
})

test('a change of somebody else is loaded before the own one is repeated', async () => {
  let version = 3
  const calls = serve({
    ...BASE,
    [`GET ${USERS}/${DI.id}`]: () => [200, { ...DI, version, roles: version === 3 ? ['POSTER'] : ['BILLER'] }],
    [`PUT ${USERS}/${DI.id}/roles`]: ({ headers }) => (headers.get('If-Match') === '"8"' ? [200, { ...DI, version: 9 }] : refusal(412, 'stale', 'Load the newer version.')),
  })
  openApp(`/admin/users/${DI.id}`)
  await screen.findByRole('checkbox', { name: 'Biller' })
  version = 8
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))
  await userEvent.click(await screen.findByRole('button', { name: 'Load the newer version' }))
  await waitFor(() => {
    expect(screen.getByRole<HTMLInputElement>('checkbox', { name: 'Biller' }).checked).toBe(true)
  })
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))

  await screen.findByText('Roles saved. This person signs in again to use them.')
  expect(calls.filter(({ method }) => method === 'PUT').length).toBe(2)
})

test('roles that somebody else changed are not overwritten by a form that was open before', async () => {
  let now: User = DI
  const calls = serve({
    ...BASE,
    [`GET ${USERS}/${DI.id}`]: () => [200, now],
    [`PUT ${USERS}/${DI.id}/roles`]: ({ headers }) => (headers.get('If-Match') === '"3"' ? refusal(412, 'stale', 'Load the newer version.') : [200, now]),
  })
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Biller' }))
  now = { ...DI, name: 'Dilys Achterberg-Moe', roles: ['FINANCE_MANAGER'], version: 4 }
  vi.spyOn(Date, 'now').mockReturnValue(Date.now() + 60_000)
  window.dispatchEvent(new Event('visibilitychange'))
  await screen.findByRole('heading', { level: 1, name: now.name })
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))

  expect(await screen.findByRole('button', { name: 'Load the newer version' })).toBeTruthy()
  expect(calls.filter(({ method }) => method === 'PUT').map(({ headers }) => headers.get('If-Match'))).toEqual(['"3"'])
})

test('practices that were picked before the roles were saved can still be saved', async () => {
  const calls = serve({ ...BASE, [`PUT ${USERS}/${DI.id}/roles`]: [200, { ...DI, roles: ['BILLER', 'POSTER'], version: 4 }], [`PUT ${USERS}/${DI.id}/practices`]: [200, { ...DI, version: 5 }] })
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('checkbox', { name: 'All practices, new ones too' }))
  await userEvent.click(screen.getByRole('checkbox', { name: 'Biller' }))
  await userEvent.click(screen.getByRole('button', { name: 'Save roles' }))
  await screen.findByText('Roles saved. This person signs in again to use them.')
  await userEvent.click(screen.getByRole('button', { name: 'Save practices' }))
  await screen.findByText('Practices saved')

  expect(calls.filter(({ method }) => method === 'PUT').map(({ headers }) => headers.get('If-Match'))).toEqual(['"3"', '"4"'])
})

test('practices that cannot be opened here have a name instead of an id', async () => {
  const other = '01943000-0000-7000-8000-0000000000a9'
  const seeing = { ...DI, practiceIds: [QFP.id, other] }
  const seen = { ...BASE, [`GET ${USERS}/${DI.id}`]: [200, seeing], [`GET ${USERS}`]: [200, { items: [seeing] }] } satisfies Parameters<typeof serve>[0]
  serve(seen)
  openApp(`/admin/users/${DI.id}`)
  expect(await screen.findByText('Closed practice')).toBeTruthy()
  expect(screen.queryByText(other)).toBeNull()

  cleanup()
  openApp('/admin/users')
  expect((await screen.findByRole('row', { name: /Dilys Achterberg/ })).textContent).toContain('QFP, 1 closed')

  cleanup()
  serve({ ...seen, [ME]: [200, { ...ADMIN, permissions: ['user.read'], allPractices: false, practices: [QFP] }] })
  openApp('/admin/users')
  expect((await screen.findByRole('row', { name: /Dilys Achterberg/ })).textContent).toContain('QFP, 1 other')

  cleanup()
  openApp(`/admin/users/${DI.id}`)
  expect(await screen.findByText('Quillfeather Family Practice, 1 other')).toBeTruthy()
})

test('an account is closed after a question', async () => {
  const calls = serve({ ...BASE, [`POST ${USERS}/${DI.id}/deactivate`]: [200, { ...DI, status: 'DEACTIVATED', version: 4 }] })
  openApp(`/admin/users/${DI.id}`)
  await userEvent.click(await screen.findByRole('button', { name: 'Deactivate' }))
  expect(calls.some(({ method }) => method === 'POST')).toBe(false)
  await userEvent.click(screen.getAllByRole('button', { name: 'Deactivate' }).at(-1) as HTMLElement)

  expect(await screen.findByText('deactivated')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save roles' })).toBeNull()
})

test('a new person is added once with everything that was chosen', async () => {
  const calls = serve({ ...BASE, [`POST ${USERS}`]: [201, DI] })
  const app = openApp('/admin/users/new')
  await userEvent.type(await screen.findByLabelText('Name'), DI.name)
  await userEvent.type(screen.getByLabelText('User name'), DI.username)
  await userEvent.type(screen.getByLabelText('E-mail'), DI.email)
  await userEvent.type(screen.getByLabelText('First password, changed at the first sign-in'), 'first-password-1')
  await userEvent.click(screen.getByRole('button', { name: 'Add user' }))
  expect(await screen.findByText('Choose at least one role.')).toBeTruthy()
  await userEvent.click(screen.getByRole('checkbox', { name: 'Payment poster' }))
  await userEvent.click(screen.getByRole('button', { name: 'Add user' }))

  await waitFor(() => {
    expect(app.address()).toBe(`/admin/users/${DI.id}`)
  })
  const added = calls.filter(({ method }) => method === 'POST')
  expect(added.map(({ body }) => body)).toEqual([
    { name: DI.name, username: DI.username, email: DI.email, password: 'first-password-1', roles: ['POSTER'], allPractices: false, practiceIds: [] },
  ])
})

test('a practice is changed over the version that was read', async () => {
  const calls = serve({ ...BASE, [`PUT ${PRACTICES}/${MGO.id}`]: [200, { ...MARROWGATE, name: 'Marrowgate Bones', version: 8 }] })
  openApp(`/admin/practices/${MGO.id}`)
  const name = await screen.findByLabelText('Name')
  await userEvent.clear(name)
  await userEvent.type(name, 'Marrowgate Bones')
  await userEvent.click(screen.getByRole('button', { name: 'Save practice' }))

  expect(await screen.findByRole('heading', { level: 1, name: 'Marrowgate Bones' })).toBeTruthy()
  const put = calls.find(({ method }) => method === 'PUT')
  expect(put?.headers.get('If-Match')).toBe('"7"')
  expect(put?.body).toEqual({ name: 'Marrowgate Bones', npi: '9000000023', timeZone: 'America/Chicago', status: 'ACTIVE' })
})

test.each([
  ['a practice that is not theirs', `/admin/practices/${MGO.id}`, `GET ${PRACTICES}/${MGO.id}`, 404],
  ['a practice without the permission', `/admin/practices/${MGO.id}`, `GET ${PRACTICES}/${MGO.id}`, 403],
  ['a user of another company', `/admin/users/${DI.id}`, `GET ${USERS}/${DI.id}`, 404],
])('%s looks like one that does not exist', async (_name, page, address, status) => {
  serve({ [ME]: [200, BILLER], [address]: refusal(status, 'refused', 'Refused.'), 'GET /api/billing/v1/roles': refusal(403, 'refused', 'Refused.') })
  openApp(page)

  expect(await screen.findByRole('heading', { level: 1, name: 'Not found' })).toBeTruthy()
})

test('people who may only read see facts, not a form', async () => {
  serve({ ...BASE, [ME]: [200, { ...ADMIN, permissions: ['user.read', 'practice.read'] }], [`GET ${PRACTICES}`]: [200, { items: [MARROWGATE] }] })
  openApp('/admin/practices')
  await userEvent.click(await screen.findByRole('link', { name: MGO.name }))

  expect(await screen.findByText('9000000023')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save practice' })).toBeNull()
  cleanup()
  openApp(`/admin/users/${DI.id}`)
  expect(await screen.findByText('Payment poster')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Save roles' })).toBeNull()
})

test('a tax id is masked until somebody asks for it by name', async () => {
  const tax = `${PRACTICES}/${MGO.id}/tax-id`
  const calls = serve({ ...BASE, [`GET ${tax}/full`]: [200, { taxId: '001230042' }], [`PUT ${tax}`]: [200, { masked: '*****0077' }] })
  openApp(`/admin/practices/${MGO.id}`)

  expect(await screen.findByText('*****0042')).toBeTruthy()
  expect(calls.some(({ url }) => url.endsWith('/full'))).toBe(false)
  await userEvent.click(screen.getByRole('button', { name: 'Show all digits' }))
  expect(await screen.findByText('001230042')).toBeTruthy()

  await userEvent.type(screen.getByLabelText('New tax id'), '001230077')
  await userEvent.click(screen.getByRole('button', { name: 'Save tax id' }))
  expect(await screen.findByText('*****0077')).toBeTruthy()
  expect(screen.queryByText('001230042')).toBeNull()
  expect(screen.getByLabelText<HTMLInputElement>('New tax id').value).toBe('')
})

test('who may only read a practice never gets the whole tax id', async () => {
  serve({ ...BASE, [ME]: [200, { ...ADMIN, permissions: ['practice.read'] }] })
  openApp(`/admin/practices/${MGO.id}`)

  expect(await screen.findByText('*****0042')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Show all digits' })).toBeNull()
  expect(screen.queryByLabelText('New tax id')).toBeNull()
})
