# Performance report

**Question:** when 5,000 people want the same 100 seats, is every seat sold exactly once, and does everybody get an answer?

**Result:** yes. All stages from 100 to 5,000 customers passed on 26 December 2026. The numbers below come from the committed result files, which `scripts/load-test.ps1` wrote: [100](performance/result-100.json), [500](performance/result-500.json), [1,000](performance/result-1000.json), [2,500](performance/result-2500.json), [5,000](performance/result-5000.json).

| Customers | 100 | 500 | 1,000 | 2,500 | **5,000** |
|---|---|---|---|---|---|
| Most people in line at once | 40 | 445 | 945 | 2,405 | **4,908** |
| Requests | 1,809 | 20,998 | 18,461 | 29,202 | **67,595** |
| Requests per second, average | 30 | 225 | 369 | 595 | **997** |
| Latency p50 | 4.4 ms | 1.5 ms | 1.3 ms | 1.3 ms | **1.2 ms** |
| Latency p95 | 31.1 ms | 4.8 ms | 4.6 ms | 4.7 ms | **4.3 ms** |
| Latency p99 | 87.2 ms | 14.0 ms | 12.7 ms | 21.8 ms | **11.1 ms** |
| Slowest request | 469 ms | 257 ms | 252 ms | 258 ms | **392 ms** |
| Hold request p50 / p95 / p99 | 10 / 36 / 109 ms | 6 / 15 / 23 ms | 5 / 13 / 29 ms | 6 / 14 / 39 ms | **5 / 14 / 25 ms** |
| Wait in line p50 / p95 / p99 | 3 / 6 / 15 s | 82 / 84 / 85 s | 39 / 41 / 41 s | 34 / 37 / 38 s | **53 / 56 / 56 s** |
| **Different seats sold** | 100 | 100 | 100 | 100 | **100** |
| **Seats sold twice** | 0 | 0 | 0 | 0 | **0** |
| **Repeated effects** (holds, charges, bookings) | 0 | 0 | 0 | 0 | **0** |
| **Unexpected errors** | 0 | 0 | 0 | 0 | **0** |
| Bookings | 72 | 72 | 71 | 66 | **72** |
| Told that it is sold out | 12 | 407 | 915 | 2,423 | **4,911** |
| Expected refusals: seat just taken (409) | 229 | 397 | 327 | 237 | **265** |
| Expected refusals: not admitted (403) | 3 | 31 | 18 | 48 | **113** |
| Requests sent twice on purpose | 45 | 60 | 57 | 48 | **72** |
| Declined payments, then paid | 7 | 6 | 4 | 7 | **15** |
| Holds that expired unpaid | 16 | 21 | 14 | 11 | **17** |
| Seats from expired holds that were sold later | 19 | 21 | 19 | 14 | **22** |
| Admitted / most inside at once (limit 40) | 100 / 40 | 176 / 40 | 145 / 40 | 171 / 40 | **202 / 40** |

Customers equal buyers plus sold-out answers plus abandoned holds in every stage, so nobody was left without an answer.

## What a customer does

Each virtual user is a different account and uses the same API as the website, through nginx:

1. Arrives within ten seconds and joins the waiting room, then polls as often as the server asks.
2. When admitted, reads the availability, looks at the map for a moment and holds one or two seats. If somebody was faster, tries others.
3. Pays through the deterministic mock provider and waits for the signed webhook to confirm the booking.
4. Reads the resulting booking.

Not everybody behaves. About 15% abandon the hold, 10% are declined first, 5% have a slow bank, 20% send every request twice, including two simultaneous bank approvals, and 2% try to reserve without an admission.

The bookings come only from these requests. The test adds accounts directly to the database, and nothing else.

## What is checked afterwards

[`load/verify.sql`](../load/verify.sql) reads PostgreSQL after every stage. All 18 checks passed at every stage:

- 100 bookable seats, 100 sold, 100 different, none sold twice, none still held
- every booking confirmed, with one successful payment and a total that matches its seats
- no successful payment without a booking, and no reservation charged twice in the provider's own ledger
- the money kept by the provider equals the money booked
- no customer with two bookings, no message lost or left behind, and no repeated notification

During the run a monitor reads the server's counters every second and fails the test if more people are admitted than the rate allows, or if more than 40 are inside.

## Environment

| | |
|---|---|
| Machine | Cloud container with 4 virtual CPUs (Intel Xeon, 2.3 GHz) and 16 GB of memory, Ubuntu 24.04, Docker 29.10 |
| Load generator | k6 1.4.0 on the same machine |
| Application | One backend instance (limit 1.5 GB), one nginx, PostgreSQL 17, Redis 7.4, one Kafka broker |
| Event | 100 seats, 600 admissions a minute, 40 people inside |
| Shortened for the test | Hold 15 s instead of 5 min, admission 45 s instead of 10 min, slow bank 3 s instead of 20 s |

Highest use seen during the 5,000-customer stage, sampled by `docker stats` (100% is one CPU):

| Backend | PostgreSQL | Redis | Kafka | nginx |
|---|---|---|---|---|
| 121%, 534 MB | 27%, 160 MB | 19%, 11 MB | 159%, 482 MB | 21%, 30 MB |

Kafka's peak also appears in the smallest stage. Its health check starts a Java process every ten seconds, which likely explains most of it.

## How to read these numbers

- **This proves correctness under contention, not capacity.** The waiting room deliberately lets only 40 people compete at once, so most requests are cheap polls. That is what keeps p50 near 1 ms.
- The generator shares the machine with the application and there is no real network between them. Expect higher latency on the internet.
- Customers use access tokens signed by the test with the server's key. 5,000 sign-ins would mostly have measured bcrypt.
- The mock provider answers almost immediately. A real provider adds its own time to every payment, but no lock is held while waiting for it.
- How long the line lasts depends on when abandoned holds expire, so it varies between stages and is not a trend.

Contention without a waiting room is covered by the integration test `aHundredSeatsSellExactlyOnceUnderARush`, and `databaseAloneStillPreventsDoubleHoldsWhenRedisClaimsAreLost` covers it without Redis.

## Run it yourself

```powershell
scripts/load-test.ps1 -Users 100,500        # fits on a 16 GB laptop
scripts/load-test.ps1 -Users 5000           # needs about 8.5 GB of free memory
```

For the heavier stages, start the **Load test** workflow under Actions on GitHub instead. It uses the same script on a GitHub runner and keeps the results as an artifact.
