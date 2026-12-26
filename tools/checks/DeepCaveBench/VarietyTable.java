package cc.orthrus.riven.worldgen;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;

/**
 * One table of the numbers that judge the varied caves, a base candidate beside another over the
 * same places, level by level: what {@link DeepCaveBench} counts in its windows, the placement and
 * forms of halls, {@link VarietyBench}'s region spread and level guess, and the cost a cube.
 */
final class VarietyTable {
    private static final int EDGE = CaveType.EDGE;
    private static final int LEVELS = 4;
    private static final String[] NAMES = {
        "Upper Beneath", "Lower Beneath", "Upper Infernal", "Lowest Infernal"
    };

    /** A solid piece of fewer blocks than this that touches no other solid is floating rock. */
    static final int FLOATING = 200;

    /** A walk region of fewer floors than this is a block top; of this many or more, wide. */
    static final int TOP_AREA = 6, WIDE_AREA = 64;

    /** Halls are read over a square this wide, their neighbours from this far inside it. */
    private static final int SPAN = 8192, MARGIN = 1024;

    private static final int NEIGHBOURS = 4, SCATTERS = 20;

    private VarietyTable() {}

    /** What one level of a window holds. Counts, so that windows add up. */
    static final class Tally {
        long blocks, open, floor, walkable, floorNoTops, walkableNoTops, wide;
        long lethal, severe, lavaFalls, floating, floatingBlocks;
        final long[] clear = new long[5];

        void add(Tally o) {
            blocks += o.blocks;
            open += o.open;
            floor += o.floor;
            walkable += o.walkable;
            floorNoTops += o.floorNoTops;
            walkableNoTops += o.walkableNoTops;
            wide += o.wide;
            lethal += o.lethal;
            severe += o.severe;
            lavaFalls += o.lavaFalls;
            floating += o.floating;
            floatingBlocks += o.floatingBlocks;
            for (int k = 0; k < clear.length; k++) clear[k] += o.clear[k];
        }
    }

    // ---- floating rock ------------------------------------------------------------------------

    /**
     * Counts the floating pieces of a window, each in the level of the block it was found by. The
     * cells are indexed (y * size + z) * size + x, y up from the world floor. A piece that reaches a
     * side of the window may carry on beyond it, and one at the world floor or the realm's top hangs
     * on the rock outside, so neither counts.
     */
    static void floating(byte[] cells, int size, int high, Tally[] levels) {
        BitSet seen = new BitSet(cells.length), held = new BitSet(cells.length);
        int[] piece = new int[FLOATING + 6];
        int[] step = {-1, 1, -size, size, -size * size, size * size};
        for (int start = 0; start < cells.length; start++) {
            // Every floating piece touches an open cell, so only those blocks start a search.
            if (seen.get(start) || CaveType.open(cells[start])) continue;
            if (!besideOpen(cells, size, high, start, step)) continue;
            int count = 1;
            piece[0] = start;
            seen.set(start);
            boolean holds = false;
            for (int next = 0; next < count && !holds; next++) {
                int at = piece[next];
                if (onFace(at, size, high)) {
                    holds = true;
                    break;
                }
                for (int d : step) {
                    int to = at + d;
                    if (CaveType.open(cells[to])) continue;
                    if (held.get(to)) holds = true;
                    else if (!seen.get(to)) {
                        seen.set(to);
                        piece[count++] = to;
                    }
                }
                if (count >= FLOATING) holds = true;
            }
            if (holds) {
                for (int i = 0; i < count; i++) held.set(piece[i]);
                continue;
            }
            Tally level = levels[LEVELS - 1 - start / (size * size) / (high / LEVELS)];
            level.floating++;
            level.floatingBlocks += count;
        }
    }

    private static boolean onFace(int at, int size, int high) {
        int x = at % size, z = at / size % size, y = at / (size * size);
        return x == 0 || z == 0 || y == 0 || x == size - 1 || z == size - 1 || y == high - 1;
    }

    private static boolean besideOpen(byte[] cells, int size, int high, int at, int[] step) {
        if (onFace(at, size, high)) return false;
        for (int d : step) if (CaveType.open(cells[at + d])) return true;
        return false;
    }

    // ---- halls --------------------------------------------------------------------------------

    /** A level's halls: how many, whether they sit in rows, beside a random scatter, and forms. */
    record Halls(
            int count,
            double lattice,
            double latticeRandom,
            double axis,
            double axisRandom,
            Map<String, Integer> forms) {}

