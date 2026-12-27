# Upgrade status

Working notes for the 2.0 upgrade. Update after every phase, so the work can be resumed from here.

## Audit (what already existed and is kept)
Transactional holds with row locks, Redis claims as an optimisation, outbox with Kafka or in-process delivery, waiting room, mock and Stripe adapters, refunds, admin console, cross-instance seat updates through Redis pub/sub, load-test harness with 18 database checks, Compose profiles, Terraform, CI.

## Gaps found
1. The ticket QR holds a bare code. A phone camera has nothing to open. (bug)
2. Tickets cannot be transferred, downloaded or checked at a door.
3. Seat suggestions run only in the browser, ignore budgets and leave single seats behind.
4. No favourites, typo tolerance or party-size filter.
5. Venues come only from five fixed layouts. No price zones, flash sales, heatmap or per-event analytics.
6. A slow Redis costs two seconds per call: no circuit breaker. Dead letters can be seen but not replayed.
7. Prometheus endpoint exists, but no business metrics, dashboards or tracing.
8. Outages are tested by faking, not by cutting real connections.
9. No dependency or image scanning in CI.

## Design decisions
- Venue staff are rows in `venue_staff`, checked in the database on every scan. Removing somebody works at once, unlike a role in a token.
- A transfer raises `code_version`, which changes the signature, so the old QR stops working.
- A transferred or used ticket blocks self-service cancellation of its booking.
- Prices shown are effective prices. PostgreSQL computes them (`tier_price`), and a hold stores what it was quoted.
- The lab drives the real HTTP API with real rows on a hidden event. Its faults affect that event only.

## Phases
| Phase | State | Evidence |
|---|---|---|
| 1 Tickets, gate, PDF, transfer | done | `TicketIT`, `tickets.spec.ts` (reads a picture of the real QR) |
| 2 Seat finder, favourites, search | done | `SeatFinderTest`, `DiscoveryIT` |
| 3 Organizer tools | done | `OrganizerIT`, `organizer.spec.ts` |
| 4 Reliability: breakers, replay, several instances | done | `ClusterIT`, `MessagingIT`, `ChaosIT` |
| 5 New look | done | `accessibility.spec.ts`, `docs/screenshots` |
| 6 Observability | done | `docker-compose.observe.yml`, `infra/observability` |
| 7 Engineering Lab | done | `LabIT`, `lab.spec.ts` |
| 8 Chaos and load | done | `docs/RELIABILITY.md`, `docs/PERFORMANCE.md` |
| 9 Security | done | `SecurityIT`, `.github/workflows/security.yml`, `docs/SECURITY.md` |
| 10 Deployment and docs | done, never deployed | `DEPLOYMENT.md` |

## Bugs that the upgrade found and fixed
- The QR held a bare code, so a phone showed nothing.
- **The server could freeze.** The availability cache loaded from the database inside a monitor and pinned every carrier thread. Found by the Engineering Lab, covered by `ShortCacheTest`.
- **The server could die of its own load.** 10,000 customers filled the heap. It now refuses early (`OverloadFilter`).
- A database connection that dropped in mid-transaction answered 500 instead of 503. Found by CI.
- nginx kept sending requests to a dead instance.
- Two instances starting together both loaded the demo data.
- A message about something deleted was retried until it blocked its partition.
- The script without Docker failed after an update from 1.0, because it kept the old web packages. Updating a 1.0 database was tested the same way.
- The first image scan found outdated system packages, `lz4-java` and `snappy-java`.

## Not done, and why
- **Stripe sandbox:** needs `sk_test_`, `pk_test_` and `whsec_` keys.
- **AWS:** needs an account and approval, because it costs money.
- **PowerShell scripts on Windows:** run with PowerShell 7 on Linux only.
- **Load from several machines:** the generator shares the machine with the application.
- **Offline door scanning, email delivery and password reset:** out of scope.
