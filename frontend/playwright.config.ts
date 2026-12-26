import { defineConfig, devices } from '@playwright/test';

/**
 * Runs against a stack that is already up: `BASE_URL` is the site, `DEMO_ADMIN_PASSWORD` signs in the administrator.
 * Every test creates its own customers and events, so tests can run side by side and more than once.
 */
const launchOptions = { executablePath: process.env.PLAYWRIGHT_CHROMIUM || undefined };

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: true,
  workers: 2,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }], ['json', { outputFile: 'test-results/results.json' }]] : 'list',
  use: { baseURL: process.env.BASE_URL ?? 'http://localhost:5173', trace: 'retain-on-failure', screenshot: 'only-on-failure', launchOptions },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'mobile', use: { ...devices['Pixel 7'] }, grepInvert: /@desktop/ },
  ],
});
