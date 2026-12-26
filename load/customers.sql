-- Accounts only. Reservations, payments and bookings can be created through the API alone.
INSERT INTO users (id, email, password_hash, full_name, role, created_at)
SELECT md5(:'run' || '-' || n)::uuid, 'load-' || :'run' || '-' || n || '@example.invalid', '!', 'Load Customer ' || n, 'CUSTOMER', now()
FROM generate_series(1, :'users'::int + 2) n;
