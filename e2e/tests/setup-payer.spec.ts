import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

const FILE = new URL('../files/demo-codes-v2.csv', import.meta.url).pathname
const own = Date.now().toString(36).toUpperCase()

async function pick(page: Page, label: string, option: string) {
  await page.getByRole('combobox', { name: label }).click()
  await page.locator('.ant-select-item-option', { hasText: option }).click()
}

test.describe('as the billing manager', () => {
  test.use({ storageState: sessionOf('mgr.eve') })

  test('manager adds a payer with a rule', async ({ page }) => {
    await page.goto('/setup/payers')
    await expect(page.getByRole('row', { name: /Zorblatt Mutual/ })).toBeVisible()
    await page.getByRole('link', { name: 'Add payer' }).click()
    await page.getByLabel(/Electronic id/).fill(`ZZPAY${own}`)
    await page.getByLabel('Name', { exact: true }).fill(`Marzipan Health ${own}`)
    await pick(page, 'Kind', 'Commercial')
    await page.getByLabel('Claim filing indicator').fill('ZC')
    expect(await seriousFindings(page)).toEqual([])
    await page.getByRole('button', { name: 'Add payer' }).click()
    await expect(page.getByRole('heading', { level: 1, name: `Marzipan Health ${own}` })).toBeVisible()
    await expect(page.getByText('No rule yet')).toBeVisible()

    await page.getByRole('link', { name: 'Add rule' }).click()
    await page.getByLabel('First day of service').fill('2026-01-01')
    await page.getByLabel('First claim is due within').fill('45')
    await page.getByLabel(/Corrected claim is due within/).fill('180')
    expect(await seriousFindings(page)).toEqual([])
    await page.getByRole('button', { name: 'Add rule' }).click()
    await expect(page.getByRole('list', { name: 'Rules over time' })).toContainText('Claims within 45 days')
    expect(await seriousFindings(page)).toEqual([])
  })

  test('a wrong check digit is refused at the field', async ({ page }) => {
    await page.goto('/setup/providers/new')
    await pick(page, 'Practice, stays for good', 'Quillfeather')
    await page.getByLabel(/^NPI/).fill('9000000014')
    await page.getByLabel('First name').fill('Wilhelmina')
    await page.getByLabel('Last name').fill('Testerson')
    await page.getByRole('button', { name: 'Add provider' }).click()
    await expect(page.getByText('The check digit is wrong.').first()).toBeVisible()
    await expect(page).toHaveURL('/setup/providers/new')
  })

  test('a code list needs a licence, is checked, and is found when it is in use', async ({ page }) => {
    await page.goto('/setup/codes/new')
    await pick(page, 'Holds', 'Procedures')
    await page.getByLabel('Name of the list').fill('Demo procedures, second issue')
    await page.getByLabel('Version').fill(`e2e-${own}`)
    await page.getByLabel('First day of service').fill('2026-07-01')
    await page.getByLabel('Where the list comes from').fill('Invented for this test')
    await page.getByRole('button', { name: 'Go on to the file' }).click()
    await expect(page.getByText('Confirm the licence, or do not load this list.').first()).toBeVisible()
    await page.getByRole('checkbox', { name: /holds the licence/ }).check()
    await page.getByRole('button', { name: 'Go on to the file' }).click()

    await page.getByLabel(/CSV in UTF-8/).setInputFiles(FILE)
    await page.getByRole('button', { name: 'Load and check' }).click()
    await expect(page.getByText('checked, not in use')).toBeVisible()
    await page.getByRole('button', { name: 'Use this list' }).click()
    await expect(page.getByText('in use', { exact: true })).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])

    await page.goto('/setup/codes?code.q=ZZ10')
    const found = page.getByLabel('Codes found')
    await expect(found).toContainText('ZZ101')
    await expect(found).toContainText('Demo visit, by video')
  })
})

test('a biller reads payers and changes nothing', async ({ browser }) => {
  const page = await (await browser.newContext({ storageState: sessionOf('biller.cy') })).newPage()
  await page.goto('/setup/payers')
  await page.getByRole('link', { name: /Zorblatt Mutual/ }).click()
  await expect(page.getByRole('list', { name: 'Rules over time' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Save payer' })).toHaveCount(0)
  await expect(page.getByRole('link', { name: 'Add rule' })).toHaveCount(0)

  await page.goto('/setup/payers/new')
  await expect(page).toHaveURL('/no-access?permission=reference.write')
})
