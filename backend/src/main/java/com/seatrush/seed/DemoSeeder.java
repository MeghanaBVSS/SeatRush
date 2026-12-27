package com.seatrush.seed;

import com.seatrush.admin.AdminEventService;
import com.seatrush.admin.AdminEventService.TierInput;
import com.seatrush.auth.User;
import com.seatrush.auth.UserRepository;
import com.seatrush.bookings.BookingService;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Category;
import com.seatrush.events.Event;
import com.seatrush.events.EventRepository;
import com.seatrush.events.EventStatus;
import com.seatrush.events.VenueLayout;
import com.seatrush.events.VenueService;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Repeatable demo data: fictional events, two demo accounts and synthetic sales history. Runs once, on an empty
 * catalogue. The random seed is fixed, so every machine gets the same data. Never used by the load test event.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "seatrush.seed.enabled", havingValue = "true")
class DemoSeeder implements ApplicationRunner {
    public static final String ADMIN = "admin@seatrush.demo";
    public static final String CUSTOMER = "alex@seatrush.demo";
    private static final int MIN_PASSWORD = 12;

    private record Show(String title, String tagline, String description, Category category, String venue, int days, int hour,
                        int minutes, String age, String image, boolean featured, boolean queue, double fill, int... prices) {}

    private record FreeSeat(long id, int priceCents) {}

    private final SeatRushProperties props;
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final VenueService venues;
    private final EventRepository events;
    private static final ZoneId EASTERN = ZoneId.of("America/New_York");
    private static final ZoneId CENTRAL = ZoneId.of("America/Chicago");

