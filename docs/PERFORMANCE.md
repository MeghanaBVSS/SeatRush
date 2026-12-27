# Performance report

**Question:** when up to 10,000 people want the same 100 seats, is every seat sold exactly once, and does everybody get an answer?

**Result:** yes. All stages from 100 to 10,000 customers passed on 27 December 2026. Up to 5,000 the server answered in milliseconds. At 10,000 it was full, told people to retry and stayed correct.

The numbers come from the committed result files, which `scripts/load-test.ps1` wrote: [100](performance/result-100.json), [500](performance/result-500.json), [1,000](performance/result-1000.json), [2,500](performance/result-2500.json), [5,000](performance/result-5000.json), [10,000](performance/result-10000.json). `node load/charts.mjs` draws the chart from them.

![Results from 100 to 10,000 customers](performance/results.svg)

| Customers | 100 | 500 | 1,000 | 2,500 | 5,000 | **10,000** |
|---|---|---|---|---|---|---|
| Most people in line at once | 44 | 442 | 945 | 2,394 | 4,901 | **9,891** |
| Requests | 1,752 | 9,791 | 13,830 | 22,232 | 35,670 | **111,297** |
| Requests per second, average | 35 | 190 | 290 | 420 | 557 | **1,306** |
| Latency p50 | 6.0 ms | 1.7 ms | 1.4 ms | 1.5 ms | 1.7 ms | **328 ms** |
| Latency p95 | 51.3 ms | 8.2 ms | 5.9 ms | 11.5 ms | 17.8 ms | **3.1 s** |
| Latency p99 | 123 ms | 22.3 ms | 13.0 ms | 69.8 ms | 69.6 ms | **4.2 s** |
| Slowest request | 530 ms | 272 ms | 260 ms | 528 ms | 393 ms | **11.9 s** |
| Hold request p50 / p95 / p99 | 14 / 42 / 102 ms | 8 / 22 / 47 ms | 7 / 15 / 22 ms | 7 / 75 / 235 ms | 9 / 64 / 210 ms | **23 / 1,424 / 2,196 ms** |
| Wait in line p50 / p95 / p99 | 3 / 6 / 17 s | 40 / 42 / 42 s | 36 / 37 / 38 s | 35 / 38 / 38 s | 43 / 47 / 48 s | **62 / 71 / 74 s** |
| **Different seats sold** | 100 | 100 | 100 | 100 | 100 | **100** |
| **Seats sold twice** | 0 | 0 | 0 | 0 | 0 | **0** |
| **Repeated effects** (holds, charges, bookings) | 0 | 0 | 0 | 0 | 0 | **0** |
| **Unexpected errors** | 0 | 0 | 0 | 0 | 0 | **0** |
| Told to retry, server full (503) | 0 | 0 | 0 | 0 | 0 | **45,898** |
| Bookings | 71 | 70 | 75 | 71 | 74 | **72** |
| Told that it is sold out | 13 | 420 | 911 | 2,424 | 4,912 | **9,916** |
| Expected refusals: seat just taken (409) | 243 | 241 | 284 | 209 | 239 | **261** |
| Expected refusals: not admitted (403) | 0 | 7 | 13 | 46 | 97 | **225** |
| Requests sent twice on purpose | 36 | 39 | 48 | 51 | 39 | **63** |
| Declined payments, then paid | 5 | 8 | 8 | 16 | 12 | **10** |
| Holds that expired unpaid | 16 | 10 | 14 | 5 | 14 | **12** |
| Seats from expired holds that were sold later | 20 | 9 | 13 | 6 | 18 | **12** |
| Admitted / most inside at once (limit 40) | 100 / 40 | 145 / 40 | 169 / 40 | 212 / 40 | 277 / 40 | **280 / 40** |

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

## 10,000 customers

The first attempt failed, and it was the most useful run of all.

