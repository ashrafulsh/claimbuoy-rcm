import { expect, type Page } from '@playwright/test'

export async function pick(page: Page, label: string, option: string, group = page.locator('form')) {
  const lists = page.locator('.ant-select-dropdown:visible')
  await group.getByRole('combobox', { name: label }).click()
  await lists.locator('.ant-select-item-option', { hasText: option }).click()
  await expect(lists).toHaveCount(0)
}

export async function viewClient(page: Page, client: string) {
  const lists = page.locator('.ant-select-dropdown:visible')
  const option = lists.locator('.ant-select-item-option', { hasText: client })
  await expect(async () => {
    if (!(await option.isVisible())) await page.getByRole('combobox', { name: 'Client in view' }).click({ timeout: 2_000 })
    await option.click({ timeout: 2_000 })
    await expect(lists).toHaveCount(0, { timeout: 2_000 })
  }).toPass({ timeout: 20_000 })
}
