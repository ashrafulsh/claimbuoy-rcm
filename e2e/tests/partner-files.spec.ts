import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

const SIMULATOR = 'http://127.0.0.1:21414/sim'
const own = Date.now().toString(36)

test.use({ storageState: sessionOf('admin.gil') })

test('a partner is added, and what it sends twice is read once', async ({ page, context }) => {
  test.setTimeout(150_000)
  const partner = `Pebblebrook ${own}`
  const simulator = await context.newPage()
  await simulator.goto(SIMULATOR)
  await simulator.getByLabel('Mailbox').fill(`e2e-${own}`)
  await simulator.getByRole('button', { name: 'Open', exact: true }).click()
  await expect(simulator.locator('#secret')).not.toBeEmpty()
  const told = async (id: string) => (await simulator.locator(id).textContent()) ?? ''

  await page.goto('/setup/partners/new')
  await page.getByLabel('Name', { exact: true }).fill(partner)
  await page.getByLabel('Address of our mailbox').fill(await told('#address'))
  await page.getByLabel('Key that signs both ways').fill(await told('#secret'))
  await page.getByLabel('Our id in the envelope').fill(await told('#sender'))
  await page.getByLabel('Id of the partner').fill(await told('#receiver'))
  await page.getByLabel(/Seconds between two looks/).fill('30')
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Add partner' }).click()
  await expect(page.getByRole('heading', { level: 1, name: partner })).toBeVisible()
  await page.getByRole('button', { name: 'Test' }).click()
  await expect(page.getByText(/^Reached in \d+ ms\.$/)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])

  await simulator.getByRole('button', { name: 'Send sample 999' }).click()
  await expect(simulator.getByRole('status')).toHaveText('Ready to be fetched')
  await page.goto('/edi/files')
  const mine = page.getByRole('row').filter({ hasText: partner })
  await expect(mine).toHaveCount(1, { timeout: 65_000 })
  await expect(mine).toContainText('read')

  await simulator.getByRole('button', { name: 'Send the same again' }).click()
  await expect(mine.filter({ hasText: 'came twice' })).toHaveCount(1, { timeout: 65_000 })
  await expect(mine).toHaveCount(2)
  expect(await seriousFindings(page)).toEqual([])

  await mine.filter({ hasText: 'came twice' }).getByRole('link').first().click()
  await page.getByRole('link', { name: 'the file that came first' }).click()
  await expect(page.getByRole('heading', { name: 'Answers in this file' })).toBeVisible()
  await page.getByRole('button', { name: 'Show the text' }).click()
  await expect(page.getByLabel('Text of the file')).toContainText('ISA*')
  expect(await seriousFindings(page)).toEqual([])
})
