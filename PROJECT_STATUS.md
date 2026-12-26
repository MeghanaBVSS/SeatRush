# Project status

**Version 1.0.0.** Everything in the README works and is tested, within the limits below.

## Done

- Backend: accounts, catalogue, seat inventory, holds, payments, bookings, waiting room, messaging, notifications, analytics, administration
- Web app for customers and administrators, on desktop and mobile
- Unit, integration, browser, accessibility and load tests ([results](TEST_RESULTS.md))
- Docker images, Compose stack, low-memory profile, PowerShell scripts, CI
- Terraform configuration for AWS, validated and never applied

## Decisions

| Decision | Reason |
|---|---|
| Modular monolith | Seats, payment and booking change in one transaction |
| PostgreSQL decides, Redis helps | Losing Redis can slow sales but cannot corrupt them |
| Outbox and idempotent consumers | At-least-once delivery with one effect |
| Mock payment provider by default | Anyone can run the whole flow without an account |
| Separate Compose project for load tests | Demo data is never touched |

The reasoning is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Limits

- **Stripe** is tested against `stripe-mock` only. Verifying it needs `sk_test_`, `pk_test_` and `whsec_` keys.
- **AWS** has not been deployed, so the cost figures are estimates.
- **Load** was generated on the same host as the application, with one backend instance.
- **Email** is not sent. Notifications appear inside the app, and there is no password reset or address verification.
- **Tickets** have signed codes, but there is no scanner app for the entrance.
- **Currency** is US dollars, and the interface is in English.
- **The waiting room** depends on Redis. If Redis loses its data, people have to join again.

## Possible next steps

Stripe sandbox tests, password reset by email, tracing, and a load test across several machines.
