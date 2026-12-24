import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { afterEach, expect, test } from 'vitest'
import { App, routes } from './App'

afterEach(cleanup)

test.each([
  ['/', 'System check'],
  ['/system-check', 'System check'],
  ['/nowhere', 'Page not found'],
])('%s opens "%s"', async (path, heading) => {
  render(<App router={createMemoryRouter(routes, { initialEntries: [path] })} />)
  expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Skip to content' }).getAttribute('href')).toBe('#content')
  expect(screen.getByRole('navigation', { name: 'Main' })).toBeTruthy()
})
