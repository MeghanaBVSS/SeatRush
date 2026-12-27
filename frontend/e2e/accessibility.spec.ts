import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { createEvent, customer, holdBest, pay } from './support';

async function check(page: Page) {
  await page.waitForLoadState('networkidle');
  await page.addStyleTag({ content: '*,*::before,*::after{animation:none!important;transition:none!important}' });
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  expect(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).slice(0, 4).join(' | ')}`)).toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), 'page is wider than the screen').toBeLessThanOrEqual(0);
}

for (const path of ['/', '/events', '/events/the-tinkers-moon', '/login', '/register', '/credits', '/nowhere']) {
  test(`${path} has no accessibility violations or sideways scrolling`, async ({ page }) => {
    await page.goto(path);
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await check(page);
  });
}

test('the purchase pages have no accessibility violations or sideways scrolling', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await page.goto(`/events/${event.slug}/seats`);
  await page.getByRole('button', { name: 'Best available' }).click();
  await check(page);
  await holdBest(page, event.slug);
  await check(page);
  await pay(page, /approve the/i);
  await expect(page.getByRole('heading', { name: "You're going." })).toBeVisible();
  await check(page);
  await page.getByRole('link', { name: 'View tickets' }).click();
  await expect(page.getByRole('article')).toHaveCount(2);
  await check(page);
  await page.goto('/account');
  await expect(page.getByRole('heading', { name: 'Hello, Jordan' })).toBeVisible();
  await check(page);
});

test('the admin pages have no accessibility violations @desktop', async ({ page }) => {
  await page.goto('/login?next=/admin');
  await page.getByLabel('Email').fill('admin@seatrush.demo');
  await page.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  for (const [path, heading] of [['/admin', 'Overview'], ['/admin/events', 'Events'], ['/admin/events/new', 'New event'], ['/admin/venues', 'Venues'], ['/admin/venues/new', 'Build a venue'], ['/admin/lab', 'Engineering Lab'], ['/admin/reliability', 'Reliability'], ['/admin/history', 'History']]) {
    if (path !== '/admin') await page.goto(path);
    await expect(page.getByRole('heading', { name: heading, level: 1 })).toBeVisible();
    await check(page);
  }
});

test('seats can be chosen with the keyboard alone @desktop', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await page.goto(`/events/${event.slug}/seats`);
  const seat = page.locator('[data-seat][tabindex="0"]');
  await seat.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('button', { name: 'Hold 1 seat' })).toBeEnabled();
  await page.keyboard.press('ArrowRight');
  await page.keyboard.press('Space');
  await expect(page.getByRole('button', { name: 'Hold 2 seats' })).toBeEnabled();
});
