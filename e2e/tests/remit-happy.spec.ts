import { expect, test } from '@playwright/test'
import { seriousFindings } from './axe.ts'
import { claimOf, finalVisit, registerPatient } from './claims.ts'
import { sessionOf } from './people.ts'
import { pick, viewClient } from './pick.ts'

test.use({ storageState: sessionOf('biller.cy') })
test.describe.configure({ mode: 'serial' })

let payment = ''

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

  payment = new URL(page.url()).pathname

  await mine.click()
  const claim = page.getByRole('dialog')
  await expect(claim.getByText(/^Line 1: ZZ101/)).toBeVisible()
  await expect(claim).toContainText('PR ZZ003')
  expect(await seriousFindings(page)).toEqual([])
})

test('posts and matches the deposit', async ({ browser }) => {
  const page = await (await browser.newContext({ storageState: sessionOf('poster.di') })).newPage()
  await expect(async () => {
    await page.goto(payment)
    await expect(page.getByRole('progressbar', { name: '1 of 1 claims booked' })).toBeVisible({ timeout: 3_000 })
  }).toPass({ timeout: 30_000 })
  await expect(page.getByText('No deposit is known yet.')).toBeVisible()
  const trace = (await page.getByRole('heading', { level: 1 }).innerText()).replace('Payment ', '')

  await page.goto('/posting/deposits')
  await viewClient(page, '(QFP)')
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('link', { name: 'Add deposit' }).click()
  await page.getByLabel('Day on the account').fill(new Date().toLocaleDateString('en-CA', { timeZone: 'America/Chicago' }))
  await page.getByLabel('Amount').fill('80.00')
  await page.getByLabel('Number at the bank').fill(trace)
  expect(await seriousFindings(page)).toEqual([])
  await page.getByRole('button', { name: 'Add deposit' }).click()

  const matched = page.getByRole('table', { name: 'Deposits' }).getByRole('row').filter({ hasText: trace })
  await matched.click()
  await expect(page.getByRole('dialog').getByRole('button', { name: 'Unmatch' })).toBeVisible()
  await page.getByRole('dialog').getByRole('link', { name: trace }).click()
  await expect(page.getByText(/^The deposit is on the bank account since/)).toBeVisible()
  expect(await seriousFindings(page)).toEqual([])
})

function remittanceOf(pcn: string, trace: string) {
  const now = new Date().toISOString().replaceAll(/[-T:]/g, '')
  const [day, time] = [now.slice(0, 8), now.slice(8, 12)]
  const control = trace.slice(-9)
  const inside = [
    'ST*835*0001*005010X221A1',
    `BPR*I*80.00*C*ACH*CCP*01*999999999*DA*123*1009999999**01*999999999*DA*1*${day}`,
    `TRN*1*${trace}*1009999999`,
    'N1*PR*ZORBLATT MUTUAL',
    'REF*2U*ZZPAY01',
    'N1*PE*QUILLFEATHER FAMILY PRACTICE*XX*9000000015',
    'LX*1',
    `CLP*${pcn}*1*150.00*80.00*20.00*12*ZZICN1`,
    'NM1*QC*1*TESTERSON*NOBODY****MI*ZZM0000001',
    'SVC*HC:ZZ101*150.00*80.00**1',
    'CAS*CO*ZZ001*50.00',
    'CAS*PR*ZZ003*20.00',
  ]
  return [
    `ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *${day.slice(2)}*${time}*^*00501*${control}*0*T*:`,
    `GS*HP*PAYERSIM*CLAIMBUOY*${day}*${time}*1*X*005010X221A1`,
    ...inside,
    `SE*${String(inside.length + 1)}*0001`,
    'GE*1*1',
    `IEA*1*${control}`,
    '',
  ].join('~\n')
}

test('exceptions: a claim that nobody knows waits with its reason and its money', async ({ browser }) => {
  test.setTimeout(180_000)
  const own = Date.now().toString().slice(-9)
  const trace = `ZZE${own}`
  const admin = await browser.newPage({ storageState: sessionOf('admin.gil') })
  await admin.goto('/edi/files/new')
  await pick(admin, 'Partner', 'Harbour Clearing', admin.getByRole('main'))
  await admin.getByLabel('X12 file, up to 50 MB').setInputFiles({ name: `${trace}.835`, mimeType: 'text/plain', buffer: Buffer.from(remittanceOf(`ZZNONE${own}`, trace)) })
  await admin.getByRole('button', { name: 'Hand in' }).click()
  await expect(admin).toHaveURL(/\/edi\/files\/[0-9a-f-]{36}$/)

  const page = await (await browser.newContext({ storageState: sessionOf('poster.di') })).newPage()
  const row = page.getByRole('table', { name: 'Payments that wait' }).getByRole('row').filter({ hasText: trace })
  await expect(async () => {
    await page.goto('/posting/exceptions?reason=CLAIM_NOT_FOUND')
    await viewClient(page, '(QFP)')
    await expect(row).toContainText('$80.00', { timeout: 3_000 })
  }).toPass({ timeout: 90_000 })
  await expect(page.getByRole('table', { name: 'Reasons' })).toContainText('Claim not found')
  expect(await seriousFindings(page)).toEqual([])

  await row.getByRole('link').click()
  await expect(page.getByRole('region', { name: 'Side by side' })).toContainText(`ZZNONE${own}`)
  await expect(page.getByRole('button', { name: 'Use this claim' })).toBeDisabled()
  expect(await seriousFindings(page)).toEqual([])
})
