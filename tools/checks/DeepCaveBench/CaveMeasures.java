package cc.orthrus.riven.worldgen;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

/**
 * A measure over windows too large for the bench's own: whether the gas clusters and collapsed
 * chambers of the Upper Infernal Deep share open space with a melt channel, for the merged types.
 */
final class CaveMeasures {
    private static final int EDGE = CaveType.EDGE;

    private CaveMeasures() {}

    private static void say(StringBuilder report, String line) {
        report.append(line).append('\n');
        System.out.println(line);
    }

    private static String f(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }

    /** Lowest corner of a window of this size for a seed, in x or (with shift 20) in z. */
    private static int corner(long seed, int shift) {
        long h = SeededNoise.mix(seed ^ 0x57494e444f57L);
        return ((int) (h >>> shift & 1023) - 512) * EDGE;
    }

    /** Sums the first harmonic of points' positions within a period, along x and along z. */
    static final class Folding {
        private final double period;
        private double cx, sx, cz, sz, total;

        Folding(double period) {
            this.period = period;
        }

        void add(double x, double z) {
            double a = 2 * Math.PI * (x - period * Math.floor(x / period)) / period;
            double b = 2 * Math.PI * (z - period * Math.floor(z / period)) / period;
            cx += Math.cos(a);
            sx += Math.sin(a);
            cz += Math.cos(b);
            sz += Math.sin(b);
            total++;
        }

        /** 0 where positions fall anywhere in the period, 1 where they all fall on one place. */
        double strength() {
            return total == 0 ? 0 : (Math.hypot(cx, sx) + Math.hypot(cz, sz)) / (2 * total);
        }
    }

    // ---- links --------------------------------------------------------------------------------

    /** A level is a quarter of the deep realms; the Upper Infernal Deep is the second from below. */
    private static final int LEVEL = (CollapseChambers.TOP - CollapseChambers.WORLD_FLOOR) / 4;

    private static final int UI_LOW = CollapseChambers.WORLD_FLOOR + LEVEL, DEEP = LEVEL;
    private static final int SPAN = 1024;

    private static final int MELT = 1, GAS = 2, CHAMBER = 4, OTHER = 8, LAVA = 16, SEEN = 32;
    private static final int WHO = MELT | GAS | CHAMBER | OTHER;

    static void links(Members combined, long[] seeds, File out, int[] at) throws IOException {
        StringBuilder report = new StringBuilder();
        say(
                report,
                f(
                        "%s: Upper Infernal open space, windows %d across, 6-neighbour components",
                        combined.name(), SPAN));
        // gas joined, gas, chamber joined, chamber, ten largest, open; then the same dry
        long[] total = new long[12];
        for (long seed : seeds) {
            byte[] cells = attribute(combined, seed);
            write(cells, out, seed);
            if (at != null) {
                int x = at[0] - corner(seed, 0), z = at[1] - corner(seed, 20);
                if (x < 0 || x >= SPAN || z < 0 || z >= SPAN)
                    throw new IllegalArgumentException(
                            "at= lies outside seed " + seed + "'s window");
                File file = new File(out, "section-at-" + seed + ".png");
                draw(cells, x - WIDE / 2, Math.clamp(z - SLAB / 2, 0, SPAN - SLAB), file);
            }
            long[] wet = fill(cells, false);
            for (int i = 0; i < cells.length; i++) cells[i] &= ~SEEN;
            long[] dry = fill(cells, true);
            say(report, f("seed %d: %s", seed, shares(wet)));
            say(report, f("seed %d dry only: %s", seed, shares(dry)));
            for (int i = 0; i < 6; i++) {
                total[i] += wet[i];
                total[i + 6] += dry[i];
            }
        }
        say(report, "all seeds: " + shares(Arrays.copyOfRange(total, 0, 6)));
        say(report, "all seeds dry only: " + shares(Arrays.copyOfRange(total, 6, 12)));
        Files.writeString(out.toPath().resolve("links.txt"), report);
    }

    private static String shares(long[] v) {
        return f(
                "gas joined to a channel %.0f%% of %d cells, chambers %.0f%% of %d,"
                        + " ten largest components %.0f%% of %d open",
                percent(v[0], v[1]), v[1], percent(v[2], v[3]), v[3], percent(v[4], v[5]), v[5]);
    }

    private static double percent(long part, long whole) {
        return whole == 0 ? 0 : 100.0 * part / whole;
    }

