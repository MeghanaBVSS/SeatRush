package com.seatrush.tickets;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.seatrush.bookings.BookingService.Occasion;
import com.seatrush.bookings.BookingService.Ticket;
import com.seatrush.bookings.TicketCodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.springframework.stereotype.Component;

/** One phone-shaped page per ticket. The QR is drawn as vectors, so it stays sharp at any size. */
@Component
@RequiredArgsConstructor
class TicketPdf {
    private static final float WIDTH = 340;
    private static final float HEIGHT = 600;
    private static final float MARGIN = 28;

    private final TicketCodes codes;

    byte[] render(Occasion event, List<Ticket> tickets) {
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            pdf.getDocumentInformation().setTitle("Tickets for " + event.eventTitle());
            for (Ticket t : tickets) {
                page(pdf, event, t);
            }
            pdf.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (WriterException e) {
            throw new IllegalStateException(e);
        }
    }

    private void page(PDDocument pdf, Occasion event, Ticket t) throws IOException, WriterException {
        PDFont bold = new PDType1Font(FontName.HELVETICA_BOLD);
        PDFont plain = new PDType1Font(FontName.HELVETICA);
        PDPage page = new PDPage(new PDRectangle(WIDTH, HEIGHT));
        pdf.addPage(page);
        try (PDPageContentStream c = new PDPageContentStream(pdf, page)) {
            fill(c, 0.957f, 0.945f, 0.910f, 0, 0, WIDTH, HEIGHT);
            fill(c, 0.047f, 0.051f, 0.039f, 0, HEIGHT - 190, WIDTH, 190);
            fill(c, 0.776f, 1f, 0.239f, MARGIN, HEIGHT - 48, 22, 6);
            c.setNonStrokingColor(0.957f, 0.945f, 0.910f);
            text(c, bold, 11, MARGIN + 30, HEIGHT - 48, "SeatRush");
            float y = HEIGHT - 88;
            for (String line : wrap(bold, 23, event.eventTitle(), WIDTH - 2 * MARGIN, 3)) {
                text(c, bold, 23, MARGIN, y, line);
                y -= 27;
            }
            c.setNonStrokingColor(0.047f, 0.051f, 0.039f);
            y = HEIGHT - 218;
            text(c, bold, 12, MARGIN, y, when(event.startsAt(), event.timeZone(), "EEEE, MMMM d, yyyy"));
            text(c, plain, 10.5f, MARGIN, y - 16, "Doors " + when(event.doorsAt(), event.timeZone(), "h:mm a") + ", starts " + when(event.startsAt(), event.timeZone(), "h:mm a zzz"));
            text(c, plain, 10.5f, MARGIN, y - 31, wrap(plain, 10.5f, event.venueName() + ", " + event.venueAddress(), WIDTH - 2 * MARGIN, 1).getFirst());
            y -= 64;
            label(c, plain, bold, MARGIN, y, "Section", t.section(), 15);
            label(c, plain, bold, MARGIN + 190, y, "Row", t.row(), 19);
            label(c, plain, bold, MARGIN + 240, y, "Seat", String.valueOf(t.number()), 19);
            float size = 190;
            qr(c, codes.link(t.code()), (WIDTH - size) / 2, 72, size);
            text(c, bold, 10.5f, MARGIN, 40, event.reference());
            text(c, plain, 9, MARGIN, 26, "One entry. Sharing this page shares the ticket.");
        }
    }

    private static void qr(PDPageContentStream c, String content, float x, float y, float size) throws IOException, WriterException {
        BitMatrix m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0);
        fill(c, 1, 1, 1, x, y, size, size);
        c.setNonStrokingColor(0f, 0f, 0f);
        float unit = size / m.getWidth();
        for (int row = 0; row < m.getHeight(); row++) {
            for (int col = 0; col < m.getWidth(); col++) {
                if (m.get(col, row)) {
                    c.addRect(x + col * unit, y + size - (row + 1) * unit, unit + 0.05f, unit + 0.05f);
                }
            }
        }
        c.fill();
    }

    private static void fill(PDPageContentStream c, float r, float g, float b, float x, float y, float w, float h) throws IOException {
        c.setNonStrokingColor(r, g, b);
        c.addRect(x, y, w, h);
        c.fill();
    }

    private static void label(PDPageContentStream c, PDFont plain, PDFont bold, float x, float y, String name, String value, float size) throws IOException {
        text(c, plain, 9, x, y, name);
        text(c, bold, size, x, y - 20, value);
    }

    private static void text(PDPageContentStream c, PDFont font, float size, float x, float y, String s) throws IOException {
        c.beginText();
        c.setFont(font, size);
        c.newLineAtOffset(x, y);
        c.showText(printable(font, s));
        c.endText();
    }

    private static List<String> wrap(PDFont font, float size, String s, float width, int maxLines) throws IOException {
        List<String> lines = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : printable(font, s).split(" ")) {
            if (!line.isEmpty() && font.getStringWidth(line + " " + word) / 1000 * size > width) {
                lines.add(line.toString());
                line.setLength(0);
                if (lines.size() == maxLines) {
                    return lines;
                }
            }
            line.append(line.isEmpty() ? "" : " ").append(word);
        }
        lines.add(line.toString());
        return lines;
    }

    /** The built-in PDF fonts cover Western European text. Anything else becomes a question mark instead of an error. */
    private static String printable(PDFont font, String s) {
        StringBuilder out = new StringBuilder();
        s.codePoints().forEach(cp -> {
            String ch = Character.toString(cp);
            try {
                font.getStringWidth(ch);
                out.append(ch);
            } catch (IOException | IllegalArgumentException e) {
                out.append(Character.isWhitespace(cp) ? " " : "?");
            }
        });
        return out.toString();
    }

    private static String when(Instant at, String zone, String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.US).format(at.atZone(ZoneId.of(zone)));
    }
}
