import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'
import { pick } from './pick.ts'

const own = Date.now().toString()
const member = `ZZM${own.slice(-7)}`
const lastName = `Testerson ${Array.from(own.slice(-6), (digit) => 'abcdefghij'[Number(digit)]).join('')}`

async function fillPerson(page: Page) {
  await page.getByLabel('First name', { exact: true }).fill('Zoë-Ann')
  await page.getByLabel('Last name', { exact: true }).fill(lastName)
  await page.getByLabel('Birth date', { exact: true }).fill('1980-02-29')
  await pick(page, 'Sex as a claim says it', 'Unknown')
}

async function fillCoverage(page: Page, name: string, payer: string, id: string) {
  const group = page.getByRole('group', { name })
  await pick(page, 'Payer', payer, group)
  await group.getByLabel('Member id').fill(id)
  await group.getByLabel('Valid from').fill('2026-01-01')
}

test.use({ storageState: sessionOf('fd.ada') })
test.describe.configure({ mode: 'serial' })

test('registers a patient with two coverages', async ({ page }) => {
  await page.goto('/patients/new')
  await fillPerson(page)
  await fillCoverage(page, 'Coverage 1', 'Zorblatt Mutual', member)
  await page.getByRole('button', { name: 'Add coverage' }).click()
  await fillCoverage(page, 'Coverage 2', 'State Aid Programme', member)
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Register patient' }).click()

  await expect(page.getByRole('heading', { level: 1, name: `Zoë-Ann ${lastName}` })).toBeVisible()
  const coverages = page.getByLabel('Coverages')
  await expect(coverages.getByRole('row', { name: /First.*Zorblatt Mutual/ })).toContainText('valid today')
  await expect(coverages.getByRole('row', { name: /Second.*State Aid Programme/ })).toContainText(member)
  await expect(page.getByRole('heading', { name: 'Good faith estimate' })).toHaveCount(0)
  expect(page.url()).not.toContain('Testerson')
  await expect(page).not.toHaveTitle(/Testerson/)
  expect(await seriousFindings(page)).toEqual([])
})

test('finds the patient by member id and warns about a second record', async ({ page }) => {
  await page.goto('/patients')
  await pick(page, 'Look up by', 'Member id')
  await page.getByRole('textbox', { name: 'Member id' }).fill(member)
  await page.getByRole('button', { name: 'Look up' }).click()
  await expect(page.getByRole('link', { name: `${lastName}, Zoë-Ann` })).toBeVisible()
  await expect(page).toHaveURL('/patients')
  expect(await seriousFindings(page)).toEqual([])

  await page.goto('/patients/new')
  await fillPerson(page)
  await page.getByRole('button', { name: 'Remove' }).click()
  await page.getByRole('button', { name: 'Register patient' }).click()
  await expect(page.getByRole('alert')).toContainText('Z. T. born 1980')
  await page.getByLabel(/Why this is another person/).fill('Twins share the name and the day')
  await page.getByRole('button', { name: 'Create anyway' }).click()
  await expect(page.getByRole('heading', { name: 'Good faith estimate' })).toBeVisible()

  await page.getByLabel('Estimate, empty for none').fill('185.00')
  await page.getByLabel('Given to the patient on').fill('2026-12-01')
  await page.getByRole('button', { name: 'Save estimate' }).click()
  await expect(page.getByText('Estimate saved')).toBeVisible()
})

test('a new member id ends the old coverage the day before', async ({ page }) => {
  await page.goto('/patients')
  await pick(page, 'Look up by', 'Member id')
  await page.getByRole('textbox', { name: 'Member id' }).fill(member)
  await page.getByRole('button', { name: 'Look up' }).click()
  await page.getByRole('link', { name: `${lastName}, Zoë-Ann` }).click()
  await page.getByLabel('Coverages').getByRole('link', { name: /Zorblatt Mutual/ }).click()
  await page.getByRole('link', { name: 'New member id' }).click()
  await expect(page.getByRole('heading', { name: 'New member id with Zorblatt Mutual (DEMO)' })).toBeVisible()
  await page.getByLabel('Member id').fill(`${member}-B`)
  await page.getByLabel('Valid from').fill('2026-07-01')
  await page.getByRole('button', { name: 'Add coverage' }).click()
  const coverages = page.getByLabel('Coverages')
  await expect(coverages.getByRole('row', { name: new RegExp(`${member}-B`) })).toContainText('valid today')
  await expect(coverages.getByRole('row', { name: /Jun 30, 2026/ })).toContainText('ended')
})