    static Halls[] halls(CaveCandidate candidate, long[] seeds) {
        double[][] sums = new double[LEVELS][5];
        List<Map<String, Integer>> forms = new ArrayList<>();
        for (int level = 0; level < LEVELS; level++) forms.add(new TreeMap<>());
        for (long seed : seeds) {
            int x0 = -SPAN / 2, z0 = -SPAN / 2;
            List<CaveCandidate.Hall> all = candidate.halls(seed, x0, z0, x0 + SPAN, z0 + SPAN);
            Random random = new Random(seed);
            for (int level = 0; level < LEVELS; level++) {
                Map<Integer, List<double[]>> layers = new TreeMap<>();
                for (CaveCandidate.Hall h : all) {
                    if (3 - h.layer() / 2 != level) continue;
                    layers.computeIfAbsent(h.layer(), k -> new ArrayList<>())
                            .add(new double[] {h.x(), h.z()});
                    forms.get(level).merge(h.form(), 1, Integer::sum);
                }
                for (List<double[]> points : layers.values()) {
                    double n = points.size();
                    sums[level][0] += n;
                    sums[level][1] += n * lattice(points);
                    sums[level][3] += n * axis(points);
                    for (int s = 0; s < SCATTERS; s++) {
                        List<double[]> scatter = new ArrayList<>();
                        for (int i = 0; i < points.size(); i++)
                            scatter.add(
                                    new double[] {
                                        x0 + random.nextDouble() * SPAN,
                                        z0 + random.nextDouble() * SPAN
                                    });
                        sums[level][2] += n * lattice(scatter) / SCATTERS;
                        sums[level][4] += n * axis(scatter) / SCATTERS;
                    }
                }
            }
        }
        Halls[] halls = new Halls[LEVELS];
        for (int level = 0; level < LEVELS; level++) {
            double[] s = sums[level];
            double n = Math.max(1, s[0]);
            halls[level] =
                    new Halls((int) s[0], s[1] / n, s[2] / n, s[3] / n, s[4] / n, forms.get(level));
        }
        return halls;
    }

    /** How strongly hall centres follow their position within a plan cell of the chambers. */
    private static double lattice(List<double[]> points) {
        CaveMeasures.Folding folding = new CaveMeasures.Folding(CollapseChambers.CELL);
        for (double[] p : points) folding.add(p[0], p[1]);
        return folding.strength();
    }

    /**
     * The mean cos(4a) of the directions a from a hall to its nearest neighbours: 1 where they lie
     * along the axes as on a grid, about 0 where they lie anywhere. It does not depend on a spacing.
     */
    private static double axis(List<double[]> points) {
        double edge = SPAN / 2 - MARGIN, sum = 0;
        int counted = 0;
        for (double[] p : points) {
            if (Math.abs(p[0]) > edge || Math.abs(p[1]) > edge) continue;
            double[] nearest = new double[NEIGHBOURS], turn = new double[NEIGHBOURS];
            java.util.Arrays.fill(nearest, Double.MAX_VALUE);
            for (double[] q : points) {
                if (q == p) continue;
                double dx = q[0] - p[0], dz = q[1] - p[1], d = dx * dx + dz * dz;
                int k = NEIGHBOURS - 1;
                if (d >= nearest[k]) continue;
                for (; k > 0 && d < nearest[k - 1]; k--) {
                    nearest[k] = nearest[k - 1];
                    turn[k] = turn[k - 1];
                }
                nearest[k] = d;
                turn[k] = StrictMath.cos(4 * StrictMath.atan2(dz, dx));
            }
            for (int k = 0; k < NEIGHBOURS && nearest[k] < Double.MAX_VALUE; k++) {
                sum += turn[k];
                counted++;
            }
        }
        return counted == 0 ? 0 : sum / counted;
    }

    // ---- bad cases ----------------------------------------------------------------------------

