import { expect, test } from '@playwright/test';
import { customer } from './support';

test('register, sign out, fail to sign in, sign in and return to the page that asked', async ({ page }) => {
  const email = `e2e-${Date.now()}-${Math.random().toString(36).slice(2, 6)}@example.invalid`;
  await page.goto('/register');
  await page.getByLabel('Name').fill('Casey Moreau');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill('the lights go down');
  await page.getByRole('button', { name: 'Create account', exact: true }).last().click();
  await page.getByRole('button', { name: /account menu/i }).click();
  await page.getByRole('menuitem', { name: 'Sign out' }).click();

  await page.goto('/account');
  await expect(page).toHaveURL(/\/login\?next=/);
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill('the wrong password');
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByLabel('Password').fill('the lights go down');
  await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  await expect(page.getByRole('heading', { name: 'Hello, Casey' })).toBeVisible();
});

test('a session survives a reload and the profile can be renamed', async ({ page }) => {
  await customer(page, 'Jordan Blake');
  await page.goto('/account');
  await page.getByRole('tab', { name: 'Profile' }).click();
  await page.getByLabel('Name').fill('Sasha Blake');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('heading', { name: 'Hello, Sasha' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Hello, Sasha' })).toBeVisible();
});

test('discovery filters are kept in the address and explain an empty result', async ({ page }) => {
  await page.goto('/events');
  await page.getByRole('main').getByRole('button', { name: 'Film' }).or(page.getByRole('main').getByRole('link', { name: 'Film' })).first().click();
  await expect(page.getByText('3 events')).toBeVisible();
  await page.reload();
  await expect(page.getByText('3 events')).toBeVisible();
  await page.goto('/events?q=no-such-show');
  await expect(page.getByRole('heading', { name: /no events|nothing/i })).toBeVisible();
});