for (const { payer, route, firstName, born } of [
  { payer: 'Quibble Health HMO', route: 'X12 278 message', firstName: 'Hollis', born: '1968-08-21' },
  { payer: 'Zorblatt Mutual', route: 'Online interface (FHIR)', firstName: 'Greta', born: '1971-02-09' },
]) {
  test(`asks authorization and sees it approved by ${route}`, async ({ page }) => {
    test.setTimeout(60_000)
    await page.goto('/patients/new')
    await page.getByLabel('First name', { exact: true }).fill(firstName)
    await page.getByLabel('Last name', { exact: true }).fill(lastName)
    await page.getByLabel('Birth date', { exact: true }).fill(born)
    await pick(page, 'Sex as a claim says it', 'Unknown')
    await fillCoverage(page, 'Coverage 1', payer, `ZZM${own.slice(-7, -2)}01`)
    await page.getByRole('button', { name: 'Register patient' }).click()
    await page.getByRole('link', { name: 'New request' }).click()

    const today = new Date().toISOString().slice(0, 10)
    await pick(page, 'Who gives the service', 'Brackwater, Ottoline')
    await page.getByLabel('Code').fill('ZZ301')
    await page.getByLabel('Units').fill('2')
    await page.getByLabel('From').fill(today)
    await page.getByLabel('Last day').fill(today)
    expect(await seriousFindings(page)).toEqual([])
    await page.getByRole('button', { name: 'Write request' }).click()
    await expect(page.getByText('The payer was not asked yet.')).toBeVisible()
    await expect(page.getByText(route)).toBeVisible()
    await page.getByRole('button', { name: 'Send', exact: true }).click()

    await expect(page.getByText('The payer approved what was asked.')).toBeVisible({ timeout: 20_000 })
    await expect(page.getByLabel('Services').getByRole('row', { name: /ZZ301/ })).toContainText('2 units')
    await expect(page.getByLabel('Answers').getByRole('row', { name: /approved/ })).toContainText(/ZZA\d+/)
    await expect(page).not.toHaveTitle(/Testerson/)
    expect(await seriousFindings(page)).toEqual([])

    await page.getByRole('link', { name: 'Prior authorizations' }).click()
    await page.getByText('Ends within 14 days').click()
    await expect(page.getByLabel('Requests').getByRole('row').nth(1)).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
  })
}

test('checks eligibility and applies an ended coverage', async ({ page }) => {
  test.setTimeout(60_000)
  const ended = `ZZM${own.slice(-7, -2)}19`
  await page.goto('/patients/new')
  await page.getByLabel('First name', { exact: true }).fill('Fern')
  await page.getByLabel('Last name', { exact: true }).fill(lastName)
  await page.getByLabel('Birth date', { exact: true }).fill('1979-05-17')
  await pick(page, 'Sex as a claim says it', 'Unknown')
  await fillCoverage(page, 'Coverage 1', 'Zorblatt Mutual', ended)
  await page.getByRole('button', { name: 'Register patient' }).click()
  await page.getByLabel('Coverages').getByRole('link', { name: /Zorblatt Mutual/ }).click()

  await page.getByRole('button', { name: 'Check', exact: true }).click()
  await expect(page.getByText('The payer says that the coverage is not active on this day.')).toBeVisible({ timeout: 25_000 })
  await expect(page.getByLabel('Earlier checks').getByRole('row', { name: /not active/ })).toBeVisible({ timeout: 15_000 })
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Apply to the coverage' }).click()
  await expect(page.getByRole('button', { name: 'Apply to the coverage' })).toHaveCount(0)
  await expect(page.getByLabel('Last day')).not.toHaveValue('')

  const tomorrow = new Date(Date.now() + 86_400_000).toISOString().slice(0, 10)
  await page.getByLabel('Day of the visit').fill(tomorrow)
  await page.getByRole('button', { name: 'Plan visit' }).click()
  await expect(page.getByText('This coverage is not valid on this day.')).toBeVisible()

  await page.getByRole('link', { name: 'Eligibility' }).click()
  await expect(page.getByLabel('Planned visits').getByRole('row').nth(1)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})
