# Test results

The latest results are always in [GitHub Actions](https://github.com/MeghanaBVSS/SeatRush/actions/workflows/ci.yml). CI runs every suite below on each push to `main`.

| Suite | Passed | Command |
|---|---|---|
| Backend unit and architecture | 31 of 31 | `./mvnw test` in `backend` |
| Backend integration | 81 of 81 | `./mvnw verify` in `backend` (needs Docker) |
| Frontend unit | 21 of 21 | `npm test` in `frontend` |
| Browser and accessibility | 51 of 51 | `npm run e2e` in `frontend`, against the running stack |
| Load test, 100 to 10,000 customers | 6 of 6 stages | `scripts/load-test.ps1` ([report](docs/PERFORMANCE.md)) |
| Load test with one of two instances killed | passed | `scripts/load-test.ps1 -Users 1500 -Failover` |
| Security scans | passed | [`security.yml`](.github/workflows/security.yml): CodeQL, Trivy, npm audit, gitleaks |

## What the integration tests prove

They use real PostgreSQL, Redis and Kafka containers.

| Area | Cases |
|---|---|
| Holds (12) | Many simultaneous customers and one winner. The same without Redis claims. All seats or none. Overlapping requests in opposite order. Repeated requests. Limits. Ownership. Expiry with several workers. Rebuilding lost claims. Rollback leaves no trace |
| Payments (13) | Booking and cancelling from start to end. Parallel requests charge once. Replayed and forged webhooks. Declines. Success after expiry is refunded and the new owner keeps the seat. Wrong amount. Lost webhook. Settlement racing expiry. A rush on 100 seats. The database refusing a second sale. Cancelling an event refunds everyone |
| Waiting room (7) | No reservation without a valid pass. Arrival order. Capacity and rate with concurrent workers. No duplicate places. Disconnected customers. Revocation. Sold out |
| Messages (7) | Duplicate delivery. Replay of a dead letter. Broker outage and recovery. Rollback publishes nothing. Dead letters. Several relays. Consumers stay off virtual threads |
| Accounts (6) | Token rotation and reuse. Lock-out. Validation. Roles. Tampered tokens. Hostile search input |
| Administration (3) | Creating, publishing, pricing and blocking. Dashboard totals. Live seat updates and refused origins |
| Tickets (7) | The QR page without personal data. A transfer voids the old code. Withdrawn links. Twenty scanners and one entry. Repeated scans. Staff of another venue. PDF |
| Suggestions and search (4) | Best seats together, budgets, typing mistakes, party size and favourites |
| Organizers (5) | Venue builder, price zones, flash sales and the price a hold keeps, insight, door staff |
| Several instances (3) | Seat changes reach viewers of the other instance. Sixty customers race across two. One stops in the middle of a payment |
| Network faults (5) | Redis cut and slowed, Kafka frozen, PostgreSQL cut. See [Failure and recovery](docs/RELIABILITY.md) |
| Engineering Lab (3) | A real experiment with both faults and its clean-up. Limits. Only administrators |
| Security (5) | Every endpoint without sign-in and as a customer, strangers, forged tokens, floods. See [Security review](docs/SECURITY.md) |
| Stripe (1) | The adapter against `stripe-mock` |

## What the browser tests cover

Booking with a decline, payment, tickets and cancellation. A slow bank. Refreshing during a hold. Live updates between two browsers. Another customer's booking. The waiting room with two people. Registration and sign-in. Filters. Event administration. Keyboard-only seat selection. A picture of the QR read by the door scanner, then refused the second time. A transfer to a friend. Building a venue, painting zones and a flash sale. An experiment in the Engineering Lab with both failures. axe checks for WCAG 2.2 A and AA, and sideways scrolling, on every customer page at desktop and phone size and on the administration pages at desktop size.

Automated checks find only part of all accessibility problems. No test with a screen reader or with people who depend on one has been done.

## Bugs that testing found

| Found by | Problem | Fix |
|---|---|---|
| Load test | With 10,000 customers one instance ran out of memory and stopped | It refuses work early, people far back poll less, clients back off |
| Engineering Lab | The server froze under load. A cache loaded from the database inside a monitor and pinned every carrier thread | A lock that virtual threads can wait on, with a test that fails on the old version |
| Load test | After an instance died, the proxy kept sending it requests | One failure takes it out for 30 seconds, for all workers |
| CI | A connection lost in mid-transaction answered 500 | It answers 503 and can be repeated |
| Engineering Lab | A message about a deleted account was retried and held up its partition | It goes to the dead letters at once |
| Image scan | Outdated system packages, `lz4-java` and `snappy-java` | Updated, and scanned on every push |
| A customer | Scanning the QR with a phone showed nothing, because it held a bare code | It holds a link to a ticket page |
| Integration tests | The application stopped answering on machines with few cores. Polling Kafka consumers ran on virtual threads and pinned every carrier thread | Consumers use platform threads. The full suite was repeated with two carriers, where it had hung before |
| Browser test | Reloading during a token refresh signed the customer out | Ten seconds of tolerance for the replaced token, with tests for later reuse |
| Browser test | Fast keyboard input could act on the previous seat | Focus now moves in the same step |
| axe | The seat legend scrolled on phones but could not be reached by keyboard | The legend wraps |
| Reviewing the pages | Event times were shown in Eastern time for every city | Venues have a time zone |

## Not tested

- Stripe's real sandbox, because no test keys were available
- The AWS configuration beyond `terraform validate`
- 10,000 customers on several machines, or over a real network
- The PowerShell scripts on Windows itself. They were run with PowerShell 7 on Linux
- Safari and Firefox
