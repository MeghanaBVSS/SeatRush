# SeatRush explained

## The problem

A popular show has 100 seats and 10,000 people who want them at the same moment. Three things tend to go wrong: a seat is sold twice, somebody pays and gets nothing, or the site collapses. SeatRush is built around preventing these three.

## The idea

- **One place decides.** PostgreSQL owns the truth about every seat. Everything else is there to make that faster or friendlier.
- **Every step can be repeated.** Networks lose answers. Holding, paying and handling messages can all happen twice without a second effect.
- **Money and seats move together.** A payment and its booking are saved in one transaction. If they cannot be, the money goes back.
- **The crowd waits outside.** The waiting room lets in as many people as the seats and the servers can serve.

## One purchase, step by step

1. Maya joins the waiting room and gets place 312. The page asks for news every few seconds, which also tells the server that she is still there.
2. At the front she receives a signed pass. Without it the API refuses to hold seats.
3. She picks two seats. Redis checks within a millisecond that nobody has claimed them. PostgreSQL locks both rows, confirms it and saves the hold.
4. Everybody else on the map sees the seats change.
5. She pays. The provider confirms with a signed message. In one transaction the payment succeeds, the booking is created, the seats are sold and an event is saved.
6. The event travels through Kafka and becomes a notification and an entry in the audit history.
7. At the door her QR code is scanned and admitted once. Had she sent the ticket to a friend, her own code would have stopped working.
8. Had she closed the tab before paying, the seats would have returned to sale after five minutes.

## Where to look in the code

| Topic | File |
|---|---|
| Holding seats | [`ReservationService`](backend/src/main/java/com/seatrush/reservations/ReservationService.java) |
| Settling a payment | [`SettlementService`](backend/src/main/java/com/seatrush/payments/SettlementService.java) |
| Waiting room scripts | [`WaitingRoomScripts`](backend/src/main/java/com/seatrush/waitingroom/WaitingRoomScripts.java) |
| Refusing work when full | [`OverloadFilter`](backend/src/main/java/com/seatrush/common/OverloadFilter.java) |
| Circuit breakers | [`Breakers`](backend/src/main/java/com/seatrush/common/Breakers.java) |
| Tickets at the door | [`GateService`](backend/src/main/java/com/seatrush/tickets/GateService.java) |
| Best seats together | [`SeatFinder`](backend/src/main/java/com/seatrush/inventory/SeatFinder.java) |
| Engineering Lab | [`LabService`](backend/src/main/java/com/seatrush/lab/LabService.java) |
| Outbox | [`OutboxRelay`](backend/src/main/java/com/seatrush/messaging/OutboxRelay.java) |
| Rules in the database | [`V1__schema.sql`](backend/src/main/resources/db/migration/V1__schema.sql) |
| Seat map | [`seat-map.tsx`](frontend/src/components/seat-map.tsx) |
| Load test | [`onsale.js`](load/onsale.js), [`verify.sql`](load/verify.sql) |

## For a résumé

> **SeatRush, high-concurrency ticket booking platform** (Java 21, Spring Boot, PostgreSQL, Redis, Kafka, React, TypeScript)
> - Built a reserved-seating platform that sold exactly 100 of 100 seats to 10,000 simulated customers on a single 4-CPU host, with no duplicate sale or charge and no unexpected error in 111,297 requests.
> - Found by load testing that one instance ran out of memory at that size, and fixed it with early refusal, adaptive polling and client backoff.
> - Guaranteed single ownership of seats with ordered row locks, partial unique indexes and idempotent APIs. Redis claims reduce contention and are not needed for correctness.
> - Designed payment settlement with signed webhooks, reconciliation and automatic refunds, and event delivery with a transactional outbox, Kafka and idempotent consumers.
> - Covered it with 184 automated tests, including real PostgreSQL, Redis and Kafka containers and accessibility checks on desktop and mobile, running in GitHub Actions.

Say "simulated" and "single host" when you talk about these numbers. They are strong because they can be checked.
