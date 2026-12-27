export type Category = 'CONCERT' | 'MOVIE' | 'SPORT' | 'LIVE';
export type EventStatus = 'DRAFT' | 'ON_SALE' | 'PAUSED' | 'CANCELLED';

export interface Account { id: string; email: string; fullName: string; role: 'CUSTOMER' | 'ADMIN'; gate: boolean }
export interface Session { accessToken: string; expiresInSeconds: number; user: Account }

export interface EventCard {
  id: string; slug: string; title: string; tagline: string; category: Category; imageKey: string; venueName: string; city: string; timeZone: string;
  startsAt: string; status: EventStatus; featured: boolean; waitingRoom: boolean; minPriceCents: number; maxPriceCents: number;
  seatsTotal: number; seatsAvailable: number; discountPercent: number; saleEndsAt?: string;
}
export interface EventPage { items: EventCard[]; total: number; page: number; size: number }
export interface Tier { id: string; name: string; rank: number; priceCents: number; available: number; basePriceCents: number; saleEndsAt?: string }
export interface SeatOption { kind: 'BEST_VIEW' | 'BEST_VALUE' | 'LOWEST_PRICE'; seatIds: number[]; totalCents: number; together: boolean; view: number; section: string; rows: string[] }
export interface EventDetail {
  event: EventCard; description: string; doorsAt: string; durationMinutes: number; ageLimit: string; maxSeatsPerOrder: number;
  venueAddress: string; tiers: Tier[];
}

export interface Seat { id: number; s: string; r: string; n: number; x: number; y: number; t: number; a: boolean }
export interface Section { code: string; name: string; tierRank: number; outline: string; labelX: number; labelY: number }
export interface SeatMap {
  eventId: string; width: number; height: number; stage: { path: string; label: string; x: number; y: number };
  sections: Section[]; seats: Seat[]; tiers: Tier[];
}
export interface Availability { held: number[]; booked: number[]; blocked: number[]; available: number }
export type SeatState = 'available' | 'held' | 'booked' | 'blocked' | 'selected';

export interface QueueStatus {
  state: 'NOT_REQUIRED' | 'NOT_JOINED' | 'WAITING' | 'ADMITTED' | 'SOLD_OUT'; position: number; queueLength: number; activeSessions: number;
  estimatedWaitSeconds?: number; admissionToken?: string; admittedUntil?: string; pollAfterMs?: number;
}

export interface HeldSeat { id: number; section: string; row: string; number: number; tier: string; priceCents: number }
export interface Reservation {
  id: string; eventId: string; eventSlug: string; eventTitle: string; status: 'ACTIVE' | 'CONFIRMED' | 'EXPIRED' | 'CANCELLED';
  expiresAt: string; remainingMs: number; totalCents: number; seats: HeldSeat[];
}

export interface PaymentConfig { provider: 'mock' | 'stripe'; publishableKey?: string }
export interface PaymentStarted { id: string; provider: string; status: string; amountCents: number; currency: string; clientSecret?: string }
export type PaymentStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'REFUND_PENDING' | 'REFUNDED';
export interface PaymentView {
  id: string; reservationId: string; status: PaymentStatus; amountCents: number; failureReason?: string; bookingId?: string;
  bookingReference?: string; refundStatus?: string;
}

export interface BookingSummary {
  id: string; reference: string; status: 'CONFIRMED' | 'CANCELLED' | 'REFUNDED'; totalCents: number; createdAt: string; cancelledAt?: string;
  eventId: string; eventSlug: string; eventTitle: string; imageKey: string; startsAt: string; doorsAt: string; venueName: string;
  city: string; timeZone: string; venueAddress: string; seatCount: number; refundStatus?: 'PENDING' | 'COMPLETED' | 'FAILED';
}
export interface Ticket {
  id: string; section: string; row: string; number: number; tier: string; priceCents?: number; state: 'VALID' | 'USED' | 'TRANSFERRED' | 'CANCELLED';
  code?: string; transferTo?: string; checkedInAt?: string;
}
export interface Occasion {
  reference: string; eventSlug: string; eventTitle: string; imageKey: string; startsAt: string; doorsAt: string; venueName: string; city: string;
  timeZone: string; venueAddress: string;
}
export interface ReceivedTicket { ticket: Ticket; event: Occasion }
export interface TransferOffer { token: string; toEmail: string; expiresAt: string }
export interface TransferPreview {
  eventTitle: string; eventSlug: string; imageKey: string; startsAt: string; timeZone: string; venueName: string; city: string; section: string;
  row: string; number: number; fromName: string; toEmail: string; expiresAt: string;
}
export interface TicketCheck {
  state: 'VALID' | 'USED' | 'CANCELLED' | 'REPLACED' | 'INVALID'; eventTitle?: string; eventSlug?: string; imageKey?: string; startsAt?: string;
  doorsAt?: string; timeZone?: string; venueName?: string; venueAddress?: string; section?: string; row?: string; number?: number; tier?: string;
}
export interface GateEvent {
  id: string; title: string; imageKey: string; startsAt: string; doorsAt: string; timeZone: string; venueName: string; sold: number; admitted: number; opensAt: string;
}
export type ScanResult = 'ADMITTED' | 'ALREADY_USED' | 'REPLACED' | 'CANCELLED' | 'WRONG_EVENT' | 'NOT_OPEN' | 'INVALID';
export interface Scan { result: ScanResult; section?: string; row?: string; number?: number; tier?: string; checkedInAt?: string; sold: number; admitted: number }
export interface ScanLog { result: ScanResult; seat?: string; staff: string; scannedAt: string }
export interface BookingDetail { booking: BookingSummary; cancellable: boolean; cancellableUntil: string; tickets: Ticket[] }
export interface Notification { id: string; title: string; body: string; link?: string; createdAt: string; readAt?: string }