    /**
     * A candidate made bad on purpose, to show that a measure sees it. specks leaves single blocks
     * hanging in the open, walls fills a grid of walls every 8 blocks, kerbs raises the same grid
     * only 2 blocks off each floor, so that the air stays joined while the floor does not, and rows
     * moves every hall to the middle of its plan cell.
     */
    static CaveCandidate bad(CaveCandidate whole, String how) {
        if (!List.of("specks", "walls", "kerbs", "rows").contains(how))
            throw new IllegalArgumentException("bad=specks, walls, kerbs or rows");
        return new CaveCandidate() {
            @Override
            public String name() {
                return whole.name() + "-bad-" + how;
            }

            @Override
            public Focus focus(long seed) {
                return whole.focus(seed);
            }

            @Override
            public List<Hall> halls(long seed, int x0, int z0, int x1, int z1) {
                List<Hall> found = whole.halls(seed, x0, z0, x1, z1);
                if (!how.equals("rows")) return found;
                int cell = CollapseChambers.CELL;
                return found.stream()
                        .map(
                                h ->
                                        new Hall(
                                                (Math.floor(h.x() / cell) + 0.5) * cell,
                                                (Math.floor(h.z() / cell) + 0.5) * cell,
                                                h.layer(),
                                                h.form()))
                        .toList();
            }

            @Override
            public Carver open(CavePlans plans) {
                Carver carver = whole.open(plans);
                if (how.equals("rows")) return carver;
                byte[] below = new byte[CELLS];
                return (x, y, z, out) -> {
                    carver.carve(x, y, z, out);
                    if (how.equals("kerbs")) {
                        carver.carve(x, y - 16, z, below);
                        kerbs(x, z, below, out);
                        return;
                    }
                    for (int c = 0; c < CELLS; c++) {
                        int bx = x + (c & 15), by = y + (c >> 8), bz = z + (c >> 4 & 15);
                        if (how.equals("walls")) {
                            if (Math.floorMod(bx, 8) == 0 || Math.floorMod(bz, 8) == 0)
                                out[c] = ROCK;
                        } else if (CaveType.open(out[c])
                                && (SeededNoise.cell(plans.seed + by, bx, bz) & 255) == 0) {
                            out[c] = RUBBLE;
                        }
                    }
                };
            }
        };
    }

    /** Walls 2 blocks high on the floors under the grid lines, read from the box and the one below. */
    private static void kerbs(int x, int z, byte[] below, byte[] out) {
        // From the top down, so that the cells below are still as carved.
        for (int c = CaveType.CELLS - 1; c >= 0; c--) {
            if (Math.floorMod(x + (c & 15), 8) != 0 && Math.floorMod(z + (c >> 4 & 15), 8) != 0)
                continue;
            byte one = c >= 256 ? out[c - 256] : below[c - 256 + CaveType.CELLS];
            byte two = c >= 512 ? out[c - 512] : below[c - 512 + CaveType.CELLS];
            if (!CaveType.open(one) || !CaveType.open(two)) out[c] = CaveType.ROCK;
        }
    }

    // ---- the table ----------------------------------------------------------------------------

    /** Counts one window of a candidate, its full report appended to the builder. */
    interface Counter {
        Tally[] count(CaveCandidate candidate, long seed, StringBuilder report);
    }

