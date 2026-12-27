package com.seatrush.events;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "events")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Event {
    @Id
    private UUID id;
    private String slug;
    private String title;
    private String tagline;
    private String description;
    @Enumerated(EnumType.STRING)
    private Category category;
    private UUID venueId;
    private Instant startsAt;
    private Instant doorsAt;
    private int durationMinutes;
    private String ageLimit;
    private String imageKey;
    @Enumerated(EnumType.STRING)
    private EventStatus status;
    private boolean featured;
    private boolean waitingRoom;
    private int admissionRatePerMin;
    private int maxActiveSessions;
    private int maxSeatsPerOrder;
    /** Created by the Engineering Lab. Hidden from customers and left out of business numbers. */
    private boolean lab;
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private long version;
}
