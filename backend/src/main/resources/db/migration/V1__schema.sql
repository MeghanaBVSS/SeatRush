-- SeatRush schema. PostgreSQL is the source of truth for every booking decision:
-- the constraints and triggers below hold even if application code or Redis misbehaves.

-- ---------- identity ----------
CREATE TABLE users (
    id            uuid PRIMARY KEY,
    email         text        NOT NULL,
    password_hash text        NOT NULL,
    full_name     text        NOT NULL,
    role          text        NOT NULL CHECK (role IN ('CUSTOMER', 'ADMIN')),
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT users_email_lowercase CHECK (email = lower(email))
);
CREATE UNIQUE INDEX users_email_uq ON users (email);

CREATE TABLE refresh_tokens (
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_id  uuid        NOT NULL,
    token_hash text        NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX refresh_tokens_family_ix ON refresh_tokens (family_id);
CREATE INDEX refresh_tokens_user_ix ON refresh_tokens (user_id);

-- ---------- catalogue ----------
CREATE TABLE venues (
    id          uuid PRIMARY KEY,
    name        text NOT NULL,
    city        text NOT NULL,
    address     text NOT NULL,
    time_zone   text NOT NULL,
    layout      text NOT NULL,
    view_width  int  NOT NULL,
    view_height int  NOT NULL,
    stage_path  text NOT NULL,
    stage_label text NOT NULL,
    stage_x     int  NOT NULL,
    stage_y     int  NOT NULL
);

CREATE TABLE venue_sections (
    id         uuid PRIMARY KEY,
    venue_id   uuid NOT NULL REFERENCES venues (id),
    code       text NOT NULL,
    name       text NOT NULL,
    price_rank int  NOT NULL,
    outline    text NOT NULL,
    label_x    int  NOT NULL,
    label_y    int  NOT NULL,
    sort_order int  NOT NULL,
    UNIQUE (venue_id, code)
);

CREATE TABLE venue_seats (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    section_id  uuid         NOT NULL REFERENCES venue_sections (id),
    row_label   text         NOT NULL,
    seat_number int          NOT NULL,
    x           numeric(7,1) NOT NULL,
    y           numeric(7,1) NOT NULL,
    accessible  boolean      NOT NULL DEFAULT false,
    UNIQUE (section_id, row_label, seat_number)
);

CREATE TABLE events (
    id                       uuid PRIMARY KEY,
    slug                     text        NOT NULL UNIQUE,
    title                    text        NOT NULL,
    tagline                  text        NOT NULL,
    description              text        NOT NULL,
    category                 text        NOT NULL CHECK (category IN ('CONCERT', 'MOVIE', 'SPORT', 'LIVE')),
    venue_id                 uuid        NOT NULL REFERENCES venues (id),
    starts_at                timestamptz NOT NULL,
    doors_at                 timestamptz NOT NULL,
    duration_minutes         int         NOT NULL CHECK (duration_minutes > 0),
    age_limit                text        NOT NULL DEFAULT 'All ages',
    image_key                text        NOT NULL,
    status                   text        NOT NULL CHECK (status IN ('DRAFT', 'ON_SALE', 'PAUSED', 'CANCELLED')),
    featured                 boolean     NOT NULL DEFAULT false,
    waiting_room             boolean     NOT NULL DEFAULT false,
    admission_rate_per_min   int         NOT NULL DEFAULT 600 CHECK (admission_rate_per_min > 0),
    max_active_sessions      int         NOT NULL DEFAULT 200 CHECK (max_active_sessions > 0),
    max_seats_per_order      int         NOT NULL DEFAULT 6 CHECK (max_seats_per_order BETWEEN 1 AND 10),
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now(),
    version                  bigint      NOT NULL DEFAULT 0
);
CREATE INDEX events_browse_ix ON events (status, starts_at);

CREATE TABLE price_tiers (
    id          uuid PRIMARY KEY,
    event_id    uuid NOT NULL REFERENCES events (id),
    name        text NOT NULL,
    price_rank  int  NOT NULL,
    price_cents int  NOT NULL CHECK (price_cents BETWEEN 50 AND 5000000),
    UNIQUE (event_id, price_rank)
);

-- ---------- reservations ----------
CREATE TABLE reservations (
    id              uuid PRIMARY KEY,
    event_id        uuid        NOT NULL REFERENCES events (id),
    user_id         uuid        NOT NULL REFERENCES users (id),
    status          text        NOT NULL CHECK (status IN ('ACTIVE', 'CONFIRMED', 'EXPIRED', 'CANCELLED')),
    total_cents     int         NOT NULL CHECK (total_cents > 0),
    idempotency_key text        NOT NULL,
    created_at      timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    closed_at       timestamptz,
    CHECK (expires_at > created_at),
    UNIQUE (user_id, idempotency_key)
);
-- A customer can hold seats for an event only once at a time.
CREATE UNIQUE INDEX reservations_one_active_uq ON reservations (user_id, event_id) WHERE status = 'ACTIVE';
CREATE INDEX reservations_expiry_ix ON reservations (expires_at) WHERE status = 'ACTIVE';

-- ---------- bookings ----------
CREATE TABLE bookings (
    id             uuid PRIMARY KEY,
    reference      text        NOT NULL UNIQUE,
    reservation_id uuid        NOT NULL UNIQUE REFERENCES reservations (id),
    user_id        uuid        NOT NULL REFERENCES users (id),
    event_id       uuid        NOT NULL REFERENCES events (id),
    status         text        NOT NULL CHECK (status IN ('CONFIRMED', 'CANCELLED', 'REFUNDED')),
    total_cents    int         NOT NULL CHECK (total_cents > 0),
    created_at     timestamptz NOT NULL,
    cancelled_at   timestamptz,
    CHECK ((status = 'CONFIRMED') = (cancelled_at IS NULL))
);
CREATE INDEX bookings_user_ix ON bookings (user_id, created_at DESC);
CREATE INDEX bookings_event_ix ON bookings (event_id, status);
CREATE INDEX bookings_created_ix ON bookings (created_at);

-- ---------- per-event inventory ----------
CREATE TABLE event_seats (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       uuid   NOT NULL REFERENCES events (id),
    venue_seat_id  bigint NOT NULL REFERENCES venue_seats (id),
    tier_id        uuid   NOT NULL REFERENCES price_tiers (id),
    status         text   NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'HELD', 'BOOKED', 'BLOCKED')),
    reservation_id uuid REFERENCES reservations (id),
    booking_id     uuid REFERENCES bookings (id),
    UNIQUE (event_id, venue_seat_id),
    CONSTRAINT event_seats_owner_ck CHECK (
        (status IN ('AVAILABLE', 'BLOCKED') AND reservation_id IS NULL AND booking_id IS NULL)
        OR (status = 'HELD' AND reservation_id IS NOT NULL AND booking_id IS NULL)
        OR (status = 'BOOKED' AND booking_id IS NOT NULL))
);
CREATE INDEX event_seats_event_status_ix ON event_seats (event_id, status);
CREATE INDEX event_seats_reservation_ix ON event_seats (reservation_id) WHERE reservation_id IS NOT NULL;

