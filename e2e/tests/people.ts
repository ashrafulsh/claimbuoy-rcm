import type { Page } from '@playwright/test'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'

const ROOT = new URL('../../', import.meta.url).pathname

export const KEPT = ['fd.ada', 'coder.bo', 'ops.kit', 'admin.gil', 'biller.cy', 'biller.ivo', 'mgr.eve', 'fin.fay', 'poster.di'] as const

export function sessionOf(username: (typeof KEPT)[number]) {
  return `${ROOT}e2e/.local/${username}.json`
}

function loginOf(username: string) {
  const line = readFileSync(`${ROOT}.local/secrets/demo-users.txt`, 'utf8').split('\n').find((login) => login.startsWith(`${username} `))
  const [, password = '', code = '-'] = line?.split(/\s+/) ?? []
  return { password, needsCode: code !== '-' }
}

export async function fillLogin(page: Page, username: string) {
  const { password, needsCode } = loginOf(username)
  await page.getByLabel('User name').fill(username)
  await page.getByRole('textbox', { name: 'Password' }).fill(password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  if (!needsCode) return
  await page.getByLabel('One-time code').fill(execFileSync(`${ROOT}scripts/secrets.sh`, ['code', username], { encoding: 'utf8' }).trim())
  await page.getByRole('button', { name: 'Sign in' }).click()
}
