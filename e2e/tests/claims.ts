import { expect, type Page } from '@playwright/test'
import { pick } from './pick.ts'

export async function choose(page: Page, typed: string, option: string) {
  await page.keyboard.type(typed)
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: option, hasNotText: 'used often' })).toBeVisible()
}

export async function registerPatient(page: Page, first = 'Perdita', member = `ZZM${Date.now().toString().slice(-7)}`, payer = 'Quibble Health HMO') {
  const own = Date.now().toString()
  await page.goto('/patients/new')
  await page.getByLabel('First name', { exact: true }).fill(first)
  await page.getByLabel('Last name', { exact: true }).fill(`Testerson ${Array.from(own.slice(-7), (digit) => 'abcdefghij'[Number(digit)]).join('')}`)
  await page.getByLabel('Birth date', { exact: true }).fill('1977-03-08')
  await pick(page, 'Sex as a claim says it', 'Unknown')
  await page.getByLabel('Street and number', { exact: true }).fill('1 Invented Way')
  await page.getByLabel('City', { exact: true }).fill('Testville')
  await page.getByLabel('State', { exact: true }).fill('ZZ')
  await page.getByLabel('ZIP code', { exact: true }).fill('00000')
  const coverage = page.getByRole('group', { name: 'Coverage 1' })
  await pick(page, 'Payer', payer, coverage)
  await coverage.getByLabel('Member id').fill(member)
  await coverage.getByLabel('Valid from').fill('2026-01-01')
  await page.getByRole('button', { name: 'Register patient' }).click()
  await expect(page.getByRole('heading', { level: 1, name: new RegExp(`${first} Testerson`) })).toBeVisible()
  return new URL(page.url()).pathname
}

export async function finalVisit(page: Page, patient: string, charge = '150.00') {
  await page.goto(`${patient}/encounters/new`)
  await pick(page, 'Who gave the service', 'Brackwater, Ottoline')
  await page.getByRole('button', { name: 'Open visit' }).click()
  await page.getByRole('combobox', { name: 'Diagnoses, the main one first' }).click()
  await choose(page, 'elbow', 'ZZD01')
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option-active')).toContainText('ZZD01')
  await page.keyboard.press('Enter')
  await page.getByRole('button', { name: 'Add line' }).click()
  const line = page.getByRole('group', { name: 'Line 1' })
  await line.getByLabel('Code').fill('ZZ101')
  await expect(line.getByLabel('Charge')).toHaveValue('150.00')
  if (charge !== '150.00') await line.getByLabel('Charge').fill(charge)
  await page.getByRole('button', { name: 'Save and finalize' }).click()
  await expect(page.getByText('final', { exact: true })).toBeVisible()
  return new URL(page.url()).pathname
}

export function claimOf(page: Page, name: string) {
  const claims = page.getByRole('group', { name: 'Claims', exact: true })
  const row = claims.getByRole('row').filter({ hasText: name })
  const further = page.getByRole('button', { name: 'Next page' })
  const turn = async (): Promise<void> => {
    const first = claims.getByRole('link').first()
    await expect(first).toBeVisible({ timeout: 5_000 })
    if ((await row.isVisible()) || !(await further.isVisible()) || (await further.isDisabled())) return
    const before = await first.innerText()
    await further.click()
    await expect(first).not.toHaveText(before)
    await turn()
  }
  return async (list: string) => {
    await page.goto(list)
    await turn()
    await expect(row).toBeVisible({ timeout: 1_000 })
    return row
  }
}
