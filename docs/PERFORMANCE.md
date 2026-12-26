# Performance report

**Question:** when 5,000 people want the same 100 seats, is every seat sold exactly once, and does everybody get an answer?

**Result:** yes. All stages from 100 to 5,000 customers passed on 26 December 2026. The numbers below come from the committed result files, which `scripts/load-test.ps1` wrote: [100](performance/result-100.json), [500](performance/result-500.json), [1,000](performance/result-1000.json), [2,500](performance/result-2500.json), [5,000](performance/result-5000.json).

| Customers | 100 | 500 | 1,000 | 2,500 | **5,000** |
|---|---|---|---|---|---|
| Most people in line at once | 46 | 445 | 945 | 2,409 | **4,900** |
| Requests | 1,795 | 9,847 | 23,078 | 33,288 | **70,005** |
| Requests per second, average | 38 | 216 | 377 | 604 | **1,002** |
| Latency p50 | 1.9 ms | 1.3 ms | 1.2 ms | 1.2 ms | **1.2 ms** |
| Latency p95 | 11.3 ms | 4.1 ms | 3.1 ms | 3.3 ms | **3.5 ms** |
| Latency p99 | 34.2 ms | 9.9 ms | 7.9 ms | 8.1 ms | **7.4 ms** |
| Slowest request | 248 ms | 247 ms | 261 ms | 245 ms | **245 ms** |
| Hold request p50 / p95 / p99 | 5 / 10 / 99 ms | 5 / 10 / 16 ms | 5 / 10 / 16 ms | 5 / 10 / 26 ms | **4 / 11 / 14 ms** |
| Wait in line p50 / p95 / p99 | 3 / 6 / 6 s | 35 / 37 / 37 s | 51 / 53 / 53 s | 39 / 43 / 43 s | **55 / 58 / 58 s** |
| **Different seats sold** | 100 | 100 | 100 | 100 | **100** |
| **Seats sold twice** | 0 | 0 | 0 | 0 | **0** |
| **Repeated effects** (holds, charges, bookings) | 0 | 0 | 0 | 0 | **0** |
| **Unexpected errors** | 0 | 0 | 0 | 0 | **0** |
| Bookings | 73 | 78 | 71 | 66 | **70** |
| Told that it is sold out | 17 | 416 | 913 | 2,420 | **4,915** |
| Expected refusals: seat just taken (409) | 232 | 201 | 219 | 265 | **330** |
| Expected refusals: not admitted (403) | 3 | 12 | 21 | 38 | **107** |
| Requests sent twice on purpose | 51 | 57 | 54 | 60 | **60** |
| Declined payments, then paid | 8 | 8 | 7 | 10 | **10** |
| Holds that expired unpaid | 10 | 6 | 16 | 14 | **15** |
| Seats from expired holds that were sold later | 11 | 7 | 18 | 17 | **12** |
| Admitted / most inside at once (limit 40) | 100 / 40 | 141 / 40 | 164 / 40 | 170 / 40 | **214 / 40** |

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
| Machine | Cloud container with 4 virtual CPUs (Intel Xeon, 2.3 GHz) and 16 GB of memory, Ubuntu 24.04, Docker 29.1 |
| Load generator | k6 1.4.0 on the same machine |
| Application | One backend instance (limit 1.5 GB), one nginx, PostgreSQL 17, Redis 7.4, one Kafka broker |
| Event | 100 seats, 600 admissions a minute, 40 people inside |
| Shortened for the test | Hold 15 s instead of 5 min, admission 45 s instead of 10 min, slow bank 3 s instead of 20 s |

Highest use seen during the 5,000-customer stage, sampled by `docker stats` (100% is one CPU):

| Backend | PostgreSQL | Redis | Kafka | nginx |
|---|---|---|---|---|
| 91%, 490 MB | 24%, 142 MB | 18%, 8 MB | 172%, 463 MB | 22%, 29 MB |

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
