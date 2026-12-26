package cc.orthrus.riven.worldgen;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.zip.CRC32C;

import javax.imageio.ImageIO;

/**
 * Measures the caves of the two deep realms offline, never in Minecraft: the generator's own {@link
 * DeepCaves}, or one of its types alone. Every candidate ({@link CaveCandidate}) is built over the
 * same full-depth windows, one per seed, and gets the same images, numbers and purity checks.
 *
 * <pre>
 * DeepCaveBench [candidate=varied] [out=.local/deep-caves] [seeds=8675309,2485331,101]
 *               [size=640] [long] [without=NAME,NAME] [break=order|border]
 *               [links [at=X,Z]]
 * DeepCaveBench table [without=NAME,NAME] [bad=specks|walls|kerbs|rows]
 * DeepCaveBench variety|pictures|maps|paired candidate=NAME [without=NAME] [levels=N,N] [at=X,Z]
 * DeepCaveBench shifted
 * </pre>
 *
 * long measures five seeds and windows of 1,024 blocks. Images show the middle 384 blocks. break
 * wraps the candidate in one that breaks the named rule, and the run must fail. Every measuring run
 * without one of those options also proves that on a copy: the order check must reject a candidate
 * that keeps state between boxes, the border check one that depends on its box.
 *
 * <p>The candidate varied is all the types merged, as the generator carves them, and
 * varied-at-shaft the same at a great shaft; without= leaves the named types out of either.
 *
 * <p>table sets the named candidate beside itself with without= or bad= applied, over the same
 * windows, and writes one markdown table ({@link VarietyTable}); bad= spoils it on purpose, to
 * show that the measures see it. variety, pictures, maps and paired set varied beside the
 * candidate.
 *
 * <p>links runs {@link CaveMeasures}' measure instead, over windows of its own (merged types only):
 * how much of the Upper Infernal gas and chamber space is joined to a melt channel, and at= adds a
 * section through one point. Any other option is rejected.
 *
 * <p>shifted measures nothing: it runs {@link ShiftedBoxes}, the gate's check that boxes off the cube
 * grid hold what the cubes hold.
 *
 * <p>A candidate whose features are too rare for those windows names a focus: its windows are
 * centred there, two more sheets show the focus's whole height in section and plan, and the cost
 * is also taken at the focus and far from it.
 */
public final class DeepCaveBench {
    private static final int FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int HEIGHT = CollapseChambers.TOP - FLOOR;

    /** Side of the part of a window that the images show. */
    private static final int VIEW = 384;

    private static final int EDGE = CaveType.EDGE, BAND = 32;

    /** Fall heights in blocks: the last safe one, the first lethal and severe (riven-cave-decor). */
    private static final int SAFE = 3, LETHAL = 23, SEVERE = 64;

    private static final String[] LEVELS = {
        "Upper Beneath", "Lower Beneath", "Upper Infernal Deep", "Lowest Infernal Deep"
    };
    private static final int LEVEL = HEIGHT / LEVELS.length;

    /** Clearance classes by their lower bound in blocks. */
    private static final int[] CLEAR = {1, 3, 6, 16, 32};

    private static final String[] CLEAR_NAMES = {"1-2", "3-5", "6-15", "16-31", "32+"};

    /** Blocks looked along each axis for clearance, enough to tell the widest class. */
    private static final int LOOK = 48;

    private static final Set<String> OPTIONS =
            Set.of(
                    "candidate",
                    "out",
                    "seeds",
                    "size",
                    "long",
                    "without",
                    "break",
                    "links",
                    "at",
                    "table",
                    "bad",
                    "variety",
                    "pictures",
                    "maps",
                    "paired",
                    "levels",
                    "shifted");

    private static final Map<String, CaveCandidate> CANDIDATES = new TreeMap<>();

    static {
        for (DeepCaves.Member member : DeepCaves.MEMBERS)
            CANDIDATES.put(Members.name(member), Members.alone(member));
        for (boolean atShaft : new boolean[] {false, true}) {
            Members all = Members.all(atShaft, Set.of());
            CANDIDATES.put(all.name(), all);
        }
    }

