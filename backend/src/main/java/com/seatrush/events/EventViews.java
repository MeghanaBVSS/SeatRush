package com.seatrush.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class EventViews {
    private EventViews() {}

    public record Card(UUID id, String slug, String title, String tagline, Category category, String imageKey,
                       String venueName, String city, String timeZone, Instant startsAt, EventStatus status, boolean featured,
                       boolean waitingRoom, int minPriceCents, int maxPriceCents, int seatsTotal, int seatsAvailable,
                       int discountPercent, Instant saleEndsAt) {}

    public record Page(List<Card> items, int total, int page, int size) {}

    /** {@code priceCents} is what a seat costs now. {@code basePriceCents} differs from it only during a flash sale. */
    public record Tier(UUID id, String name, int rank, int priceCents, int available, int basePriceCents, Instant saleEndsAt) {}

    public record Detail(Card event, String description, Instant doorsAt, int durationMinutes, String ageLimit,
                         int maxSeatsPerOrder, String venueAddress, List<Tier> tiers) {}
}
