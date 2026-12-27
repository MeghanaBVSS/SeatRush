/**
 * An on-sale for exactly 100 seats. Every virtual user is a different customer who goes through the public API:
 * waiting room, seat map, hold, payment, booking. Nothing is written to the database behind the API's back.
 *
 * Customers do not all behave: some abandon their hold, some are declined first, some pay slowly, some send
 * everything twice and some try to skip the waiting room.
 */
import { check, sleep } from 'k6';
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';
import exec from 'k6/execution';
import http from 'k6/http';
import { Counter, Gauge, Rate, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://web:8080';
const USERS = Number(__ENV.USERS || 5000);
const ARRIVAL_SECONDS = Number(__ENV.ARRIVAL_SECONDS || 10);
const RUN = __ENV.RUN_ID;
const SEATS = 100;
const RATE_PER_MINUTE = Number(__ENV.ADMISSION_RATE || 600);
const MAX_ACTIVE = Number(__ENV.MAX_ACTIVE || 40);
const GIVE_UP_AFTER_MS = 5 * 60_000;

const queueWait = new Trend('queue_wait_all', true);
const admittedWait = new Trend('queue_wait_admitted', true);
const holdTime = new Trend('hold_request', true);
const payTime = new Trend('payment_to_booking', true);
const tickets = new Counter('tickets_sold');
const buyers = new Counter('buyers');
const soldOut = new Counter('customers_told_sold_out');
const conflicts = new Counter('expected_seat_conflicts');
const refused = new Counter('expected_admission_refusals');
const abandoned = new Counter('holds_abandoned');
const duplicates = new Counter('duplicate_requests_sent');
const duplicateEffects = new Counter('duplicate_effects');
const bypasses = new Counter('waiting_room_bypasses');
const breaches = new Counter('admission_limit_breaches');
const unfinished = new Counter('customers_without_an_answer');
const unexpected = new Counter('unexpected_errors');
const askedToRetry = new Counter('asked_to_retry');
const unexpectedRate = new Rate('unexpected_error_rate');
const peakActive = new Gauge('peak_active_sessions');
const admittedTotal = new Gauge('admitted_total');
const inLine = new Gauge('customers_in_line');

export const options = {
  scenarios: {
    customers: { executor: 'per-vu-iterations', vus: USERS, iterations: 1, maxDuration: '8m', gracefulStop: '10s' },
    monitor: { executor: 'per-vu-iterations', vus: 1, iterations: 1, maxDuration: '8m', exec: 'monitor' },
  },
  setupTimeout: '2m',
  noConnectionReuse: false,
  summaryTrendStats: ['min', 'avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
  thresholds: {
    tickets_sold: [`count==${SEATS}`],
    duplicate_effects: ['count==0'],
    waiting_room_bypasses: ['count==0'],
    admission_limit_breaches: ['count==0'],
    customers_without_an_answer: ['count==0'],
    unexpected_error_rate: [`rate<${__ENV.MAX_ERROR_RATE || 0.001}`],
  },
};
// Counters that never fire would be missing from the report, so each one is started at zero in setup().
const zeroed = [tickets, buyers, soldOut, conflicts, refused, abandoned, duplicates, duplicateEffects, bypasses, breaches, unfinished, unexpected, askedToRetry];

http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }, 403, 409));

const uuid = (text) => crypto.md5(text, 'hex').replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');

/** Signs the same access token that sign-in returns. 5,000 bcrypt sign-ins would measure bcrypt, not the on-sale. */
function accessToken(userId) {
  const part = (o) => encoding.b64encode(JSON.stringify(o), 'rawurl');
  const now = Math.floor(Date.now() / 1000);
  const body = `${part({ alg: 'HS256' })}.${part({ sub: userId, role: 'CUSTOMER', typ: 'access', iat: now, exp: now + 1800 })}`;
  return `${body}.${crypto.hmac('sha256', __ENV.JWT_SECRET, body, 'base64rawurl')}`;
}

