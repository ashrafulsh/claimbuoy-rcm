import { AxeBuilder } from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'

const PARTS = ['Postgres', 'Kafka', 'RabbitMQ and partner', 'Redis', 'Search']

let browserErrors: string[] = []

test.beforeEach(({ page }) => {
  browserErrors = []
  page.on('console', (message) => {
    if (message.type() === 'error') browserErrors.push(message.text())
  })
  page.on('pageerror', (error) => browserErrors.push(error.message))
})

function part(page: Page, name: string) {
  return page.getByRole('row', { name: new RegExp(`^${name}`) })
}

async function seriousFindings(page: Page) {
  const { violations } = await new AxeBuilder({ page }).analyze()
  return violations.filter(({ impact }) => impact === 'serious' || impact === 'critical').flatMap(({ id, nodes }) => nodes.map(({ html }) => ({ id, html })))
}

const PARTNER = 'claimbuoy-rcm-payersim-1'

function docker(...words: string[]) {
  return execFileSync('docker', words, { stdio: 'pipe', encoding: 'utf8' }).trim()
}

async function startPartner() {
  docker('start', PARTNER)
  await expect.poll(() => docker('inspect', '--format', '{{.State.Health.Status}}', PARTNER), { timeout: 60_000 }).toBe('healthy')
}

test('turns five rows green', async ({ page }) => {
  await page.goto('/system-check')
  await expect(page.getByText('No check has run yet')).toBeVisible()
  await page.getByRole('button', { name: 'Run check' }).click()

  await expect(page.getByText('Every part answered')).toBeVisible({ timeout: 15_000 })
  for (const name of PARTS) {
    await expect(part(page, name)).toContainText('answered')
  }
  expect(await seriousFindings(page)).toEqual([])
  expect(browserErrors).toEqual([])
})

test('names the tier that is down', async ({ page }) => {
  test.setTimeout(120_000)
  docker('stop', PARTNER)
  try {
    await page.goto('/system-check')
    await page.getByRole('button', { name: 'Run check' }).click()

    await expect(page.getByText('No answer from RabbitMQ and partner')).toBeVisible({ timeout: 25_000 })
    await expect(part(page, 'RabbitMQ and partner')).toContainText('no answer')
    await expect(part(page, 'Kafka')).toContainText('answered')
    expect(await seriousFindings(page)).toEqual([])
  } finally {
    await startPartner()
  }
})