    public static void main(String[] args) throws IOException {
        System.setProperty("java.awt.headless", "true");
        Map<String, String> options = new HashMap<>();
        for (String a : args) {
            int eq = a.indexOf('=');
            String key = eq < 0 ? a : a.substring(0, eq);
            if (!OPTIONS.contains(key))
                throw new IllegalArgumentException(
                        "Unknown option " + a + ": " + new TreeSet<>(OPTIONS));
            options.put(key, eq < 0 ? "" : a.substring(eq + 1));
        }
        if (options.containsKey("shifted")) {
            if (options.size() > 1) throw new IllegalArgumentException("shifted takes no options");
            if (!ShiftedBoxes.run()) System.exit(1);
            return;
        }
        boolean full = options.containsKey("long");
        boolean table = options.containsKey("table");
        CaveCandidate named = CANDIDATES.get(options.getOrDefault("candidate", "varied"));
        if (named == null) throw new IllegalArgumentException("Candidates: " + CANDIDATES.keySet());
        CaveCandidate candidate = named;
        if (options.containsKey("without")) {
            if (!(named instanceof Members all))
                throw new IllegalArgumentException("without= needs candidate=varied[-at-shaft]");
            candidate =
                    Members.all(
                            all.atShaft(),
                            new TreeSet<>(List.of(options.get("without").split(","))));
        }
        long[] seeds =
                Arrays.stream(
                                options.getOrDefault(
                                                "seeds",
                                                "8675309,2485331,101" + (full ? ",-991,42" : ""))
                                        .split(","))
                        .mapToLong(Long::parseLong)
                        .toArray();
        if (options.containsKey("links")) {
            if (!(candidate instanceof Members combined))
                throw new IllegalArgumentException("links needs candidate=varied[-at-shaft]");
            File measured =
                    new File(options.getOrDefault("out", ".local/deep-caves"), candidate.name());
            Files.createDirectories(measured.toPath());
            CaveMeasures.links(
                    combined,
                    seeds,
                    measured,
                    options.containsKey("at") ? numbers(options.get("at")) : null);
            return;
        }
        if (options.containsKey("variety")
                || options.containsKey("pictures")
                || options.containsKey("maps")
                || options.containsKey("paired")) {
            File shown = new File(options.getOrDefault("out", ".local/deep-caves"), "variety");
            Files.createDirectories(shown.toPath());
            CaveCandidate[] two = {CANDIDATES.get("varied"), candidate};
            if (options.containsKey("paired")) VarietyBench.paired(two, seeds[0]);
            else if (options.containsKey("variety")) VarietyBench.measure(two, seeds, shown);
            else {
                int[] at = numbers(options.getOrDefault("at", "0,0"));
                int[] levels = numbers(options.getOrDefault("levels", "0,1,2,3"));
                if (options.containsKey("maps"))
                    VarietyBench.maps(two, seeds[0], at[0], at[1], levels, shown);
                else VarietyBench.pictures(two, seeds[0], at[0], at[1], levels, shown);
            }
            return;
        }
        int size = Integer.parseInt(options.getOrDefault("size", full ? "1024" : "640"));
        if (size % 32 != 0 || size < VIEW || size > 1024)
            throw new IllegalArgumentException("size is a multiple of 32 from 384 to 1024");
        if (table) {
            CaveCandidate after = candidate;
            if (options.containsKey("bad")) after = VarietyTable.bad(after, options.get("bad"));
            if (after == named)
                throw new IllegalArgumentException("table needs without= or bad= to compare with");
            File shown =
                    new File(
                            options.getOrDefault("out", ".local/deep-caves"),
                            "table/" + after.name());
            Files.createDirectories(shown.toPath());
            int width = size;
            VarietyTable.write(
                    named,
                    after,
                    seeds,
                    size,
                    (c, seed, report) -> measure(new Window(c, seed, width), report),
                    shown);
            return;
        }
        File out = new File(options.getOrDefault("out", ".local/deep-caves"), candidate.name());
        Files.createDirectories(out.toPath());
        if (options.containsKey("break")) candidate = broken(candidate, options.get("break"));

        StringBuilder report = new StringBuilder();
        Sheet sections = new Sheet(seeds.length, LEVELS.length, VIEW, LEVEL);
        Sheet plans = new Sheet(seeds.length, LEVELS.length, VIEW, VIEW);
        boolean pure = true;
        boolean focused = candidate.focus(seeds[0]) != null;
        Sheet cuts =
                focused ? new Sheet(seeds.length, 2, VIEW, focusRows(candidate, seeds[0])) : null;
        Sheet slices = focused ? new Sheet(seeds.length, SLICES.length, VIEW, VIEW) : null;
        for (int s = 0; s < seeds.length; s++) {
            Window w = new Window(candidate, seeds[s], size);
            CRC32C digest = new CRC32C();
            digest.update(w.cells);
            say(report, f("seed %d cells digest %08x", w.seed, digest.getValue()));
            if (w.focus != null) say(report, w.focus.note());
            List<String> faults = purity(w, candidate, full ? 12000 : 3000);
            for (String fault : faults) say(report, "FAILED seed " + w.seed + ": " + fault);
            pure &= faults.isEmpty();
            int measured = report.length();
            measure(w, report);
            System.out.print(report.substring(measured));
            draw(w, s, out, sections, plans);
            if (w.focus != null) drawFocus(w, s, cuts, slices);
        }
        cost(candidate, seeds[0], size, report);
        if (focused) {
            focusCost(candidate, seeds[0], report);
            cuts.write(candidate.name() + ": whole height", out, "sheet-focus-sections.png");
            slices.write(
                    candidate.name() + ": slices, seen from above", out, "sheet-focus-plans.png");
        }
        sections.write(candidate.name() + ": vertical cutaways", out, "sheet-sections.png");
        plans.write(
                candidate.name() + ": horizontal cutaways, seen from above",
                out,
                "sheet-plans.png");
        if (!options.containsKey("break")) pure &= selfTest(candidate, seeds[0], report);
        say(report, pure ? "order and border checks passed" : "order or border check FAILED");
        Files.writeString(out.toPath().resolve("report.txt"), report);
        System.out.println("images and report in " + out);
        if (!pure) System.exit(1);
    }

    private static int[] numbers(String list) {
        return Arrays.stream(list.split(",")).mapToInt(Integer::parseInt).toArray();
    }

    private static void say(StringBuilder report, String line) {
        report.append(line).append('\n');
        System.out.println(line);
    }

    private static String f(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }

    /** One seed's full-depth block of cells, built cube by cube on every processor. */
    static final class Window {
        final long seed;
        final int size, x0, z0;
        final byte[] cells;
        final RealmMap realms;
        final CaveCandidate.Focus focus;

        Window(CaveCandidate candidate, long seed, int size) {
            this.seed = seed;
            this.size = size;
            // Each seed looks at its own place, fixed for every candidate.
            long h = SeededNoise.mix(seed ^ 0x57494e444f57L);
            focus = candidate.focus(seed);
            x0 =
                    focus == null
                            ? ((int) (h & 1023) - 512) * EDGE
                            : Math.floorDiv(focus.x() - size / 2, EDGE) * EDGE;
            z0 =
                    focus == null
                            ? ((int) (h >>> 20 & 1023) - 512) * EDGE
                            : Math.floorDiv(focus.z() - size / 2, EDGE) * EDGE;
            cells = new byte[size * size * HEIGHT];
            realms = new RealmMap(seed, TerrainHeightReference.DEFAULT);
            int across = size / EDGE;
            ThreadLocal<CaveType.Carver> carvers =
                    ThreadLocal.withInitial(() -> candidate.open(seed));
            IntStream.range(0, across * across)
                    .parallel()
                    .forEach(
                            i -> {
                                byte[] box = new byte[CaveType.CELLS];
                                int bx = i % across * EDGE, bz = i / across * EDGE;
                                for (int by = 0; by < HEIGHT; by += EDGE) {
                                    carvers.get().carve(x0 + bx, FLOOR + by, z0 + bz, box);
                                    for (int ly = 0; ly < EDGE; ly++)
                                        for (int lz = 0; lz < EDGE; lz++)
                                            System.arraycopy(
                                                    box,
                                                    CaveType.index(0, ly, lz),
                                                    cells,
                                                    at(bx, by + ly, bz + lz),
                                                    EDGE);
                                }
                            });
        }

        /** Position of a cell; y counts up from the world floor. */
        int at(int x, int y, int z) {
            return (y * size + z) * size + x;
        }

        byte get(int x, int y, int z) {
            return cells[at(x, y, z)];
        }