export function setup() {
  zeroed.forEach((c) => c.add(0));
  const headers = { 'Content-Type': 'application/json', 'X-Requested-With': 'seatrush' };
  const login = http.post(`${BASE}/api/auth/login`, JSON.stringify({ email: 'admin@seatrush.demo', password: __ENV.ADMIN_PASSWORD }), { headers });
  if (login.status !== 200) throw new Error(`Administrator sign-in failed: ${login.status} ${login.body}`);
  headers.Authorization = `Bearer ${login.json('accessToken')}`;

  const venue = http.get(`${BASE}/api/admin/venues`, { headers }).json().find((v) => v.seats === SEATS);
  const startsAt = Date.now() + 40 * 86_400_000;
  const created = http.post(`${BASE}/api/admin/events`, JSON.stringify({
    venueId: venue.id,
    event: {
      title: `Load test ${RUN}`, tagline: 'One hundred seats.', description: 'Created by the load test.', category: 'CONCERT',
      startsAt: new Date(startsAt).toISOString(), doorsAt: new Date(startsAt - 3_600_000).toISOString(), durationMinutes: 90,
      ageLimit: 'All ages', imageKey: 'piano-silhouette', featured: false, waitingRoom: true,
      admissionRatePerMin: RATE_PER_MINUTE, maxActiveSessions: MAX_ACTIVE, maxSeatsPerOrder: 2,
    },
    tiers: [{ name: 'Front', priceCents: 6000 }, { name: 'Rear', priceCents: 4000 }],
  }), { headers });
  if (created.status !== 201) throw new Error(`Event was not created: ${created.status} ${created.body}`);
  const eventId = created.json('id');
  http.post(`${BASE}/api/admin/events/${eventId}/status`, JSON.stringify({ status: 'ON_SALE' }), { headers });
  const seats = http.get(`${BASE}/api/events/${eventId}/seat-map`).json('seats').map((s) => s.id);
  if (seats.length !== SEATS) throw new Error(`The event has ${seats.length} seats, not ${SEATS}`);
  console.log(`EVENT_ID=${eventId}`);
  return { eventId, seats, admin: headers };
}

/** The server is full and says so. That is a designed answer, but not a success, so it is counted and reported on its own. */
const full = (r) => r.status === 503 && Boolean(r.headers['Retry-After']);

/** Records the outcome. 403 and 409 are normal answers in an on-sale; anything else that is not 2xx is a failure. */
function judge(response, what) {
  const fine = (response.status >= 200 && response.status < 300) || response.status === 409 || (response.status === 403 && what === 'hold');
  const busy = full(response);
  if (busy) askedToRetry.add(1);
  unexpectedRate.add(!fine && !busy);
  if (!fine && !busy) {
    unexpected.add(1, { what, status: String(response.status) });
    console.warn(`${what}: ${response.status} ${response.error || String(response.body).slice(0, 160)}`);
  }
  return fine;
}

