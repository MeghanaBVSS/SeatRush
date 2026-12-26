import { expect, request, type APIRequestContext, type Browser, type Page } from '@playwright/test';

const headers = { 'X-Requested-With': 'seatrush' };
const unique = () => Math.random().toString(36).slice(2, 10);

/** Registers through the API and leaves the page signed in, the way a returning visitor would be. */
export async function customer(page: Page, name = 'Jordan Blake') {
  const email = `e2e-${unique()}@example.invalid`;
  const response = await page.request.post('/api/auth/register', { headers, data: { email, password: 'a quiet seat in row nine', fullName: name } });
  expect(response.ok(), await response.text()).toBeTruthy();
  await page.addInitScript(() => localStorage.setItem('seatrush.signed-in', '1'));
  return { email, password: 'a quiet seat in row nine' };
}

export async function admin(baseURL: string): Promise<{ api: APIRequestContext }> {
  const context = await request.newContext({ baseURL, extraHTTPHeaders: headers });
  const password = process.env.DEMO_ADMIN_PASSWORD;
  if (!password) throw new Error('Set DEMO_ADMIN_PASSWORD to the password the stack was started with');
  const login = await context.post('/api/auth/login', { data: { email: 'admin@seatrush.demo', password } });
  expect(login.ok(), await login.text()).toBeTruthy();
  const { accessToken } = await login.json();
  await context.dispose();
  return { api: await request.newContext({ baseURL, extraHTTPHeaders: { ...headers, Authorization: `Bearer ${accessToken}` } }) };
}

/** A new 100-seat event on sale, so a test never competes with another for seats. */
export async function createEvent(baseURL: string, overrides: Record<string, unknown> = {}) {
  const { api } = await admin(baseURL);
  const venues: { id: string; layout: string }[] = await (await api.get('/api/admin/venues')).json();
  const startsAt = new Date(Date.now() + 40 * 86_400_000);
  const title = `Small Hours ${unique()}`;
  const created = await api.post('/api/admin/events', {
    data: {
      venueId: venues.find((v) => v.layout === 'CLUB')!.id,
      event: {
        title, tagline: 'Created by a browser test.', description: 'One hundred seats, one quiet room.', category: 'CONCERT',
        startsAt, doorsAt: new Date(startsAt.getTime() - 3_600_000), durationMinutes: 90, ageLimit: 'All ages', imageKey: 'piano-silhouette',
        featured: false, waitingRoom: false, admissionRatePerMin: 600, maxActiveSessions: 100, maxSeatsPerOrder: 6, ...overrides,
      },
      tiers: [{ name: 'Front', priceCents: 6000 }, { name: 'Rear', priceCents: 4000 }],
    },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const { id } = await created.json();
  expect((await api.post(`/api/admin/events/${id}/status`, { data: { status: 'ON_SALE' } })).ok()).toBeTruthy();
  const { event } = await (await api.get(`/api/admin/events/${id}`)).json();
  await api.dispose();
  return { id: id as string, title, slug: event.slug as string };
}

export async function anotherVisitor(browser: Browser, baseURL: string) {
  const context = await browser.newContext({ baseURL });
  const page = await context.newPage();
  await customer(page, 'Robin Vale');
  return page;
}

export async function holdBest(page: Page, slug: string, seats = 2) {
  await page.goto(`/events/${slug}/seats`);
  for (let i = 2; i < seats; i++) await page.getByRole('button', { name: 'More seats' }).click();
  await page.getByRole('button', { name: 'Best available' }).click();
  await page.getByRole('button', { name: `Hold ${seats} seats` }).click();
  await expect(page.getByRole('heading', { name: 'Pay for your seats' })).toBeVisible();
}

export async function pay(page: Page, answer: RegExp) {
  await page.getByRole('radio', { name: answer }).check();
  await page.getByRole('button', { name: /^Pay \$/ }).click();
}