export interface Overview {
  at: string;
  totals: {
    revenueCents: number; refundedCents: number; confirmedBookings: number; cancelledBookings: number; seatsSold: number; seatsTotal: number;
    activeHolds: number; heldSeats: number; paymentFailures24h: number; bookingsLastHour: number; pendingRefunds: number; failedRefunds: number;
    outboxBacklog: number; deadLetters: number;
  };
  daily: { day: string; revenueCents: number; bookings: number; cancellations: number }[];
  live: { minute: string; bookings: number; failures: number }[];
  occupancy: { eventId: string; title: string; sold: number; held: number; total: number; revenueCents: number }[];
  queues: {
    eventId: string; title: string; waiting: number; active: number; maxActive: number; ratePerMinute: number; admittedTotal: number;
    peakActive: number; averageWaitMs: number;
  }[];
}
export interface AuditEntry { id: number; occurredAt: string; actor: string; action: string; subject: string; details: Record<string, unknown> }
export interface Venue { id: string; name: string; city: string; address: string; timeZone: string; layout: string; seats: number }
export interface VenuePlan {
  name: string; shape: 'BLOCK' | 'ARC'; priceRank: number; rows: number; seatsPerRow: number; x: number; y: number; rotation: number; radius: number;
  fromAngle: number; toAngle: number; accessible: boolean;
}
export interface VenuePreview {
  width: number; height: number; stagePath: string; stageLabel: string; stageX: number; stageY: number;
  sections: { code: string; name: string; priceRank: number; outline: string; labelX: number; labelY: number; seats: { row: string; number: number; x: number; y: number; accessible: boolean }[] }[];
}
export interface Staff { userId: string; email: string; fullName: string }
export interface FlashSale { id: string; tierId: string; tier: string; percentOff: number; startsAt: string; endsAt: string; state: 'SCHEDULED' | 'LIVE' | 'ENDED'; seatsSold: number }
export interface Insight {
  sections: { code: string; name: string; sold: number; held: number; blocked: number; total: number; revenueCents: number }[];
  tiers: { name: string; sold: number; total: number; revenueCents: number }[];
  days: { day: string; seats: number; revenueCents: number }[];
  funnel: { holds: number; expired: number; paymentsStarted: number; paymentsFailed: number; bookings: number; cancelled: number; admitted: number };
}
export interface ReliabilityReport {
  breakers: { name: string; state: string; failureRate: number; rejected: number }[];
  outbox: { pending: number; failing: number; oldestSeconds?: number; averageDelayMs?: number };
  stuck: { id: string; topic: string; type: string; attempts: number; lastError: string; createdAt: string; nextAttemptAt: string }[];
  deadLetters: { id: number; topic: string; consumer?: string; payload: string; error: string; receivedAt: string; resolution?: string; resolvedAt?: string }[];
}
export type LabFault = 'REDIS_DOWN' | 'BROKER_DOWN';
export interface LabConfig {
  users: number; seats: number; arrivalSeconds: number; waitingRoom: boolean; declinePercent: number; latePaymentPercent: number; abandonPercent: number;
  duplicatePercent: number; faults: LabFault[]; faultAfterSeconds: number; faultSeconds: number;
}
export interface LabLatency { p50: number; p95: number; p99: number; max: number; count: number }
export interface LabResult {
  seconds: number; requests: number; requestsPerSecond: number; peakRequestsPerSecond: number;
  latency: Record<'all' | 'hold' | 'purchase' | 'queue', LabLatency>; counts: Record<string, number>; errors: Record<string, number>;
  invariants: Record<string, number>; seats: { sold: number; held: number; available: number }; faultApplied: boolean; peakOutbox: number; outboxRecoveryMs?: number;
}
export interface LabRun {
  id: string; status: 'RUNNING' | 'PASSED' | 'FAILED' | 'STOPPED' | 'BROKEN'; startedAt: string; finishedAt?: string; note?: string; config: LabConfig;
  environment: { processors: number; heapMb: number; java: number; messaging: string; databaseConnections: number }; result?: LabResult;
}
export interface LabSample {
  ms: number; phase: string; customers: number; inLine: number; requestsPerSecond: number; p50: number; p95: number; p99: number; requests: number;
  sold: number; held: number; available: number; conflicts: number; errors: number; declined: number; paymentsOpen: number; outbox: number; unhandled: number; fault: boolean;
}
export interface EventInput {
  title: string; tagline: string; description: string; category: Category; startsAt: string; doorsAt: string; durationMinutes: number;
  ageLimit: string; imageKey: string; featured: boolean; waitingRoom: boolean; admissionRatePerMin: number; maxActiveSessions: number;
  maxSeatsPerOrder: number;
}
export interface AdminEvent { event: EventInput & { id: string; slug: string; status: EventStatus; venueId: string }; tiers: Tier[] }
