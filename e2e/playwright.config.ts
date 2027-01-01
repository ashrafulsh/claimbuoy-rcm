import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: 'tests',
  testIgnore: 'gallery.spec.ts',
  forbidOnly: Boolean(process.env['CI']),
  workers: 1,
  retries: 0,
  timeout: 30_000,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    ...devices['Desktop Chrome'],
    baseURL: 'http://localhost:21400',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'sessions', testMatch: 'sessions.setup.ts' },
    { name: 'pages', testMatch: '*.spec.ts', testIgnore: ['gallery.spec.ts', 'remit-*.spec.ts'], dependencies: ['sessions'] },
    { name: 'payments', testMatch: 'remit-*.spec.ts', dependencies: ['sessions'] },
  ],
})
