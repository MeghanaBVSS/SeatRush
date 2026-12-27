package com.seatrush.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.inventory.SeatFinder.Free;
import com.seatrush.inventory.SeatFinder.Kind;
import com.seatrush.inventory.SeatFinder.Option;
import com.seatrush.inventory.SeatFinder.Request;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SeatFinderTest {
    /** Two rows of ten in front of a stage at (0, 0). Row A costs 100, row B costs 40. Seat ids are 1-10 and 11-20. */
    private static List<Free> house(Integer... taken) {
        Set<Integer> gone = Set.of(taken);
        List<Free> seats = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            boolean front = i <= 10;
            int number = front ? i : i - 10;
            if (!gone.contains(i)) {
                seats.add(new Free(i, "Stalls", front ? "A" : "B", number, (number - 5.5) * 10, front ? 50 : 100, i == 20, front ? 10_000 : 4_000, front ? 1 : 2));
            }
        }
        return seats;
    }

    private static List<Option> find(List<Free> seats, int party, Integer budget) {
        return SeatFinder.options(seats, 0, 0, new Request(party, budget, null, false));
    }

    @Test
    void theBestViewIsInTheMiddleOfTheFrontRow() {
        Option best = find(house(), 2, null).getFirst();
        assertThat(best.kind()).isEqualTo(Kind.BEST_VIEW);
        assertThat(best.seatIds()).containsExactly(5L, 6L);
        assertThat(best.together()).isTrue();
    }

    @Test
    void theCheapestOptionStaysWithinTheBudget() {
        assertThat(find(house(), 3, 12_000)).isNotEmpty().allSatisfy(o -> assertThat(o.totalCents()).isEqualTo(12_000));
        assertThat(find(house(), 3, 11_999)).isEmpty();
    }

    @Test
    void doesNotLeaveASingleSeatBehindWhenThereIsAnAlternative() {
        // Seats 4-8 are free in the front row: taking the central 5-6 would strand seat 4.
        List<Free> seats = house(1, 2, 3, 9, 10);
        assertThat(find(seats, 2, null).getFirst().seatIds()).containsExactly(4L, 5L);
    }

    @Test
    void neverCallsSeatsWithAGapBetweenThemTogether() {
        List<Free> seats = house(2, 4, 6, 8, 10, 12, 14, 16, 18, 20);
        Option option = find(seats, 2, null).getFirst();
        assertThat(option.together()).isFalse();
        assertThat(option.seatIds()).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void splitsALargeGroupIntoNeighbouringParts() {
        Option option = find(house(5, 6, 15, 16), 6, null).getFirst();
        assertThat(option.together()).isFalse();
        assertThat(option.seatIds()).hasSize(6).doesNotHaveDuplicates();
    }

    @Test
    void wheelchairSpacesAreOnlyOfferedOnRequest() {
        assertThat(find(house(), 1, null)).noneSatisfy(o -> assertThat(o.seatIds()).contains(20L));
        assertThat(SeatFinder.options(house(), 0, 0, new Request(2, null, null, true)))
                .isNotEmpty().allSatisfy(o -> assertThat(o.seatIds()).containsExactly(19L, 20L));
    }

    @Test
    void aSoldOutHouseHasNoSuggestions() {
        assertThat(find(List.of(), 2, null)).isEmpty();
    }
}
