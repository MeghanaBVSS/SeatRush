package com.seatrush.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    private static VenueLayout.Plan block(String name, int x, int y, int rotation) {
        return new VenueLayout.Plan(name, VenueLayout.Shape.BLOCK, 1, 4, 10, x, y, rotation, 200, 60, 120, false);
    }

    @Test
    void aCustomRoomKeepsItsSectionsApartAndInsideTheRoom() {
        VenueLayout.Plan arc = new VenueLayout.Plan("Back", VenueLayout.Shape.ARC, 6, 3, 1, 0, 0, 0, 500, 60, 120, true);
        VenueLayout v = VenueLayout.custom(List.of(block("Left", 300, 250, -15), block("Right", 700, 250, 15), arc));
        assertThat(v.sections()).extracting(VenueLayout.Section::priceRank).containsExactly(1, 1, 6);
        assertThat(v.sections().getFirst().seats()).hasSize(40);
        assertThat(v.height()).isGreaterThan(500);
        assertThatThrownBy(() -> VenueLayout.custom(List.of(block("One", 300, 250, 0), block("Two", 340, 260, 20)))).hasMessageContaining("One and Two overlap");
        assertThatThrownBy(() -> VenueLayout.custom(List.of(block("Edge", 20, 250, 0)))).hasMessageContaining("does not fit");
        assertThatThrownBy(() -> VenueLayout.custom(List.of(block("Stage", 500, 100, 0)))).hasMessageContaining("covers the stage");
    }
}
