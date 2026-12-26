# Test results

The latest results are always in [GitHub Actions](https://github.com/MeghanaBVSS/SeatRush/actions/workflows/ci.yml). CI runs every suite below on each push to `main`.

| Suite | Passed | Command |
|---|---|---|
| Backend unit and architecture | 19 of 19 | `./mvnw test` in `backend` |
| Backend integration | 48 of 48 | `./mvnw verify` in `backend` (needs Docker) |
| Frontend unit | 23 of 23 | `npm test` in `frontend` |
| Browser and accessibility | 37 of 37 | `npm run e2e` in `frontend`, against the running stack |
| Load test, 100 to 5,000 customers | 5 of 5 stages | `scripts/load-test.ps1` ([report](docs/PERFORMANCE.md)) |

## What the integration tests prove

They use real PostgreSQL, Redis and Kafka containers.

| Area | Cases |
|---|---|
| Holds (12) | Many simultaneous customers and one winner. The same without Redis claims. All seats or none. Overlapping requests in opposite order. Repeated requests. Limits. Ownership. Expiry with several workers. Rebuilding lost claims. Rollback leaves no trace |
| Payments (13) | Booking and cancelling from start to end. Parallel requests charge once. Replayed and forged webhooks. Declines. Success after expiry is refunded and the new owner keeps the seat. Wrong amount. Lost webhook. Settlement racing expiry. A rush on 100 seats. The database refusing a second sale. Cancelling an event refunds everyone |
| Waiting room (7) | No reservation without a valid pass. Arrival order. Capacity and rate with concurrent workers. No duplicate places. Disconnected customers. Revocation. Sold out |
| Messages (6) | Duplicate delivery. Broker outage and recovery. Rollback publishes nothing. Dead letters. Several relays. Consumers stay off virtual threads |
| Accounts (6) | Token rotation and reuse. Lock-out. Validation. Roles. Tampered tokens. Hostile search input |
| Administration (3) | Creating, publishing, pricing and blocking. Dashboard totals. Live seat updates and refused origins |
| Stripe (1) | The adapter against `stripe-mock` |

## What the browser tests cover

Booking with a decline, payment, tickets and cancellation. A slow bank. Refreshing during a hold. Live updates between two browsers. Another customer's booking. The waiting room with two people. Registration and sign-in. Filters. Event administration. Keyboard-only seat selection. axe checks for WCAG 2.2 A and AA, and sideways scrolling, on every customer page at desktop and phone size and on the administration pages at desktop size.

Automated checks find only part of all accessibility problems. No test with a screen reader or with people who depend on one has been done.

## Bugs that testing found

| Found by | Problem | Fix |
|---|---|---|
| Integration tests in CI | The application stopped answering on machines with few cores. Polling Kafka consumers ran on virtual threads and pinned every carrier thread | Consumers use platform threads. The full suite was repeated with two carriers, where it had hung before |
| Browser test | Reloading during a token refresh signed the customer out | Ten seconds of tolerance for the replaced token, with tests for later reuse |
| Browser test | Fast keyboard input could act on the previous seat | Focus now moves in the same step |
| axe | The seat legend scrolled on phones but could not be reached by keyboard | The legend wraps |
| Reviewing the pages | Event times were shown in Eastern time for every city | Venues have a time zone |

## Not tested

- Stripe's real sandbox, because no test keys were available
- The AWS configuration beyond `terraform validate`
- The PowerShell scripts on Windows itself. They were run with PowerShell 7 on Linux
- Safari and Firefox
