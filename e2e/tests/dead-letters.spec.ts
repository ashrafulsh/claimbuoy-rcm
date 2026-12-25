import { expect, test } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { seriousFindings } from './axe.ts'
import { sessionOf } from './people.ts'

const POISON = new URL('../../scripts/rabbit.sh', import.meta.url).pathname
const QUEUE = 'cb.edi.process-file'

test.describe('the operator of the platform', () => {
  test.use({ storageState: sessionOf('ops.kit') })

  test('finds a job that failed and gives it up with a reason', async ({ page }) => {
    const id = execFileSync(POISON, ['publish-poison', QUEUE], { encoding: 'utf8' }).trim()
    await page.goto('/platform/dead-letters?service=edi')
    const letter = page.getByRole('row').filter({ hasText: QUEUE }).first()
    await expect(letter).toContainText(`This type does not belong to ${QUEUE}.`, { timeout: 15_000 })
    await expect(letter).not.toContainText('Poison')
    expect(await seriousFindings(page)).toEqual([])

    await letter.click()
    const details = page.getByRole('dialog', { name: QUEUE })
    await expect(details).toContainText(id.slice(0, 8))
    expect(await seriousFindings(page)).toEqual([])
    await details.getByRole('button', { name: 'Discard' }).click()
    const question = page.getByRole('dialog', { name: /^Discard/ })
    await question.getByRole('textbox').fill('Sent by the browser test')
    await question.getByRole('button', { name: 'Discard' }).click()

    await expect(question).toBeHidden()
    await expect(page.getByRole('row').filter({ hasText: QUEUE })).toHaveCount(0, { timeout: 15_000 })
    await page.goto('/platform/dead-letters?service=edi')
    await expect(page.getByText('Nothing matches these filters')).toBeVisible()
  })
})

test.describe('the owner of a practice', () => {
  test.use({ storageState: sessionOf('admin.gil') })

  test('has no way to the messages between the services', async ({ page, request }) => {
    await page.goto('/platform/dead-letters')
    await expect(page.getByRole('heading', { level: 1 })).not.toHaveText('Dead letters')
    expect((await request.get('/api/billing/v1/platform/dead-letters')).status()).toBe(403)
  })
})
