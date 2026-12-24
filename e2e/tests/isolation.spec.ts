import { expect, test, type Browser } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { KEPT, sessionOf } from './people.ts'

async function pageOf(browser: Browser, username: (typeof KEPT)[number]) {
  const context = await browser.newContext({ storageState: sessionOf(username) })
  return context.newPage()
}

test('a biller sees two clients and no administration', async ({ browser }) => {
  const page = await pageOf(browser, 'biller.cy')
  await page.goto('/')
  await expect(page.getByText('Cyprian Blackwell')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Users' })).toHaveCount(0)

  await page.getByRole('combobox', { name: 'Client in view' }).click()
  await expect(page.locator('.ant-select-item-option')).toHaveText(['All my clients', 'Marrowgate Orthopaedics (MGO)', 'Quillfeather Family Practice (QFP)'])

  await page.goto('/admin/users')
  await expect(page).toHaveURL('/no-access?permission=user.read')
  expect(await seriousFindings(page)).toEqual([])
})

test('the address of a practice opens only for its people', async ({ browser }) => {
  const admin = await pageOf(browser, 'admin.gil')
  await admin.goto('/admin/practices')
  await admin.getByRole('link', { name: 'Lanternfish Paediatrics' }).click()
  await expect(admin.getByRole('heading', { level: 1, name: 'Lanternfish Paediatrics' })).toBeVisible()
  expect(await seriousFindings(admin)).toEqual([])
  const address = new URL(admin.url()).pathname

  await Promise.all(
    (['biller.cy', 'biller.ivo'] as const).map(async (username) => {
      const other = await pageOf(browser, username)
      await other.goto(address)
      await expect(other.getByRole('heading', { level: 1, name: 'Not found' })).toBeVisible()
      await expect(other.getByText('Lanternfish')).toHaveCount(0)
    }),
  )
})

test('two roles that must stay apart are refused by name', async ({ browser }) => {
  const page = await pageOf(browser, 'admin.gil')
  const users = (await (await page.request.get('/api/billing/v1/users?limit=100')).json()) as { items: { id: string; username: string }[] }
  await page.goto(`/admin/users/${users.items.find(({ username }) => username === 'poster.di')?.id}`)
  await page.getByRole('checkbox', { name: 'Finance manager' }).check()
  await expect(page.getByText(/One person may not be .*Payment poster/)).toBeVisible()
  await page.getByRole('button', { name: 'Save roles' }).click()
  await expect(page.getByRole('alert').first()).toContainText(/POSTER|Payment poster/)
  expect(await seriousFindings(page)).toEqual([])

  await page.reload()
  await expect(page.getByRole('checkbox', { name: 'Payment poster' })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: 'Finance manager' })).not.toBeChecked()
})
