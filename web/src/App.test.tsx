import { cleanup, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { RequestFailed } from './api/request'
import { askAgain } from './App'
import { openApp, OPERATOR, serve } from './testing'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

test.each([
  ['/', 'System check'],
  ['/system-check', 'System check'],
  ['/platform/dead-letters', 'Dead letters'],
  ['/nowhere', 'Page not found'],
])('%s opens "%s"', async (path, heading) => {
  serve({ 'GET /api/billing/v1/me': [200, OPERATOR] })
  openApp(path)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Skip to content' }).getAttribute('href')).toBe('#content')
  expect(screen.getByRole('navigation', { name: 'Main' })).toBeTruthy()
})

test.each([
  ['a refusal is final', new RequestFailed('You may not see this.', 'trace', 403), 0, false],
  ['a busy server is asked again', new RequestFailed('Try later.', 'trace', 429), 0, true],
  ['a server that fails is asked again', new RequestFailed('No answer.', 'trace', 503), 0, true],
  ['a lost connection is asked again', new RequestFailed('No connection.', 'trace'), 0, true],
  ['but not for ever', new RequestFailed('No answer.', 'trace', 503), 2, false],
])('%s', (_name, failure, tries, again) => {
  expect(askAgain(tries, failure)).toBe(again)
})
