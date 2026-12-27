# Failure and recovery

What happens when a part fails, and the test that shows it. All faults are real: connections are cut or slowed by [Toxiproxy](https://github.com/Shopify/toxiproxy), containers are paused, and instances are killed.

| Failure | What customers notice | What happens to the data | Shown by |
|---|---|---|---|
| Redis gone | Sales continue. The waiting room is closed | Double sales still impossible. Claims are rebuilt from PostgreSQL | `ChaosIT.salesContinueWithoutRedisAndNobodyGetsTheSameSeat` |
| Redis slow (3 s per answer) | A few slow requests, then normal speed | Unchanged | `ChaosIT.aSlowRedisIsCutOffInsteadOfSlowingEveryRequest` |
| Kafka frozen | Nothing. Notifications arrive late | Events wait in the outbox and are delivered once | `ChaosIT.aFrozenBrokerDelaysMessagesButNotSales` |
| PostgreSQL gone | "Very busy, please retry" (503) | No half booking and no lost seat. The same payment succeeds afterwards | `ChaosIT.aDatabaseOutageRefusesSalesAndLeavesNoHalfBooking` |
| A message that always fails | Nothing | Goes to the dead letters, where an administrator can replay or discard it | `MessagingIT` |
| Payment provider slow or down | The payment can be started again. The hold stays | The breaker opens. A reconciler settles what is still pending | `StripePaymentProviderTest`, `PaymentIT` |
| Webhook twice, forged, late or lost | Nothing, or a refund when it was too late | One effect | `PaymentIT` |
| Instance stopped in the middle of a payment | The other instance finishes it | One booking | `ClusterIT` |
| One of two instances killed during a sale | A few errors, then normal | 18 of 18 checks pass | [Load test](PERFORMANCE.md#losing-an-instance-during-the-sale) |
| Far too many people | Some are told to retry | 18 of 18 checks pass | [Load test](PERFORMANCE.md#10000-customers) |

## In the running application

**Administration → Reliability** shows the breakers, the outbox and the dead letters, with replay and discard.
**Administration → Engineering Lab** repeats some of these failures on demand and measures the recovery. The failures are switched on only in the instance that runs the experiment, so a second instance keeps delivering messages.

## Watching it

`scripts/start.ps1 -Observe` adds about 0.7 GB:

| | Address | Shows |
|---|---|---|
| Grafana | <http://localhost:13000> | Two dashboards: the on-sale (holds, payments, line, refused requests) and the platform (JVM, HTTP, PostgreSQL, Redis, Kafka) |
| Prometheus | <http://localhost:19090> | Metrics of every instance, and seven alerts |
| Jaeger | <http://localhost:16686> | Traces of requests, Redis calls and background jobs. SQL statements and Kafka messages are not traced |

Everything listens on this computer only. Grafana is read-only and has no login.

Two instances during the browser tests and an experiment with 1,000 people in the waiting room:

![The on-sale dashboard](screenshots/grafana-on-sale.jpg)

![The platform dashboard](screenshots/grafana-platform.jpg)
