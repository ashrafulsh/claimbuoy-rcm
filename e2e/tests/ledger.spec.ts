import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'
import { viewClient } from './pick.ts'

async function choose(page: Page, label: string, option: string) {
  await page.getByRole('combobox', { name: label }).click()
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: option }).click()
}

test.describe('biller', () => {
  test.use({ storageState: sessionOf('biller.cy') })

  test('follows a charge from the journal to the balance of its visit', async ({ page }) => {
    await page.goto('/ledger/entries')
    await viewClient(page, '(QFP)')
    await choose(page, 'Account', 'Open at insurers')
    const entries = page.getByRole('table', { name: 'Entries' })
    await entries.getByRole('row', { name: /Charge/ }).first().getByRole('link').click()

    await expect(page.getByRole('heading', { level: 1, name: 'Charge' })).toBeVisible()
    await expect(page.getByRole('table', { name: 'Lines' })).toContainText('4000 Charges')
    await expect(page.getByText('Debit less credit $0.00')).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])

    await page.getByRole('link', { name: 'Open visit' }).click()
    await page.getByText('Balance', { exact: true }).click()
    await expect(page.getByRole('table', { name: 'Balance of the visit' })).toContainText('Charge')
    await expect(page.getByText(/^Open now/)).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
  })
})

test.describe('finance manager', () => {
  test.use({ storageState: sessionOf('fin.fay') })

  test('sees the month that runs and cannot close it', async ({ page }) => {
    await page.goto('/ledger/periods')
    await viewClient(page, '(QFP)')
    await page.getByRole('row', { name: /open, not over/ }).click()
    await expect(page.getByText('This month can be closed when it is over.')).toBeVisible()
    await expect(page.getByRole('button', { name: 'Close month' })).toHaveCount(0)
    expect(await seriousFindings(page)).toEqual([])
  })
})
