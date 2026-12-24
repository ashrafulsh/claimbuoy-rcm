import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { fillLogin, sessionOf } from './people.ts'

const SESSION = '__Host-cb'

test('a person signs in, comes back to the wanted page and signs out', async ({ page, context }) => {
  await page.goto('/no-access?permission=user.read')
  await expect(page.getByLabel('User name')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
  await fillLogin(page, 'coder.bo')

  await expect(page).toHaveURL('/no-access?permission=user.read')
  await expect(page.getByText('Bo Castellane')).toBeVisible()
  expect(await page.evaluate(() => document.cookie)).toBe('')
  const before = (await context.cookies()).filter(({ name }) => name === SESSION)
  expect(before).toMatchObject([{ httpOnly: true, secure: true, sameSite: 'Lax', path: '/', expires: -1 }])

  await page.getByRole('button', { name: 'Sign out' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'You are signed out' })).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await context.addCookies(before)
  expect((await page.request.get('/api/billing/v1/me')).status()).toBe(401)

  await page.getByRole('link', { name: 'Sign in' }).click()
  await expect(page.getByRole('textbox', { name: 'Password' })).toBeVisible()
})

test('a return address of another site is not followed', async ({ page }) => {
  await page.goto('/signin?return=https://example.test/')
  await fillLogin(page, 'coder.bo')

  await expect(page.getByText('Bo Castellane')).toBeVisible()
  expect(new URL(page.url()).origin).toBe('http://localhost:21400')
})

test.describe('with a session', () => {
  test.use({ storageState: sessionOf('biller.cy') })

  test('a write of another page is refused', async ({ page }) => {
    const { csrf } = (await (await page.request.get('/auth/session')).json()) as { csrf: string }
    const answer = await page.request.post('/auth/logout', { headers: { Origin: 'https://example.test', 'X-CB-CSRF': csrf } })
    expect(answer.status()).toBe(403)
    expect((await page.request.get('/api/billing/v1/me')).status()).toBe(200)
  })
})