        boolean open(int x, int y, int z) {
            return x >= 0
                    && z >= 0
                    && y >= 0
                    && x < size
                    && z < size
                    && y < HEIGHT
                    && CaveType.open(get(x, y, z));
        }

        TerrainBlock rock(int x, int y, int z, double[] tops) {
            realms.tops(x0 + x, z0 + z, tops);
            return realms.block(x0 + x, FLOOR + y, z0 + z, tops, CRUST);
        }
    }

    private static final TerrainBlock CRUST = TerrainBlock.of("rock.gabbro");

    // ---- purity -------------------------------------------------------------------------------

    /** Rebuilds boxes in other orders and off the cube grid; what differs from the window. */
    private static List<String> purity(Window w, CaveCandidate candidate, int boxes) {
        Random random = new Random(w.seed);
        int across = w.size / EDGE, down = HEIGHT / EDGE;
        // Cubes that hold a cave boundary, where a fault shows, and as many taken anywhere.
        List<int[]> cubes = new ArrayList<>();
        for (int tries = 0; tries < boxes * 40 && cubes.size() < boxes; tries++) {
            int[] c = {
                random.nextInt(across) * EDGE,
                random.nextInt(down) * EDGE,
                random.nextInt(across) * EDGE
            };
            if ((cubes.size() & 1) == 0 || mixed(w, c)) cubes.add(c);
        }
        List<String> faults = new ArrayList<>();
        CaveType.Carver shared = candidate.open(w.seed);
        compare(w, shared, cubes, "cubes in shuffled order", faults);
        java.util.Collections.reverse(cubes);
        compare(w, shared, cubes, "the same cubes backwards", faults);
        int cold = 0;
        for (int[] c : cubes.subList(0, Math.min(200, cubes.size())))
            if (differs(w, candidate.open(w.seed), c)) cold++;
        if (cold > 0) faults.add("order: " + cold + " of 200 cubes differ from a fresh carver");
        List<int[]> offset = new ArrayList<>();
        for (int[] c : cubes) {
            int[] o = c.clone();
            for (int k = 0; k < 3; k++) {
                int limit = (k == 1 ? HEIGHT : w.size) - EDGE;
                o[k] = Math.min(limit, o[k] + 1 + random.nextInt(EDGE - 1));
            }
            offset.add(o);
        }
        compare(w, candidate.open(w.seed), offset, "boxes across cube borders", faults);
        return faults;
    }

    private static boolean mixed(Window w, int[] c) {
        boolean open = CaveType.open(w.get(c[0], c[1], c[2]));
        for (int k = 1; k < 64; k++) {
            int x = c[0] + (k & 3) * 5, y = c[1] + (k >> 2 & 3) * 5, z = c[2] + (k >> 4) * 5;
            if (CaveType.open(w.get(x, y, z)) != open) return true;
        }
        return false;
    }

    private static void compare(
            Window w, CaveType.Carver carver, List<int[]> boxes, String what, List<String> faults) {
        int wrong = 0;
        for (int[] c : boxes) if (differs(w, carver, c)) wrong++;
        if (wrong > 0)
            faults.add(
                    (what.startsWith("boxes") ? "border: " : "order: ")
                            + f("%d of %d %s differ", wrong, boxes.size(), what));
    }

    private static boolean differs(Window w, CaveType.Carver carver, int[] c) {
        byte[] box = new byte[CaveType.CELLS];
        carver.carve(w.x0 + c[0], FLOOR + c[1], w.z0 + c[2], box);
        for (int ly = 0; ly < EDGE; ly++)
            for (int lz = 0; lz < EDGE; lz++) {
                int from = w.at(c[0], c[1] + ly, c[2] + lz), b = CaveType.index(0, ly, lz);
                if (!Arrays.equals(w.cells, from, from + EDGE, box, b, b + EDGE)) return true;
            }
        return false;
    }

    /** The candidate with one rule broken, as a careless one would break it. */
    private static CaveCandidate broken(CaveCandidate whole, String rule) {
        boolean order = rule.equals("order");
        if (!order && !rule.equals("border"))
            throw new IllegalArgumentException("break=order or break=border");
        return new CaveCandidate() {
            @Override
            public String name() {
                return whole.name();
            }

            @Override
            public Focus focus(long seed) {
                return whole.focus(seed);
            }

            @Override
            public Carver open(CavePlans plans) {
                Carver carver = whole.open(plans);
                long seed = plans.seed;
                Random kept = new Random(seed);
                return (x, y, z, out) -> {
                    carver.carve(x, y, z, out);
                    // order: a generator carried from box to box. border: one seeded by the box.
                    Random random = order ? kept : new Random(SeededNoise.cell(seed + y, x, z));
                    for (int i = 0; i < CELLS; i++)
                        if (out[i] == AIR && random.nextInt(50) == 0) out[i] = RUBBLE;
                };
            }
        };
    }

    /** Each check must reject the candidate that breaks its rule. */
    private static boolean selfTest(CaveCandidate candidate, long seed, StringBuilder report) {
        boolean good = true;
        for (String rule : new String[] {"order", "border"}) {
            CaveCandidate bad = broken(candidate, rule);
            List<String> faults = purity(new Window(bad, seed, VIEW), bad, 600);
            boolean caught = faults.stream().anyMatch(x -> x.startsWith(rule));
            boolean alone =
                    rule.equals("order") || faults.stream().noneMatch(x -> x.startsWith("order"));
            say(
                    report,
                    "self-test, broken "
                            + rule
                            + (caught && alone ? ": rejected as it must be, " : ": NOT CAUGHT, ")
                            + faults);
            good &= caught && alone;
        }
        return good;
    }

    // ---- numbers ------------------------------------------------------------------------------

    /**
     * The open runs of a window two or more blocks tall, column by column, joined into systems a
     * player can pass through (neighbouring runs share two blocks of height) and into regions
     * walkable without building (floors one step apart).
     */
    private static final class Runs {
        final int size;
        final int[] first;
        int[] low = new int[1 << 16], high = new int[1 << 16];
        final int[] system, walk;

