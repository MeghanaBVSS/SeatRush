# Interview questions

**How do you stop two people from buying the same seat?**
The hold locks the seat rows in PostgreSQL in id order and checks that they are free. Below that, a partial unique index allows only one live sale per seat, so even a bug in the code cannot sell it twice. Redis refuses most losers earlier, but correctness does not depend on it.

**Why Redis at all?**
Under a rush, most requests lose. A Lua script answers those in memory, so they never queue for a database lock. Redis also holds the waiting room and the rate limits. When its data is lost, holds and bookings are unaffected.

**Why not optimistic locking?**
It works well when conflicts are rare. Here they are the normal case, and most attempts would fail and try again. A short lock with a fixed order and a timeout is simpler and behaves better.

**What happens if the payment succeeds after the hold ended?**
Settlement locks the reservation first. If it is no longer active, the payment goes to refund-pending in the same transaction and a worker returns the money, trying again until the provider confirms. The new owner of the seat is not touched. A test races the two and expects exactly one outcome.

**What if the webhook never arrives, or arrives twice?**
Never: a reconciler asks the provider about payments that stay pending. Twice: the provider's event id is stored in the transaction that applies it, so the second one finds it and changes nothing.

**Is this exactly-once?**
No. Kafka delivery here is at least once. The consumers make the effect happen once, by saving the message id together with the effect.

**Why an outbox instead of sending to Kafka directly?**
A database commit and a Kafka send cannot be made atomic. If the application stops between them, the event is lost, or announces something that never happened. The outbox makes the event part of the commit and sends it afterwards.

**How is the waiting room fair, and how is it enforced?**
An arrival counter orders the line and a script admits from the front, within a rate and a maximum. The pass is signed and tied to the customer, the event and a session that Redis can revoke. The reservation endpoint checks it, so calling the API directly does not help.

**How do you avoid deadlocks?**
Every path takes locks in the same order: reservation, payment, booking, then seats by ascending id. PostgreSQL can still report a conflict, so the transaction runner repeats those a few times.

**Why a modular monolith?**
Seats, payment and booking have to change together. With services that becomes a saga, with more ways to fail and no benefit at this size. ArchUnit keeps the modules apart, so notifications or analytics could move out later. They already only listen to events.

**What would break first under more load?**
Probably the waiting-room polling on a single Redis and the backend's CPU, since that is most of the traffic. I would let clients far back poll even less, then add backend instances. After that the connection pool matters, because one popular event serialises on the same rows.

**What did the load test find?**
At 5,000 customers it found no error. Other tests did. Integration tests exposed the thread problem below, and browser tests found two more bugs: a reload during a token refresh signed people out, and fast keyboard input could act on the previous seat. All are fixed and covered.

**What was the hardest bug?**
One integration test failed now and then after a pause of about a minute. Limiting the JVM to two carrier threads reproduced it, and a thread dump showed why. The Kafka consumers were running on virtual threads. On Java 21 a consumer that waits for messages pins its carrier, and there is one carrier per core, so three idle consumers left none for HTTP requests on a small machine. The consumers now use platform threads, and a test keeps it that way.

**What would you do differently for production?**
Run the Stripe sandbox tests, add tracing, use a managed Kafka with three brokers, test failover of the database, and repeat the load test from several machines over a real network.