    private static int at(int x, int y, int z) {
        return (y * SPAN + z) * SPAN + x;
    }

    /** Every cell of the level with the members that opened it, and whether lava fills it. */
    private static byte[] attribute(Members combined, long seed) {
        List<DeepCaves.Member> parts = combined.parts();
        int[] bits = new int[parts.size()];
        for (int i = 0; i < bits.length; i++) {
            CaveType type = parts.get(i).type();
            bits[i] =
                    type instanceof MeltChannels
                            ? MELT
                            : type instanceof PackedCells
                                    ? GAS
                                    : type instanceof CollapseChambers ? CHAMBER : OTHER;
        }
        byte[] cells = new byte[SPAN * SPAN * DEEP];
        int x0 = corner(seed, 0), z0 = corner(seed, 20), across = SPAN / EDGE;
        ThreadLocal<CaveType.Carver[]> carvers =
                ThreadLocal.withInitial(
                        () ->
                                parts.stream()
                                        .map(m -> m.type().open(seed))
                                        .toArray(CaveType.Carver[]::new));
        IntStream.range(0, across * across)
                .parallel()
                .forEach(
                        i -> {
                            byte[] box = new byte[CaveType.CELLS];
                            int bx = i % across * EDGE, bz = i / across * EDGE;
                            for (int by = 0; by < DEEP; by += EDGE) {
                                for (int p = 0; p < bits.length; p++) {
                                    if (!parts.get(p).meets(UI_LOW + by)) continue;
                                    carvers.get()[p].carve(x0 + bx, UI_LOW + by, z0 + bz, box);
                                    for (int c = 0; c < CaveType.CELLS; c++) {
                                        if (!CaveType.open(box[c])) continue;
                                        int y = by + (c >> 8);
                                        int here = at(bx + (c & 15), y, bz + (c >> 4 & 15));
                                        int wet =
                                                UI_LOW + y < DeepCaves.lavaBelow(UI_LOW + y)
                                                        ? LAVA
                                                        : 0;
                                        cells[here] |= (byte) (bits[p] | wet);
                                    }
                                }
                            }
                        });
        return cells;
    }

    private static long[] fill(byte[] cells, boolean dry) {
        long gas = 0, gasJoined = 0, chamber = 0, chamberJoined = 0, open = 0;
        List<Integer> sizes = new ArrayList<>();
        int[] queue = new int[1 << 20];
        for (int start = 0; start < cells.length; start++) {
            if (!passable(cells[start], dry)) continue;
            cells[start] |= SEEN;
            queue[0] = start;
            int head = 0, tail = 1, who = 0, g = 0, c = 0;
            while (head < tail) {
                int i = queue[head++], b = cells[i];
                who |= b;
                if ((b & GAS) != 0) g++;
                if ((b & CHAMBER) != 0) c++;
                if (tail + 6 > queue.length) queue = Arrays.copyOf(queue, queue.length * 2);
                int x = i % SPAN, z = i / SPAN % SPAN, y = i / (SPAN * SPAN);
                if (x > 0) tail = visit(cells, i - 1, dry, queue, tail);
                if (x < SPAN - 1) tail = visit(cells, i + 1, dry, queue, tail);
                if (z > 0) tail = visit(cells, i - SPAN, dry, queue, tail);
                if (z < SPAN - 1) tail = visit(cells, i + SPAN, dry, queue, tail);
                if (y > 0) tail = visit(cells, i - SPAN * SPAN, dry, queue, tail);
                if (y < DEEP - 1) tail = visit(cells, i + SPAN * SPAN, dry, queue, tail);
            }
            sizes.add(tail);
            open += tail;
            gas += g;
            chamber += c;
            if ((who & MELT) != 0) {
                gasJoined += g;
                chamberJoined += c;
            }
        }
        sizes.sort((a, b) -> b - a);
        long largest = 0;
        for (int i = 0; i < Math.min(10, sizes.size()); i++) largest += sizes.get(i);
        return new long[] {gasJoined, gas, chamberJoined, chamber, largest, open};
    }

    private static boolean passable(byte cell, boolean dry) {
        return (cell & WHO) != 0 && (cell & SEEN) == 0 && !(dry && (cell & LAVA) != 0);
    }