| Attempt | Change before it | Unexpected errors | Outcome |
|---|---|---|---|
| 1 | None | More than 53,000 | The backend ran out of heap and stopped. Sales ended |
| 2 | The server refuses work above 600 requests in progress | 5,648 | Survived. 18 of 18 checks passed, but too many connections timed out |
| 3 | People far back poll every 15 s instead of 6 s, and clients back off as the website does | 1,069, all in the first ten seconds | 18 of 18 checks passed |
| 4 | nginx keeps up to 1,024 connections open and waits 3 s for a new one | **0** | **Passed** |

Virtual threads make it cheap to accept a request, so an overloaded server accepts all of them. Each one in progress keeps its buffers, its stack and its database session in memory, about 130 KB together in a heap histogram of the failing server. Refusing early is what keeps it alive.

It is a limit and not a comfortable load: 41% of the requests were told to retry, and p95 was 3.1 seconds. At times the load generator took more than half of the four processors. With more than 5,000 people in line I would run a second instance.

## Losing an instance during the sale

1,500 customers, two backend instances, and one of them killed without warning 16 seconds after the start ([result](performance/result-failover-1500.json)):

| | |
|---|---|
| Seats sold, buyers | 100 of 100, 72 |
| Database checks | 18 of 18 passed |
| Unexpected errors | 1 in 18,983 requests |
| Latency p50 / p95 / p99 | 2 ms / 2.7 s / 5.2 s |

The error is a request that was in progress on the killed instance. The slow requests are the ones that waited for the dead address before nginx gave up on it, and the ones that met the surviving instance while it took over. An earlier proxy configuration produced 21 errors in the same test.

## Environment

| | |
|---|---|
| Machine | Cloud container with 4 virtual CPUs (Intel Xeon, 2.3 GHz) and 16 GB of memory, Ubuntu 24.04, Docker 29.10 |
| Load generator | k6 1.4.0 on the same machine |
| Application | One backend instance (limit 1.5 GB), two for the failure test, one nginx, PostgreSQL 17, Redis 7.4, one Kafka broker |
| Event | 100 seats, 600 admissions a minute, 40 people inside |
| Shortened for the test | Hold 15 s instead of 5 min, admission 45 s instead of 10 min, slow bank 3 s instead of 20 s |

Highest use seen during the 10,000-customer stage, sampled by `docker stats` (100% is one CPU):

| Backend | PostgreSQL | Redis | Kafka | nginx |
|---|---|---|---|---|
| 251%, 1190 MB | 34%, 194 MB | 19%, 10 MB | 170%, 419 MB | 92%, 153 MB |

Kafka's peak also appears in the smallest stage. Its health check starts a Java process every ten seconds, which likely explains most of it.

## How to read these numbers

- **This proves correctness under contention, not capacity.** The waiting room deliberately lets only 40 people compete at once, so most requests are cheap polls. That is what keeps p50 near 1 ms up to 5,000 customers.
- The generator shares the machine with the application and there is no real network between them. Expect higher latency on the internet, and more capacity when the server has the processors to itself.
- Customers use access tokens signed by the test with the server's key. Thousands of sign-ins would mostly have measured bcrypt.
- The mock provider answers almost immediately. A real provider adds its own time to every payment, but no lock is held while waiting for it.
- How long the line lasts depends on when abandoned holds expire, so it varies between stages and is not a trend.

Contention without a waiting room is covered by the integration test `aHundredSeatsSellExactlyOnceUnderARush`, and `databaseAloneStillPreventsDoubleHoldsWhenRedisClaimsAreLost` covers it without Redis.

## Run it yourself

```powershell
scripts/load-test.ps1 -Users 100,500        # fits on a 16 GB laptop
scripts/load-test.ps1 -Users 5000           # needs about 8.5 GB of free memory
scripts/load-test.ps1 -Users 10000          # needs about 13.5 GB of free memory
scripts/load-test.ps1 -Users 1500 -Failover # two instances, one is killed
```

For the heavier stages, start the **Load test** workflow under Actions on GitHub instead. It uses the same script on a GitHub runner and keeps the results as an artifact.