    private final AdminEventService admin;
    private final JdbcClient jdbc;
    private final DataSource dataSource;
    private final TxRunner tx;
    private final Random random = new Random(20_260);

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        // Several instances may start together on an empty database. The first one fills it.
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT pg_try_advisory_lock(20260)")) {
            if (r.next() && r.getBoolean(1)) {
                try {
                    seed();
                } finally {
                    s.execute("SELECT pg_advisory_unlock(20260)");
                }
            } else {
                log.info("Another instance is loading the demo data");
            }
        }
    }

    private void seed() {
        if (events.count() > 0) {
            log.info("Catalogue is not empty, demo data skipped");
            return;
        }
        UUID adminId = account(ADMIN, "Morgan Reyes", User.Role.ADMIN, props.seed().adminPassword());
        UUID customerId = account(CUSTOMER, "Alex Rivera", User.Role.CUSTOMER, props.seed().customerPassword());
        List<UUID> buyers = new ArrayList<>();
        String[] first = {"Sam", "Priya", "Noah", "Ines", "Kofi", "Mina", "Theo", "Lena", "Omar", "Ruth"};
        String[] last = {"Hale", "Nair", "Costa", "Webb", "Okafor", "Lindqvist"};
        String unusable = passwords.encode(UUID.randomUUID().toString()); // nobody can sign in as a synthetic buyer
        for (int i = 0; i < 60; i++) {
            buyers.add(users.save(new User(UUID.randomUUID(), "buyer" + i + "@example.invalid", unusable,
                    first[i % first.length] + " " + last[i / first.length], User.Role.CUSTOMER, Instant.now())).getId());
        }
        Map<String, UUID> places = venues();
        boolean history = "mock".equals(props.payments().provider()); // synthetic sales need the mock ledger
        for (Show show : shows()) {
            Event e = create(show, places.get(show.venue()));
            if (history) {
                sell(e, show, buyers, customerId);
            }
            if (show.image().equals("violet-wave")) {
                jdbc.sql("""
                        INSERT INTO flash_sales (id, event_id, tier_id, percent_off, starts_at, ends_at)
                        SELECT gen_random_uuid(), event_id, id, 25, now(), now() + interval '3 days' FROM price_tiers WHERE event_id = ?""")
                        .param(e.getId()).update();
            }
        }
        log.info("Demo data ready. Admin {} and customer {} use the passwords from the environment ({}).", ADMIN, CUSTOMER, adminId);
    }

    private UUID account(String email, String name, User.Role role, String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            throw new IllegalStateException("Set DEMO_ADMIN_PASSWORD and DEMO_CUSTOMER_PASSWORD to at least " + MIN_PASSWORD
                    + " characters, or turn SEED_DEMO off");
        }
        return users.save(new User(UUID.randomUUID(), email, passwords.encode(password), name, role, Instant.now())).getId();
    }

    private Map<String, UUID> venues() {
        Map<String, UUID> v = new HashMap<>();
        v.put("dome", venues.create("Meridian Dome", "Chicago", "400 W Harbor Drive, Chicago", CENTRAL, VenueLayout.Kind.ARENA));
        v.put("court", venues.create("Foundry Arena", "Brooklyn", "18 Ironworks Avenue, Brooklyn", EASTERN, VenueLayout.Kind.COURT));
        v.put("theatre", venues.create("The Aldwin Theatre", "New York", "221 W 46th Street, New York", EASTERN, VenueLayout.Kind.THEATRE));
        v.put("hall", venues.create("Lumen Concert Hall", "Boston", "9 Commonwealth Place, Boston", EASTERN, VenueLayout.Kind.THEATRE));
        v.put("cinema", venues.create("Paragon Picture House", "Austin", "77 Congress Avenue, Austin", CENTRAL, VenueLayout.Kind.CINEMA));
        v.put("club", venues.create("The Vault", "Nashville", "12 Printers Alley, Nashville", CENTRAL, VenueLayout.Kind.CLUB));
        return v;
    }

    private static List<Show> shows() {
        return List.of(
                new Show("Halcyon Drive: The Afterglow Tour", "One night. Forty lasers. No encore.",
                        "Halcyon Drive bring their widest production yet to the Dome: a wall of analogue synths, a full rhythm section and a light show built for this room. Expect the whole of Afterglow played in order, then everything you came for.",
                        Category.CONCERT, "dome", 34, 20, 150, "All ages", "crimson-stage", true, true, 0.62, 18900, 12900, 8900, 5900),
                new Show("Nova Reyes", "The voice of the year, up close.",
                        "After two sold-out runs in Europe, Nova Reyes returns with a seven-piece band and new songs that have never left the studio. Doors are early, and the opening set is worth being there for.",
                        Category.CONCERT, "dome", 52, 19, 130, "All ages", "confetti-lights", true, false, 0.38, 15900, 10900, 7900, 4900),
                new Show("Vault Sessions: Nightjar Quartet", "A hundred seats. No microphones.",
                        "The Vault holds exactly one hundred people, and that is the point. Nightjar Quartet play two unamplified sets in the round, so close that you hear the bow leave the string.",
                        Category.CONCERT, "club", 21, 20, 110, "21+", "piano-silhouette", true, true, 0.45, 9500, 7000),
                new Show("Parallel Lines", "Techno, eight hours, one room.",
                        "Three residents, one guest and a sound system tuned for this hall. Parallel Lines runs until four, with seated galleries when you need them.",
                        Category.CONCERT, "dome", 13, 21, 420, "18+", "laser-hall", false, false, 0.71, 8900, 6900, 5500, 3900),
                new Show("Boston Civic Orchestra: Mahler 5", "Seventy minutes that begin with a single trumpet.",
                        "Principal conductor Ada Lindqvist leads the orchestra through Mahler's Fifth, paired with a new commission for strings. A pre-concert talk starts one hour before the downbeat.",
                        Category.CONCERT, "hall", 27, 19, 120, "Ages 6+", "orchestra", true, false, 0.55, 14500, 9800, 6800, 3500),
                new Show("Cassette Summer", "Dream pop for the long way home.",
                        "Cassette Summer play their debut album front to back, with projections from the band's own archive of home video.",
                        Category.CONCERT, "hall", 44, 20, 100, "All ages", "violet-wave", true, false, 0.24, 7500, 5900, 4500, 2900),
                new Show("Foundry Kings vs Harbor City", "First against second. Winner takes the division.",
                        "The last home game of the regular season, and both teams still have everything to play for. Arrive early for the shootaround.",
                        Category.SPORT, "court", 18, 19, 150, "All ages", "arena-panorama", true, true, 0.68, 22000, 14500, 9500, 4500),
                new Show("Ironworks HC vs Northern Lights", "Hard ice. Harder history.",
                        "A rivalry that has gone to overtime in four of the last five meetings. Rinkside seats are inside the glass.",
                        Category.SPORT, "court", 9, 19, 160, "All ages", "ice-hockey", false, false, 0.74, 16500, 11000, 7500, 3900),
                new Show("City Sprint Series: Final", "Two hundred metres of nerve.",
                        "Track cycling at its fastest, with sprint, keirin and the team pursuit decided in one evening session.",
                        Category.SPORT, "court", 39, 18, 180, "All ages", "velodrome", false, false, 0.31, 9500, 7000, 4500, 2500),
                new Show("Brooklyn Open: Day Session", "Quarter-finals, close enough to hear.",
                        "Two matches, best of three, on the fastest hard court on the tour. Your ticket covers both.",
                        Category.SPORT, "court", 61, 13, 240, "All ages", "tennis", false, false, 0.19, 19500, 12500, 7900, 3900),
                new Show("The Long Orbit", "A film about waiting, on the widest screen in Texas.",
                        "Shot over six years and shown here in its full aspect ratio. Friday's screening is followed by a conversation with the cinematographer.",
                        Category.MOVIE, "cinema", 6, 19, 164, "PG-13", "red-cinema", false, false, 0.58, 2800, 2200, 1600),
                new Show("Midnight Reel: Glass Harbour", "The noir that disappeared for forty years.",
                        "A new restoration from the only surviving print. Midnight Reel is our monthly late show for films that reward the dark.",
                        Category.MOVIE, "cinema", 11, 23, 118, "R", "screen-one", false, false, 0.33, 2400, 1900, 1400),
                new Show("Short Cuts Festival", "Fourteen films. None over twelve minutes.",
                        "The jury selection from this year's short film festival, with several of the directors in the room.",
                        Category.MOVIE, "cinema", 25, 18, 140, "All ages", "night-screening", false, false, 0.21, 2600, 2000, 1500),
                new Show("The Tinker's Moon", "A circus with a story, and no safety net.",
                        "An acrobat, a clockmaker and a very tall ladder. The Tinker's Moon is theatre told through circus, for anyone who still looks up.",
                        Category.LIVE, "theatre", 30, 19, 125, "Ages 5+", "circus", true, false, 0.49, 13900, 9900, 6900, 4200),
                new Show("La Traviata", "Verdi, in the house it deserves.",
                        "A new production sung in Italian with English surtitles. The Aldwin's restored ceiling is worth the interval alone.",
                        Category.LIVE, "theatre", 47, 19, 175, "Ages 8+", "gilded-opera", false, false, 0.36, 21500, 15500, 9500, 5500),
                new Show("Lumière: Dance in Light", "Twelve dancers and four thousand beams.",
                        "A choreographer and a lighting designer share equal billing in an hour of movement you will try, and fail, to describe afterwards.",
                        Category.LIVE, "theatre", 16, 20, 70, "All ages", "light-curtain", false, false, 0.66, 9900, 7500, 5500, 3500),
                // Already happened: gives the demo customer a booking history.
                new Show("Low Tide: Farewell Show", "The last one, for now.",
                        "Low Tide closed their final tour at the Vault, where they started.",
                        Category.CONCERT, "club", -12, 20, 120, "21+", "turntable", false, false, 0.9, 8500, 6500));
    }

    private Event create(Show s, UUID venueId) {
        ZoneId zone = Set.of("dome", "cinema", "club").contains(s.venue()) ? CENTRAL : EASTERN;
        Instant start = LocalDate.now(zone).plusDays(s.days()).atTime(s.hour(), 0).atZone(zone).toInstant();
        String slug = s.title().toLowerCase().replace("è", "e").replace("'", "").replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        Event e = events.save(Event.builder().id(UUID.randomUUID()).slug(slug).title(s.title()).tagline(s.tagline())
                .description(s.description()).category(s.category()).venueId(venueId).startsAt(start)
                .doorsAt(start.minus(1, ChronoUnit.HOURS)).durationMinutes(s.minutes()).ageLimit(s.age()).imageKey(s.image())
                .status(EventStatus.ON_SALE).featured(s.featured()).waitingRoom(s.queue()).admissionRatePerMin(600)
                .maxActiveSessions(200).maxSeatsPerOrder(6).createdAt(Instant.now()).updatedAt(Instant.now()).build());
        String[] names = s.prices().length <= 2 ? new String[]{"Front", "Rear"} : new String[]{"Premium", "Preferred", "Standard", "Value"};
        List<TierInput> tiers = new ArrayList<>();
        for (int i = 0; i < s.prices().length; i++) {
            tiers.add(new TierInput(names[i], s.prices()[i]));
        }
        tx.run(() -> admin.createInventory(e.getId(), venueId, tiers));
        return e;
    }

    private void sell(Event e, Show show, List<UUID> buyers, UUID customerId) {
        tx.run(() -> {
            List<FreeSeat> free = new ArrayList<>(jdbc.sql("""
                    SELECT s.id, t.price_cents FROM event_seats s JOIN price_tiers t ON t.id = s.tier_id
                    WHERE s.event_id = ? ORDER BY s.id""").param(e.getId()).query(FreeSeat.class).list());
            int target = (int) (free.size() * show.fill());
            int sold = 0;
            boolean demoBooking = show.days() < 0 || show.image().equals("orchestra") || show.image().equals("circus");
            while (sold < target) {
                int size = 1 + random.nextInt(4);
                int from = random.nextInt(Math.max(1, free.size() - size));
                List<FreeSeat> seats = new ArrayList<>(free.subList(from, Math.min(free.size(), from + size)));
                free.subList(from, from + seats.size()).clear();
                Instant at = Instant.now().minusSeconds((show.days() < 0 ? 13 * 86_400L : 0) + 3_600
                        + (long) (Math.pow(random.nextDouble(), 1.4) * 13 * 86_400));
                sale(e, seats, demoBooking ? customerId : buyers.get(random.nextInt(buyers.size())), at, !demoBooking && random.nextInt(25) == 0);
                demoBooking = false;
                sold += seats.size();
            }
        });
    }

    private void sale(Event e, List<FreeSeat> seats, UUID user, Instant at, boolean refunded) {
        UUID reservation = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        int total = seats.stream().mapToInt(FreeSeat::priceCents).sum();
        OffsetDateTime t = at.atOffset(ZoneOffset.UTC);
        OffsetDateTime cancelled = refunded ? t.plusMinutes(40) : null;
        String ref = "mock_" + payment.toString().replace("-", "");
        jdbc.sql("INSERT INTO reservations (id, event_id, user_id, status, total_cents, idempotency_key, created_at, expires_at, closed_at) VALUES (?, ?, ?, 'CONFIRMED', ?, ?, ?, ?, ?)")
                .params(reservation, e.getId(), user, total, "seed-" + reservation, t.minusMinutes(3), t.plusMinutes(2), t).update();
        jdbc.sql("INSERT INTO bookings (id, reference, reservation_id, user_id, event_id, status, total_cents, created_at, cancelled_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(booking, BookingService.newReference(), reservation, user, e.getId(), refunded ? "REFUNDED" : "CONFIRMED", total, t, cancelled).update();
        for (FreeSeat s : seats) {
            jdbc.sql("INSERT INTO reservation_seats VALUES (?, ?, ?)").params(reservation, s.id(), s.priceCents()).update();
            jdbc.sql("INSERT INTO booking_seats VALUES (?, ?, ?, ?, ?)").params(UUID.randomUUID(), booking, s.id(), s.priceCents(), !refunded).update();
            if (!refunded) {
                jdbc.sql("UPDATE event_seats SET status = 'HELD', reservation_id = ? WHERE id = ?").params(reservation, s.id()).update();
                jdbc.sql("UPDATE event_seats SET status = 'BOOKED', booking_id = ? WHERE id = ?").params(booking, s.id()).update();
            }
        }
        jdbc.sql("INSERT INTO payments (id, reservation_id, user_id, provider, provider_ref, idempotency_key, amount_cents, status, created_at, updated_at) VALUES (?, ?, ?, 'mock', ?, ?, ?, ?, ?, ?)")
                .params(payment, reservation, user, ref, "seed-" + payment, total, refunded ? "REFUNDED" : "SUCCEEDED", t, refunded ? cancelled : t).update();
        String refundRef = refunded ? "mock_re_" + payment.toString().replace("-", "") : null;
        jdbc.sql("INSERT INTO mock_provider_charges (ref, idempotency_key, payment_id, amount_cents, status, refund_ref, created_at) VALUES (?, ?, ?, ?, 'SUCCEEDED', ?, ?)")
                .params(ref, "create-" + payment, payment, total, refundRef, t).update();
        if (refunded) {
            jdbc.sql("INSERT INTO refunds (id, payment_id, booking_id, amount_cents, reason, status, provider_ref, attempts, next_attempt_at, created_at, completed_at) VALUES (?, ?, ?, ?, 'Cancelled by customer', 'COMPLETED', ?, 1, ?, ?, ?)")
                    .params(UUID.randomUUID(), payment, booking, total, refundRef, cancelled, cancelled, cancelled).update();
        }
    }
}