    static void write(
            CaveCandidate base,
            CaveCandidate other,
            long[] seeds,
            int size,
            Counter counter,
            File out)
            throws IOException {
        CaveCandidate[] two = {base, other};
        Tally[][] tallies = new Tally[2][LEVELS];
        for (int c = 0; c < 2; c++) {
            StringBuilder report = new StringBuilder();
            for (int level = 0; level < LEVELS; level++) tallies[c][level] = new Tally();
            for (long seed : seeds) {
                System.out.println("counting " + two[c].name() + ", seed " + seed);
                Tally[] one = counter.count(two[c], seed, report);
                for (int level = 0; level < LEVELS; level++) tallies[c][level].add(one[level]);
            }
            Files.writeString(out.toPath().resolve((c == 0 ? "base" : "other") + ".txt"), report);
        }
        System.out.println("halls");
        Halls[][] halls = {halls(base, seeds), halls(other, seeds)};
        System.out.println("region spread and level guess");
        VarietyBench.Variety variety = VarietyBench.measure(two, seeds, out);
        // Timed last, when nothing else of this run is at work.
        System.gc();
        double[][] cost = VarietyBench.paired(two, seeds[0]);

        StringBuilder t = new StringBuilder();
        t.append(
                f(
                        "%s -> %s; seeds %s; windows %d blocks across, full depth%n%n",
                        base.name(), other.name(), java.util.Arrays.toString(seeds), size));
        t.append("| measure | " + String.join(" | ", NAMES) + " |\n|---|---|---|---|---|\n");
        Row row =
                (label, cell) -> {
                    t.append("| ").append(label);
                    for (int level = 0; level < LEVELS; level++)
                        t.append(" | ").append(cell.apply(level));
                    t.append(" |\n");
                };
        row.add(
                "void, % of the level's blocks",
                k -> pair(tallies, k, x -> f("%.2f", 100.0 * x.open / x.blocks)));
        row.add(
                "size mix, % of open blocks by clearance 1-2 / 3-5 / 6-15 / 16-31 / 32+",
                k -> pair(tallies, k, VarietyTable::mix));
        row.add("standing floor, blocks", k -> pair(tallies, k, x -> f("%,d", x.floor)));
        row.add(
                "walkable, % of standing floor (largest walk region of each system)",
                k -> pair(tallies, k, x -> percent(x.walkable, x.floor)));
        row.add(
                "walkable without block tops, % of floor in walk regions of "
                        + TOP_AREA
                        + "+ blocks",
                k -> pair(tallies, k, x -> percent(x.walkableNoTops, x.floorNoTops)));
        row.add(
                "floor in walk regions of " + WIDE_AREA + "+ blocks, % of standing floor",
                k -> pair(tallies, k, x -> percent(x.wide, x.floor)));
        row.add(
                "lethal dry falls (23+) per 1,000 walkable blocks",
                k -> pair(tallies, k, x -> per(x.lethal, x.walkable)));
        row.add(
                "severe dry falls (64+) per 1,000 walkable blocks",
                k -> pair(tallies, k, x -> per(x.severe, x.walkable)));
        row.add(
                "falls of 4+ into lava per 1,000 walkable blocks",
                k -> pair(tallies, k, x -> per(x.lavaFalls, x.walkable)));
        row.add(
                "floating pieces under " + FLOATING + " blocks, pieces (blocks)",
                k -> pair(tallies, k, x -> f("%,d (%,d)", x.floating, x.floatingBlocks)));
        row.add("halls counted", k -> halls[0][k].count() + " → " + halls[1][k].count());
        row.add(
                "hall lattice: centres by position in the 256 spacing, 0-1 (random scatter)",
                k ->
                        f(
                                "%.3f (%.3f) → %.3f (%.3f)",
                                halls[0][k].lattice(),
                                halls[0][k].latticeRandom(),
                                halls[1][k].lattice(),
                                halls[1][k].latticeRandom()));
        row.add(
                "hall rows: nearest neighbours along the axes, 0 none, 1 a grid (random scatter)",
                k ->
                        f(
                                "%+.3f (%+.3f) → %+.3f (%+.3f)",
                                halls[0][k].axis(),
                                halls[0][k].axisRandom(),
                                halls[1][k].axis(),
                                halls[1][k].axisRandom()));
        row.add(
                "hall forms, % of the level's halls",
                k -> forms(halls[0][k]) + " → " + forms(halls[1][k]));
        row.add(
                "region spread, base = 1.00",
                k -> f("%.2f → %.2f", variety.spread()[0][k], variety.spread()[1][k]));
        row.add(
                "level guess, % of the level's tiles told to it",
                k ->
                        percent(variety.right()[0][k], variety.tiles())
                                + " → "
                                + percent(variety.right()[1][k], variety.tiles()));
        row.add(
                "cost, us a cube, paired (ratio)",
                k -> f("%.1f → %.1f (%.2f)", cost[k][0], cost[k][1], cost[k][1] / cost[k][0]));
        Files.writeString(out.toPath().resolve("table.md"), t);
        System.out.println(t);
    }

    private interface Row {
        void add(String label, java.util.function.IntFunction<String> cell);
    }

    private static String pair(Tally[][] t, int level, Function<Tally, String> value) {
        return value.apply(t[0][level]) + " → " + value.apply(t[1][level]);
    }

    private static String mix(Tally t) {
        long total = Math.max(1, java.util.Arrays.stream(t.clear).sum());
        return String.join(
                "/",
                IntStream.range(0, t.clear.length)
                        .mapToObj(k -> f("%.0f", 100.0 * t.clear[k] / total))
                        .toList());
    }

    private static String forms(Halls h) {
        if (h.count() == 0) return "none";
        return String.join(
                ", ",
                h.forms().entrySet().stream()
                        .map(e -> e.getKey() + " " + f("%.0f", 100.0 * e.getValue() / h.count()))
                        .toList());
    }

    private static String percent(long part, long whole) {
        return f("%.1f", whole == 0 ? 0 : 100.0 * part / whole);
    }

    private static String per(long count, long walkable) {
        return f("%.2f", 1000.0 * count / Math.max(1, walkable));
    }

    private static String f(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }
}