    private static int visit(byte[] cells, int i, boolean dry, int[] queue, int tail) {
        if (!passable(cells[i], dry)) return tail;
        cells[i] |= SEEN;
        queue[tail] = i;
        return tail + 1;
    }

    /** Which members' colour a set of bits takes: channels over gas over chambers over the rest. */
    private static int rank(int bits) {
        return (bits & MELT) != 0
                ? 4
                : (bits & GAS) != 0 ? 3 : (bits & CHAMBER) != 0 ? 2 : (bits & OTHER) != 0 ? 1 : 0;
    }

    private static final int[] COLOURS = {0x1c1a19, 0x77716b, 0x4f9dff, 0x6fd36f, 0xff5a36};

    /** Two parts of the first colour to one of the second. */
    private static int blend(int a, int b) {
        int mixed = 0;
        for (int shift = 0; shift <= 16; shift += 8)
            mixed |= (2 * (a >> shift & 255) + (b >> shift & 255)) / 3 << shift;
        return mixed;
    }

    /** The whole plan, and two sections through the places where channels meet gas and chambers. */
    private static void write(byte[] cells, File out, long seed) throws IOException {
        BufferedImage plan = new BufferedImage(SPAN, SPAN, BufferedImage.TYPE_INT_RGB);
        for (int z = 0; z < SPAN; z++)
            for (int x = 0; x < SPAN; x++) {
                int column = 0;
                for (int y = 0; y < DEEP; y++) column |= cells[at(x, y, z)];
                // Gas and halls lie on top, or the channels they join would hide them.
                int above = (column & GAS) != 0 ? 3 : (column & CHAMBER) != 0 ? 2 : rank(column);
                int colour = COLOURS[above];
                if ((column & MELT) != 0 && above < 4) colour = blend(colour, COLOURS[4]);
                plan.setRGB(x, z, colour);
            }
        ImageIO.write(plan, "png", new File(out, "plan-" + seed + ".png"));
        section(cells, GAS, new File(out, "section-gas-" + seed + ".png"));
        section(cells, CHAMBER, new File(out, "section-chamber-" + seed + ".png"));
    }

    private static final int WIDE = 384, SLAB = 32, BIN = 64;

    /** A slab, seen from the side, where the most cells of one kind lie against a channel. */
    private static void section(byte[] cells, int kind, File file) throws IOException {
        int[] touches = new int[SPAN / SLAB * (SPAN / BIN)];
        for (int y = 0; y < DEEP; y++)
            for (int z = 0; z < SPAN; z++)
                for (int x = 0; x < SPAN - 1; x++) {
                    int a = cells[at(x, y, z)], b = cells[at(x + 1, y, z)];
                    if ((a & kind) != 0 && (b & MELT) != 0 || (b & kind) != 0 && (a & MELT) != 0)
                        touches[z / SLAB * (SPAN / BIN) + x / BIN]++;
                }
        int best = 0;
        for (int i = 1; i < touches.length; i++) if (touches[i] > touches[best]) best = i;
        int z0 = best / (SPAN / BIN) * SLAB;
        draw(cells, best % (SPAN / BIN) * BIN + BIN / 2 - WIDE / 2, z0, file);
    }

    private static void draw(byte[] cells, int left, int z0, File file) throws IOException {
        int x0 = Math.clamp(left, 0, SPAN - WIDE);
        BufferedImage image = new BufferedImage(WIDE, DEEP, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < DEEP; y++)
            for (int x = 0; x < WIDE; x++) {
                // The nearest open cell into the slab, shaded by its depth.
                int colour = COLOURS[0];
                for (int z = z0; z < z0 + SLAB; z++) {
                    int rank = rank(cells[at(x0 + x, y, z)]);
                    if (rank == 0) continue;
                    colour = shade(COLOURS[rank], 1.0 - 0.015 * (z - z0));
                    break;
                }
                image.setRGB(x, DEEP - 1 - y, colour);
            }
        BufferedImage large = new BufferedImage(WIDE * 3, DEEP * 3, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = large.createGraphics();
        g.drawImage(image, 0, 0, WIDE * 3, DEEP * 3, null);
        g.dispose();
        ImageIO.write(large, "png", file);
    }

    private static int shade(int colour, double k) {
        int r = (int) ((colour >> 16 & 255) * k), g = (int) ((colour >> 8 & 255) * k);
        return r << 16 | g << 8 | (int) ((colour & 255) * k);
    }
}
