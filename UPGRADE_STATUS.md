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
| 1 Tickets, gate | in progress | |
| 2 Seat finder, favourites, search | | |
| 3 Organiser tools | | |
| 4 Reliability | | |
| 5 New look | | |
| 6 Observability | | |
| 7 Engineering Lab | | |
| 8 Chaos and load | | |
| 9 Security | | |
| 10 Deployment and docs | | |
