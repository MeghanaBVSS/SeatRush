package com.seatrush.lab;

import com.seatrush.common.ApiException;
import com.seatrush.common.Faults;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Set;

/** What one experiment does. The limits are fixed here, so no request can start an unbounded one. */
public record LabConfig(
        @Min(10) @Max(MAX_USERS) int users,
        @Min(10) @Max(MAX_SEATS) int seats,
        @Min(1) @Max(60) int arrivalSeconds,
        boolean waitingRoom,
        @Min(0) @Max(50) int declinePercent,
        @Min(0) @Max(50) int latePaymentPercent,
        @Min(0) @Max(50) int abandonPercent,
        @Min(0) @Max(100) int duplicatePercent,
        @NotNull Set<Faults.@NotNull Kind> faults,
        @Min(0) @Max(60) int faultAfterSeconds,
        @Min(1) @Max(40) int faultSeconds) {

    static final int MAX_USERS = 2_000;
    static final int MAX_SEATS = 500;
    /** After this many seconds the remaining customers are sent home and the run is reported as it stands. */
    static final int MAX_SECONDS = 120;

    public LabConfig {
        faults = faults == null ? Set.of() : Set.copyOf(faults);
    }

    void check() {
        if (seats % 10 != 0) {
            throw ApiException.badRequest("LAB_CONFIG", "Seats must be a multiple of 10");
        }
        if ((long) declinePercent + latePaymentPercent + abandonPercent > 100) {
            throw ApiException.badRequest("LAB_CONFIG", "Declined, late and abandoned customers cannot add up to more than 100 percent");
        }
    }
}
