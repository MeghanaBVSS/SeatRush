package com.seatrush.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class VenueLayoutTest {
    @Test
    void clubHasExactlyOneHundredSeats() {
        assertThat(VenueLayout.of(VenueLayout.Kind.CLUB).seatCount()).isEqualTo(100);
    }

    @ParameterizedTest
    @EnumSource(VenueLayout.Kind.class)
    void seatsStayOnTheCanvasAndNeverOverlap(VenueLayout.Kind kind) {
        VenueLayout layout = VenueLayout.of(kind);
        List<VenueLayout.Seat> seats = layout.sections().stream().flatMap(s -> s.seats().stream()).toList();
        assertThat(seats).allMatch(s -> s.x() > 10 && s.x() < layout.width() - 10 && s.y() > 10 && s.y() < layout.height() - 10);
        for (int i = 0; i < seats.size(); i++) {
            for (int j = i + 1; j < seats.size(); j++) {
                double d = Math.hypot(seats.get(i).x() - seats.get(j).x(), seats.get(i).y() - seats.get(j).y());
                assertThat(d).as("%s and %s", seats.get(i), seats.get(j)).isGreaterThan(16);
            }
        }
        assertThat(layout.sections().stream().map(VenueLayout.Section::code)).doesNotHaveDuplicates();
        assertThat(layout.sections()).allMatch(s -> s.priceRank() >= 1 && s.priceRank() <= 4);
    }
}