export default function ({ eventId, seats }) {
  const n = exec.vu.idInTest;
  const userId = uuid(`${RUN}-${n}`);
  const auth = { Authorization: `Bearer ${accessToken(userId)}`, 'Content-Type': 'application/json' };
  const get = (path, name) => http.get(`${BASE}${path}`, { headers: auth, tags: { name } });
  const post = (path, body, name, extra = {}) => http.post(`${BASE}${path}`, JSON.stringify(body), { headers: { ...auth, ...extra }, tags: { name } });
  const trait = Math.random();
  const abandons = trait < 0.15;
  const declinedFirst = trait >= 0.15 && trait < 0.25;
  const slowBank = trait >= 0.25 && trait < 0.3;
  const doubleClicks = trait >= 0.3 && trait < 0.5;
  const started = Date.now();
  const deadline = started + GIVE_UP_AFTER_MS;

  sleep(Math.random() * ARRIVAL_SECONDS);

  if (Math.random() < 0.02) {
    const r = post('/api/reservations', { eventId, seatIds: [seats[0]] }, 'POST /reservations (no admission)', { 'Idempotency-Key': `skip-${userId}` });
    if (r.status === 201) bypasses.add(1);
    else if (judge(r, 'hold')) refused.add(1);
  }

  // ---- waiting room ----
  const joined = Date.now();
  const line = () => {
    let r = post(`/api/queue/${eventId}`, {}, 'POST /queue');
    let failures = 0;
    while (Date.now() < deadline) {
      if (judge(r, 'queue')) {
        const s = r.json();
        failures = 0;
        if (s.state === 'ADMITTED' || s.state === 'SOLD_OUT') return s;
        if (s.state === 'NOT_JOINED') {
          r = post(`/api/queue/${eventId}`, {}, 'POST /queue');
          continue;
        }
        sleep(((s.pollAfterMs || 3000) / 1000) * (0.9 + Math.random() * 0.2));
      } else sleep(Math.min(10, 2 ** failures++) * (0.75 + Math.random() * 0.5)); // backs off like the waiting room page
      r = get(`/api/queue/${eventId}`, 'GET /queue');
    }
    return null;
  };
  let place = line();
  if (!place) return void unfinished.add(1);
  queueWait.add(Date.now() - joined);
  if (place.state === 'SOLD_OUT') return void soldOut.add(1);
  admittedWait.add(Date.now() - joined);

  // ---- choose and hold ----
  let reservation = null;
  const wanted = Math.random() < 0.5 ? 1 : 2;
  while (!reservation) {
    if (Date.now() > deadline) return void unfinished.add(1);
    const a = get(`/api/events/${eventId}/availability`, 'GET /availability');
    if (!judge(a, 'availability')) { sleep(1); continue; }
    const { held, booked } = a.json();
    if (booked.length === SEATS) {
      http.del(`${BASE}/api/queue/${eventId}`, null, { headers: auth, tags: { name: 'DELETE /queue' } });
      return void soldOut.add(1);
    }
    const taken = new Set([...held, ...booked]);
    const free = seats.filter((s) => !taken.has(s));
    if (!free.length) { sleep(1 + Math.random()); continue; } // everything is held; a hold may still lapse
    const at = Math.floor(Math.random() * free.length);
    const seatIds = free.slice(at, at + wanted);
    sleep(0.3 + Math.random()); // looking at the map, long enough for somebody else to be quicker

    const key = { 'Idempotency-Key': `hold-${userId}-${Date.now()}`, 'X-Admission-Token': place.admissionToken };
    const body = { eventId, seatIds };
    const r = post('/api/reservations', body, 'POST /reservations', key);
    holdTime.add(r.timings.duration);
    if (!judge(r, 'hold')) { sleep(1); continue; }
    if (r.status === 409) { conflicts.add(1); continue; }
    if (r.status === 403) { // the session lapsed while waiting for a held seat
      refused.add(1);
      place = line();
      if (!place) return void unfinished.add(1);
      if (place.state === 'SOLD_OUT') return void soldOut.add(1);
      continue;
    }
    reservation = r.json();
    if (doubleClicks) {
      const again = post('/api/reservations', body, 'POST /reservations', key);
      duplicates.add(1);
      if (!judge(again, 'hold') || again.json('id') !== reservation.id) duplicateEffects.add(1);
    }
  }
  if (abandons) return void abandoned.add(1); // closes the tab; the hold must lapse on its own

  // ---- pay ----
  const paying = Date.now();
  const pay = (attempt, choice) => {
    const send = () => post('/api/payments', { reservationId: reservation.id }, 'POST /payments', { 'Idempotency-Key': `pay-${userId}-${attempt}` });
    let p = send();
    for (let i = 0; i < 4 && !judge(p, 'payment'); i++) { sleep(0.5); p = send(); }
    const id = p.json('id');
    if (doubleClicks) {
      const again = send();
      duplicates.add(1);
      if (again.json('id') !== id) duplicateEffects.add(1);
      // the bank's answer arrives twice, at the same moment
      const url = `${BASE}/api/payments/${id}/mock`;
      const params = { headers: auth, tags: { name: 'POST /payments/{id}/mock' } };
      http.batch([['POST', url, JSON.stringify({ choice }), params], ['POST', url, JSON.stringify({ choice }), params]]).forEach((r) => judge(r, 'settle'));
      duplicates.add(1);
    } else judge(post(`/api/payments/${id}/mock`, { choice }, 'POST /payments/{id}/mock'), 'settle');
    return id;
  };
  let payment;
  if (declinedFirst) {
    const declined = get(`/api/payments/${pay(1, 'DECLINE')}`, 'GET /payments/{id}');
    check(declined, { 'a declined payment is reported as failed': (r) => r.json('status') === 'FAILED' });
  }
  const paymentId = pay(2, slowBank ? 'DELAY' : 'APPROVE');
  while (Date.now() < deadline) {
    const r = get(`/api/payments/${paymentId}`, 'GET /payments/{id}');
    if (judge(r, 'payment status')) {
      payment = r.json();
      if (payment.status !== 'PENDING') break;
    }
    sleep(0.5);
  }
  if (!payment || payment.status !== 'SUCCEEDED') return void unfinished.add(1);
  payTime.add(Date.now() - paying);

  // ---- the customer's own view of what they bought ----
  const mine = get('/api/bookings', 'GET /bookings');
  if (judge(mine, 'bookings')) {
    const bookings = mine.json();
    if (bookings.length !== 1) duplicateEffects.add(1);
    buyers.add(1);
    tickets.add(bookings.reduce((sum, b) => sum + b.seatCount, 0));
  }
}

