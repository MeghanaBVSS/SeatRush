package com.seatrush.events;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates venue geometry in SVG user units. Sections are either arcs around a point or straight blocks, which is
 * enough to draw theatres, arenas, courts, cinemas and clubs from a few numbers.
 */
public record VenueLayout(int width, int height, String stagePath, String stageLabel, int stageX, int stageY, List<Section> sections) {
    public enum Kind { THEATRE, ARENA, COURT, CINEMA, CLUB }

    public record Seat(String row, int number, double x, double y, boolean accessible) {}

    public record Section(String code, String name, int priceRank, String outline, int labelX, int labelY, List<Seat> seats) {}

    private static final double PAD = 13;
    private static final double SPACING = 19;

    public int seatCount() {
        return sections.stream().mapToInt(s -> s.seats().size()).sum();
    }

    public static VenueLayout of(Kind kind) {
        return switch (kind) {
            case THEATRE -> theatre();
            case ARENA -> arena();
            case COURT -> court();
            case CINEMA -> cinema();
            case CLUB -> club();
        };
    }

    private static VenueLayout theatre() {
        List<Section> s = new ArrayList<>();
        String[] sides = {"Right", "Centre", "Left"};
        double[][] angles = {{47, 72}, {75, 105}, {108, 133}};
        for (int i = 2; i >= 0; i--) {
            String c = sides[i].substring(0, 1);
            s.add(arc("OR" + c, "Orchestra " + sides[i], i == 1 ? 1 : 2, 500, -60, 235, 9, angles[i][0], angles[i][1], 0, false));
        }
        for (int i = 2; i >= 0; i--) {
            String c = sides[i].substring(0, 1);
            s.add(arc("MZ" + c, "Mezzanine " + sides[i], i == 1 ? 2 : 3, 500, -60, 455, 6, angles[i][0], angles[i][1], 0, true));
        }
        for (int i = 2; i >= 0; i--) {
            String c = sides[i].substring(0, 1);
            s.add(arc("BC" + c, "Balcony " + sides[i], 4, 500, -60, 618, 5, angles[i][0], angles[i][1], 0, false));
        }
        return new VenueLayout(1000, 690, "M330 34 H670 L640 108 Q500 146 360 108 Z", "STAGE", 500, 82, s);
    }

