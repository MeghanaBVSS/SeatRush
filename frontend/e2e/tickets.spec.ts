import { expect, test } from '@playwright/test';
import { anotherVisitor, createEvent, customer, holdBest, pay } from './support';

test('the QR opens a ticket page, and the door admits it exactly once', async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug);
  await pay(page, /approve the/i);
  await page.getByRole('link', { name: 'View tickets' }).click();
  const qr = page.getByRole('img', { name: /entry code/i }).first();
  await expect(qr).toBeVisible();
  const picture = await qr.screenshot();
  const link = await page.getByRole('link', { name: 'Open ticket page' }).first().getAttribute('href');

  // A stranger's phone, not signed in, following what the QR says.
  const phone = await (await browser.newContext({ baseURL })).newPage();
  await phone.goto(link!);
  await expect(phone.getByRole('heading', { name: 'Valid ticket' })).toBeVisible();
  await expect(phone.getByRole('heading', { name: event.title })).toBeVisible();
  await expect(phone.getByText('Jordan')).toHaveCount(0);

  // The scanner reads a picture of the QR itself, so this fails if the code cannot be decoded.
  const door = await (await browser.newContext({ baseURL })).newPage();
  await door.goto('/login');
  await door.getByLabel('Email').fill('admin@seatrush.demo');
  await door.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
  await door.getByRole('button', { name: 'Sign in' }).click();
  await expect(door.getByRole('button', { name: /account menu/i })).toBeVisible();
  await door.goto(`/gate?event=${event.id}`);
  const scan = () => door.locator('input[type=file]').setInputFiles({ name: 'ticket.png', mimeType: 'image/png', buffer: picture });
  await scan();
  await expect(door.getByRole('status')).toContainText('Let them in');
  await scan();
  await expect(door.getByRole('status')).toContainText('Already used');
  await phone.reload();
  await expect(phone.getByRole('heading', { name: 'Already used' })).toBeVisible();
});

test('a ticket is sent to a friend, whose QR replaces the old one', async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug);
  await pay(page, /approve the/i);
  await page.getByRole('link', { name: 'View tickets' }).click();
  const old = await page.getByRole('link', { name: 'Open ticket page' }).first().getAttribute('href');

  const friend = await (await browser.newContext({ baseURL })).newPage();
  const { email } = await customer(friend, 'Robin Vale');
  await page.getByRole('button', { name: 'Send to someone' }).first().click();
  await page.getByLabel('Their email').fill(email);
  await page.getByRole('button', { name: 'Create link' }).click();
  const link = await page.getByLabel('Transfer link').inputValue();
  await page.getByRole('button', { name: 'Done' }).click();
  await expect(page.getByText(`Waiting for ${email}`)).toBeVisible();

  await friend.goto(link);
  await friend.getByRole('button', { name: 'Accept ticket' }).click();
  await expect(friend.getByRole('img', { name: /entry code/i })).toBeVisible();
  await friend.goto(old!);
  await expect(friend.getByRole('heading', { name: 'Replaced by a newer ticket' })).toBeVisible();
  await page.reload();
  await expect(page.getByText(`${email} has this ticket now.`)).toBeVisible();
});

test('a wrong account cannot take a transferred ticket', async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug, 2);
  await pay(page, /approve the/i);
  await page.getByRole('link', { name: 'View tickets' }).click();
  await page.getByRole('button', { name: 'Send to someone' }).first().click();
  await page.getByLabel('Their email').fill('somebody-else@example.invalid');
  await page.getByRole('button', { name: 'Create link' }).click();
  const link = await page.getByLabel('Transfer link').inputValue();
  const other = await anotherVisitor(browser, baseURL!);
  await other.goto(link);
  await expect(other.getByRole('heading', { name: 'This ticket cannot be accepted' })).toBeVisible();
});

test('tickets download as a PDF', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug);
  await pay(page, /approve the/i);
  await page.getByRole('link', { name: 'View tickets' }).click();
  const [file] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: 'Download PDF' }).click()]);
  expect(file.suggestedFilename()).toMatch(/^seatrush-SR-.*\.pdf$/);
});

test('suggestions respect a budget, and favourites are kept', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await page.goto(`/events/${event.slug}`);
  await page.getByRole('button', { name: `Save ${event.title}` }).click();
  await expect(page.getByRole('button', { name: `Save ${event.title}` })).toHaveAttribute('aria-pressed', 'true');
  await page.goto(`/events/${event.slug}/seats`);
  await page.getByLabel(/most you want to spend/i).fill('90');
  await page.getByRole('button', { name: 'Best available' }).click();
  await expect(page.getByRole('button', { name: 'Hold 2 seats' })).toBeVisible();
  await expect(page.getByRole('group', { name: 'Suggestions' })).toContainText('$80');
  const change = page.getByRole('button', { name: 'Change search' }); // only on small screens
  if (await change.isVisible()) await change.click();
  await page.getByLabel(/most you want to spend/i).fill('10');
  await page.getByRole('button', { name: 'Best available' }).click();
  await expect(page.getByText(/nothing fits that/i)).toBeVisible();
  await page.goto('/account?tab=saved');
  await expect(page.getByRole('heading', { name: event.title })).toBeVisible();
});
