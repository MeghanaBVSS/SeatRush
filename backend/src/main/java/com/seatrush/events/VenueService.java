package com.seatrush.events;

import com.seatrush.common.TxRunner;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VenueService {
    public record Venue(UUID id, String name, String city, String address, String timeZone, String layout, int seats) {}

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final TxRunner tx;

    public List<Venue> list() {
        return jdbc.sql("""
                SELECT v.id, v.name, v.city, v.address, v.time_zone, v.layout,
                       (SELECT count(*) FROM venue_seats s JOIN venue_sections x ON x.id = s.section_id WHERE x.venue_id = v.id) AS seats
                FROM venues v WHERE v.layout <> 'LAB' ORDER BY v.name""").query(Venue.class).list();
    }

    public UUID create(String name, String city, String address, ZoneId zone, VenueLayout.Kind kind) {
        return create(name, city, address, zone, kind.name(), VenueLayout.of(kind));
    }

    public UUID create(String name, String city, String address, ZoneId zone, String kind, VenueLayout layout) {
        UUID id = UUID.randomUUID();
        tx.run(() -> {
            jdbc.sql("""
                    INSERT INTO venues (id, name, city, address, time_zone, layout, view_width, view_height, stage_path, stage_label, stage_x, stage_y)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, name, city, address, zone.getId(), kind, layout.width(), layout.height(), layout.stagePath(),
                            layout.stageLabel(), layout.stageX(), layout.stageY()).update();
            int order = 0;
            for (VenueLayout.Section s : layout.sections()) {
                UUID section = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO venue_sections (id, venue_id, code, name, price_rank, outline, label_x, label_y, sort_order)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .params(section, id, s.code(), s.name(), s.priceRank(), s.outline(), s.labelX(), s.labelY(), order++).update();
                batch.batchUpdate("INSERT INTO venue_seats (section_id, row_label, seat_number, x, y, accessible) VALUES (?, ?, ?, ?, ?, ?)",
                        s.seats().stream().map(x -> new Object[]{section, x.row(), x.number(), x.x(), x.y(), x.accessible()}).toList());
            }
        });
        return id;
    }
}
