import { expect, test, type Page } from '@playwright/test';
import { anotherVisitor, createEvent, customer, pay } from './support';

/** Takes the pictures used in the README: SCREENSHOTS=1 npx playwright test screenshots */
test.skip(!process.env.SCREENSHOTS, 'only on request');
test.setTimeout(180_000);

async function shoot(page: Page, name: string, fullPage = false) {
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(900);
  await page.screenshot({ path: `../docs/screenshots/${test.info().project.name}-${name}.jpg`, type: 'jpeg', quality: 82, fullPage, scale: 'css' });
}

test('customer pages', async ({ page, browser, baseURL }) => {
  const queue = await createEvent(baseURL!, { title: 'Vault Late Set', waitingRoom: true, maxActiveSessions: 1 });
  await page.goto('/');
  await shoot(page, 'home');
  await page.goto('/events');
  await shoot(page, 'discover');
  await page.goto('/events/halcyon-drive-the-afterglow-tour');
  await shoot(page, 'event');
  await page.goto('/login');
  await shoot(page, 'sign-in');

  await customer(page, 'Avery Lane');
  await page.goto('/events/the-tinkers-moon/seats');
  await page.getByRole('button', { name: 'Best available' }).click();
  await shoot(page, 'seats');
  await page.getByRole('button', { name: 'Hold 2 seats' }).click();
  await expect(page.getByRole('timer')).toBeVisible();
  await shoot(page, 'checkout');
  await pay(page, /decline/i);
  await expect(page.getByText(/still on hold/i)).toBeVisible();
  await shoot(page, 'payment-declined');
  await pay(page, /approve the/i);
  await expect(page.getByRole('heading', { name: "You're going." })).toBeVisible();
  await shoot(page, 'confirmed');
  await page.getByRole('link', { name: 'View tickets' }).click();
  await expect(page.getByRole('article')).toHaveCount(2);
  await shoot(page, 'ticket');
  await page.goto((await page.getByRole('link', { name: 'Open ticket page' }).first().getAttribute('href'))!);
  await expect(page.getByRole('heading', { name: 'Valid ticket' })).toBeVisible();
  await shoot(page, 'qr-page');
  await page.goto('/account');
  await shoot(page, 'account');

  const inside = await anotherVisitor(browser, baseURL!);
  await inside.goto(`/events/${queue.slug}/queue`);
  await expect(inside).toHaveURL(/\/seats$/, { timeout: 15_000 });
  const ahead = [];
  for (let i = 0; i < 3; i++) {
    const visitor = await anotherVisitor(browser, baseURL!);
    await visitor.goto(`/events/${queue.slug}/queue`);
    await expect(visitor.getByText('Your place in line')).toBeVisible();
    ahead.push(visitor);
  }
  await page.goto(`/events/${queue.slug}/queue`);
  await expect(page.getByText('Your place in line')).toBeVisible();
  await shoot(page, 'waiting-room');
  await Promise.all([inside, ...ahead].map((p) => p.context().close()));
});

test('admin pages @desktop', async ({ page }) => {
  await page.goto('/login?next=/admin');
  await page.getByLabel('Email').fill('admin@seatrush.demo');
  await page.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible();
  await shoot(page, 'admin', true);
  await page.goto('/admin/events');
  await page.getByRole('link', { name: 'Nova Reyes' }).click();
  await page.getByRole('tab', { name: 'Seats' }).click();
  await shoot(page, 'admin-seats');
  await page.getByRole('tab', { name: 'Insight' }).click();
  await shoot(page, 'admin-insight', true);
  await page.goto('/admin/venues/new');
  await shoot(page, 'admin-venue-builder');
  await page.goto('/admin/reliability');
  await shoot(page, 'admin-reliability');
  await page.goto('/admin/history');
  await shoot(page, 'admin-history');

  await page.goto('/admin/lab');
  await page.getByRole('button', { name: /^Bad day/ }).click();
  await page.getByRole('button', { name: 'Run experiment' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Selling' })).toBeVisible(); // an earlier result is shown until then
  await expect(page.getByRole('status').filter({ hasText: 'Every rule held' })).toBeVisible({ timeout: 110_000 });
  await shoot(page, 'admin-lab', true);
});
