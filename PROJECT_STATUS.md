# Project status

**Version 2.0.0.** Everything in the README works and is tested, within the limits below. [UPGRADE_STATUS.md](UPGRADE_STATUS.md) records the work since 1.0.

## Done

- Everything a customer needs: discovery with suggestions and favourites, live seat map, holds, waiting room, payment, tickets, transfer and cancellation
- Door scanning, organizer portal with venue builder, price zones, flash sales and insight, and administration
- Several instances, circuit breakers, dead-letter replay, early refusal when full, the Engineering Lab
- Prometheus, Grafana and Jaeger with prepared dashboards and alerts
- Unit, integration, network-fault, browser, accessibility and load tests ([results](TEST_RESULTS.md))
- Code, image, dependency, infrastructure and secret scans in CI ([security review](docs/SECURITY.md))
- Docker images, low-memory and phone options, PowerShell scripts, and a way to run without Docker
- Terraform configuration for AWS, validated and never applied

The reasons behind the design are in [Architectural decisions](docs/DECISIONS.md).

## Limits

- **Stripe** is tested against `stripe-mock` only. Verifying it needs `sk_test_`, `pk_test_` and `whsec_` keys.
- **AWS** has not been deployed, so the cost figures are estimates.
- **Load** was generated on the same host as the application. The largest test used one backend instance and told 41% of requests to retry.
- **Windows:** the PowerShell scripts were run with PowerShell 7 on Linux, not on Windows itself.
- **Email** is not sent. Notifications appear inside the app, a transfer link has to be passed on by its sender, and there is no password reset or address verification.
- **Door scanning** needs a connection. Browsers open the camera only over HTTPS or on `localhost`; otherwise the page reads a photo.
- **Currency** is US dollars, and the interface is in English.
- **The waiting room** depends on Redis. If Redis loses its data, people have to join again.

## Possible next steps

Stripe sandbox tests, email with password reset, offline door scanning, and a load test across several machines.