        Runs(Window w) {
            size = w.size;
            first = new int[size * size + 1];
            int n = 0;
            for (int z = 0; z < size; z++)
                for (int x = 0; x < size; x++) {
                    first[z * size + x] = n;
                    for (int y = 0; y < HEIGHT; y++) {
                        if (!w.open(x, y, z)) continue;
                        int from = y;
                        while (w.open(x, y, z)) y++;
                        if (y - from < 2) continue;
                        if (n == low.length) {
                            low = Arrays.copyOf(low, n * 2);
                            high = Arrays.copyOf(high, n * 2);
                        }
                        low[n] = from;
                        high[n++] = y;
                    }
                }
            first[size * size] = n;
            system = IntStream.range(0, n).toArray();
            walk = system.clone();
            each(
                    (a, b) -> {
                        join(system, a, b);
                        int step = Math.abs(low[a] - low[b]), top = Math.min(high[a], high[b]);
                        if (step <= 1 && top - Math.max(low[a], low[b]) >= 2 && dry(w, a, b))
                            join(walk, a, b);
                    });
        }

        /** Column of each run, found from the index of first runs. */
        int column(int run) {
            int at = Arrays.binarySearch(first, run);
            if (at < 0) return -at - 2;
            while (at + 1 < first.length && first[at + 1] == run) at++;
            return at;
        }

        byte floor(Window w, int run) {
            int c = column(run);
            return w.get(c % size, low[run], c / size);
        }

        private boolean dry(Window w, int a, int b) {
            return floor(w, a) != CaveType.LAVA && floor(w, b) != CaveType.LAVA;
        }

        /** Every pair of runs in columns side by side that a player fits between. */
        void each(Pair pair) {
            for (int c = 0; c < size * size; c++)
                for (int side = 0; side < 2; side++) {
                    if (side == 0 ? c % size == size - 1 : c / size == size - 1) continue;
                    int o = c + (side == 0 ? 1 : size);
                    for (int a = first[c], b = first[o]; a < first[c + 1] && b < first[o + 1]; ) {
                        if (Math.min(high[a], high[b]) - Math.max(low[a], low[b]) >= 2)
                            pair.accept(a, b);
                        if (high[a] < high[b]) a++;
                        else b++;
                    }
                }
        }

        static int root(int[] set, int i) {
            while (set[i] != i) i = set[i] = set[set[i]];
            return i;
        }

        static void join(int[] set, int a, int b) {
            a = root(set, a);
            b = root(set, b);
            if (a < b) set[b] = a;
            else set[a] = b;
        }
    }

    private interface Pair {
        void accept(int a, int b);
    }

