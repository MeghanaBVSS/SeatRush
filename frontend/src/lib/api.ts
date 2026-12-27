import type {
  Account, AdminEvent, AuditEntry, Availability, BookingDetail, BookingSummary, EventDetail, EventInput, EventPage, EventCard, GateEvent,
  Notification, Overview, PaymentConfig, PaymentStarted, PaymentView, QueueStatus, ReceivedTicket, Reservation, Scan, ScanLog, SeatMap, SeatOption,
  Session, TicketCheck, TransferOffer, TransferPreview, Venue, FlashSale, Insight, LabConfig, LabRun, LabSample,
  ReliabilityReport, Staff, VenuePlan, VenuePreview,
} from './types';

export function save(blob: Blob, name: string) {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(blob);
  link.download = name;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(link.href), 10_000);
}

export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message);
  }
}

// The access token lives in memory only. The refresh token is an HttpOnly cookie that scripts cannot read.
let accessToken: string | null = null;
let refreshing: Promise<Session | null> | null = null;
const HINT = 'seatrush.signed-in';
const listeners = new Set<(account: Account | null) => void>();

export const onAccountChange = (listener: (account: Account | null) => void) => {
  listeners.add(listener);
  return () => void listeners.delete(listener);
};

function adopt(session: Session | null) {
  accessToken = session?.accessToken ?? null;
  if (session) localStorage.setItem(HINT, '1');
  else localStorage.removeItem(HINT);
  listeners.forEach((l) => l(session?.user ?? null));
  return session;
}

