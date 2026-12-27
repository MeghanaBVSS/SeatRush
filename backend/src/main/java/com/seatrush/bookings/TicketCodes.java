package com.seatrush.bookings;

import com.seatrush.common.Hmac;
import com.seatrush.common.SeatRushProperties;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Signed entry codes. The version is part of the signature, so raising it (on a transfer) invalidates every code
 * issued before.
 */
@Component
@RequiredArgsConstructor
public class TicketCodes {
    private static final Pattern FORMAT = Pattern.compile("SR1\\.([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\.([0-9a-f]{32})$");

    public record Parsed(UUID ticketId, String signature) {}

    private final SeatRushProperties props;

    public String code(UUID ticketId, int version) {
        return "SR1." + ticketId + "." + sign(ticketId, version);
    }

    /** The QR content: a web address, so any phone camera can open it. The fragment never reaches server logs. */
    public String link(String code) {
        return props.publicUrl() + "/t#" + code;
    }

    /** Accepts a bare code or the link from the QR. Says nothing about whether the signature is right. */
    public Optional<Parsed> parse(String scanned) {
        Matcher m = FORMAT.matcher(scanned == null ? "" : scanned.strip());
        return m.find() ? Optional.of(new Parsed(UUID.fromString(m.group(1)), m.group(2))) : Optional.empty();
    }

    public boolean matches(Parsed code, int version) {
        return Hmac.matches(sign(code.ticketId(), version), code.signature());
    }

    /** True for a genuine code that a later transfer has replaced. */
    public boolean replaced(Parsed code, int currentVersion) {
        for (int v = currentVersion - 1; v >= 1; v--) {
            if (matches(code, v)) {
                return true;
            }
        }
        return false;
    }

    private String sign(UUID ticketId, int version) {
        String message = version == 1 ? ticketId.toString() : ticketId + ":" + version;
        return Hmac.sha256Hex(props.bookings().ticketSecret(), message).substring(0, 32);
    }
}
