CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- ---------- tickets ----------
-- A ticket is a row of booking_seats. The holder is the buyer until a transfer is accepted.
ALTER TABLE booking_seats
    ADD COLUMN holder_id     uuid REFERENCES users (id),
    ADD COLUMN code_version  int NOT NULL DEFAULT 1,
    ADD COLUMN checked_in_at timestamptz,
    ADD COLUMN checked_in_by uuid REFERENCES users (id),
    ADD COLUMN check_in_key  uuid; -- lets a scanner repeat a request whose answer was lost
CREATE INDEX booking_seats_holder_ix ON booking_seats (holder_id) WHERE holder_id IS NOT NULL;

CREATE TABLE ticket_transfers (
    id              uuid PRIMARY KEY,
    booking_seat_id uuid        NOT NULL REFERENCES booking_seats (id),
    from_user_id    uuid        NOT NULL REFERENCES users (id),
    to_email        text        NOT NULL CHECK (to_email = lower(to_email)),
    token_hash      text        NOT NULL UNIQUE,
    status          text        NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'CANCELLED')),
    created_at      timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    closed_at       timestamptz
);
CREATE UNIQUE INDEX ticket_transfers_one_open_uq ON ticket_transfers (booking_seat_id) WHERE status = 'PENDING';

-- Who may scan at which venue. Read on every scan, so removing a row takes effect at once.
CREATE TABLE venue_staff (
    venue_id   uuid        NOT NULL REFERENCES venues (id),
    user_id    uuid        NOT NULL REFERENCES users (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (venue_id, user_id)
);
CREATE INDEX venue_staff_user_ix ON venue_staff (user_id);

CREATE TABLE ticket_scans (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        uuid        NOT NULL REFERENCES events (id),
    booking_seat_id uuid REFERENCES booking_seats (id),
    staff_id        uuid        NOT NULL REFERENCES users (id),
    result          text        NOT NULL,
    scanned_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ticket_scans_event_ix ON ticket_scans (event_id, scanned_at DESC);

-- ---------- favourites and search ----------
CREATE TABLE favourites (
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    event_id   uuid        NOT NULL REFERENCES events (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, event_id)
);
CREATE INDEX events_title_trgm_ix ON events USING gin (title gin_trgm_ops);

-- ---------- flash sales ----------
CREATE TABLE flash_sales (
    id          uuid PRIMARY KEY,
    event_id    uuid        NOT NULL REFERENCES events (id),
    tier_id     uuid        NOT NULL REFERENCES price_tiers (id),
    percent_off int         NOT NULL CHECK (percent_off BETWEEN 5 AND 80),
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at),
    -- One discount at a time per tier, whatever the application does.
    EXCLUDE USING gist (tier_id WITH =, tstzrange(starts_at, ends_at) WITH &&)
);
CREATE INDEX flash_sales_event_ix ON flash_sales (event_id);

-- The one place that decides what a seat costs right now.
CREATE FUNCTION tier_price(tier uuid, base int) RETURNS int LANGUAGE sql STABLE AS $$
    SELECT greatest(50, base - coalesce((
        SELECT base * f.percent_off / 100 FROM flash_sales f
        WHERE f.tier_id = tier AND f.starts_at <= now() AND f.ends_at > now()), 0))
$$;

-- ---------- lab and dead letters ----------
ALTER TABLE events ADD COLUMN lab boolean NOT NULL DEFAULT false;
ALTER TABLE dead_letters
    ADD COLUMN consumer    text,
    ADD COLUMN resolved_at timestamptz,
    ADD COLUMN resolution  text CHECK (resolution IN ('REPLAYED', 'DISCARDED'));
