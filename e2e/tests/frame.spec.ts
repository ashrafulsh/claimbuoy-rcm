import { expect, test, type Page } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

test.use({ storageState: sessionOf('ops.kit') })

function sideways(page: Page) {
  return page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
}

for (const address of ['/dev/ui', '/elsewhere']) {
  test(`${address} is no page of the product`, async ({ page }) => {
    const answer = await page.goto(address)

    expect(answer?.status()).toBe(404)
    await expect(page.getByRole('heading', { level: 1, name: 'Page not found' })).toBeVisible()
    expect(await seriousFindings(page)).toEqual([])
  })
}

test('the keyboard reaches the content first and then the button', async ({ page }) => {
  await page.goto('/system-check')
  await page.getByRole('heading', { level: 1 }).waitFor()
  await page.keyboard.press('Tab')
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused()
  await page.keyboard.press('Enter')
  await page.keyboard.press('Tab')
  await expect(page.getByRole('button', { name: 'Run check' })).toBeFocused()
})

for (const width of [1440, 1280, 768, 390]) {
  test(`the page fits at ${String(width)} px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/system-check')
    await expect(page.getByRole('button', { name: 'Run check' })).toBeVisible()

    expect(await sideways(page)).toBe(0)
    expect(await seriousFindings(page)).toEqual([])
  })
}

test('the header has no empty line', async ({ page }) => {
  const height = async (width: number, address: string) => {
    await page.setViewportSize({ width, height: 900 })
    await page.goto(address)
    await page.getByRole('heading', { level: 1 }).waitFor()
    return page.getByRole('banner').evaluate((header) => header.getBoundingClientRect().height)
  }
  expect(await height(1440, '/system-check')).toBe(88)
  expect(await height(390, '/system-check')).toBe(50)
  expect(await height(1440, '/elsewhere')).toBe(50)
})

test('the menu of a phone leads to a page', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/elsewhere')
  await page.getByRole('button', { name: 'Open the menu' }).press('Enter')
  await page.getByRole('dialog').getByRole('link', { name: 'System check' }).press('Enter')

  await expect(page.getByRole('heading', { level: 1, name: 'System check' })).toBeVisible()
})
