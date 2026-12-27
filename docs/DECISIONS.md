# Architectural decisions

Each entry says what was chosen, why, and what it costs.

## 1. PostgreSQL decides who owns a seat
Row locks in id order, a partial unique index and database triggers. Redis claims only turn most losers away early. **Cost:** every sale needs a database transaction, so one popular event is limited by its own rows.

## 2. A modular monolith, run as several instances
Seats, payment and booking change in one transaction. ArchUnit keeps the modules apart. Instances share nothing in memory that matters: seat changes travel through Redis pub/sub, background jobs use `SKIP LOCKED` or leases, and any instance can finish what another started. **Cost:** everything scales together.

## 3. An outbox, at-least-once delivery and idempotent consumers
The event is saved with the change it describes. Consumers save the message id with their effect. **Cost:** messages can be late, and every consumer has to be written for repetition.

## 4. Circuit breakers around Redis, Kafka and the payment provider
A slow dependency is worse than a dead one, because every request pays for the timeout. After repeated failures the breaker answers at once and tries again later. Redis falls back to PostgreSQL, Kafka to the outbox, and a payment can be started again. **Cost:** while the breaker is open, rate limits count per instance and the waiting room is closed.

## 5. Refuse early when full
An instance works on at most 600 requests at once and answers the rest with 503 and `Retry-After`. Buyers get twice the room that browsers get. Virtual threads never run out, so without a limit an overloaded server fills its heap and dies. That is what happened with 10,000 customers. **Cost:** at the peak people are told to wait, and clients have to back off.

## 6. Venue staff are rows, not a role in a token
Every scan looks up `venue_staff`. Removing somebody works at once instead of when their token expires. **Cost:** one more query per scan.

## 7. A transfer replaces the ticket code
The QR carries a signature over the ticket and its version. A transfer raises the version, so the old picture stops working. Admission is one conditional update, so two scanners cannot both admit it. **Cost:** the door needs a connection. There is no offline mode.

## 8. Prices are computed by the database
`tier_price()` applies a running flash sale. A hold stores what it was quoted, so a sale that ends during checkout changes nothing. An exclusion constraint prevents two sales on one zone at a time.

## 9. The Engineering Lab uses the real API
It creates a hidden event and temporary accounts, sends real HTTP requests and counts what comes back. Nothing is simulated or estimated, and everything is removed afterwards. It is off unless `LAB_ENABLED=true`, needs an administrator, allows one run at a time with at most 2,000 people, 500 seats and two minutes, and refuses to start with a real payment provider. **Cost:** the crowd uses the same processor as the server it measures.

## 10. Short caches load outside of any monitor
On Java 21 a virtual thread that waits for the database inside `synchronized` or `ConcurrentHashMap.compute` keeps its carrier thread. With one carrier per core, a few of them freeze the server. `ShortCache` uses a lock that lets go of the carrier.
