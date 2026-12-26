import { expect, test } from '@playwright/test';
import { anotherVisitor, createEvent, customer } from './support';

test('the waiting room lets people in one at a time and cannot be skipped', async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!, { waitingRoom: true, maxActiveSessions: 1 });
  const first = await anotherVisitor(browser, baseURL!);
  await first.goto(`/events/${event.slug}`);
  await first.getByRole('link', { name: 'Join the waiting room' }).click();
  await expect(first).toHaveURL(/\/seats$/, { timeout: 15_000 });

  await customer(page);
  await page.goto(`/events/${event.slug}/seats`); // straight to the map, without waiting
  await expect(page).toHaveURL(/\/queue$/);
  await expect(page.getByRole('heading', { name: 'Your place in line' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Your place in line' })).toBeVisible();
  await expect(page.getByText('1', { exact: true }).first()).toBeVisible();

  // The first visitor buys and leaves, which frees the only place inside.
  await first.getByRole('button', { name: 'Best available' }).click();
  await first.getByRole('button', { name: 'Hold 2 seats' }).click();
  await first.getByRole('radio', { name: /approve the/i }).check();
  await first.getByRole('button', { name: /^Pay \$/ }).click();
  await expect(first.getByRole('heading', { name: "You're going." })).toBeVisible();

  await expect(page).toHaveURL(/\/seats$/, { timeout: 30_000 });
  await expect(page.getByRole('button', { name: 'Best available' })).toBeEnabled();
  await first.context().close();
});
