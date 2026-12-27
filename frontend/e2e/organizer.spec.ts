import { expect, test, type Page } from '@playwright/test';
import { admin, createEvent } from './support';

test.describe('organizer tools @desktop', () => {
  async function signIn(page: Page, next: string) {
    await page.goto(`/login?next=${next}`);
    await page.getByLabel('Email').fill('admin@seatrush.demo');
    await page.getByLabel('Password').fill(process.env.DEMO_ADMIN_PASSWORD!);
    await page.getByRole('button', { name: 'Sign in', exact: true }).last().click();
  }

  test('a venue is built, moved by dragging, checked for overlaps and saved', async ({ page }) => {
    await signIn(page, '/admin/venues/new');
    await expect(page.getByRole('heading', { name: 'Build a venue' })).toBeVisible();
    await expect(page.getByText(/^\d+ seats$/)).not.toHaveText('0 seats');
    const name = `Tin Theatre ${Date.now()}`;
    await page.getByLabel('Venue name').fill(name);
    await page.getByLabel('City').fill('Leeds');
    await page.getByLabel('Address').fill('4 Wharf Street');

    await page.getByRole('button', { name: 'Left wing' }).click();
    const before = Number(await page.getByLabel('Front to back').inputValue());
    const box = (await page.getByRole('img', { name: 'Preview of the seat map' }).boundingBox())!;
    const at = (x: number, y: number): [number, number] => [box.x + (x / 1000) * box.width, box.y + (y / 1000) * box.width];
    await page.mouse.move(...at(215, 270));
    await page.mouse.down();
    await page.mouse.move(...at(215, 290), { steps: 4 });
    await page.mouse.up();
    await expect.poll(async () => Number(await page.getByLabel('Front to back').inputValue())).toBeGreaterThan(before + 10);

    await page.getByLabel('Left to right').fill('480');
    await expect(page.getByRole('alert')).toContainText('overlap');
    await expect(page.getByRole('button', { name: 'Save venue' })).toBeDisabled();
    await page.getByLabel('Left to right').fill('215');
    await expect(page.getByRole('alert')).toBeHidden();
    await page.getByRole('button', { name: 'Save venue' }).click();
    await expect(page.getByRole('listitem').filter({ hasText: name }).filter({ hasText: 'Built here' })).toBeVisible();
  });

  test('zones, a flash sale and the insight page follow each other', async ({ page, baseURL }) => {
    const event = await createEvent(baseURL!);
    const { api } = await admin(baseURL!);
    await signIn(page, `/admin/events/${event.id}`);
    await page.getByRole('tab', { name: 'Prices' }).click();
    await page.getByLabel('New zone name').fill('VIP');
    await page.getByLabel('New zone price in dollars').fill('200');
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    await expect(page.getByLabel('Tier name')).toHaveCount(3);

    await page.getByRole('tab', { name: 'Seats and zones' }).click();
    const section = page.getByLabel('Select a whole section');
    await section.selectOption({ index: 1 });
    await expect(page.getByText(/^\d+ seats selected$/)).toBeVisible();
    await page.getByLabel('Move selected seats to a price zone').selectOption({ label: 'VIP, $200' });
    await expect(page.getByText(/seats moved to VIP/)).toBeVisible();

    await page.getByRole('tab', { name: 'Prices' }).click();
    await page.getByLabel('Price zone', { exact: true }).selectOption('VIP');
    await page.getByLabel('Percent off').fill('25');
    await page.getByRole('button', { name: 'Start sale' }).click();
    await expect(page.getByText('25% off VIP')).toBeVisible();
    await expect.poll(async () => (await (await api.get(`/api/events/${event.slug}`)).json()).tiers.find((t: { name: string }) => t.name === 'VIP').priceCents).toBe(15_000);
    await page.goto(`/events/${event.slug}`);
    await expect(page.getByText('$150').first()).toBeVisible();

    await page.goto(`/admin/events/${event.id}`);
    await page.getByRole('tab', { name: 'Prices' }).click();
    await page.getByRole('button', { name: 'End now' }).click();
    await expect(page.getByText('Ended', { exact: true })).toBeVisible();
    await page.getByRole('tab', { name: 'Insight' }).click();
    await expect(page.getByRole('region', { name: 'How full each section is' })).toBeVisible();
  });

  test('door staff are added to a venue, and the reliability page shows live state', async ({ page, request }) => {
    const email = `door-${Date.now()}@example.invalid`;
    await request.post('/api/auth/register', { headers: { 'X-Requested-With': 'seatrush' }, data: { email, password: 'a quiet seat in row nine', fullName: 'Robin Vale' } });
    await signIn(page, '/admin/venues');
    await page.getByRole('button', { name: 'Door staff' }).first().click();
    await page.getByRole('dialog').getByLabel('Email').fill(email);
    await page.getByRole('dialog').getByRole('button', { name: 'Add' }).click();
    await expect(page.getByRole('dialog').getByText(email)).toBeVisible();
    await page.getByRole('listitem').filter({ hasText: email }).getByRole('button', { name: /^Remove/ }).click();
    await expect(page.getByRole('dialog').getByText(email)).toBeHidden();
    await page.keyboard.press('Escape');
    await page.getByRole('link', { name: 'Reliability' }).click();
    await expect(page.getByRole('heading', { name: 'Payment provider' })).toBeVisible();
    await expect(page.getByText('Working')).toHaveCount(3);
  });
});