    private static VarietyTable.Tally[] measure(Window w, StringBuilder report) {
        int size = w.size;
        VarietyTable.Tally[] tally = new VarietyTable.Tally[LEVELS.length];
        Arrays.setAll(tally, k -> new VarietyTable.Tally());
        VarietyTable.floating(w.cells, size, HEIGHT, tally);
        long[] bands = new long[HEIGHT / BAND], lava = new long[LEVELS.length];
        long[] loose = new long[LEVELS.length], unstable = new long[LEVELS.length];
        for (int y = 0; y < HEIGHT; y++)
            for (int z = 0; z < size; z++)
                for (int x = 0; x < size; x++) {
                    byte cell = w.get(x, y, z);
                    if (cell == CaveType.UNSTABLE) unstable[level(y)]++;
                    if (!CaveType.open(cell)) continue;
                    bands[y / BAND]++;
                    if (cell != CaveType.LAVA && cell != CaveType.WATER) continue;
                    if (cell == CaveType.LAVA) lava[level(y)]++;
                    if (air(w, x - 1, y, z)
                            || air(w, x + 1, y, z)
                            || air(w, x, y, z - 1)
                            || air(w, x, y, z + 1)
                            || air(w, x, y - 1, z)) loose[level(y)]++;
                }
        int[] hollow = new int[LEVELS.length];
        for (int y = 0; y < HEIGHT; y += EDGE)
            for (int z = 0; z < size; z += EDGE)
                for (int x = 0; x < size; x += EDGE) if (hollow(w, x, y, z)) hollow[level(y)]++;
        Runs runs = new Runs(w);
        int n = runs.first[size * size];

        // Systems, each counted in the level that holds most of it.
        Map<Integer, long[]> systems = new HashMap<>();
        Map<Integer, Integer> walks = new HashMap<>();
        long[][] standing = new long[LEVELS.length][CLEAR.length];
        long[] stands = new long[LEVELS.length], walkable = new long[LEVELS.length];
        int[] column = new int[n];
        // Walk regions that reach a side of the window, so their size is not known.
        Set<Integer> cut = new HashSet<>();
        for (int c = 0; c < size * size; c++)
            for (int r = runs.first[c]; r < runs.first[c + 1]; r++) column[r] = c;
        for (int r = 0; r < n; r++) {
            int x = column[r] % size, z = column[r] / size;
            long[] s =
                    systems.computeIfAbsent(
                            Runs.root(runs.system, r), k -> new long[] {0, HEIGHT, 0, 0, 0, 0, 0});
            s[0] += runs.high[r] - runs.low[r];
            s[1] = Math.min(s[1], runs.low[r]);
            s[2] = Math.max(s[2], runs.high[r]);
            s[3 + level(runs.low[r])] += runs.high[r] - runs.low[r];
            if (w.get(x, runs.low[r], z) != CaveType.AIR) continue;
            int level = level(runs.low[r]);
            stands[level]++;
            int region = Runs.root(runs.walk, r);
            walks.merge(region, 1, Integer::sum);
            if (x == 0 || z == 0 || x == size - 1 || z == size - 1) cut.add(region);
            standing[level][clear(w, x, runs.low[r] + 1, z)]++;
        }
        // On foot from the best floor of each system: its largest walkable region.
        Map<Integer, Integer> best = new HashMap<>(), bestLevel = new HashMap<>();
        Map<Integer, Integer> bestRegion = new HashMap<>();
        for (Map.Entry<Integer, Integer> e : walks.entrySet()) {
            int system = Runs.root(runs.system, e.getKey());
            if (best.getOrDefault(system, 0) >= e.getValue()) continue;
            best.put(system, e.getValue());
            bestLevel.put(system, level(runs.low[e.getKey()]));
            bestRegion.put(system, e.getKey());
        }
        best.forEach((system, floors) -> walkable[bestLevel.get(system)] += floors);

        // Block tops: walk regions too small to be a floor. And the floor of the wide regions.
        for (int r = 0; r < n; r++) {
            if (w.get(column[r] % size, runs.low[r], column[r] / size) != CaveType.AIR) continue;
            int region = Runs.root(runs.walk, r);
            VarietyTable.Tally t = tally[level(runs.low[r])];
            if (walks.get(region) >= VarietyTable.TOP_AREA || cut.contains(region)) t.floorNoTops++;
            if (walks.get(region) >= VarietyTable.WIDE_AREA) t.wide++;
        }
        bestRegion.forEach(
                (system, region) -> {
                    if (walks.get(region) >= VarietyTable.TOP_AREA || cut.contains(region))
                        tally[bestLevel.get(system)].walkableNoTops += best.get(system);
                });

        long[][] volume = new long[LEVELS.length][CLEAR.length];
        IntStream.range(0, HEIGHT / 4)
                .parallel()
                .forEach(
                        i -> {
                            int y = i * 4 + 1;
                            long[] mine = new long[CLEAR.length];
                            for (int z = 1; z < size; z += 4)
                                for (int x = 1; x < size; x += 4)
                                    if (w.open(x, y, z)) mine[clear(w, x, y, z)]++;
                            synchronized (volume) {
                                for (int k = 0; k < mine.length; k++)
                                    volume[level(y)][k] += mine[k];
                            }
                        });

        // Ledges: a floor beside a column whose floor lies lower, by the height of the fall.
        long[][] drops = new long[LEVELS.length][5];
        // Falls of 4 or more that end in lava, by the same three heights as dry ones.
        long[][] burns = new long[LEVELS.length][3];
        int[] tallest = new int[LEVELS.length];
        runs.each(
                (a, b) -> {
                    int up = runs.low[a] > runs.low[b] ? a : b, down = up == a ? b : a;
                    int fall = runs.low[up] - runs.low[down];
                    int x = column[up] % size, z = column[up] / size;
                    if (fall < 2 || runs.high[down] < runs.low[up] + 2) return;
                    if (w.get(x, runs.low[up], z) != CaveType.AIR) return;
                    byte end = w.get(column[down] % size, runs.low[down], column[down] / size);
                    int level = level(runs.low[up]);
                    int kind = end == CaveType.LAVA ? 4 : 0;
                    if (kind == 0 && end != CaveType.WATER && fall > SAFE)
                        kind = fall < LETHAL ? 1 : fall < SEVERE ? 2 : 3;
                    drops[level][kind]++;
                    if (kind == 4 && fall > SAFE)
                        burns[level][fall < LETHAL ? 0 : fall < SEVERE ? 1 : 2]++;
                    tallest[level] = Math.max(tallest[level], fall);
                });

        line(report, f("seed %d, window %d x %d at (%d, %d)", w.seed, size, size, w.x0, w.z0));
        double area = (double) size * size;
        for (int k = 0; k < LEVELS.length; k++) {
            int bottom = HEIGHT - (k + 1) * LEVEL;
            StringBuilder depth = new StringBuilder();
            long open = 0;
            for (int b = (bottom + LEVEL) / BAND - 1; b >= bottom / BAND; b--) {
                depth.append(f(" %.1f", 100 * bands[b] / (area * BAND)));
                open += bands[b];
            }
            int count = 0, across = 0;
            long largest = 0, tall = 0;
            for (long[] s : systems.values()) {
                int home = 0;
                for (int j = 1; j < LEVELS.length; j++) if (s[3 + j] > s[3 + home]) home = j;
                if (home != k || s[0] < 1000) continue;
                count++;
                largest = Math.max(largest, s[0]);
                tall = Math.max(tall, s[2] - s[1]);
                if (level((int) s[1]) != level((int) s[2] - 1)) across++;
            }
            line(
                    report,
                    f("  %s, Y %d to %d", LEVELS[k], FLOOR + bottom + LEVEL - 1, FLOOR + bottom));
            line(
                    report,
                    f("    void %.2f%%; by 32 blocks down:%s", 100 * open / (area * LEVEL), depth));
            line(report, "    clearance of the open volume " + shares(volume[k], CLEAR_NAMES));
            line(report, "    clearance where one stands   " + shares(standing[k], CLEAR_NAMES));
            line(
                    report,
                    f(
                            "    systems of 1,000+ blocks: %d, largest %,d, tallest %d, over a level"
                                    + " border %d",
                            count, largest, tall, across));
            line(
                    report,
                    f(
                            "    floor %,d blocks, %.0f%% of it walkable from its system's best"
                                    + " start",
                            stands[k], stands[k] == 0 ? 0 : 100.0 * walkable[k] / stands[k]));
            VarietyTable.Tally t = tally[k];
            t.blocks = (long) size * size * LEVEL;
            t.open = open;
            t.floor = stands[k];
            t.walkable = walkable[k];
            System.arraycopy(volume[k], 0, t.clear, 0, CLEAR.length);
            t.lethal = drops[k][2] + drops[k][3];
            t.severe = drops[k][3];
            t.lavaFalls = burns[k][0] + burns[k][1] + burns[k][2];
            line(
                    report,
                    f(
                            "    without block tops (walk regions under %d): %.1f%% of %,d floor"
                                    + " walkable; %.1f%% of all floor in walk regions of %d+",
                            VarietyTable.TOP_AREA,
                            100.0 * t.walkableNoTops / Math.max(1, t.floorNoTops),
                            t.floorNoTops,
                            100.0 * t.wide / Math.max(1, t.floor),
                            VarietyTable.WIDE_AREA));
            line(
                    report,
                    f(
                            "    floating pieces under %d blocks: %,d, of %,d blocks",
                            VarietyTable.FLOATING, t.floating, t.floatingBlocks));
            line(
                    report,
                    "    ledges by fall "
                            + shares(
                                    drops[k],
                                    new String[] {
                                        "safe 2-3",
                                        "hurting 4-22",
                                        "lethal 23-63",
                                        "severe 64+",
                                        "lava"
                                    })
                            + ", tallest "
                            + tallest[k]);
            long[] dry = drops[k];
            double far = Math.max(1, dry[1] + dry[2] + dry[3]);
            double per = 1000.0 / Math.max(1, walkable[k]);
            line(
                    report,
                    f(
                            "    dry falls of 4+: %,d, lethal (23+) %.2f%%, severe (64+) %.2f%%;"
                                    + " per 1,000 walkable cells: lethal %.3f, severe %.3f",
                            dry[1] + dry[2] + dry[3],
                            100 * (dry[2] + dry[3]) / far,
                            100 * dry[3] / far,
                            (dry[2] + dry[3]) * per,
                            dry[3] * per));
            line(
                    report,
                    f(
                            "    falls of 4+ into lava, per 1,000 walkable cells: all %.3f, from 23+"
                                    + " %.3f, from 64+ %.3f (not in the dry figures)",
                            (burns[k][0] + burns[k][1] + burns[k][2]) * per,
                            (burns[k][1] + burns[k][2]) * per,
                            burns[k][2] * per));
            line(
                    report,
                    f(
                            "    lava %,d, liquid that would flow on its first update %d, unstable"
                                    + " floor %,d, cubes of air alone %d of %d",
                            lava[k],
                            loose[k],
                            unstable[k],
                            hollow[k],
                            size / EDGE * (size / EDGE) * (LEVEL / EDGE)));
        }
        return tally;
    }

