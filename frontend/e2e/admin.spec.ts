import { expect, test } from '@playwright/test';
import { admin, customer } from './support';

test('an administrator creates, publishes, reprices and pauses an event @desktop', async ({ page, baseURL }) => {
  await page.goto('/login?next=/admin/events/new');
  await page.getByLabel('Email').fill('admin@seatrush.demo');
  await page.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  await expect(page.getByRole('heading', { name: 'New event' })).toBeVisible();

  const title = `Paper Lanterns ${Date.now()}`;
  await page.getByLabel('Venue').selectOption({ label: (await page.getByLabel('Venue').locator('option', { hasText: 'The Vault' }).textContent())! });
  await page.getByLabel('Title').fill(title);
  await page.getByLabel('Tagline').fill('A test of the editor.');
  await page.getByLabel('Description').fill('Created and published through the admin screens.');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByRole('heading', { name: title })).toBeVisible();

  const { api } = await admin(baseURL!);
  const { event } = await (await api.get(`/api/admin/events/${page.url().split('/').pop()}`)).json();
  const slug = event.slug;
  expect((await page.request.get(`/api/events/${slug}`)).status()).toBe(404); // drafts are not public
  await page.getByRole('button', { name: /put on sale|start sales|publish/i }).click();
  await expect(page.getByRole('button', { name: 'Pause sales' })).toBeVisible();
  expect((await page.request.get(`/api/events/${slug}`)).status()).toBe(200);

  await page.getByRole('tab', { name: /prices/i }).click();
  await page.getByLabel('Price in dollars').first().fill('135');
  await page.getByRole('button', { name: 'Save', exact: true }).first().click();
  await expect.poll(async () => (await (await page.request.get(`/api/events/${slug}`)).json()).tiers[0].priceCents).toBe(13_500);

  await page.getByRole('button', { name: 'Pause sales' }).click();
  await expect(page.getByRole('button', { name: 'Pause sales' })).toBeHidden();

  await page.goto('/admin/history');
  await expect(page.getByRole('main').getByText(title).first()).toBeVisible();
});

test('a customer cannot open the admin pages', async ({ page }) => {
  await customer(page);
  await page.goto('/admin');
  await expect(page).toHaveURL(/\/$/);
});
