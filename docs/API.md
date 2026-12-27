# API

Swagger UI is at `/api/docs` and the OpenAPI document at `/api/openapi` while the app runs. This page covers what those cannot show.

**Signing in.** `POST /api/auth/login` returns an access token for `Authorization: Bearer …` and sets the refresh cookie. `POST /api/auth/refresh` and `/logout` need the header `X-Requested-With: seatrush`.

**Errors** follow RFC 9457 and always carry a `code`:

```json
{"status": 409, "code": "SEATS_UNAVAILABLE", "detail": "Someone just took one of those seats. Pick another and try again."}
```

**Repeating a request safely.** Reservations and payments need an `Idempotency-Key` of 8 to 100 characters. The same key with the same content returns the first result. The same key with different content is refused with 409.

| Method and path | Who | Purpose |
|---|---|---|
| `POST /api/auth/register`, `/login`, `/refresh`, `/logout` | anyone | Session |
| `GET`, `PATCH /api/auth/me` | customer | Profile |
| `GET /api/events`, `/api/events/cities`, `/api/events/{slug}` | anyone | Catalogue, with `q` (tolerates typing mistakes), `category`, `city`, `from`, `to`, `maxPriceCents`, `sort`, `page`, `size` |
| `GET /api/events/{id}/seat-map`, `/availability` | anyone | Layout, and the seats that are not available |
| `GET /api/events/{id}/seat-options` | anyone | Best seats together for a party size and an optional budget |
| `WS /ws/events/{id}` | anyone | Seat changes as they are committed |
| `POST`, `GET`, `DELETE /api/queue/{eventId}` | customer | Join, check and leave the waiting room |
| `POST /api/reservations` | customer | Hold seats. Needs `X-Admission-Token` when the event has a waiting room |
| `GET /api/reservations?eventId=`, `GET`, `DELETE /api/reservations/{id}` | owner | Current hold, details, release |
| `GET /api/payments/config`, `POST /api/payments`, `GET /api/payments/{id}` | owner | Pay for a reservation |
| `POST /api/payments/{id}/mock` | owner | Mock provider only: `APPROVE`, `DECLINE` or `DELAY` |
| `POST /api/webhooks/{provider}` | provider | Signed payment events |
| `GET /api/bookings`, `GET /api/bookings/{id}`, `POST /api/bookings/{id}/cancel` | owner | Tickets and cancellation |
| `GET`, `PUT`, `DELETE /api/favourites…` | customer | Saved events |
| `GET /api/tickets/{id}`, `/api/tickets/{id}/pdf`, `/api/bookings/{id}/pdf`, `/api/tickets/received` | holder | Tickets and downloads |
| `POST`, `DELETE /api/tickets/{id}/transfer`, `POST /api/transfers/preview`, `/accept` | holder, recipient | Send a ticket to someone |
| `POST /api/tickets/check` | anyone with the code | What the QR page shows. Never a name |
| `GET /api/gate/events`, `POST /api/gate/scan` | staff of the venue | Admit a ticket once |
| `GET /api/notifications`, `POST /api/notifications/read` | customer | Messages |
| `/api/admin/**` | administrator | Events, price zones, flash sales, venue builder, door staff, insight, dashboard and audit history |
| `/api/admin/reliability`, `/outbox/retry`, `/dead-letters/{id}/replay`, `/discard` | administrator | Breakers and messages |
| `/api/admin/lab/**` | administrator, only with `LAB_ENABLED=true` | Load experiments |

**When the server says no.** 429 means that this account asked too often, and 503 with `Retry-After` that the server is full or a part of it is down. Both are safe to repeat.

Health and Prometheus metrics are on the separate management port 8081, which Docker Compose does not publish.
