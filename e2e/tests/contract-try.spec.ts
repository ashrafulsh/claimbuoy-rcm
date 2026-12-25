import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

const FILE = new URL('../files/demo-fees.csv', import.meta.url).pathname
const own = Date.now().toString(36).toUpperCase()

async function pick(page: Page, label: string, option: string) {
  await page.getByRole('combobox', { name: label }).click()
  await page.locator('.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option', { hasText: option }).click()
}

async function fillLine(page: Page, number: number, code: string, units: string, charge: string) {
  const line = page.getByRole('group', { name: `Line ${String(number)}` })
  await line.getByLabel('Code').fill(code)
  await line.getByLabel('Units').fill(units)
  await line.getByLabel('Charge of the line').fill(charge)
}

test.describe('as the billing manager', () => {
  test.use({ storageState: sessionOf('mgr.eve') })

  test('shows each step', async ({ page }) => {
    await page.goto('/setup/contracts')
    await page.getByRole('row', { name: /QFP-ZZPAY01.*2.*QFP/ }).filter({ hasText: 'Jan 1, 2026' }).first().getByRole('link').click()
    await expect(page.getByRole('table', { name: 'Terms' })).toContainText('110% of Demo fees demo-1')
    expect(await seriousFindings(page)).toEqual([])
    await page.getByRole('link', { name: 'Try a price' }).click()
    await page.getByLabel('Date of service').fill('2026-07-01')
    await fillLine(page, 1, 'ZZ101', '2', '300.00')
    await page.getByRole('button', { name: 'Show the price' }).click()

    const answer = page.getByRole('region', { name: 'Expected price' })
    await expect(answer.getByRole('heading', { level: 2 })).toHaveText('Expected $220.00')
    await expect(answer).toContainText('Contract QFP-ZZPAY01, version 2')
    await expect(answer).toContainText('Term 10: 110% of the fee schedule')
    await expect(answer).toContainText('100 × 1.1 × 2')
    await expect(answer).toContainText('Not more than the charge of 300.00')

    await page.getByRole('button', { name: 'Add line' }).click()
    await fillLine(page, 2, 'ZZ201', '1', '120.00')
    await page.getByRole('button', { name: 'Show the price' }).click()
    await expect(answer.getByRole('heading', { level: 2 })).toHaveText('Expected $265.00')
    await expect(answer.getByRole('region', { name: 'Line 2' })).toContainText('Number 2 by amount in its group: 90 × 0.5')
    expect(await seriousFindings(page)).toEqual([])
  })

  test('a fee file is loaded and a contract by it is put in use', async ({ page }) => {
    await page.goto('/setup/payers/new')
    await page.getByLabel(/Electronic id/).fill(`ZZFEE${own}`)
    await page.getByLabel('Name', { exact: true }).fill(`Nettlecombe Health ${own}`)
    await pick(page, 'Kind', 'Commercial')
    await page.getByLabel('Claim filing indicator').fill('ZC')
    await page.getByRole('button', { name: 'Add payer' }).click()
    await expect(page.getByRole('heading', { level: 1, name: `Nettlecombe Health ${own}` })).toBeVisible()

    await page.goto('/setup/fee-schedules/new')
    await page.getByRole('combobox', { name: 'Payer, stays for good' }).fill(own)
    await page.locator('.ant-select-item-option', { hasText: own }).click()
    await page.getByLabel('Name', { exact: true }).fill('Nettlecombe fees')
    await page.getByLabel('Version').fill('2026')
    await page.getByLabel('First day of service').fill('2026-01-01')
    await page.getByRole('button', { name: 'Go on to the file' }).click()
    await page.getByLabel(/CSV in UTF-8/).setInputFiles(FILE)
    await page.getByRole('button', { name: 'Load and check' }).click()
    await expect(page.getByText('checked, not in use')).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])

    await page.goto('/setup/contracts/new')
    await pick(page, 'Practice, stays for good', 'QFP')
    await page.getByRole('combobox', { name: 'Payer, stays for good' }).fill(own)
    await page.locator('.ant-select-item-option', { hasText: own }).click()
    await page.getByLabel('Name of the contract').fill(`QFP-${own}`)
    await page.getByLabel('First day of service').fill('2026-01-01')
    await pick(page, 'Fee schedule', 'Nettlecombe fees 2026')
    await page.getByLabel('Percent', { exact: true }).fill('110')
    expect(await seriousFindings(page)).toEqual([])
    await page.getByRole('button', { name: 'Save as draft' }).click()
    await page.getByRole('button', { name: 'Use this contract' }).click()
    await page.getByRole('link', { name: 'Try a price' }).click()
    await page.getByLabel('Date of service').fill('2026-07-01')
    await fillLine(page, 1, 'ZZ201', '3', '500.00')
    await page.getByRole('button', { name: 'Show the price' }).click()
    await expect(page.getByRole('region', { name: 'Expected price' }).getByRole('heading', { level: 2 })).toHaveText('Expected $109.99')
  })
})
