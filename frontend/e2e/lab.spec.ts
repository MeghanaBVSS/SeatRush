import { expect, test } from '@playwright/test';

test('an experiment runs live, survives both failures and reports what it measured @desktop', async ({ page }) => {
  test.setTimeout(100_000);
  await page.goto('/login?next=/admin/lab');
  await page.getByLabel('Email').fill('admin@seatrush.demo');
  await page.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  await expect(page.getByRole('heading', { name: 'Engineering Lab' })).toBeVisible();
  await page.getByRole('button', { name: /^Bad day/ }).click();
  await page.getByRole('spinbutton', { name: 'People' }).fill('150');
  await page.getByRole('spinbutton', { name: 'Seats' }).fill('50');
  await page.getByLabel('Lasts, s').fill('5');
  await page.getByRole('button', { name: 'Run experiment' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Selling' })).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole('region', { name: 'Seats', exact: true })).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole('button', { name: 'Experiment running' })).toBeDisabled();

  await expect(page.getByRole('status').filter({ hasText: 'Every rule held' })).toBeVisible({ timeout: 80_000 });
  await expect(page.getByText('50 of 50')).toBeVisible();
  await expect(page.getByRole('listitem').filter({ hasText: 'Seats sold twice' })).toContainText('0');
  await expect(page.getByRole('region', { name: 'What people did' })).toContainText('Kafka backlog cleared in');
});
