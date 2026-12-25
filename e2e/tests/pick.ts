import { expect, type Page } from '@playwright/test'

export async function pick(page: Page, label: string, option: string, group = page.locator('form')) {
  const lists = page.locator('.ant-select-dropdown:visible')
  await group.getByRole('combobox', { name: label }).click()
  await lists.locator('.ant-select-item-option', { hasText: option }).click()
  await expect(lists).toHaveCount(0)
}
