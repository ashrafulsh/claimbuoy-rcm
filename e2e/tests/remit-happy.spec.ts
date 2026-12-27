import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { claimOf, finalVisit, registerPatient } from './claims.ts'
import { sessionOf } from './people.ts'
import { viewClient } from './pick.ts'

test.use({ storageState: sessionOf('biller.cy') })

test('file arrives and shows its sum', async ({ page, browser }) => {
  test.setTimeout(420_000)
  const desk = await browser.newPage({ storageState: sessionOf('fd.ada') })
  const patient = await registerPatient(desk, 'Remy', `ZZM${Date.now().toString().slice(-7)}01`, 'Zorblatt Mutual')
  const name = /Testerson \w+/.exec(await desk.getByRole('heading', { level: 1 }).innerText())?.[0] ?? 'nobody'
  await desk.close()
  const coder = await browser.newPage({ storageState: sessionOf('coder.bo') })
  await finalVisit(coder, patient, '100.00')
  await coder.close()

  await page.goto('/claims')
  await viewClient(page, '(QFP)')
  await expect(async () => {
    const row = await claimOf(page, name)('/claims')
    await row.getByRole('link', { name }).click()
    await expect(page.getByRole('heading', { level: 1, name: /^Claim for Remy / })).toBeVisible()
  }).toPass({ timeout: 40_000 })
  await page.getByRole('button', { name: 'Submit', exact: true }).click()
  await expect(page.getByText('The clearinghouse has the file.')).toBeVisible({ timeout: 30_000 })

  const claims = page.getByRole('table', { name: 'Claims' })
  const mine = claims.getByRole('row').filter({ hasText: new RegExp(name.split(' ')[1] ?? 'nobody', 'i') })
  const findIn = async ([link, ...rest]: string[]): Promise<void> => {
    if (!link) throw new Error('the payment is not here yet')
    await page.goto(link)
    await expect(claims.getByRole('row').nth(1)).toBeVisible()
    if ((await mine.count()) !== 1) await findIn(rest)
  }
  await expect(async () => {
    await page.goto('/remits?state=RELEASED')
    const payments = page.getByRole('table', { name: 'Payments' }).getByRole('link')
    await expect(payments.first()).toBeVisible()
    await findIn((await payments.evaluateAll((all) => all.map((one) => one.getAttribute('href') ?? ''))).slice(0, 5))
  }).toPass({ timeout: 200_000 })

  await expect(page.getByText('released', { exact: true })).toBeVisible()
  await expect(page.getByRole('group', { name: 'How it adds up' })).toHaveText('Claims $80.00 − provider level $0.00 = payment $80.00')
  expect(await seriousFindings(page)).toEqual([])

  await mine.click()
  const claim = page.getByRole('dialog')
  await expect(claim.getByText(/^Line 1: ZZ101/)).toBeVisible()
  await expect(claim).toContainText('PR ZZ003')
  expect(await seriousFindings(page)).toEqual([])
})
