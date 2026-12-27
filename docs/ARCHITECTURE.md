# Architecture

SeatRush is a modular monolith: one deployable Spring Boot application with separate modules and one database.
A booking touches seats, a reservation, a payment and a message. In one database those change in one transaction, which is much easier to get right than a distributed one. The modules keep the option of splitting later, and [ArchUnit tests](../backend/src/test/java/com/seatrush/ArchitectureTest.java) fail the build when a boundary is crossed.

```mermaid
flowchart TB
  subgraph Browser
    UI[React app]
  end
  subgraph Edge
    NG[nginx: static files, proxy, security headers]
  end
  subgraph App["Spring Boot, any number of instances"]
    AUTH[auth]
    EV[events]
    WR[waitingroom]
    RES[reservations]
    INV[inventory]
    PAY[payments]
    BOOK[bookings]
    MSG[messaging: outbox relay and dispatcher]
    NOT[notifications]
    AN[analytics and audit]
    ADM[admin]
    TKT[tickets: codes, transfer, door]
    LAB[lab: load experiments]
  end
  PG[(PostgreSQL)]
  RD[(Redis)]
  KF[[Kafka]]
  PSP[Payment provider]

  UI --> NG --> App
  RES --> WR & INV & EV
  PAY --> RES & BOOK
  BOOK --> INV
  ADM --> EV & INV & BOOK & AN
  App --> PG
  WR & INV & AUTH --> RD
  MSG <--> KF
  MSG --> NOT & AN
  PAY <--> PSP
  TKT --> BOOK
  LAB -.->|HTTP, like any customer| App
```

| Module | Owns |
|---|---|
| `auth` | Accounts, access tokens, rotating refresh tokens |
| `events` | Catalogue, venues and generated seat layouts |
| `inventory` | Seat status, Redis claims, live updates |
| `waitingroom` | The line, admission limits and passes |
| `reservations` | Holds and their expiry |
| `payments` | Provider port, webhooks, settlement, reconciliation, refunds |
| `bookings` | Confirmed sales, tickets, cancellation |
| `tickets` | Signed codes, transfers, PDFs, admission at the door |
| `lab` | Load experiments through the public API |
| `messaging` | Outbox, relay, Kafka and in-process transports, idempotent dispatch |
| `notifications`, `analytics` | Consumers of events, dashboard queries |

## How a seat is sold once

Four layers, from cheap to certain:

1. **Redis claim.** A Lua script claims all requested seats or none. Most losers stop here without touching the database.
2. **Row locks.** The transaction locks the seats in ascending id order with `SELECT … FOR UPDATE` and checks that they are available. The fixed order prevents deadlocks between overlapping requests.
3. **Constraints.** A partial unique index allows one live sale per seat (`booking_seats_one_live_sale_uq`). Others allow one active hold per customer and event, and one effective payment per reservation.
4. **State machines in the database.** Triggers refuse impossible changes, such as a sold seat becoming held.

Layers 2 to 4 do not need Redis. A test removes the claims and shows that double holds still cannot happen. When Redis restarts empty, holds continue and a reconciler rebuilds the claims every 30 seconds.

```mermaid
sequenceDiagram
  autonumber
  participant C as Customer
  participant A as API
  participant R as Redis
  participant P as PostgreSQL
  C->>A: POST /api/reservations (seats, Idempotency-Key, admission pass)
  A->>P: has this key been used?
  A->>R: is the pass valid and current?
  A->>R: claim all seats or none
  alt any seat is claimed
    A-->>C: 409, choose other seats
  else claimed
    A->>P: BEGIN, lock seats in id order
    A->>P: insert reservation, mark seats held
    A->>P: COMMIT
    A-->>C: 201 with expiry and remaining time
    A--)C: other viewers see the seats change (WebSocket)
  end
```

An expiry job looks for due holds every second. It uses `FOR UPDATE SKIP LOCKED`, so several instances share the work and each hold is released once.

## Payment

```mermaid
sequenceDiagram
  autonumber
  participant C as Customer
  participant A as API
  participant P as PostgreSQL
  participant S as Provider
  C->>A: POST /api/payments (Idempotency-Key)
  A->>P: insert PENDING payment
  A->>S: create payment (same key every time)
  C->>S: approve
  S->>A: signed webhook
  A->>A: verify signature
  A->>P: BEGIN, lock reservation then payment
  A->>P: record provider event id
  alt already recorded
    A-->>S: 200, nothing changes
  else hold is still active and the amount matches
    A->>P: payment SUCCEEDED, booking, seats BOOKED, outbox event
    A->>P: COMMIT
  else too late, or wrong amount
    A->>P: payment REFUND_PENDING, refund, outbox event
    A->>P: COMMIT
    A->>S: refund, repeated until it succeeds
  end
```

- The provider is never called while a database lock is held.
- A reconciler asks the provider about payments that stay pending for 60 seconds, so a lost webhook only delays the booking.
- Every path takes locks in the same order: reservation, payment, booking, seats.
- SeatRush never sees card numbers. With Stripe, they go from Stripe's own form to Stripe.

## Messages

The business change and its event are saved in the same transaction. A relay leases unpublished events, sends them to Kafka and marks them as published. If it stops in between, the event is sent again. Delivery is therefore **at least once**. Consumers record each message id in the transaction that applies the effect, so a repeated message changes nothing. A message that keeps failing is retried a few times and then goes to a dead-letter topic, which the dashboard counts.

The low-memory profile replaces Kafka with delivery inside the process and keeps the same outbox and the same consumers.

## Waiting room