CREATE TABLE reservation_seats (
    reservation_id uuid   NOT NULL REFERENCES reservations (id),
    event_seat_id  bigint NOT NULL REFERENCES event_seats (id),
    price_cents    int    NOT NULL CHECK (price_cents > 0),
    PRIMARY KEY (reservation_id, event_seat_id)
);

CREATE TABLE booking_seats (
    id            uuid PRIMARY KEY,
    booking_id    uuid    NOT NULL REFERENCES bookings (id),
    event_seat_id bigint  NOT NULL REFERENCES event_seats (id),
    price_cents   int     NOT NULL CHECK (price_cents > 0),
    active        boolean NOT NULL DEFAULT true
);
CREATE INDEX booking_seats_booking_ix ON booking_seats (booking_id);
-- The final guarantee against overselling: one live sale per seat, enforced by the database.
CREATE UNIQUE INDEX booking_seats_one_live_sale_uq ON booking_seats (event_seat_id) WHERE active;

-- ---------- payments ----------
CREATE TABLE payments (
    id              uuid PRIMARY KEY,
    reservation_id  uuid        NOT NULL REFERENCES reservations (id),
    user_id         uuid        NOT NULL REFERENCES users (id),
    provider        text        NOT NULL,
    provider_ref    text,
    idempotency_key text        NOT NULL,
    amount_cents    int         NOT NULL CHECK (amount_cents > 0),
    currency        text        NOT NULL DEFAULT 'usd',
    status          text        NOT NULL CHECK (status IN
                    ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'REFUND_PENDING', 'REFUNDED')),
    failure_reason  text,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    UNIQUE (user_id, idempotency_key)
);
CREATE UNIQUE INDEX payments_provider_ref_uq ON payments (provider, provider_ref) WHERE provider_ref IS NOT NULL;
-- At most one open or applied payment per reservation. A late payment that cannot be
-- applied goes straight to REFUND_PENDING, so it never competes for this slot.
CREATE UNIQUE INDEX payments_one_effective_uq ON payments (reservation_id) WHERE status IN ('PENDING', 'SUCCEEDED');
CREATE INDEX payments_pending_ix ON payments (created_at) WHERE status = 'PENDING';
CREATE INDEX payments_updated_ix ON payments (updated_at);