    private static VenueLayout arena() {
        List<Section> s = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            s.add(block("F" + (i + 1), "Floor " + "ABC".charAt(i), 1, 327 + i * 126, 176, 1, 0, 0, 1, 6, 9, i == 1));
        }
        bowl(s, 310, 160, 690, 372, 44, "1", "Lower", 2, false);
        bowl(s, 310, 160, 690, 372, 176, "2", "Upper", 4, false);
        return new VenueLayout(1000, 670, "M340 30 H660 V104 H540 V132 H460 V104 H340 Z", "STAGE", 500, 74, s);
    }

    private static VenueLayout court() {
        List<Section> s = new ArrayList<>();
        bowl(s, 310, 288, 690, 482, 44, "1", "Lower", 1, true);
        bowl(s, 310, 288, 690, 482, 176, "2", "Upper", 3, true);
        String pitch = "M322 300 H678 V470 H322 Z M500 300 V470 M530 385 A30 30 0 1 1 470 385 A30 30 0 1 1 530 385 "
                + "M322 345 H372 V425 H322 M678 425 H628 V345 H678";
        return new VenueLayout(1000, 770, pitch, "COURT", 500, 452, s);
    }

    private static VenueLayout cinema() {
        List<Section> s = List.of(
                block("ST", "Front Stalls", 3, 272, 190, 1, 0, 0, 1, 25, 3, false),
                block("CL", "Centre Circle", 2, 234, 286, 1, 0, 0, 1, 29, 5, true),
                block("RE", "Premium Recliners", 1, 272, 420, 1, 0, 0, 1, 25, 3, false));
        return new VenueLayout(1000, 520, "M220 92 Q500 44 780 92 L772 106 Q500 60 228 106 Z", "SCREEN", 500, 118, s);
    }

    /** Exactly 100 seats: four sections of five rows of five. */
    private static VenueLayout club() {
        List<Section> s = List.of(
                arc("FL", "Front Left", 1, 500, 20, 170, 5, 93, 128, 5, false),
                arc("FR", "Front Right", 1, 500, 20, 170, 5, 52, 87, 5, false),
                arc("RL", "Rear Left", 2, 500, 20, 310, 5, 92, 122, 5, true),
                arc("RR", "Rear Right", 2, 500, 20, 310, 5, 58, 88, 5, false));
        return new VenueLayout(1000, 470, "M400 26 H600 L585 92 Q500 118 415 92 Z", "STAGE", 500, 70, s);
    }

    /** One ring of seating around an inner rectangle: straight sides joined by quarter-circle corners. */
    private static void bowl(List<Section> out, double x0, double y0, double x1, double y1, double gap, String prefix,
                             String name, int rank, boolean closed) {
        int rows = 5;
        double third = (x1 - x0) / 3;
        int cols = (int) ((third - 8) / SPACING);
        int sideCols = (int) ((y1 - y0 - 4) / SPACING);
        int n = 1;
        out.add(block(prefix + "0" + n, name + " " + prefix + "0" + n++, rank, x0 - gap, y0 + 10, 0, 1, -1, 0, sideCols, rows, false));
        out.add(arc(prefix + "0" + n, name + " " + prefix + "0" + n++, rank + 1, x0, y1, gap, rows, 98, 172, 0, false));
        for (int i = 0; i < 3; i++) {
            out.add(block(prefix + "0" + n, name + " " + prefix + "0" + n++, i == 1 ? rank : rank + (rank < 4 ? 1 : 0),
                    x0 + i * third + (third - (cols - 1) * SPACING) / 2, y1 + gap, 1, 0, 0, 1, cols, rows, i == 1));
        }
        out.add(arc(prefix + "0" + n, name + " " + prefix + "0" + n++, rank + 1, x1, y1, gap, rows, 8, 82, 0, false));
        out.add(block(prefix + "0" + n, name + " " + prefix + "0" + n++, rank, x1 + gap, y0 + 10, 0, 1, 1, 0, sideCols, rows, false));
        if (closed) {
            out.add(arc(prefix + "0" + n, name + " " + prefix + "0" + n++, rank + 1, x1, y0, gap, rows, -82, -8, 0, false));
            for (int i = 2; i >= 0; i--) {
                String code = prefix + (n < 10 ? "0" : "") + n;
                out.add(block(code, name + " " + code, i == 1 ? rank : rank + 1,
                        x0 + i * third + (third - (cols - 1) * SPACING) / 2, y0 - gap, 1, 0, 0, -1, cols, rows, false));
                n++;
            }
            String code = prefix + (n < 10 ? "0" : "") + n;
            out.add(arc(code, name + " " + code, rank + 1, x0, y0, gap, rows, 188, 262, 0, false));
        }
    }

    /** Rows on circles around (cx, cy). Angles in degrees, 90 pointing down. A fixed count of 0 fits seats by spacing. */
    private static Section arc(String code, String name, int rank, double cx, double cy, double r0, int rows,
                               double from, double to, int fixedCount, boolean accessible) {
        double rowGap = fixedCount > 0 ? 27 : SPACING;
        double a0 = Math.toRadians(from);
        double a1 = Math.toRadians(to);
        List<Seat> seats = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            double r = r0 + row * rowGap;
            double usable = (a1 - a0) - 2 * (fixedCount > 0 ? 14 : 8) / r;
            int n = fixedCount > 0 ? fixedCount : Math.max(1, (int) (usable * r / SPACING) + 1);
            double step = fixedCount > 0 ? usable / (n - 1) : SPACING / r;
            double start = (a0 + a1) / 2 + step * (n - 1) / 2; // largest angle first, so numbers run left to right below the stage
            for (int i = 0; i < n; i++) {
                double a = start - i * step;
                seats.add(new Seat(label(row), i + 1, cx + r * Math.cos(a), cy + r * Math.sin(a), accessible && row == rows - 1 && i < 2));
            }
        }
        double rIn = r0 - PAD;
        double rOut = r0 + (rows - 1) * rowGap + PAD;
        String outline = String.format(Locale.ROOT, "M%.1f %.1f A%.1f %.1f 0 0 1 %.1f %.1f L%.1f %.1f A%.1f %.1f 0 0 0 %.1f %.1f Z",
                cx + rIn * Math.cos(a0), cy + rIn * Math.sin(a0), rIn, rIn, cx + rIn * Math.cos(a1), cy + rIn * Math.sin(a1),
                cx + rOut * Math.cos(a1), cy + rOut * Math.sin(a1), rOut, rOut, cx + rOut * Math.cos(a0), cy + rOut * Math.sin(a0));
        double mid = (a0 + a1) / 2;
        double rMid = (rIn + rOut) / 2;
        return new Section(code, name, Math.min(rank, 4), outline, (int) (cx + rMid * Math.cos(mid)), (int) (cy + rMid * Math.sin(mid)), seats);
    }

    /** Rows start at (x, y), run along (ux, uy) and stack outwards along (vx, vy). */
    private static Section block(String code, String name, int rank, double x, double y, int ux, int uy, int vx, int vy,
                                 int cols, int rows, boolean accessible) {
        List<Seat> seats = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            for (int i = 0; i < cols; i++) {
                seats.add(new Seat(label(row), i + 1, x + ux * i * SPACING + vx * row * SPACING, y + uy * i * SPACING + vy * row * SPACING,
                        accessible && row == rows - 1 && i < 2));
            }
        }
        double ex = x + ux * (cols - 1) * SPACING + vx * (rows - 1) * SPACING;
        double ey = y + uy * (cols - 1) * SPACING + vy * (rows - 1) * SPACING;
        String outline = String.format(Locale.ROOT, "M%.1f %.1f H%.1f V%.1f H%.1f Z", Math.min(x, ex) - PAD, Math.min(y, ey) - PAD,
                Math.max(x, ex) + PAD, Math.max(y, ey) + PAD, Math.min(x, ex) - PAD);
        return new Section(code, name, Math.min(rank, 4), outline, (int) ((x + ex) / 2), (int) ((y + ey) / 2), seats);
    }

    private static String label(int row) {
        return String.valueOf((char) ('A' + row));
    }
}
