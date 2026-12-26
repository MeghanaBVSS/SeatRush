-- Reads the database after a run and compares it with what must always be true.
WITH e AS (SELECT :'event'::uuid AS id),
sold AS (SELECT bs.* FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id, e WHERE b.event_id = e.id AND bs.active),
held AS (SELECT r.* FROM reservations r, e WHERE r.event_id = e.id),
paid AS (SELECT p.* FROM payments p JOIN held r ON r.id = p.reservation_id),
checks (n, invariant, expected, actual) AS (VALUES
 (1, 'bookable seats', 100, (SELECT count(*) FROM event_seats s, e WHERE s.event_id = e.id AND s.status <> 'BLOCKED')),
 (2, 'seats sold', 100, (SELECT count(*) FROM sold)),
 (3, 'different seats sold', 100, (SELECT count(DISTINCT event_seat_id) FROM sold)),
 (4, 'seats sold more than once', 0, (SELECT count(*) FROM (SELECT 1 FROM sold GROUP BY event_seat_id HAVING count(*) > 1) x)),
 (5, 'seats marked booked', 100, (SELECT count(*) FROM event_seats s, e WHERE s.event_id = e.id AND s.status = 'BOOKED')),
 (6, 'seats still held', 0, (SELECT count(*) FROM event_seats s, e WHERE s.event_id = e.id AND s.status = 'HELD')),
 (7, 'booked seats whose booking disagrees', 0, (SELECT count(*) FROM event_seats s JOIN e ON s.event_id = e.id
      LEFT JOIN sold x ON x.event_seat_id = s.id AND x.booking_id = s.booking_id WHERE s.status = 'BOOKED' AND x.id IS NULL)),
 (8, 'bookings not in the confirmed state', 0, (SELECT count(*) FROM bookings b, e WHERE b.event_id = e.id AND b.status <> 'CONFIRMED')),
 (9, 'bookings without exactly one successful payment', 0, (SELECT count(*) FROM bookings b, e WHERE b.event_id = e.id
      AND (SELECT count(*) FROM paid p WHERE p.reservation_id = b.reservation_id AND p.status = 'SUCCEEDED') <> 1)),
 (10, 'successful payments without a booking', 0, (SELECT count(*) FROM paid p WHERE p.status = 'SUCCEEDED'
      AND NOT EXISTS (SELECT 1 FROM bookings b WHERE b.reservation_id = p.reservation_id))),
 (11, 'reservations charged twice by the provider', 0, (SELECT count(*) FROM (SELECT 1 FROM mock_provider_charges c JOIN paid p ON p.id = c.payment_id
      WHERE c.status = 'SUCCEEDED' AND c.refund_ref IS NULL GROUP BY p.reservation_id HAVING count(*) > 1) x)),
 (12, 'cents kept by the provider minus cents booked', 0,
      (SELECT coalesce(sum(c.amount_cents), 0) FROM mock_provider_charges c JOIN paid p ON p.id = c.payment_id WHERE c.status = 'SUCCEEDED' AND c.refund_ref IS NULL)
      - (SELECT coalesce(sum(b.total_cents), 0) FROM bookings b, e WHERE b.event_id = e.id AND b.status = 'CONFIRMED')),
 (13, 'bookings whose total differs from their seats', 0, (SELECT count(*) FROM bookings b, e WHERE b.event_id = e.id
      AND b.total_cents <> (SELECT sum(price_cents) FROM booking_seats x WHERE x.booking_id = b.id))),
 (14, 'payments still pending', 0, (SELECT count(*) FROM paid WHERE status = 'PENDING')),
 (15, 'customers with more than one booking', 0, (SELECT count(*) FROM (SELECT 1 FROM bookings b, e WHERE b.event_id = e.id GROUP BY user_id HAVING count(*) > 1) x)),
 (16, 'messages not yet published', 0, (SELECT count(*) FROM outbox_events WHERE published_at IS NULL)),
 (17, 'dead letters', 0, (SELECT count(*) FROM dead_letters)),
 (18, 'customers notified twice about one booking', 0, (SELECT count(*) FROM (SELECT 1 FROM notifications n JOIN bookings b ON n.link LIKE '%' || b.id, e
      WHERE b.event_id = e.id GROUP BY n.link, n.title HAVING count(*) > 1) x)))
SELECT n, invariant, expected, actual, CASE WHEN expected = actual THEN 'PASS' ELSE 'FAIL' END AS result FROM checks ORDER BY n;

-- Not pass or fail, but evidence of what happened during the run.
WITH held AS (SELECT * FROM reservations WHERE event_id = :'event'::uuid)
SELECT (SELECT count(*) FROM held) AS holds, (SELECT count(*) FROM held WHERE status = 'EXPIRED') AS expired,
       (SELECT count(DISTINCT rs.event_seat_id) FROM reservation_seats rs JOIN held r ON r.id = rs.reservation_id AND r.status = 'EXPIRED'
          JOIN booking_seats b ON b.event_seat_id = rs.event_seat_id AND b.active) AS expired_seats_sold_later,
       (SELECT count(*) FROM bookings WHERE event_id = :'event'::uuid) AS bookings,
       (SELECT count(*) FROM payments p JOIN held r ON r.id = p.reservation_id WHERE p.status = 'FAILED') AS declined_payments,
       (SELECT count(*) FROM payments p JOIN held r ON r.id = p.reservation_id WHERE p.status IN ('REFUND_PENDING', 'REFUNDED')) AS refunded_late_payments;