CREATE TABLE refunds (
    id              uuid PRIMARY KEY,
    payment_id      uuid        NOT NULL UNIQUE REFERENCES payments (id),
    booking_id      uuid REFERENCES bookings (id),
    amount_cents    int         NOT NULL CHECK (amount_cents > 0),
    reason          text        NOT NULL,
    status          text        NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    provider_ref    text,
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error      text,
    created_at      timestamptz NOT NULL,
    completed_at    timestamptz
);
CREATE INDEX refunds_due_ix ON refunds (next_attempt_at) WHERE status = 'PENDING';

-- Every provider event is recorded in the transaction that applies it, which makes replays no-ops.
CREATE TABLE payment_events (
    provider    text        NOT NULL,
    event_id    text        NOT NULL,
    type        text        NOT NULL,
    payment_id  uuid        NOT NULL REFERENCES payments (id),
    received_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (provider, event_id)
);

-- Ledger of the deterministic mock provider. It plays the role of the external
-- processor's own books, so the tests can compare "money moved" with "bookings made".
CREATE TABLE mock_provider_charges (
    ref             text PRIMARY KEY,
    idempotency_key text        NOT NULL UNIQUE,
    payment_id      uuid        NOT NULL,
    amount_cents    int         NOT NULL,
    status          text        NOT NULL CHECK (status IN ('OPEN', 'SUCCEEDED', 'DECLINED', 'CANCELLED')),
    refund_ref      text UNIQUE,
    deliver_at      timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX mock_provider_delivery_ix ON mock_provider_charges (deliver_at) WHERE deliver_at IS NOT NULL;

-- ---------- messaging ----------
CREATE TABLE outbox_events (
    id              uuid PRIMARY KEY,
    topic           text        NOT NULL,
    message_key     text        NOT NULL,
    type            text        NOT NULL,
    payload         jsonb       NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    attempts        int         NOT NULL DEFAULT 0,
    last_error      text,
    published_at    timestamptz
);
CREATE INDEX outbox_unpublished_ix ON outbox_events (created_at) WHERE published_at IS NULL;

CREATE TABLE processed_messages (
    consumer     text        NOT NULL,
    message_id   uuid        NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, message_id)
);

CREATE TABLE dead_letters (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       text        NOT NULL,
    message_key text,
    payload     text        NOT NULL,
    error       text,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE audit_log (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at timestamptz NOT NULL,
    actor       text        NOT NULL,
    action      text        NOT NULL,
    subject     text        NOT NULL,
    details     jsonb       NOT NULL DEFAULT '{}'
);
CREATE INDEX audit_log_time_ix ON audit_log (occurred_at DESC);

CREATE TABLE notifications (
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id),
    title      text        NOT NULL,
    body       text        NOT NULL,
    link       text,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at    timestamptz
);
CREATE INDEX notifications_user_ix ON notifications (user_id, created_at DESC);

-- ---------- state machines ----------
CREATE FUNCTION enforce_status_transition() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    allowed text[] := TG_ARGV;
BEGIN
    IF NEW.status <> OLD.status AND NOT (OLD.status || '>' || NEW.status) = ANY (allowed) THEN
        RAISE EXCEPTION 'illegal % transition: % -> %', TG_TABLE_NAME, OLD.status, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER reservations_transition BEFORE UPDATE OF status ON reservations FOR EACH ROW
    EXECUTE FUNCTION enforce_status_transition('ACTIVE>CONFIRMED', 'ACTIVE>EXPIRED', 'ACTIVE>CANCELLED');
CREATE TRIGGER bookings_transition BEFORE UPDATE OF status ON bookings FOR EACH ROW
    EXECUTE FUNCTION enforce_status_transition('CONFIRMED>CANCELLED', 'CANCELLED>REFUNDED');
CREATE TRIGGER payments_transition BEFORE UPDATE OF status ON payments FOR EACH ROW
    EXECUTE FUNCTION enforce_status_transition('PENDING>SUCCEEDED', 'PENDING>FAILED', 'PENDING>CANCELLED',
        'PENDING>REFUND_PENDING', 'FAILED>REFUND_PENDING', 'CANCELLED>REFUND_PENDING',
        'SUCCEEDED>REFUND_PENDING', 'REFUND_PENDING>REFUNDED');
CREATE TRIGGER event_seats_transition BEFORE UPDATE OF status ON event_seats FOR EACH ROW
    EXECUTE FUNCTION enforce_status_transition('AVAILABLE>HELD', 'AVAILABLE>BLOCKED', 'BLOCKED>AVAILABLE',
        'HELD>AVAILABLE', 'HELD>BOOKED', 'BOOKED>AVAILABLE');
