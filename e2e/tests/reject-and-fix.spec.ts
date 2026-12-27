import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { claimOf, finalVisit, registerPatient } from './claims.ts'
import { sessionOf } from './people.ts'
import { viewClient } from './pick.ts'

test.use({ storageState: sessionOf('coder.bo') })

test('Pim Samplewick is fixed and accepted', async ({ page, browser }) => {
  test.setTimeout(420_000)
  const desk = await browser.newPage({ storageState: sessionOf('fd.ada') })
  const patient = await registerPatient(desk, 'Pim', `ZZM${Date.now().toString().slice(-7)}04`)
  const name = /Testerson \w+/.exec(await desk.getByRole('heading', { level: 1 }).innerText())?.[0] ?? 'nobody'
  await finalVisit(page, patient)

  const office = await browser.newContext({ storageState: sessionOf('biller.cy') })
  const biller = await office.newPage()
  await biller.goto('/claims')
  await viewClient(biller, '(QFP)')
  const find = claimOf(biller, name)
  const open = async (list: string) => {
    const row = await find(list)
    await row.getByRole('link', { name }).click()
    await expect(biller.getByRole('heading', { level: 1, name: /^Claim for Pim / })).toBeVisible()
  }
  const submit = async () => {
    await biller.getByRole('button', { name: 'Submit', exact: true }).click()
    await expect(biller.getByText('The clearinghouse has the file.')).toBeVisible({ timeout: 30_000 })
  }
  await expect(() => open('/claims')).toPass({ timeout: 40_000 })
  await submit()

  await expect(() => find('/claims?view=REJECTED')).toPass({ timeout: 150_000 })
  const reasons = biller.getByRole('table', { name: 'Reasons' })
  await expect(reasons).toContainText('Demo member not found')
  await expect((await find('/claims?view=REJECTED')).getByRole('link', { name: 'Open coverage of the patient' })).toHaveAttribute('href', patient)
  expect(await seriousFindings(biller)).toEqual([])
  await open('/claims?view=REJECTED')
  await expect(biller.getByRole('heading', { name: 'Rejected: front door' })).toBeVisible()
  await expect(biller.getByRole('list', { name: 'Stopped before accepted' })).toBeVisible()
  expect(await seriousFindings(biller)).toEqual([])

  await desk.getByLabel('Street and number', { exact: true }).fill('40 Invented Way')
  await desk.getByRole('button', { name: 'Save patient' }).click()
  await expect(desk.getByText('Patient saved')).toBeVisible()
  await desk.close()

  await biller.getByRole('button', { name: 'Check again' }).click()
  await submit()
  await expect(async () => {
    await open('/claims?view=ON_THE_WAY')
    await expect(biller.getByText('at the payer', { exact: true }).first()).toBeVisible({ timeout: 1_000 })
  }).toPass({ timeout: 150_000 })

  const tries = biller.getByRole('table', { name: 'Submissions' })
  await expect(tries.getByText('First claim')).toHaveCount(2)
  await expect(tries.getByText('rejected', { exact: true })).toHaveCount(1)
  await expect(biller.getByText(/^ZZC\d{10}$/)).toBeVisible()
  await expect(biller.getByRole('heading', { name: /^Rejected/ })).toHaveCount(0)
  expect(await seriousFindings(biller)).toEqual([])

  await biller.getByRole('button', { name: 'Ask the payer' }).click()
  const answers = biller.getByRole('table', { name: 'Answers of the payer' })
  await expect(answers.getByText('at work', { exact: true })).toBeVisible({ timeout: 30_000 })
  await expect(answers).toContainText('Demo waits for review')
  await expect(biller.getByText('at the payer', { exact: true }).first()).toBeVisible()
  await expect(biller.getByRole('table', { name: 'History' })).toContainText('The payer said where the claim is')
  expect(await seriousFindings(biller)).toEqual([])
  await office.close()
})
