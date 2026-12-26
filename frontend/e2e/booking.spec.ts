import { expect, test, type Page } from '@playwright/test';
import { anotherVisitor, createEvent, customer, holdBest, pay } from './support';

/** Polled, because the availability snapshot is cached for a moment on the server. */
async function seatsTaken(page: Page, eventId: string) {
  const { held, booked } = await (await page.request.get(`/api/events/${eventId}/availability`)).json();
  return held.length + booked.length;
}

test('a customer books two seats, is declined once, pays, sees tickets and cancels', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);

  await page.goto(`/events/${event.slug}`);
  await page.getByRole('link', { name: /choose seats/i }).click();
  await page.getByRole('button', { name: 'Best available' }).click();
  await page.getByRole('button', { name: 'Hold 2 seats' }).click();

  await expect(page.getByRole('timer')).toHaveText(/^[45]:\d\d$/);
  await pay(page, /decline/i);
  await expect(page.getByText(/your seats are still on hold/i)).toBeVisible();

  await pay(page, /approve the/i);
  await expect(page.getByRole('heading', { name: "You're going." })).toBeVisible();

  await page.getByRole('link', { name: 'View tickets' }).click();
  await expect(page.getByRole('article')).toHaveCount(2);
  await expect(page.getByRole('img', { name: /entry code/i })).toHaveCount(2);

  await page.getByRole('button', { name: 'Cancel booking' }).click();
  await page.getByRole('dialog').getByRole('button', { name: /cancel/i }).click();
  await expect(page.getByText('Cancelled, refunded')).toBeVisible();

  await expect.poll(() => seatsTaken(page, event.id)).toBe(0);
});

test('a slow bank keeps the customer informed until the booking is confirmed', async ({ page, baseURL }) => {
  test.setTimeout(75_000);
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug);
  await pay(page, /approve late/i);
  await expect(page.getByRole('heading', { name: "You're going." })).toBeVisible({ timeout: 45_000 });
});

test('the hold and its clock survive a refresh, and leaving returns the seats', async ({ page, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug, 3);
  await page.waitForTimeout(2_000);
  await page.reload();
  await expect(page.getByRole('timer')).toHaveText(/^4:\d\d$/);

  await page.goto(`/events/${event.slug}/seats`);
  await expect(page.getByText('You are already holding 3 seats for this event.')).toBeVisible();
  await page.getByRole('button', { name: 'Release them' }).click();
  await expect(page.getByText(/already holding/)).toBeHidden();
  await expect.poll(() => seatsTaken(page, event.id)).toBe(0);
});

test('seats held by one visitor change live for another @desktop', async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await page.goto(`/events/${event.slug}/seats`);
  await expect(page.getByText('Live', { exact: true })).toBeVisible();

  const other = await anotherVisitor(browser, baseURL!);
  await holdBest(other, event.slug);
  await expect(page.getByRole('checkbox', { name: /on hold by someone else/i })).toHaveCount(2);

  await other.goto(`/events/${event.slug}/seats`);
  await other.getByRole('button', { name: 'Release them' }).click();
  await expect(page.getByRole('checkbox', { name: /on hold by someone else/i })).toHaveCount(0);
  await other.context().close();
});

test("another customer's booking is not reachable @desktop", async ({ page, browser, baseURL }) => {
  const event = await createEvent(baseURL!);
  await customer(page);
  await holdBest(page, event.slug);
  await pay(page, /approve the/i);
  await page.getByRole('link', { name: 'View tickets' }).click();
  await expect(page.getByRole('article')).toHaveCount(2);

  const other = await anotherVisitor(browser, baseURL!);
  await other.goto(new URL(page.url()).pathname);
  await expect(other.getByRole('article')).toHaveCount(0);
  await expect(other.getByText(/could not find|not found|does not exist/i).first()).toBeVisible();
  await other.context().close();
});