async function send(method: string, path: string, body?: unknown, headers: Record<string, string> = {}) {
  let response: Response;
  try {
    response = await fetch(`/api${path}`, {
      method,
      credentials: 'same-origin',
      headers: {
        'X-Requested-With': 'seatrush',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
        ...headers,
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, 'OFFLINE', 'We could not reach SeatRush. Check your connection and try again.');
  }
  return response;
}

async function read<T>(response: Response): Promise<T> {
  const text = await response.text();
  let data: unknown = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    // a proxy error page, handled below through the status
  }
  if (!response.ok) {
    const problem = data as { code?: string; detail?: string } | null;
    throw new ApiError(response.status, problem?.code ?? 'ERROR', problem?.detail ?? 'Something went wrong. Please try again.');
  }
  return data as T;
}

/**
 * Refresh tokens are single-use, so two tabs refreshing at once would look like token theft.
 * A browser-wide lock lets the second tab use the cookie that the first one received.
 */
export function restoreSession(): Promise<Session | null> {
  if (!localStorage.getItem(HINT)) return Promise.resolve(null);
  const refresh = async () => {
    const response = await send('POST', '/auth/refresh');
    if (response.status === 401) return adopt(null);
    return adopt(await read<Session>(response));
  };
  const locked = async (): Promise<Session | null> => (navigator.locks ? await navigator.locks.request('seatrush-refresh', refresh) : refresh());
  refreshing ??= locked().finally(() => (refreshing = null));
  return refreshing;
}

async function authorized(method: string, path: string, body?: unknown, headers?: Record<string, string>) {
  let response = await send(method, path, body, headers);
  if (response.status === 401 && localStorage.getItem(HINT) && !path.startsWith('/auth/login') && (await restoreSession())) {
    response = await send(method, path, body, headers);
  }
  return response;
}

const call = async <T>(method: string, path: string, body?: unknown, headers?: Record<string, string>) => read<T>(await authorized(method, path, body, headers));

/** Files need the access token, so they are fetched here and handed to the browser instead of being linked to. */
async function download(path: string, name: string) {
  const response = await authorized('GET', path);
  if (!response.ok) return read<void>(response);
  save(await response.blob(), name);
}

const get = <T>(path: string) => call<T>('GET', path);
const post = <T>(path: string, body?: unknown, headers?: Record<string, string>) => call<T>('POST', path, body, headers);

export const api = {
  login: async (email: string, password: string) => adopt(await post<Session>('/auth/login', { email, password })),
  register: async (input: { email: string; password: string; fullName: string }) => adopt(await post<Session>('/auth/register', input)),
  logout: async () => {
    try {
      await post('/auth/logout');
    } finally {
      adopt(null);
    }
  },
  rename: async (fullName: string) => {
    const account = await call<Account>('PATCH', '/auth/me', { fullName });
    listeners.forEach((l) => l(account));
    return account;
  },

  events: (params: URLSearchParams) => get<EventPage>(`/events?${params}`),
  cities: () => get<string[]>('/events/cities'),
  event: (slug: string) => get<EventDetail>(`/events/${encodeURIComponent(slug)}`),
  seatMap: (eventId: string) => get<SeatMap>(`/events/${eventId}/seat-map`),
  availability: (eventId: string) => get<Availability>(`/events/${eventId}/availability`),

  seatOptions: (eventId: string, params: URLSearchParams) => get<SeatOption[]>(`/events/${eventId}/seat-options?${params}`),
  favourites: () => get<string[]>('/favourites'),
  favouriteEvents: () => get<EventPage>('/favourites/events'),
  setFavourite: (eventId: string, on: boolean) => call<void>(on ? 'PUT' : 'DELETE', `/favourites/${eventId}`),

  joinQueue: (eventId: string) => post<QueueStatus>(`/queue/${eventId}`),
  queue: (eventId: string) => get<QueueStatus>(`/queue/${eventId}`),
  leaveQueue: (eventId: string) => call<void>('DELETE', `/queue/${eventId}`),

  reserve: (eventId: string, seatIds: number[], key: string, admission?: string, expectedTotalCents?: number) =>
    post<Reservation>('/reservations', { eventId, seatIds, expectedTotalCents }, { 'Idempotency-Key': key, ...(admission ? { 'X-Admission-Token': admission } : {}) }),
  reservation: (id: string) => get<Reservation>(`/reservations/${id}`),
  activeReservation: (eventId: string) => get<Reservation | null>(`/reservations?eventId=${eventId}`),
  release: (id: string) => call<void>('DELETE', `/reservations/${id}`),

  paymentConfig: () => get<PaymentConfig>('/payments/config'),
  startPayment: (reservationId: string, key: string) => post<PaymentStarted>('/payments', { reservationId }, { 'Idempotency-Key': key }),
  payment: (id: string) => get<PaymentView>(`/payments/${id}`),
  mockPay: (id: string, choice: string) => post<PaymentView>(`/payments/${id}/mock`, { choice }),

  bookings: () => get<BookingSummary[]>('/bookings'),
  booking: (id: string) => get<BookingDetail>(`/bookings/${id}`),
  cancelBooking: (id: string) => post<BookingDetail>(`/bookings/${id}/cancel`),
  downloadBooking: (id: string, reference: string) => download(`/bookings/${id}/pdf`, `seatrush-${reference}.pdf`),
  receivedTickets: () => get<ReceivedTicket[]>('/tickets/received'),
  ticket: (id: string) => get<ReceivedTicket>(`/tickets/${id}`),
  downloadTicket: (id: string, reference: string) => download(`/tickets/${id}/pdf`, `seatrush-${reference}.pdf`),
  checkTicket: (code: string) => post<TicketCheck>('/tickets/check', { code }),
  offerTransfer: (ticketId: string, email: string) => post<TransferOffer>(`/tickets/${ticketId}/transfer`, { email }),
  withdrawTransfer: (ticketId: string) => call<void>('DELETE', `/tickets/${ticketId}/transfer`),
  previewTransfer: (token: string) => post<TransferPreview>('/transfers/preview', { token }),
  acceptTransfer: (token: string) => post<{ ticketId: string }>('/transfers/accept', { token }),
  gateEvents: () => get<GateEvent[]>('/gate/events'),
  gateLog: (eventId: string) => get<ScanLog[]>(`/gate/events/${eventId}/log`),
  scan: (eventId: string, code: string, key: string) => post<Scan>('/gate/scan', { eventId, code, key }),
  notifications: () => get<Notification[]>('/notifications'),
  markNotificationsRead: () => post<void>('/notifications/read'),

  admin: {
    overview: () => get<Overview>('/admin/overview'),
    audit: (before?: number) => get<AuditEntry[]>(`/admin/audit?limit=40${before ? `&before=${before}` : ''}`),
    events: () => get<EventCard[]>('/admin/events'),
    event: (id: string) => get<AdminEvent>(`/admin/events/${id}`),
    seatMap: (id: string) => get<SeatMap>(`/admin/events/${id}/seat-map`),
    venues: () => get<Venue[]>('/admin/venues'),
    createVenue: (input: Omit<Venue, 'id' | 'seats'>) => post<{ id: string }>('/admin/venues', input),
    createEvent: (input: { venueId: string; event: EventInput; tiers: { name: string; priceCents: number }[] }) =>
      post<{ id: string }>('/admin/events', input),
    updateEvent: (id: string, input: EventInput) => call<unknown>('PUT', `/admin/events/${id}`, input),
    status: (id: string, status: string) => post<void>(`/admin/events/${id}/status`, { status }),
    reprice: (id: string, tierId: string, input: { name: string; priceCents: number }) => call<void>('PUT', `/admin/events/${id}/tiers/${tierId}`, input),
    block: (id: string, seatIds: number[], blocked: boolean) => post<{ changed: number }>(`/admin/events/${id}/seats/block`, { seatIds, blocked }),
    previewVenue: (sections: VenuePlan[]) => post<VenuePreview>('/admin/venues/preview', { sections }),
    buildVenue: (input: { name: string; city: string; address: string; timeZone: string; sections: VenuePlan[] }) => post<{ id: string }>('/admin/venues/custom', input),
    staff: (venueId: string) => get<Staff[]>(`/admin/venues/${venueId}/staff`),
    addStaff: (venueId: string, email: string) => post<void>(`/admin/venues/${venueId}/staff`, { email }),
    removeStaff: (venueId: string, userId: string) => call<void>('DELETE', `/admin/venues/${venueId}/staff/${userId}`),
    addTier: (id: string, input: { name: string; priceCents: number }) => post<{ id: string }>(`/admin/events/${id}/tiers`, input),
    moveSeats: (id: string, tierId: string, seatIds: number[]) => post<{ changed: number }>(`/admin/events/${id}/seats/zone`, { tierId, seatIds }),
    flashSales: (id: string) => get<FlashSale[]>(`/admin/events/${id}/flash-sales`),
    startFlashSale: (id: string, input: { tierId: string; percentOff: number; startsAt: string; endsAt: string }) => post<{ id: string }>(`/admin/events/${id}/flash-sales`, input),
    endFlashSale: (id: string, saleId: string) => call<void>('DELETE', `/admin/events/${id}/flash-sales/${saleId}`),
    insight: (id: string) => get<Insight>(`/admin/events/${id}/insight`),
    reliability: () => get<ReliabilityReport>('/admin/reliability'),
    retryOutbox: () => post<{ moved: number }>('/admin/outbox/retry'),
    lab: () => get<{ enabled: boolean; limits: { maxUsers: number; maxSeats: number; maxSeconds: number }; runs: LabRun[] }>('/admin/lab'),
    startLab: (config: LabConfig) => post<{ id: string }>('/admin/lab/runs', config),
    labRun: (id: string, received: number) => get<{ run: LabRun; samples: LabSample[] }>(`/admin/lab/runs/${id}?received=${received}`),
    stopLab: (id: string) => post<void>(`/admin/lab/runs/${id}/stop`),
    settleLetter: (id: number, how: 'replay' | 'discard') => post<void>(`/admin/dead-letters/${id}/${how}`),
  },
};
