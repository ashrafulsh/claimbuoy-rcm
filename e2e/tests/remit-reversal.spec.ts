import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { claimOf, finalVisit, registerPatient } from './claims.ts'
import { fillLogin, sessionOf } from './people.ts'
import { viewClient } from './pick.ts'

const SIMULATOR = 'http://127.0.0.1:21414/sim'

test('Tilda Dummond: a payer corrects itself, and a payment is unposted by two people', async ({ browser }) => {
  test.setTimeout(480_000)
  const as = async (who: Parameters<typeof sessionOf>[0]) => (await browser.newContext({ storageState: sessionOf(who) })).newPage()

  const desk = await as('fd.ada')
  const patient = await registerPatient(desk, 'Tilda', `ZZM${Date.now().toString().slice(-7)}10`, 'Federal Elder Plan')
  const name = /Testerson \w+/.exec(await desk.getByRole('heading', { level: 1 }).innerText())?.[0] ?? 'nobody'
  await desk.context().close()
  const coder = await as('coder.bo')
  await finalVisit(coder, patient, '100.00')
  await coder.context().close()

  const biller = await as('biller.cy')
  await biller.goto('/claims')
  await viewClient(biller, '(QFP)')
  await expect(async () => {
    const row = await claimOf(biller, name)('/claims')
    await row.getByRole('link', { name }).click()
    await expect(biller.getByRole('heading', { level: 1, name: /^Claim for Tilda / })).toBeVisible()
  }).toPass({ timeout: 40_000 })
  const claim = `${new URL(biller.url()).pathname}?part=balance`
  await biller.getByRole('button', { name: 'Submit', exact: true }).click()
  await expect(biller.getByText('The clearinghouse has the file.')).toBeVisible({ timeout: 30_000 })
  await biller.context().close()

  const poster = await as('poster.di')
  const decided = poster.getByRole('region', { name: 'What the payer decided' })
  const block = (title: string) => decided.locator('.cb-pair > div').filter({ has: poster.getByRole('heading', { name: title, exact: true }) })
  const seen = async (title: string, amount: string) => {
    await expect(async () => {
      await poster.goto(claim)
      await expect(block(title)).toContainText(amount, { timeout: 3_000 })
    }).toPass({ timeout: 200_000 })
  }
  await seen('Answer of the payer', '$65.68')

  const simulator = await as('ops.kit')
  await simulator.goto(SIMULATOR)
  await simulator.getByRole('button', { name: 'Open', exact: true }).click()
  await simulator.getByRole('button', { name: 'Advance' }).click()
  await expect(simulator.getByRole('status')).toContainText('ready')
  await simulator.context().close()

  await seen('Corrected answer', '$49.26')
  await expect(block('Taken back')).toContainText('-$65.68')
  await expect(block('Answer of the payer')).toContainText('taken back by the payer')
  await expect(block('Answer of the payer').getByRole('button', { name: 'Unpost' })).toHaveCount(0)
  expect(await seriousFindings(poster)).toEqual([])

  const correction = block('Corrected answer').getByRole('link')
  const trace = await correction.innerText()
  await correction.click()
  await poster.getByRole('button', { name: 'Unpost the payment' }).click()
  await poster.getByLabel('Reason, kept with the change').fill('Sent for another practice')
  await poster.getByRole('dialog').getByRole('button', { name: 'Unpost the payment' }).click()
  await poster.getByRole('link', { name: 'Open the approvals' }).click()
  await viewClient(poster, '(QFP)')
  await poster.getByRole('table', { name: 'Approvals' }).getByRole('row').filter({ hasText: trace }).click()
  await expect(poster.getByRole('dialog')).toContainText('You asked for this. Somebody else has to decide.')
  await expect(poster.getByRole('dialog').getByRole('button', { name: 'Agree' })).toHaveCount(0)
  expect(await seriousFindings(poster)).toEqual([])

  const manager = await browser.newPage()
  await manager.goto('/approvals')
  await fillLogin(manager, 'mgr.eve')
  await viewClient(manager, '(QFP)')
  await manager.getByRole('table', { name: 'Approvals' }).getByRole('row').filter({ hasText: trace }).click()
  await manager.getByRole('dialog').getByRole('button', { name: 'Agree' }).click()
  await manager.getByRole('dialog', { name: /^Agree: / }).getByRole('button', { name: 'Agree' }).click()
  await expect(manager.getByRole('dialog').getByText('agreed', { exact: true })).toBeVisible()
  await manager.close()

  await expect(async () => {
    await poster.goto(claim)
    await expect(block('Answer of the payer').getByRole('button', { name: 'Unpost' })).toBeVisible({ timeout: 3_000 })
  }).toPass({ timeout: 60_000 })
  await expect(block('Taken back')).toContainText('taken out of the ledger')
  await expect(block('Corrected answer')).toContainText('taken out of the ledger')
  expect(await seriousFindings(poster)).toEqual([])
})
