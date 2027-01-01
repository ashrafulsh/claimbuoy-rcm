import { expect, test } from '@playwright/test'
import { sessionOf } from './people.ts'

test.use({ storageState: sessionOf('admin.gil') })

test('a new person signs in, and loses access with the next change', async ({ page: admin, browser }) => {
  test.setTimeout(60_000)
  const username = `e2e.${Date.now().toString(36)}`
  const name = `Wilhelmina ${username}`
  await admin.goto('/admin/users/new')
  await admin.getByLabel('Name', { exact: true }).fill(name)
  await admin.getByLabel('User name').fill(username)
  await admin.getByLabel('E-mail').fill(`${username}@example.test`)
  await admin.getByLabel(/First password/).fill('first-password-9')
  await admin.getByRole('checkbox', { name: 'Biller' }).check()
  await admin.getByLabel(/Practices/).last().click()
  await admin.locator('.ant-select-item-option', { hasText: 'Quillfeather' }).click()
  await admin.keyboard.press('Escape')
  await admin.getByRole('button', { name: 'Add user' }).click()
  await expect(admin.getByRole('heading', { level: 1, name })).toBeVisible()

  const page = await (await browser.newContext({ storageState: { cookies: [], origins: [] } })).newPage()
  const signIn = async (password: string) => {
    await expect(async () => {
      await page.goto('/')
      await expect(page.getByLabel('User name')).toBeVisible()
    }).toPass()
    await page.getByLabel('User name').fill(username)
    await page.getByRole('textbox', { name: 'Password' }).fill(password)
    await page.getByRole('button', { name: 'Sign in' }).click()
  }
  await signIn('first-password-9')
  await page.getByRole('textbox', { name: 'New Password' }).fill('own-password-27')
  await page.getByRole('textbox', { name: 'Confirm password' }).fill('own-password-27')
  await page.getByRole('button', { name: 'Submit' }).click()
  await expect(page.getByText(name)).toBeVisible()
  await expect(page.getByRole('banner').getByText('Quillfeather Family Practice')).toBeVisible()
  const me = () => page.request.get('/api/billing/v1/me').then((answer) => answer.status())
  expect(await me()).toBe(200)

  await admin.getByRole('checkbox', { name: 'Coder' }).check()
  await admin.getByRole('button', { name: 'Save roles' }).click()
  await expect(admin.getByText('Roles saved.')).toBeVisible()
  await expect.poll(me).toBe(401)

  await signIn('own-password-27')
  await expect(page.getByText(name)).toBeVisible()
  await admin.getByRole('button', { name: 'Deactivate' }).click()
  await admin.getByRole('dialog').getByRole('button', { name: 'Deactivate' }).click()
  await expect(admin.getByText('deactivated')).toBeVisible()
  await expect.poll(me).toBe(401)
  await signIn('own-password-27')
  await expect(page.getByText(/disabled/)).toBeVisible()
})