    private static void line(StringBuilder report, String text) {
        report.append(text).append('\n');
    }

    private static boolean air(Window w, int x, int y, int z) {
        return x >= 0
                && z >= 0
                && y >= 0
                && x < w.size
                && z < w.size
                && w.get(x, y, z) == CaveType.AIR;
    }

    private static boolean hollow(Window w, int x, int y, int z) {
        for (int ly = 0; ly < EDGE; ly++)
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++)
                    if (w.get(x + lx, y + ly, z + lz) != CaveType.AIR) return false;
        return true;
    }

    /** Level of a height above the world floor, 0 at the top. */
    private static int level(int y) {
        return LEVELS.length - 1 - y / LEVEL;
    }

    /** Clearance class of an open cell: the shortest of its three free spans along the axes. */
    private static int clear(Window w, int x, int y, int z) {
        int span =
                Math.min(span(w, x, y, z, 0), Math.min(span(w, x, y, z, 1), span(w, x, y, z, 2)));
        int k = CLEAR.length - 1;
        while (k > 0 && span < CLEAR[k]) k--;
        return k;
    }

    private static int span(Window w, int x, int y, int z, int axis) {
        int dx = axis == 0 ? 1 : 0, dy = axis == 1 ? 1 : 0, dz = axis == 2 ? 1 : 0, n = 1;
        for (int k = 1; k < LOOK && w.open(x + k * dx, y + k * dy, z + k * dz); k++) n++;
        for (int k = 1; k < LOOK && w.open(x - k * dx, y - k * dy, z - k * dz); k++) n++;
        return n;
    }

    private static String shares(long[] counts, String[] names) {
        long total = Math.max(1, Arrays.stream(counts).sum());
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < counts.length; k++)
            b.append(k == 0 ? "" : ", ")
                    .append(names[k])
                    .append(f(" %.1f%%", 100.0 * counts[k] / total));
        return b.toString();
    }

    /** Time and allocation of one cube on one thread, after a warm-up on another seed. */
    private static void cost(CaveCandidate candidate, long seed, int size, StringBuilder report) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long me = Thread.currentThread().threadId();
        byte[] box = new byte[CaveType.CELLS];
        int across = size / EDGE, down = LEVEL / EDGE;
        for (int pass = 0; pass < 2; pass++) {
            CaveType.Carver carver = candidate.open(seed + 1 - pass);
            for (int k = 0; k < LEVELS.length; k++) {
                int bottom = CollapseChambers.TOP - (k + 1) * LEVEL;
                long[] time = new long[across * across * down];
                long allocated = threads.getThreadAllocatedBytes(me);
                for (int i = 0; i < time.length; i++) {
                    int column = i / down;
                    long start = System.nanoTime();
                    carver.carve(
                            column % across * EDGE,
                            bottom + i % down * EDGE,
                            column / across * EDGE,
                            box);
                    time[i] = System.nanoTime() - start;
                }
                allocated = threads.getThreadAllocatedBytes(me) - allocated;
                if (pass == 0) continue;
                double mean = Arrays.stream(time).average().orElse(0);
                Arrays.sort(time);
                say(
                        report,
                        f(
                                "cost per cube, %s: mean %.1f us, median %.1f, 99%% %.1f, worst"
                                        + " %.1f; %.0f bytes allocated",
                                LEVELS[k],
                                mean / 1e3,
                                time[time.length / 2] / 1e3,
                                time[time.length * 99 / 100] / 1e3,
                                time[time.length - 1] / 1e3,
                                (double) allocated / time.length));
            }
        }
        long cold = System.nanoTime();
        int rounds = 200;
        for (int i = 0; i < rounds; i++)
            candidate.open(seed).carve(i * 4096, -900 - i % 40 * EDGE, 0, box);
        say(
                report,
                f(
                        "a cube from nothing cached: %.1f us",
                        (System.nanoTime() - cold) / 1e3 / rounds));
    }

    // ---- images -------------------------------------------------------------------------------

    /** Pixels per block in the single images, and on the contact sheets. */
    private static final int LARGE = 3, SMALL = 2;

    private static final int DEEP = 0x07090c, LAVA_CUT = 0xff7a1a, WATER_CUT = 0x3f6f8c;
    private static final int UNSTABLE_CUT = 0xff4fd8,
            LINING_CUT = 0xc8b6ff,
            BEAM_CUT = 0xf2fbf4,
            PLAYER = 0x35f0ff;

    private static final Map<String, Integer> COLOURS = new HashMap<>();

    static {
        Object[] colours = {
            "granulite",
            0xb59c8c,
            "migmatite",
            0xa8a29a,
            "blueschist",
            0x6f86a8,
            "eclogite",
            0x7f9a6a,
            "peridotite",
            0x8f9c4e,
            "serpentinite",
            0x4f8a6b,
            "garnet_rock",
            0x9c4a4a,
            "chromite_peridotite",
            0x5c6238,
            "jadeite_serpentinite",
            0x86c79c,
            "moonstone_faint",
            0xb9c6dc,
            "moonstone_bright",
            0xdde8ff,
            "infernal_rock",
            0x8a4a42,
            "cinder_rock",
            0x6b5a58,
            "ash_shale",
            0x9a8f88,
            "slag_stone",
            0x5e5a66,
            "jasper_bands",
            0xa8563a,
            "soul_ash",
            0x5a4638,
            "brimstone",
            0xc9b04a,
            "molten_seams",
            0xd9a08c,
            "crust_floor_transition",
            0x857d78,
            "beneath_infernal_transition",
            0x6f5a50,
            "bedrock",
            0x3a3a3a,
            "gabbro",
            0x70706c,
        };
        for (int i = 0; i < colours.length; i += 2)
            COLOURS.put((String) colours[i], (Integer) colours[i + 1]);
    }

    private static int colour(Window w, int x, int y, int z, double[] tops) {
        byte cell = w.get(x, y, z);
        if (cell == CaveType.UNSTABLE) return UNSTABLE_CUT;
        if (cell == CaveType.LINING) return LINING_CUT;
        if (cell == CaveType.BEAM) return BEAM_CUT;
        String id = w.rock(x, y, z, tops).id;
        int rgb = COLOURS.getOrDefault(id.substring(id.indexOf('.') + 1), 0xff00ff);
        // Fallen rock is the same rock, drawn a little lighter so the piles can be read.
        return cell == CaveType.RUBBLE ? shade(rgb, 1.25) : rgb;
    }

    private static int shade(int rgb, double f) {
        int r = (int) Math.min(255, (rgb >> 16 & 255) * f);
        int g = (int) Math.min(255, (rgb >> 8 & 255) * f);
        int b = (int) Math.min(255, (rgb & 255) * f);
        return r << 16 | g << 8 | b;
    }

    /**
     * One cutaway of the window at one pixel per block. A vertical one looks north to south at the
     * slice z = at, a horizontal one down on the slice y = at. Cut rock is bright; behind an
     * opening the picture shows the wall or floor it meets, darker with distance.
     */
    private static BufferedImage cutaway(Window w, int level, int at, boolean vertical) {
        return cutaway(w, HEIGHT - (level + 1) * LEVEL, LEVEL, at, vertical, false);
    }

    /**
     * The same over the heights from bottom up, rows of them; turned looks east to west instead, at
     * the slice x = at.
     */
    private static BufferedImage cutaway(
            Window w, int bottom, int rows, int at, boolean vertical, boolean turned) {
        int size = VIEW, edge = (w.size - VIEW) / 2;
        int height = vertical ? rows : size, reach = vertical ? w.size - at : at + 1;
        int[] away = new int[size * height];
        BufferedImage image = new BufferedImage(size, height, BufferedImage.TYPE_INT_RGB);
        IntStream.range(0, height)
                .parallel()
                .forEach(
                        row -> {
                            for (int x = 0; x < size; x++) {
                                int y = vertical ? bottom + rows - 1 - row : at;
                                int z = vertical ? at : edge + row, k = 0;
                                while (k < reach
                                        && w.get(
                                                        turned ? z + k : edge + x,
                                                        vertical ? y : y - k,
                                                        turned ? edge + x : vertical ? z + k : z)
                                                == CaveType.AIR) k++;
                                away[row * size + x] = k;
                            }
                        });
        IntStream.range(0, height)
                .parallel()
                .forEach(
                        row -> {
                            double[] tops = new double[RealmMap.realms().size()];
                            for (int x = 0; x < size; x++) {
                                int k = away[row * size + x];
                                int rgb = DEEP;
                                if (k < reach) {
                                    int y = vertical ? bottom + rows - 1 - row : at - k;
                                    int z = vertical ? at + k : edge + row;
                                    int cx = turned ? z : edge + x;
                                    if (turned) z = edge + x;
                                    byte cell = w.get(cx, y, z);
                                    double far = StrictMath.exp(-k / (vertical ? 60.0 : 45.0));
                                    if (cell == CaveType.LAVA)
                                        rgb = shade(LAVA_CUT, k == 0 ? 1 : 0.45 + 0.4 * far);
                                    else if (cell == CaveType.WATER)
                                        rgb = shade(WATER_CUT, k == 0 ? 1 : 0.3 + 0.5 * far);
                                    else {
                                        rgb = colour(w, cx, y, z, tops);
                                        if (k > 0) {
                                            // Light from the upper left, by how the depth changes.
                                            int left = away[row * size + Math.max(0, x - 1)];
                                            int up = away[Math.max(0, row - 1) * size + x];
                                            double lit = (left - k) * 0.09 + (up - k) * 0.12;
                                            lit = Math.max(-0.45, Math.min(0.45, lit));
                                            rgb = shade(rgb, (0.16 + 0.5 * far) * (1 + lit));
                                        }
                                    }
                                }
                                image.setRGB(x, row, rgb);
                            }
                        });
        return image;
    }

    /** The slice of a level with the most open cells, and its floor place with the most room. */
    private static int busiest(Window w, int level, boolean vertical) {
        int bottom = HEIGHT - (level + 1) * LEVEL, count = vertical ? VIEW : LEVEL;
        int edge = (w.size - VIEW) / 2;
        long[] open = new long[count];
        for (int y = bottom; y < bottom + LEVEL; y++)
            for (int z = 0; z < VIEW; z++)
                for (int x = 0; x < VIEW; x++)
                    if (w.get(edge + x, y, edge + z) == CaveType.AIR)
                        open[vertical ? z : y - bottom]++;
        int best = count / 2;
        for (int i = 0; i < count; i++) if (open[i] > open[best]) best = i;
        return vertical ? edge + best : bottom + best;
    }

    private static int[] player(Window w, int level, int at, boolean vertical) {
        int bottom = HEIGHT - (level + 1) * LEVEL, best = -1;
        int edge = (w.size - VIEW) / 2;
        int[] place = null;
        for (int x = 8; x < VIEW - 8; x++)
            for (int j = 8; j < (vertical ? LEVEL : VIEW) - 8; j++) {
                int y = vertical ? bottom + j : at, z = vertical ? at : edge + j;
                if (w.get(edge + x, y, z) != CaveType.AIR) continue;
                if (vertical && (w.open(edge + x, y - 1, z) || !w.open(edge + x, y + 1, z)))
                    continue;
                int room = Math.min(span(w, edge + x, y + 1 < HEIGHT ? y + 1 : y, z, 0), LOOK);
                room += Math.min(span(w, edge + x, y, z, vertical ? 1 : 2), LOOK);
                if (room <= best) continue;
                best = room;
                place = new int[] {x, vertical ? LEVEL - 1 - j : j};
            }
        return place;
    }

    private static BufferedImage large(
            BufferedImage image, int by, int[] player, boolean vertical) {
        int width = image.getWidth() * by, height = image.getHeight() * by;
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(image, 0, 0, width, height, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(PLAYER));
        if (player != null) {
            int x = player[0] * by, y = player[1] * by;
            // One block wide and two tall, to scale, with a ring so it can be found.
            g.fillRect(x, vertical ? y - by : y, by, vertical ? by * 2 : by);
            g.setStroke(new BasicStroke(1.5f));
            g.drawOval(x + by / 2 - 9, y - 9, 18, 18);
        }
        g.dispose();
        return out;
    }

    private static void draw(Window w, int s, File out, Sheet sections, Sheet plans)
            throws IOException {
        for (int k = 0; k < LEVELS.length; k++)
            for (int side = 0; side < 2; side++) {
                boolean vertical = side == 0;
                int at = busiest(w, k, vertical);
                BufferedImage image = cutaway(w, k, at, vertical);
                int[] player = player(w, k, at, vertical);
                String name = (vertical ? "section" : "plan") + "-" + w.seed + "-" + (k + 1);
                ImageIO.write(
                        large(image, LARGE, player, vertical), "png", new File(out, name + ".png"));
                (vertical ? sections : plans)
                        .put(
                                large(image, SMALL, player, vertical),
                                s,
                                k,
                                f(
                                        "%s, seed %d, busiest slice %s %d",
                                        LEVELS[k],
                                        w.seed,
                                        vertical ? "Z" : "Y",
                                        vertical ? w.z0 + at : FLOOR + at));
            }
    }

    // ---- a focused candidate ------------------------------------------------------------------

    /** Heights of the slices of a focused candidate, as shares of its range from the top. */
    private static final double[] SLICES = {0.2, 0.55, 0.8, 0.94};

    private static int focusRows(CaveCandidate candidate, long seed) {
        CaveCandidate.Focus focus = candidate.focus(seed);
        return focus.high() - focus.low();
    }

    /** Both vertical cuts through the focus over its whole height, and slices across it. */
    private static void drawFocus(Window w, int s, Sheet cuts, Sheet slices) {
        CaveCandidate.Focus focus = w.focus;
        int bottom = focus.low() - FLOOR, rows = focus.high() - focus.low();
        for (int turned = 0; turned < 2; turned++) {
            int at = turned == 0 ? focus.z() - w.z0 : focus.x() - w.x0;
            BufferedImage image = cutaway(w, bottom, rows, at, true, turned == 1);
            cuts.put(
                    large(image, SMALL, null, true),
                    s,
                    turned,
                    f(
                            "seed %d, cut at %s %d, Y %d to %d",
                            w.seed,
                            turned == 0 ? "Z" : "X",
                            turned == 0 ? focus.z() : focus.x(),
                            focus.high(),
                            focus.low()));
        }
        for (int k = 0; k < SLICES.length; k++) {
            int y = bottom + (int) (rows * (1 - SLICES[k]));
            BufferedImage image = cutaway(w, bottom, rows, y, false, false);
            slices.put(
                    large(image, SMALL, null, false),
                    s,
                    k,
                    f("seed %d, slice Y %d", w.seed, FLOOR + y));
        }
    }

    /** Cost of a cube beside the focus and far from it, with a warm carver. */
    private static void focusCost(CaveCandidate candidate, long seed, StringBuilder report) {
        CaveCandidate.Focus focus = candidate.focus(seed);
        byte[] box = new byte[CaveType.CELLS];
        for (int far = 0; far < 2; far++) {
            int x = Math.floorDiv(focus.x(), EDGE) * EDGE + far * 1536;
            int z = Math.floorDiv(focus.z(), EDGE) * EDGE + far * 1536;
            CaveType.Carver carver = candidate.open(seed);
            long[] time = null;
            for (int pass = 0; pass < 2; pass++) {
                time = new long[10 * 10 * ((focus.high() - focus.low()) / EDGE)];
                for (int i = 0; i < time.length; i++) {
                    int y = focus.low() + i / 100 * EDGE;
                    long start = System.nanoTime();
                    carver.carve(x + (i % 10 - 5) * EDGE, y, z + (i / 10 % 10 - 5) * EDGE, box);
                    time[i] = System.nanoTime() - start;
                }
            }
            double mean = Arrays.stream(time).average().orElse(0);
            Arrays.sort(time);
            say(
                    report,
                    f(
                            "cost per cube, 160 x 160 %s: mean %.1f us, median %.1f, 99%% %.1f,"
                                    + " worst %.1f",
                            far == 0 ? "at the focus" : "1,536 blocks east and south of it",
                            mean / 1e3,
                            time[time.length / 2] / 1e3,
                            time[time.length * 99 / 100] / 1e3,
                            time[time.length - 1] / 1e3));
        }
    }

    /** A contact sheet: one row a level, one column a seed, one scale throughout. */
    private static final class Sheet {
        private static final int LINE = 24, HEAD = 64;
        final int width, height;
        final BufferedImage image;
        final Graphics2D g;

        Sheet(int columns, int rows, int across, int down) {
            width = across * SMALL + 8;
            height = down * SMALL + LINE + 8;
            image =
                    new BufferedImage(
                            columns * width + 8, rows * height + HEAD, BufferedImage.TYPE_INT_RGB);
            g = image.createGraphics();
            g.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
        }

        void put(BufferedImage picture, int column, int row, String label) {
            int x = 8 + column * width, y = HEAD + row * height;
            g.setColor(Color.WHITE);
            g.drawString(label, x, y + 17);
            g.drawImage(picture, x, y + LINE, null);
        }

        void write(String title, File out, String name) throws IOException {
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
            g.drawString(title, 8, 26);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
            Object[] key = {
                "player, 2 blocks tall",
                PLAYER,
                "lava",
                LAVA_CUT,
                "water",
                WATER_CUT,
                "unstable floor",
                UNSTABLE_CUT,
                "mineral lining",
                LINING_CUT,
                "crystal beam",
                BEAM_CUT,
                "beyond the window",
                DEEP,
            };
            g.fillRect(8, 48, 32 * SMALL, 5);
            g.drawString("32 blocks", 16 + 32 * SMALL, 54);
            int x = 190;
            for (int i = 0; i < key.length; i += 2) {
                g.setColor(new Color((Integer) key[i + 1]));
                g.fillRect(x, 42, 14, 14);
                g.setColor(Color.GRAY);
                g.drawRect(x, 42, 14, 14);
                g.setColor(Color.WHITE);
                g.drawString((String) key[i], x + 20, 54);
                x += 40 + g.getFontMetrics().stringWidth((String) key[i]);
            }
            g.drawString("lighter rock: fallen; darker rock: behind the cut", x, 54);
            g.dispose();
            ImageIO.write(image, "png", new File(out, name));
        }
    }
}
