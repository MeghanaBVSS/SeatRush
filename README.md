# SeatRush

[![CI](https://github.com/MeghanaBVSS/SeatRush/actions/workflows/ci.yml/badge.svg)](https://github.com/MeghanaBVSS/SeatRush/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/MeghanaBVSS/SeatRush)](https://github.com/MeghanaBVSS/SeatRush/releases)
[![Licence: MIT](https://img.shields.io/badge/licence-MIT-5b2bff)](LICENSE)

SeatRush sells reserved seats for live events when far more people want them than there are seats.
It keeps every seat to exactly one buyer, holds seats for five minutes while people pay, lets crowds in through a fair waiting room, and checks tickets at the door.

**Measured:** 10,000 customers tried to buy 100 seats through the public API of one server. Exactly 100 seats were sold to 72 buyers, with no seat sold twice, no repeated charge and no unexpected error in 111,297 requests. The server was full for part of the run and told people to retry, which is 41% of those requests. [Full report](docs/PERFORMANCE.md)

![Choosing seats on the live map](docs/screenshots/desktop-seats.jpg)

| Home | Waiting room |
|---|---|
| ![Home page](docs/screenshots/desktop-home.jpg) | ![Waiting room](docs/screenshots/desktop-waiting-room.jpg) |
| **Ticket** | **Administration** |
| ![Digital ticket with QR code](docs/screenshots/desktop-ticket.jpg) | ![Administrator overview](docs/screenshots/desktop-admin.jpg) |
| **Venue builder** | **Reliability** |
| ![Venue builder](docs/screenshots/desktop-admin-venue-builder.jpg) | ![Circuit breakers, outbox and dead letters](docs/screenshots/desktop-admin-reliability.jpg) |

<details><summary>On a phone</summary>

| Seats | Checkout | After scanning the QR |
|---|---|---|
| ![Seat map on a phone](docs/screenshots/mobile-seats.jpg) | ![Checkout on a phone](docs/screenshots/mobile-checkout.jpg) | ![The page that the QR code opens](docs/screenshots/mobile-qr-page.jpg) |

</details>

### The Engineering Lab

Administrators can start a real on-sale from the browser, with up to 2,000 people, 500 seats, failing payments, a Redis outage and a Kafka outage. The page streams what the server measures and then checks the database.

![An experiment with a Redis and a Kafka outage](docs/screenshots/desktop-admin-lab.jpg)

### Load test

![Results from 100 to 10,000 customers](docs/performance/results.svg)

## What it does

- **Seats.** An interactive SVG map for theatres, arenas, courts, cinemas and clubs, with zoom, pan, touch and full keyboard use. Changes made by other customers appear live. A finder suggests the best seats together, or the best within a budget, without leaving single seats behind.
- **Holds.** Several seats are held together or not at all, for five minutes by the server's clock. Expired holds go back on sale by themselves.
- **Payments.** A payment port with a deterministic mock provider and a Stripe test-mode adapter. Webhooks are verified, repeats have no second effect, and a payment that arrives too late is refunded.
- **Waiting room.** Arrival order, live position and estimate, signed admission passes, and limits on both the admission rate and the number of people inside. It is enforced by the API, not by the page.
- **Tickets.** Signed QR codes that open a ticket page on any phone, PDF download, and transfer to a friend, which voids the old code.
- **At the door.** Venue staff scan with a phone camera. Every ticket is admitted once, even with twenty scanners at the same moment.
- **Accounts.** Bookings, favourites, cancellation with refund, notifications and profile. Search tolerates typing mistakes.
- **Organizers.** A venue builder, price zones painted on the map, flash sales, occupancy heatmap, sales analytics, revenue and an audit history.
- **Operations.** Circuit breakers, dead-letter replay, several instances, early refusal when full, and Prometheus, Grafana and Jaeger.

## Quick start

You need [Docker Desktop](https://www.docker.com/products/docker-desktop/) and about 3 GB of free memory. In PowerShell:

```powershell
git clone https://github.com/MeghanaBVSS/SeatRush.git
cd SeatRush
powershell -ExecutionPolicy Bypass -File scripts/start.ps1
powershell -ExecutionPolicy Bypass -File scripts/demo.ps1
```

**To scan a ticket with your phone,** start with `-Phone`, open the address it prints on the computer too, and buy a ticket there. A QR code that says `localhost` would point the phone at itself.

`start.ps1` creates `.env` with random secrets, builds the images one after the other and waits until everything is healthy at <http://localhost:18080>. `demo.ps1` prints the demo accounts and opens the site. The passwords are generated on your machine, so none are published here.

| Script | Purpose |
|---|---|
| `scripts/start.ps1 -Light` | Starts without Kafka, for machines that are short of memory |
| `scripts/start.ps1 -Phone` | Also reachable from phones on the same Wi-Fi, so that scanning a ticket works |
| `scripts/start.ps1 -Observe` | Adds Grafana, Prometheus and Jaeger, about 0.7 GB more |
| `scripts/start.ps1 -Scale` | Runs two backend instances, about 0.6 GB more |
| `scripts/status.ps1` | Health, memory use and address |
| `scripts/test.ps1` | Unit tests; add `-Integration` or `-Browser` for the heavier ones |
| `scripts/load-test.ps1 -Users 100,500` | Sells 100 seats to a crowd, in a separate copy with its own database. `-Failover` kills one of two instances on the way |
| `scripts/stop.ps1` | Stops everything and keeps the data; `-DeleteData` also removes it |

<details><summary>Linux and macOS</summary>

```bash
./scripts/setup.sh
docker compose up -d --build --wait
grep DEMO_ .env   # passwords for admin@seatrush.demo and alex@seatrush.demo
```

The PowerShell scripts also work with `pwsh`.
</details>

<details><summary>Without Docker</summary>

On Ubuntu 24.04, or on Windows with Ubuntu in WSL (`wsl --install -d Ubuntu-24.04` in PowerShell). Clone it inside Linux, not under `/mnt/c`.

```bash
sudo apt update && sudo apt install -y git curl openssl openjdk-21-jdk-headless postgresql redis-server
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash - && sudo apt install -y nodejs
git clone https://github.com/MeghanaBVSS/SeatRush.git ~/SeatRush && cd ~/SeatRush
./scripts/run-without-docker.sh
```

The script starts its own PostgreSQL and Redis on ports 15432 and 16379, runs without Kafka, prints the address and the demo accounts, and stops everything with Ctrl+C.
</details>

## How it is built

Java 21, Spring Boot 4, PostgreSQL 17, Redis 7, Kafka 3.9, React 19, TypeScript, Tailwind CSS 4, Resilience4j, Micrometer, OpenTelemetry, k6, Testcontainers, Toxiproxy, Docker, GitHub Actions and Terraform.

```mermaid
flowchart LR
  B[Browser] -->|HTTPS, WebSocket| N[nginx]
  N --> A[Spring Boot modular monolith, one or more instances]
  A -->|source of truth| P[(PostgreSQL)]
  A -->|claims, waiting room, limits| R[(Redis)]
  P -. outbox .-> A
  A -->|events| K[[Kafka]]
  K -->|notifications, audit| A
  A <-->|payments, signed webhooks| S[Mock provider or Stripe test mode]
  A -.->|metrics, traces| O[Prometheus, Grafana, Jaeger]
```

PostgreSQL decides who owns a seat, through row locks and a partial unique index. Redis only turns most losers away early, and losing its seat claims cannot cause a double sale. [Architecture and consistency](docs/ARCHITECTURE.md) explains this with sequence and entity diagrams, and [Failure and recovery](docs/RELIABILITY.md) shows what happens when each part breaks.

## Tests

| Suite | Tests | What it runs against |
|---|---|---|
| Backend unit and architecture | 31 | JVM only |
| Backend integration, with network faults | 81 | Real PostgreSQL, Redis, Kafka, Toxiproxy and stripe-mock in containers |
| Frontend unit | 21 | jsdom |
| Browser, desktop and mobile | 51 | The complete Docker stack, with accessibility checks |

[TEST_RESULTS.md](TEST_RESULTS.md) has the details.

## Documentation

- [Architecture, data model and consistency](docs/ARCHITECTURE.md)
- [API](docs/API.md), and Swagger UI at `/api/docs` while the app runs
- [Performance report](docs/PERFORMANCE.md)
- [Failure and recovery](docs/RELIABILITY.md), with monitoring
- [Security review](docs/SECURITY.md)
- [Architectural decisions](docs/DECISIONS.md)
- [Deployment, AWS costs and teardown](DEPLOYMENT.md)
- [Five-minute demo script](docs/DEMO.md)
- [The project explained](PROJECT_EXPLANATION.md) and [interview questions](docs/INTERVIEW.md)
- [Project status](PROJECT_STATUS.md)

## Limits you should know about

- Payments run on the mock provider unless you add Stripe test keys. The Stripe adapter is tested against `stripe-mock`, not against Stripe's own sandbox.
- The AWS configuration passes `terraform validate` but has never been applied.
- The door scanner needs a connection, and browsers only open the camera over HTTPS or on `localhost`. Over plain Wi-Fi it reads a photo of the code instead.
- The load test ran on one machine, with the load generator beside the application. It proves correctness under contention, not internet-scale capacity.
- Events, venues and artists are fictional. Photographs are under CC BY 2.0 and [credited](frontend/public/images/CREDITS.md).

## Licence

[MIT](LICENSE) for the code. The photographs keep their own licences.
