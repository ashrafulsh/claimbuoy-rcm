import { expect, test, type Locator, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'
import { pick } from './pick.ts'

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
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option-active')).toContainText('ZZD01')
  await page.keyboard.press('Enter')
  await expect(page.getByText('1 ZZD01', { exact: true })).toBeVisible()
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

async function registerPatient(page: Page) {
  const own = Date.now().toString()
  await page.goto('/patients/new')
  await page.getByLabel('First name', { exact: true }).fill('Perdita')
  await page.getByLabel('Last name', { exact: true }).fill(`Testerson ${Array.from(own.slice(-7), (digit) => 'abcdefghij'[Number(digit)]).join('')}`)
  await page.getByLabel('Birth date', { exact: true }).fill('1977-03-08')
  await pick(page, 'Sex as a claim says it', 'Unknown')
  await page.getByLabel('Street and number', { exact: true }).fill('1 Invented Way')
  await page.getByLabel('City', { exact: true }).fill('Testville')
  await page.getByLabel('State', { exact: true }).fill('ZZ')
  await page.getByLabel('ZIP code', { exact: true }).fill('00000')
  const coverage = page.getByRole('group', { name: 'Coverage 1' })
  await pick(page, 'Payer', 'Quibble Health HMO', coverage)
  await coverage.getByLabel('Member id').fill(`ZZM${own.slice(-7)}`)
  await coverage.getByLabel('Valid from').fill('2026-01-01')
  await page.getByRole('button', { name: 'Register patient' }).click()
  await expect(page.getByRole('heading', { level: 1, name: /Perdita Testerson/ })).toBeVisible()
  return new URL(page.url()).pathname
}

test('finding explains and links to the field', async ({ page, browser }) => {
  test.setTimeout(60_000)
  const desk = await browser.newPage({ storageState: sessionOf('fd.ada') })
  const patient = await registerPatient(desk)
  await desk.close()

  await page.goto(`${patient}/encounters/new`)
  await pick(page, 'Who gave the service', 'Brackwater, Ottoline')
  await page.getByRole('button', { name: 'Open visit' }).click()
  const diagnoses = page.getByRole('combobox', { name: 'Diagnoses, the main one first' })
  await diagnoses.click()
  await choose(page, 'elbow', 'ZZD01')
  await expect(page.locator('.ant-select-dropdown:visible .ant-select-item-option-active')).toContainText('ZZD01')
  await page.keyboard.press('Enter')
  await page.getByRole('button', { name: 'Add line' }).click()
  const line = page.getByRole('group', { name: 'Line 1' })
  await line.getByLabel('Code').fill('ZZ301')
  await line.getByLabel('Because of').press('Backspace')
  await expect(line.getByLabel('Charge')).toHaveValue('310.00')
  await page.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByText('Visit saved')).toBeVisible()

  const check = page.getByRole('region', { name: 'Check of the claim' })
  await expect(check).toContainText('was not checked against the rules yet')
  await check.getByRole('button', { name: 'Check now' }).click()
  const pointer = check.getByRole('listitem').filter({ hasText: 'Line 1: ZZ301 points to no diagnosis.' })
  await expect(pointer).toContainText('stops the claim')
  await expect(check).toContainText('Line 1: ZZ301 needs an authorization.')
  await pointer.getByRole('link', { name: 'Go to the field' }).click()
  await expect(line.getByLabel('Code')).toBeFocused()
  expect(await seriousFindings(page)).toEqual([])

  await line.getByLabel('Because of').click()
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: 'ZZD01' }).click()
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Save and finalize' }).click()
  await expect(page.getByText('final', { exact: true })).toBeVisible()
  await expect(check).toContainText('Line 1: ZZ301 needs an authorization.')
  await expect(check).not.toContainText('points to no diagnosis')
  const visit = new URL(page.url()).pathname

  const office = await browser.newContext({ storageState: sessionOf('mgr.eve') })
  const manager = await office.newPage()
  await manager.goto(visit)
  const seen = manager.getByRole('region', { name: 'Check of the claim' })
  await expect(seen.getByRole('link', { name: 'Request authorization' })).toHaveAttribute('href', `${patient}/prior-auths/new`)
  await seen.getByRole('link', { name: 'AUTH-001' }).click()
  await expect(manager.getByRole('heading', { level: 1, name: 'AUTH-001 Authorization there and valid' })).toBeVisible()
  await expect(manager.getByText('"line.auth"')).toBeVisible()
  expect(await seriousFindings(manager)).toEqual([])

  await manager.goto('/scrub')
  await manager.getByRole('combobox', { name: 'Client in view' }).click()
  await manager.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: '(QFP)' }).click()
  await manager.getByRole('table', { name: 'Rules with findings' }).getByRole('link', { name: 'AUTH-001' }).click()
  await expect(manager.getByRole('table', { name: 'Findings', exact: true })).toContainText('Line 1: ZZ301 needs an authorization.')
  expect(await seriousFindings(manager)).toEqual([])
  await office.close()
})

test('submits and sees Submitted', async ({ page, browser }) => {
  test.setTimeout(90_000)
  const desk = await browser.newPage({ storageState: sessionOf('fd.ada') })
  const patient = await registerPatient(desk)
  await desk.close()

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
  await page.getByRole('button', { name: 'Save and finalize' }).click()
  await expect(page.getByText('final', { exact: true })).toBeVisible()
  const visit = new URL(page.url()).pathname

  const office = await browser.newContext({ storageState: sessionOf('biller.cy') })
  const biller = await office.newPage()
  await biller.goto(visit)
  const name = /Testerson \w+/.exec(await biller.getByRole('heading', { level: 1, name: /Testerson/ }).innerText())?.[0] ?? 'nobody'
  await biller.goto('/claims')
  await biller.getByRole('combobox', { name: 'Client in view' }).click()
  await biller.locator('.ant-select-dropdown:visible .ant-select-item-option', { hasText: '(QFP)' }).click()
  const claims = biller.getByRole('group', { name: 'Claims', exact: true })
  const row = claims.getByRole('row').filter({ hasText: name })
  const further = biller.getByRole('button', { name: 'Next page' })
  const turn = async (): Promise<void> => {
    const first = claims.getByRole('link').first()
    await expect(first).toBeVisible({ timeout: 5_000 })
    if ((await row.isVisible()) || !(await further.isVisible()) || (await further.isDisabled())) return
    const before = await first.innerText()
    await further.click()
    await expect(first).not.toHaveText(before)
    await turn()
  }
  const find = async (list: string) => {
    await biller.goto(list)
    await turn()
    await expect(row).toBeVisible({ timeout: 1_000 })
  }
  await expect(() => find('/claims')).toPass({ timeout: 40_000 })
  expect(await seriousFindings(biller)).toEqual([])

  await row.getByRole('checkbox').check()
  await biller.getByRole('button', { name: 'Submit 1 claim' }).click()
  await expect(biller.getByRole('heading', { level: 1, name: /^Batch to / })).toBeVisible()
  await expect(biller.getByText('The clearinghouse has the file.')).toBeVisible({ timeout: 30_000 })
  await expect(biller.getByRole('link', { name: /^Number \d+$/ })).toBeVisible()
  expect(await seriousFindings(biller)).toEqual([])

  await find('/claims?view=ON_THE_WAY')
  await row.getByRole('link', { name }).click()
  await expect(biller.getByText('submitted', { exact: true })).toBeVisible()
  await expect(biller.getByRole('list', { name: 'At sent, station 2 of 5' })).toBeVisible()
  expect(await seriousFindings(biller)).toEqual([])
  await office.close()
})
