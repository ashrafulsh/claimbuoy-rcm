import { expect, test } from '@playwright/test'
import { fillLogin, KEPT, sessionOf } from './people.ts'

for (const username of KEPT) {
  test(`${username} signs in`, async ({ page }) => {
    await page.goto('/')
    await fillLogin(page, username)
    await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible()
    await page.context().storageState({ path: sessionOf(username) })
  })
}
