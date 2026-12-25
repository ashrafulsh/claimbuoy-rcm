import { expect, test, type Locator, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

const MOST_TABS = 40

async function tabTo(page: Page, wanted: Locator, most = MOST_TABS): Promise<void> {
  if (most > 0 && !(await wanted.evaluate((element) => element === document.activeElement))) {
    await page.keyboard.press('Tab')
    return tabTo(page, wanted, most - 1)
  }
  await expect(wanted).toBeFocused()
}

async function choose(page: Page, typed: string, option: string) {
  await page.keyboard.type(typed)
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: option, hasNotText: 'used often' })).toBeVisible()
}

test.use({ storageState: sessionOf('coder.bo') })

test('enters and finalises by keyboard only', async ({ page }) => {
  test.setTimeout(60_000)
  await page.goto('/patients')
  await page.getByRole('combobox', { name: 'Look up by' }).click()
  await page.locator('.ant-select-item-option', { hasText: 'Member id' }).click()
  await page.getByRole('textbox', { name: 'Member id' }).fill('ZZM0000001')
  await page.getByRole('textbox', { name: 'Member id' }).press('Enter')
  await page.getByRole('link', { name: 'Testerson, Wobble' }).click()

  const begin = page.getByRole('link', { name: 'New visit' })
  await expect(begin).toBeVisible()
  await tabTo(page, begin)
  await page.keyboard.press('Enter')
  const provider = page.getByRole('combobox', { name: 'Who gave the service' })
  await expect(provider).toBeVisible()
  await tabTo(page, provider)
  await choose(page, 'Brackwater', 'Brackwater, Ottoline')
  await page.keyboard.press('Enter')
  await tabTo(page, page.getByRole('button', { name: 'Open visit' }))
  await page.keyboard.press('Enter')

  const diagnoses = page.getByRole('combobox', { name: 'Diagnoses, the main one first' })
  await expect(diagnoses).toBeVisible()
  await tabTo(page, diagnoses)
  await choose(page, 'elbow', 'ZZD01')
  await page.keyboard.press('Enter')
  await tabTo(page, page.getByRole('button', { name: 'Add line' }))
  await page.keyboard.press('Enter')

  const first = page.getByRole('group', { name: 'Line 1' })
  await expect(first.getByLabel('Code')).toBeFocused()
  await page.keyboard.type('ZZ101')
  await expect(first.getByLabel('Charge')).toHaveValue('150.00')
  await page.keyboard.press('Enter')
  const second = page.getByRole('group', { name: 'Line 2' })
  await expect(second.getByLabel('Code')).toBeFocused()
  await choose(page, 'injection', 'ZZ201')
  await page.keyboard.press('ArrowDown')
  await page.keyboard.press('Enter')
  await expect(second.getByLabel('Code')).toHaveValue('ZZ201')
  await expect(page.getByRole('group', { name: 'Line 3' })).toHaveCount(0)
  await expect(second.getByLabel('Charge')).toHaveValue('135.00')
  await expect(page.getByText('Nothing stands out.')).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await tabTo(page, page.getByRole('button', { name: 'Save and finalize' }))
  await page.keyboard.press('Enter')
  await expect(page.getByText('final', { exact: true })).toBeVisible()
  await expect(page.getByText('$285.00')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Save', exact: true })).toHaveCount(0)
  await expect(page).not.toHaveTitle(/Testerson/)
  expect(await seriousFindings(page)).toEqual([])

  await page.getByRole('link', { name: 'Visits', exact: true }).click()
  await page.getByRole('combobox', { name: 'Client in view' }).click()
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: '(QFP)' }).click()
  await page.getByText('Final today').click()
  await expect(page.getByLabel('Visits', { exact: true }).getByRole('row', { name: /Testerson, Wobble/ }).first()).toContainText('$285.00')
  expect(await seriousFindings(page)).toEqual([])
})