/** Compares admissions with the configured limits every second, using the server's own counters, until everybody is done. */
export function monitor({ eventId, admin }) {
  let previous = null;
  for (let quiet = 0; quiet < 5;) {
    const r = http.get(`${BASE}/api/admin/overview`, { headers: admin, tags: { name: 'GET /admin/overview' } });
    const queue = r.status === 200 && r.json('queues').find((q) => q.eventId === eventId);
    if (queue) {
      const at = Date.now();
      peakActive.add(queue.peakActive);
      admittedTotal.add(queue.admittedTotal);
      inLine.add(queue.waiting);
      if (queue.peakActive > MAX_ACTIVE) breaches.add(1);
      if (previous) {
        // one second's worth of burst, plus the time that the two readings themselves took
        const allowed = (RATE_PER_MINUTE / 60) * ((at - previous.at + r.timings.duration + previous.took) / 1000 + 1);
        if (queue.admittedTotal - previous.admitted > allowed + 1) breaches.add(1);
      }
      previous = { at, admitted: queue.admittedTotal, took: r.timings.duration };
      quiet = queue.waiting === 0 && queue.admittedTotal > 0 && exec.instance.vusActive <= 1 ? quiet + 1 : 0;
    }
    sleep(1);
  }
}

export function handleSummary(data) {
  return { '/out/summary.json': JSON.stringify(data, null, 1), stdout: brief(data) };
}

function brief({ metrics: m }) {
  const ms = (v) => (v === undefined ? '-' : v > 10_000 ? `${(v / 1000).toFixed(1)} s` : `${v.toFixed(0)} ms`);
  const trend = (name) => (m[name] ? ['med', 'p(95)', 'p(99)', 'max'].map((k) => ms(m[name].values[k])).join('  ') : 'no data');
  const total = (name) => (m[name] ? (m[name].values.count ?? m[name].values.value ?? 0) : 0);
  const failed = Object.entries(m).filter(([, v]) => Object.values(v.thresholds || {}).some((t) => !t.ok)).map(([k]) => k);
  return `
customers                 ${USERS}
requests                  ${total('http_reqs')}  (${m.http_reqs.values.rate.toFixed(0)}/s average)
latency p50 p95 p99 max   ${trend('http_req_duration')}
hold    p50 p95 p99 max   ${trend('hold_request')}
queue   p50 p95 p99 max   ${trend('queue_wait_all')}
most people in line       ${m.customers_in_line ? m.customers_in_line.values.max : 0}
tickets sold / buyers     ${total('tickets_sold')} / ${total('buyers')}
told it is sold out       ${total('customers_told_sold_out')}
expected seat conflicts   ${total('expected_seat_conflicts')}
abandoned holds           ${total('holds_abandoned')}
duplicate requests sent   ${total('duplicate_requests_sent')}, effects ${total('duplicate_effects')}
asked to retry (busy)     ${total('asked_to_retry')}
unexpected errors         ${total('unexpected_errors')}
admitted / peak inside    ${total('admitted_total')} / ${total('peak_active_sessions')} (limit ${MAX_ACTIVE})
thresholds                ${failed.length ? `FAILED: ${failed.join(', ')}` : 'all passed'}
`;
}