The line is a Redis sorted set ordered by an arrival counter. Every half second a script admits people from the front, limited by a token bucket (rate) and by the number of active sessions. An admission is a signed pass that names the customer, the event and the session. The reservation API checks the signature and that the session is still current, so a copied, expired or revoked pass does not work. Polling is the heartbeat: after 45 seconds of silence a place is given up. Joining again keeps the original place.

If Redis is lost, the line is lost and people join again. Bookings and holds are not affected.

## Several instances

Any number of backends can run behind nginx or the load balancer (`scripts/start.ps1 -Scale` starts two).

- A seat change is published on a Redis channel after the commit, and every instance passes it to its own WebSocket viewers. If Redis is down, viewers on the same instance still see the change at once, and the others within 30 seconds, when the page reads the availability again.
- Background jobs run on every instance. They take different rows with `SKIP LOCKED`, or lease them.
- Kafka spreads the partitions over the instances, and `processed_messages` makes a repeated delivery harmless.
- nginx leaves an instance alone for 30 seconds after a failure. It never repeats a POST that was already sent.
- Each instance refuses work above 600 requests in progress. See [decision 5](DECISIONS.md#5-refuse-early-when-full).

## Tickets

Each ticket has a version. Its QR code is a link with an HMAC over the ticket and the version, so it can be checked without storing codes, and a transfer voids it by raising the version. A phone that opens the link sees the event, the seat and the status, and never a name. At the door, one conditional update marks the ticket as used. The scanner sends a key with every scan, so repeating a request after a lost answer is not a second entry.

## Data model

```mermaid
erDiagram
  USERS ||--o{ REFRESH_TOKENS : has
  USERS ||--o{ RESERVATIONS : makes
  USERS ||--o{ NOTIFICATIONS : receives
  VENUES ||--|{ VENUE_SECTIONS : has
  VENUE_SECTIONS ||--|{ VENUE_SEATS : has
  VENUES ||--o{ EVENTS : hosts
  EVENTS ||--|{ PRICE_TIERS : has
  EVENTS ||--|{ EVENT_SEATS : sells
  VENUE_SEATS ||--o{ EVENT_SEATS : "used as"
  PRICE_TIERS ||--o{ EVENT_SEATS : prices
  RESERVATIONS ||--|{ RESERVATION_SEATS : holds
  EVENT_SEATS ||--o{ RESERVATION_SEATS : "held in"
  RESERVATIONS ||--o{ PAYMENTS : "paid by"
  RESERVATIONS ||--o| BOOKINGS : becomes
  BOOKINGS ||--|{ BOOKING_SEATS : contains
  EVENT_SEATS ||--o{ BOOKING_SEATS : "sold in"
  PAYMENTS ||--o{ PAYMENT_EVENTS : "changed by"
  PAYMENTS ||--o| REFUNDS : "returned by"
  BOOKING_SEATS ||--o{ TICKET_TRANSFERS : "sent with"
  VENUES ||--o{ VENUE_STAFF : "staffed by"
  PRICE_TIERS ||--o{ FLASH_SALES : "discounted by"
  USERS ||--o{ FAVOURITES : saves
  EVENT_SEATS {
    bigint id PK
    text status "AVAILABLE HELD BOOKED BLOCKED"
    uuid reservation_id FK
    uuid booking_id FK
  }
  RESERVATIONS {
    uuid id PK
    text status "ACTIVE CONFIRMED EXPIRED CANCELLED"
    timestamptz expires_at
    text idempotency_key "unique per customer"
  }
  PAYMENTS {
    uuid id PK
    text status "PENDING SUCCEEDED FAILED CANCELLED REFUND_PENDING REFUNDED"
    text provider_ref "unique per provider"
  }
  BOOKING_SEATS {
    uuid id PK
    boolean active "unique per seat while true"
  }
```

`outbox_events`, `processed_messages`, `dead_letters` and `audit_log` stand apart from these. The full schema is in [V1__schema.sql](../backend/src/main/resources/db/migration/V1__schema.sql).

## Security

| Risk | Measure |
|---|---|
| Stolen session | Access tokens live 15 minutes, in memory only. The refresh token is an HttpOnly, SameSite=Strict cookie, stored hashed and changed on every use. Using an old one later ends that session |
| Lost response during a refresh | An old refresh token still works for 10 seconds after it was replaced, unless the customer signed out |
| Password guessing | bcrypt with cost 12, a limit per account and address, and the same answer for unknown accounts |
| Access to other people's data | Every query for a reservation, payment or booking checks the owner and answers 404 |
| SQL injection | Bound parameters everywhere. Sort options come from a fixed list |
| Script injection | React escaping, a strict content security policy, no raw HTML |
| Cross-site requests | Bearer tokens for the API, plus a required header on the one cookie-based endpoint |
| Forged webhooks | HMAC signatures over the exact bytes, with a time limit |
| Leaked secrets | Random secrets created during setup, start-up refuses weak ones, and gitleaks scans the history in CI |
| Exposed services | Only the web port is published. Databases are on an internal network and containers run without root |

## Decisions and their price

- **Pessimistic locks instead of optimistic retries.** Seats are a small set that everybody wants, where retries would mostly fail again. The price is short waits, limited by a three-second lock timeout.
- **PostgreSQL decides, Redis helps.** This is slower than deciding in Redis alone, and it cannot lose a sale.
- **Polling in the waiting room, WebSocket on the map.** Polling doubles as the heartbeat and survives any proxy. It costs requests, which the server spreads by telling people far back to ask less often.
- **One hold per customer and event.** This keeps ownership and limits simple. A customer has to release a hold before choosing again.
