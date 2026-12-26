package cc.orthrus.riven.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Where the deep caves' unstable stone lies (riven-realms.json unstable). Usage: UnstableStoneCheck
 * [seed ...] (default eight seeds, 8675309, 2485331 and 101 among them).
 *
 * <p>In a window of every seed, from the world's floor to the deep caves' top, each unstable block is
 * held to the rules as this check words them, on the caves' cells alone: the caves keep their shape,
 * no unstable block is buried, floors are thin and have a drop below, none covers lava above the
 * lowest level, lava under one can be seen from beside it, and ceilings hang over a room with solid rock along its
 * walls. The same cubes made in other orders, with next to nothing remembered, must be the same.
 * Over all seeds the unstable shares of floors and of ceilings must grow from each level to the one
 * below it, and few may kill. Caves built to measure hold single rules to their limits. A bad
 * definition must be refused with an error that names the entry.
 *
 * <p>Each run also spoils a window in one way after another, and must reject every one.
 */
public final class UnstableStoneCheck {
    private static final long[] SEEDS = {
        8675309L,
        2485331L,
        101L,
        -991L,
        42L,
        7391046025518327114L,
        -2206558810424713902L,
        1580937246601195483L
    };

    private static final int EDGE = CaveType.EDGE, FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int TALL = CollapseChambers.TOP - FLOOR;

    /** Side of a window in cubes and in blocks, and the blocks at its sides that are only read. */
    private static final int CUBES = 20, SIDE = CUBES * EDGE, MARGIN = 4;

    /** Blocks in one layer of a window. */
    private static final int LAYER = SIDE * SIDE;

    /** Cubes made again in another order. */
    private static final int AGAIN = 1500;

    /** Floors may cover lava below this height only. */
    private static final int LAVA_BELOW = -1376;

    /** The most of the ceilings over rooms that may be unstable: about 5%. */
    private static final double MOST_CEILING = 0.055;

    private static final byte ROCK = 0, UNSTABLE = 1, AIR = 2, LAVA = 3;

    private UnstableStoneCheck() {}

    /** The deepest drop below a floor, and the farthest down lava may lie, in blocks of air. */
    private static final int DEEPEST = 80, LAVA_DEPTH = 12;

    /** The most blocks in a row that a patch of unstable floor over lava may have. */
    private static final int LONGEST = 12;

    /** Falls from a floor's top that kill, by the blocks fallen, and the worst of them. */
    private static final int DEADLY = 23, SEVERE = 64;

    /** The shares of the unstable floors that may kill, by lava or by the fall, and the worst. */
    private static final double LEAST_DEADLY = 0.05, MOST_DEADLY = 0.13, MOST_SEVERE = 0.02;

    /**
     * What a level holds: floors, unstable ones, ceilings over rooms, unstable ones; and of the
     * unstable floors those that kill and those with the worst falls.
     */
    private static final class Counts {
        final long[][] of = new long[UnstableStone.LEVELS][6];

        double floors(int level) {
            return (double) of[level][1] / of[level][0];
        }

        double ceilings(int level) {
            return (double) of[level][3] / of[level][2];
        }
    }

    /** A window of a world: its lowest corner in cubes, and its cells by y, z and x. */
    private record Window(long seed, int x, int z, byte[] cells) {
        String at(int i) {
            return String.format(
                    "seed %d at %d %d %d",
                    seed, x * EDGE + i % SIDE, FLOOR + i / LAYER, z * EDGE + i / SIDE % SIDE);
        }
    }

    public static void main(String[] args) {
        long[] seeds =
                args.length == 0 ? SEEDS : Arrays.stream(args).mapToLong(Long::parseLong).toArray();
        List<String> faults = new ArrayList<>();
        refused(faults);
        built(seeds[0], faults);
        Counts all = new Counts();
        for (int i = 0; i < seeds.length; i++) {
            CavePlans plans = new CavePlans(seeds[i]);
            RealmMap realms = new RealmMap(seeds[i], TerrainHeightReference.DEFAULT);
            Window window = window(plans, realms, faults);
            Counts counts = new Counts();
            faults.addAll(rules(window, counts));
            rocks(window, plans, realms, faults);
            again(window, realms, faults);
            print("seed " + seeds[i], counts);
            for (int level = 0; level < all.of.length; level++)
                for (int k = 0; k < 6; k++) all.of[level][k] += counts.of[level][k];
            if (i == 0) spoiled(window, faults);
        }
        print("all seeds", all);
        shares(all, faults);
        for (String fault : faults) System.out.println("FAILED " + fault);
        if (!faults.isEmpty()) System.exit(1);
        System.out.println("Unstable stone lies where its rules say");
    }

    private static void print(String name, Counts counts) {
        StringBuilder line = new StringBuilder(name + ", unstable floors and ceilings by level:");
        for (int i = 0; i < counts.of.length; i++)
            line.append(
                    String.format(
                            "  %.3f%% %.2f%%", 100 * counts.floors(i), 100 * counts.ceilings(i)));
        System.out.println(line);
    }

    private static void shares(Counts all, List<String> faults) {
        long weak = 0, deadly = 0, severe = 0;
        for (long[] level : all.of) {
            weak += level[1];
            deadly += level[4];
            severe += level[5];
        }
        double kill = (double) deadly / weak, worst = (double) severe / weak;
        System.out.printf(
                "of the unstable floors %.1f%% kill and %.1f%% have the worst falls%n",
                100 * kill, 100 * worst);
        if (!(kill >= LEAST_DEADLY && kill <= MOST_DEADLY))
            faults.add("the share of unstable floors that kill is off: " + kill);
        if (!(worst <= MOST_SEVERE)) faults.add("too many of the worst falls: " + worst);
        for (int i = 0; i < all.of.length; i++) {
            if (all.of[i][1] == 0 || all.of[i][3] == 0)
                faults.add("level " + i + " has no unstable floor or no unstable ceiling");
            if (all.ceilings(i) > MOST_CEILING)
                faults.add("level " + i + " has too many unstable ceilings");
            if (i > 0 && all.floors(i) <= all.floors(i - 1))
                faults.add("level " + i + " has no more unstable floors than the one above");
            if (i > 0 && all.ceilings(i) <= all.ceilings(i - 1))
                faults.add("level " + i + " has no more unstable ceilings than the one above");
        }
    }

    /** A window as the generator makes it, whose open cells must be the caves' own. */
    private static Window window(CavePlans plans, RealmMap realms, List<String> faults) {
        long place = SeededNoise.mix(plans.seed);
        int x0 = (int) (place & 1023) - 512, z0 = (int) (place >>> 20 & 1023) - 512;
        byte[] cells = new byte[LAYER * TALL];
        ThreadLocal<DeepCaves> caves = ThreadLocal.withInitial(() -> new DeepCaves(plans, realms));
        ThreadLocal<CaveType.Carver> shapes =
                ThreadLocal.withInitial(() -> DeepCaves.open(plans, DeepCaves.MEMBERS));
        long changed =
                IntStream.range(0, CUBES * CUBES)
                        .parallel()
                        .mapToLong(
                                column -> {
                                    int cx = column % CUBES, cz = column / CUBES;
                                    byte[] shape = new byte[CaveType.CELLS];
                                    long wrong = 0;
                                    for (int cy = 0; cy < TALL / EDGE; cy++) {
                                        int x = x0 + cx, y = FLOOR / EDGE + cy, z = z0 + cz;
                                        byte[] cube = cube(caves.get(), x, y, z);
                                        shapes.get().carve(x * EDGE, y * EDGE, z * EDGE, shape);
                                        for (int i = 0; i < cube.length; i++) {
                                            byte own = shape[i];
                                            byte open = own == CaveType.LAVA ? LAVA : AIR;
                                            if (CaveType.open(own)
                                                    ? cube[i] != open
                                                    : cube[i] > UNSTABLE) wrong++;
                                        }
                                        for (int row = 0; row < EDGE * EDGE; row++)
                                            System.arraycopy(
                                                    cube,
                                                    row * EDGE,
                                                    cells,
                                                    ((cy * EDGE + row / EDGE) * SIDE
                                                                            + cz * EDGE
                                                                            + row % EDGE)
                                                                    * SIDE
                                                            + cx * EDGE,
                                                    EDGE);
                                    }
                                    return wrong;
                                })
                        .sum();
        if (changed > 0)
            faults.add("seed " + plans.seed + ": " + changed + " cells of the caves changed");
        return new Window(plans.seed, x0, z0, cells);
    }

    private static byte[] cube(DeepCaves caves, int x, int y, int z) {
        byte[] cells = new byte[CaveType.CELLS];
        if (!caves.carve(x, y, z)) return cells;
        for (int i = 0; i < cells.length; i++) {
            int lx = i & 15, ly = i >> 8, lz = i >> 4 & 15;
            if (caves.air(lx, ly, lz)) cells[i] = AIR;
            else if (caves.lava(lx, ly, lz)) cells[i] = LAVA;
            else if (caves.unstable(lx, ly, lz)) cells[i] = UNSTABLE;
        }
        return cells;
    }

    /** Holds every unstable block of a window to the rules; the first fault of each kind. */
    private static List<String> rules(Window window, Counts counts) {
        Map<String, String> first = new TreeMap<>();
        byte[] w = window.cells;
        for (int y = 1; y < TALL - 1; y++) {
            long[] level = counts.of[UnstableStone.level(FLOOR + y)];
            for (int z = MARGIN; z < SIDE - MARGIN; z++)
                for (int x = MARGIN; x < SIDE - MARGIN; x++) {
                    int i = (y * SIDE + z) * SIDE + x;
                    if (w[i] >= AIR) continue;
                    boolean over = w[i + LAYER] >= AIR, under = w[i - LAYER] >= AIR;
                    if (over) level[0]++;
                    boolean room = under && air(w, i - LAYER, 4);
                    if (room) level[2]++;
                    if (w[i] != UNSTABLE) continue;
                    String fault;
                    if (!over && !under) fault = "buried";
                    else {
                        // A floor two thick has its open space on the other block's side.
                        int top = i, foot = i;
                        while (top - i < 2 * LAYER && solid(w, top + LAYER)) top += LAYER;
                        while (i - foot < 2 * LAYER && solid(w, foot - LAYER)) foot -= LAYER;
                        if ((top - foot) / LAYER < 2) {
                            fault = floor(w, top, foot);
                            if (over) {
                                level[1]++;
                                int land = land(w, foot);
                                int fall = (top - land) / LAYER;
                                boolean lava = land >= 0 && w[land] == LAVA;
                                if (lava || fall >= DEADLY) level[4]++;
                                if (!lava && fall >= SEVERE) level[5]++;
                                if (lava && fault == null && !shown(w, top))
                                    fault = "a floor over lava not seen from beside it";
                            }
                        } else if (under) {
                            level[3]++;
                            fault = room ? ceiling(w, i) : "a ceiling over no room";
                        } else fault = "a floor too thick to fall";
                    }
                    if (fault != null) first.putIfAbsent(fault, fault + ", " + window.at(i));
                }
        }
        return new ArrayList<>(first.values());
    }

    private static boolean solid(byte[] w, int i) {
        return i < 0 || i >= w.length || w[i] < AIR;
    }

    /** Whether so many cells from i down are air. */
    private static boolean air(byte[] w, int i, int cells) {
        for (int k = 0; k < cells; k++, i -= LAYER) if (i < 0 || w[i] != AIR) return false;
        return true;
    }

    private static String floor(byte[] w, int top, int foot) {
        for (int i = foot; i <= top; i += LAYER)
            if (w[i] != UNSTABLE) return "a floor only half unstable";
        if (!air(w, top + 2 * LAYER, 2)) return "a floor nobody can stand on";
        int land = land(w, foot);
        if (land < 0) return "a floor over the end of the world";
        if ((foot - land) / LAYER - 1 > DEEPEST) return "a floor with too deep a drop";
        if (w[land] != LAVA) return (foot - land) / LAYER > 4 ? null : "a floor with no drop";
        if (FLOOR + top / LAYER >= LAVA_BELOW) return "a floor over lava above the lowest level";
        if ((top - land) / LAYER > LAVA_DEPTH) return "a floor with lava too far down";
        for (int dz = -3; dz <= 3; dz++)
            for (int dx = -3; dx <= 3; dx++) if (seen(w, top, dx, dz)) return null;
        return "a floor over lava that cannot be seen";
    }

    /** The first cell below a floor that is not air, or a negative number. */
    private static int land(byte[] w, int foot) {
        int land = foot - LAYER;
        while (land >= 0 && w[land] == AIR) land -= LAYER;
        return land;
    }

    /**
     * Whether lava under the patch of unstable floor round a block shows to a player on a firm block
     * beside the patch. A patch that reaches the window's sides counts as seen.
     */
    private static boolean shown(byte[] w, int top) {
        List<Integer> patch = new ArrayList<>(List.of(top)), beside = new ArrayList<>();
        for (int n = 0; n < patch.size(); n++) {
            int at = patch.get(n), x = at % SIDE, z = at / SIDE % SIDE;
            if (x < MARGIN || x >= SIDE - MARGIN || z < MARGIN || z >= SIDE - MARGIN) return true;
            for (int side : new int[] {-1, 1, -SIDE, SIDE})
                for (int up = -LAYER; up <= LAYER; up += LAYER) {
                    int next = at + side + up;
                    if (w[next] >= AIR || !air(w, next + 2 * LAYER, 2)) continue;
                    if (w[next] != UNSTABLE) beside.add(next);
                    else if (!patch.contains(next) && w[under(w, next)] == LAVA) patch.add(next);
                }
        }
        for (int at : patch)
            for (int dz = -3; dz <= 3; dz++)
                for (int dx = -3; dx <= 3; dx++) {
                    int lava = at + LAYER + dz * SIDE + dx;
                    while (w[lava] == AIR) lava -= LAYER;
                    if (w[lava] != LAVA || lava > at) continue;
                    for (int from : beside) if (looks(w, from, lava)) return true;
                }
        return false;
    }

    /** The first cell under the solid ones from i down that is not air. */
    private static int under(byte[] w, int i) {
        while (w[i] < AIR) i -= LAYER;
        while (w[i] == AIR) i -= LAYER;
        return i;
    }

    /** Whether the top of a lava cell shows, by small steps from the eyes of a player on a block. */
    private static boolean looks(byte[] w, int from, int lava) {
        double[] spots = {0.05, 0.5, 0.95};
        for (int k = 0; k < 81; k++) {
            double x = from % SIDE + spots[k % 3], z = from / SIDE % SIDE + spots[k / 3 % 3];
            double toX = lava % SIDE + spots[k / 9 % 3], toZ = lava / SIDE % SIDE + spots[k / 27];
            double y = from / LAYER + 2.62, toY = lava / LAYER + 1.01;
            int steps = (int) (20 * (Math.abs(toX - x) + y - toY + Math.abs(toZ - z)));
            boolean clear = true;
            for (int i = 0; clear && i <= steps; i++) {
                double t = (double) i / steps;
                int cell = (int) (y + t * (toY - y)) * SIDE + (int) (z + t * (toZ - z));
                clear = w[cell * SIDE + (int) (x + t * (toX - x))] >= AIR;
            }
            if (clear) return true;
        }
        return false;
    }

    /** Whether lava lies open so far beside a floor, and nothing stands between at eye level. */
    private static boolean seen(byte[] w, int top, int dx, int dz) {
        int steps = Math.max(Math.abs(dx), Math.abs(dz));
        for (int k = 1; k <= steps; k++) {
            long x = Math.round((double) dx * k / steps), z = Math.round((double) dz * k / steps);
            if (w[top + LAYER + (int) z * SIDE + (int) x] < AIR) return false;
        }
        int i = top + dz * SIDE + dx;
        while (i >= 0 && w[i] == AIR) i -= LAYER;
        return i >= 0 && w[i] == LAVA;
    }

    private static String ceiling(byte[] w, int i) {
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++)
                if (w[i - 2 * LAYER + dz * SIDE + dx] != AIR) return "a ceiling at a wall";
        return null;
    }

    /** Only the four rocks that have an unstable version may be unstable, and none at a shaft. */
    private static void rocks(
            Window window, CavePlans plans, RealmMap realms, List<String> faults) {
        double[] tops = new double[RealmMap.realms().size()];
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(plans);
        long other = 0, shaft = 0;
        for (int i = 0; i < window.cells.length; i++) {
            if (window.cells[i] != UNSTABLE) continue;
            int x = window.x * EDGE + i % SIDE, z = window.z * EDGE + i / SIDE % SIDE;
            int y = FLOOR + i / LAYER;
            realms.tops(x, z, tops);
            TerrainBlock rock = realms.block(x, y, z, tops, null);
            if (rock == null || !UnstableStone.SETTINGS.rocks.contains(rock)) other++;
            if (shafts.near(x, y, z, 0)) shaft++;
        }
        if (other > 0) faults.add(other + " unstable blocks of another rock, " + window.at(0));
        if (shaft > 0) faults.add(shaft + " unstable blocks at a great shaft, " + window.at(0));
    }

    /** Makes some of the window's cubes again, in an order of their own and forgetting the rest. */
    private static void again(Window window, RealmMap realms, List<String> faults) {
        List<Integer> cubes = new ArrayList<>();
        for (int i = 0; i < CUBES * CUBES * (TALL / EDGE); i++) cubes.add(i);
        Collections.shuffle(cubes, new Random(window.seed));
        int threads = 6;
        long wrong =
                IntStream.range(0, threads)
                        .parallel()
                        .mapToLong(
                                t -> {
                                    CavePlans plans = new CavePlans(window.seed, new Smallest());
                                    DeepCaves caves = new DeepCaves(plans, realms);
                                    long differ = 0;
                                    for (int i = t; i < AGAIN; i += threads)
                                        if (!same(window, caves, cubes.get(i))) differ++;
                                    return differ;
                                })
                        .sum();
        if (wrong > 0)
            faults.add("seed " + window.seed + ": " + wrong + " cubes differ in another order");
    }

    private static boolean same(Window window, DeepCaves caves, int index) {
        int cx = index % CUBES, cz = index / CUBES % CUBES, cy = index / (CUBES * CUBES);
        byte[] cube = cube(caves, window.x + cx, FLOOR / EDGE + cy, window.z + cz);
        for (int i = 0; i < cube.length; i++) {
            int y = cy * EDGE + (i >> 8), z = cz * EDGE + (i >> 4 & 15), x = cx * EDGE + (i & 15);
            if (window.cells[(y * SIDE + z) * SIDE + x] != cube[i]) return false;
        }
        return true;
    }

    /** Stores with room for four plans each. */
    private static final class Smallest implements CavePlans.Stores {
        @Override
        public <T> SharedPlans<T> of(int capacity) {
            return new SharedPlans<>(Math.min(4, capacity));
        }
    }

    /** Spoils a window in one way after another; the rules must reject each. */
    private static void spoiled(Window window, List<String> faults) {
        int middle = SIDE / 2 * SIDE + SIDE / 2;
        int high = (-900 - FLOOR) * LAYER + middle, low = (-1500 - FLOOR) * LAYER + middle;
        spoil(
                window,
                "buried",
                faults,
                w -> room(w, high, ROCK, 6, 5)[high + 2 * LAYER] = UNSTABLE);
        spoil(window, "no drop", faults, w -> room(w, high, ROCK, 3, 1));
        spoil(window, "half unstable", faults, w -> room(w, high, ROCK, 6, 2)[high] = ROCK);
        spoil(window, "above the lowest level", faults, w -> room(w, high, LAVA, 6, 1));
        spoil(window, "cannot be seen", faults, w -> room(w, low, LAVA, 6, 1));
        spoil(window, "over no room", faults, w -> room(w, high, ROCK, 3, 5)[high] = UNSTABLE);
        spoil(window, "at a wall", faults, w -> room(w, high, ROCK, 6, 5)[high + 4] = UNSTABLE);
        spoil(window, "too deep a drop", faults, w -> room(w, high, ROCK, DEEPEST + 1, 1));
        spoil(window, "too far down", faults, w -> open(room(w, low, LAVA, LAVA_DEPTH, 1), low));
        spoil(
                window,
                "not seen from beside",
                faults,
                w -> {
                    open(room(w, low, LAVA, LAVA_DEPTH - 1, 1), low);
                    // Walls but for the block behind, from which the floor hides the hole.
                    for (int y = 0; y < 5; y++)
                        for (int side = -SIDE; side <= SIDE; side += 2 * SIDE)
                            w[low + y * LAYER + side] = w[low + y * LAYER + side + 1] = ROCK;
                });
        // Sound ones, so that the rejections above are not of the room itself.
        List<String> seen = tried(window, w -> open(room(w, low, LAVA, LAVA_DEPTH - 1, 1), low));
        if (!seen.isEmpty()) faults.add("self-test, a sound floor was rejected: " + seen);
        List<String> sound = tried(window, w -> room(w, high, ROCK, 6, 1));
        if (!sound.isEmpty()) faults.add("self-test, a sound floor was rejected: " + sound);
    }

    /**
     * Fills the surroundings with rock, but for a room 11 wide with so many cells of air over the
     * given ground, and one of five cells of air over that; so many blocks of floor lie between,
     * their lowest at i. A floor one or two thick is unstable in its middle.
     */
    private static byte[] room(byte[] w, int i, byte ground, int air, int thick) {
        for (int y = -air - 6; y <= 14; y++)
            for (int z = -8; z <= 8; z++)
                for (int x = -8; x <= 8; x++) {
                    boolean inside = Math.abs(x) <= 5 && Math.abs(z) <= 5;
                    boolean below = y < 0 && y >= -air, over = y >= thick && y < thick + 5;
                    byte cell = inside && (below || over) ? AIR : ROCK;
                    if (inside && y == -air - 1) cell = ground;
                    if (thick < 3 && x == 0 && z == 0 && y >= 0 && y < thick) cell = UNSTABLE;
                    w[i + y * LAYER + z * SIDE + x] = cell;
                }
        return w;
    }

    /** Opens a hole through a floor one thick, right beside its middle block. */
    private static byte[] open(byte[] w, int i) {
        for (int z = -1; z <= 1; z++) for (int x = -3; x < 0; x++) w[i + z * SIDE + x] = AIR;
        return w;
    }

    private static List<String> tried(Window window, Consumer<byte[]> change) {
        byte[] cells = new byte[window.cells.length];
        change.accept(cells);
        return rules(new Window(window.seed, window.x, window.z, cells), new Counts());
    }

    private static void spoil(
            Window window, String expected, List<String> faults, Consumer<byte[]> change) {
        List<String> seen = tried(window, change);
        System.out.println("self-test, " + expected + ": " + seen);
        if (seen.stream().noneMatch(fault -> fault.contains(expected)))
            faults.add("a window spoiled so was not rejected: " + expected);
    }

    /** What fills a block of a cave made for a test, one of {@link CaveType}'s cells. */
    private interface Cave {
        byte at(int x, int y, int z);
    }

    /**
     * What the rules made of the blocks of one height of a built cave: how many can be unstable, how
     * many are, whether the pattern repeats, and whether a patch over lava is weak only in part.
     */
    private record Made(int of, int weak, boolean repeats, boolean split) {}

    /**
     * Holds the rules to caves built to measure, each just within a limit and just beyond it. Every
     * pattern holds everywhere but where a test says otherwise, so only the rule tested can keep a
     * block firm.
     */
    private static void built(long seed, List<String> faults) {
        int high = -1300, low = -1500;
        Consumer<JsonObject> all = d -> {};
        for (int drop : new int[] {DEEPEST, DEEPEST + 1})
            expect(drop <= DEEPEST, "a drop of " + drop, faults, make(seed, high, all, slab(drop)));
        for (int depth : new int[] {LAVA_DEPTH, LAVA_DEPTH + 1})
            expect(
                    depth <= LAVA_DEPTH,
                    "lava " + depth + " down",
                    faults,
                    make(seed, low, all, bank(low, depth, depth, true, 4)));
        for (int depth : new int[] {2, LAVA_DEPTH})
            expect(
                    depth == 2,
                    "lava " + depth + " down behind the floor",
                    faults,
                    make(seed, low, all, bank(low, depth, depth, false, 4)));
        expect(
                false,
                "lava too far down beside a hole where it is not",
                faults,
                make(seed, low, all, bank(low, LAVA_DEPTH + 1, LAVA_DEPTH, true, 4)));
        for (int length : new int[] {LONGEST, LONGEST + 1})
            expect(
                    length == LONGEST,
                    "a floor over lava " + length + " long",
                    faults,
                    make(seed, low, all, bank(low, 2, 2, true, length + 1)));
        for (int keep = 0; keep < 2; keep++) {
            int share = keep;
            expect(
                    keep == 1,
                    "a deadly fall, of which " + keep + " stay",
                    faults,
                    make(seed, high, d -> keep(d, "keepLethal", share), slab(DEADLY + 5)));
            expect(
                    keep == 1,
                    "one of the worst falls, of which " + keep + " stay",
                    faults,
                    make(seed, high, d -> keep(d, "keepSevere", share), slab(SEVERE + 5)));
        }
        for (byte own :
                new byte[] {CaveType.ROCK, CaveType.UNSTABLE, CaveType.LINING, CaveType.BEAM})
            expect(
                    own == CaveType.ROCK,
                    "a ceiling of the cave's own cell " + own,
                    faults,
                    make(seed, high, all, roof(high, own, 6)));
        for (byte own : new byte[] {CaveType.ROCK, CaveType.LINING, CaveType.BEAM})
            expect(
                    own == CaveType.ROCK,
                    "a floor of the cave's own cell " + own,
                    faults,
                    make(seed, low, all, floor(own, bank(low, 2, 2, true, 4))));
        for (String part : new String[] {"floor", "ceiling"}) {
            Made made =
                    make(
                            seed,
                            high,
                            d -> {
                                for (int i = 0; i < UnstableStone.LEVELS; i++)
                                    set(level(d, i), part, "share", 0.3);
                            },
                            part.equals("floor") ? slab(8) : roof(high, CaveType.ROCK, 6));
            expect(true, "a " + part + " with a pattern", faults, made);
            if (made.repeats) faults.add("the pattern of a " + part + " repeats every cube");
        }
        shaft(seed, faults);
        reach(seed, faults);
    }

    /**
     * Holds the look round a block within the cubes it has room for, at the ends of every range that
     * says how far it goes, all combined. The ends are those the definition takes, so a range made
     * wider is tried as wide as it then is.
     */
    private static void reach(long seed, List<String> faults) {
        int[] thicknesses = ends("floor", "maximumThickness");
        int bottom = Math.floorDiv(-1500, EDGE) * EDGE;
        int tried = 0;
        // The deepest drop, which the lava lies at: the least and the most that can be set.
        for (int depth : new int[] {4, 128})
            for (int thickness : thicknesses)
                for (int headroom : ends("floor", "headroomBlocks"))
                    for (int window : ends("lava", "windowBlocks"))
                        for (int blocks = 1; blocks <= thickness; blocks++)
                            for (boolean up : new boolean[] {true, false}) {
                                int thick = blocks;
                                // The longest patch that is looked at whole, and a longer one.
                                for (int steps : new int[] {EDGE - 1 - window, EDGE}) {
                                    String name =
                                            String.format(
                                                    "a stair %s, %d long and %d thick, lava %d down,"
                                                            + " thickness %d, headroom %d, window %d",
                                                    up ? "up" : "down",
                                                    steps,
                                                    thick,
                                                    depth,
                                                    thickness,
                                                    headroom,
                                                    window);
                                    Consumer<JsonObject> change =
                                            d -> {
                                                set(d, "floor", "maximumThickness", thickness);
                                                set(d, "floor", "headroomBlocks", headroom);
                                                set(d, "floor", "maximumDropBlocks", depth);
                                                set(d, "floor", "lethalFallBlocks", 4);
                                                set(d, "floor", "severeFallBlocks", 4);
                                                set(d, "lava", "depthBlocks", depth);
                                                set(d, "lava", "windowBlocks", window);
                                            };
                                    // Up from a cube's highest layer, or down from its lowest.
                                    int y = up ? bottom - 1 : bottom;
                                    Made made =
                                            within(
                                                    name,
                                                    faults,
                                                    () ->
                                                            make(
                                                                    seed,
                                                                    y,
                                                                    change,
                                                                    stair(
                                                                            steps, thick, depth,
                                                                            up)));
                                    tried++;
                                    if (made == null) continue;
                                    if (made.of == 0) faults.add("no rock for " + name);
                                    if (made.split) faults.add(name + " is part weak, part firm");
                                    // From deep down the lava need not show, and along a long stair
                                    // the rock need not be one that can be unstable all the way.
                                    if (steps < EDGE && depth == 4 && made.weak == 0)
                                        faults.add(name + " is nowhere unstable");
                                }
                            }
        // A ceiling in a cube's highest layer, over the highest room and under the most rock.
        int roof = Math.floorDiv(-1300, EDGE) * EDGE - 1;
        for (int thickness : thicknesses)
            for (int room : ends("ceiling", "minimumRoomBlocks"))
                for (int rock : new int[] {thickness + 1, ends("ceiling", "minimumRockBlocks")[1]})
                    for (int rim : ends("ceiling", "rimBlocks")) {
                        String name =
                                String.format(
                                        "a ceiling, thickness %d, room %d, rock %d, rim %d",
                                        thickness, room, rock, rim);
                        Consumer<JsonObject> change =
                                d -> {
                                    set(d, "floor", "maximumThickness", thickness);
                                    set(d, "ceiling", "minimumRoomBlocks", room);
                                    set(d, "ceiling", "minimumRockBlocks", rock);
                                    set(d, "ceiling", "rimBlocks", rim);
                                };
                        Made made =
                                within(
                                        name,
                                        faults,
                                        () ->
                                                make(
                                                        seed,
                                                        roof,
                                                        change,
                                                        roof(roof, CaveType.ROCK, room)));
                        tried++;
                        if (made != null && made.weak == 0)
                            faults.add(name + " is nowhere unstable");
                    }
        System.out.println("built, " + tried + " caves at the ends of the ranges");
    }

    /** What a built cave made, or null if the look left the cubes it has room for. */
    private static Made within(String name, List<String> faults, Supplier<Made> make) {
        try {
            return make.get();
        } catch (ArrayIndexOutOfBoundsException e) {
            faults.add(name + " reads past the cubes round it: " + e.getMessage());
            return null;
        }
    }

    /** The least and the most of a whole number that the definition takes. */
    private static int[] ends(String section, String key) {
        int[] taken =
                IntStream.rangeClosed(0, 4 * EDGE)
                        .filter(
                                value -> {
                                    JsonObject json = definition();
                                    set(json, section, key, value);
                                    try {
                                        new UnstableStone.Settings(json);
                                        return true;
                                    } catch (RuntimeException refused) {
                                        return false;
                                    }
                                })
                        .toArray();
        return new int[] {taken[0], taken[taken.length - 1]};
    }

    /** Floors above a great shaft hold until they lie higher than the deepest drop. */
    private static void shaft(long seed, List<String> faults) {
        CavePlans plans = new CavePlans(seed);
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(plans);
        RealmMap realms = new RealmMap(seed, TerrainHeightReference.DEFAULT);
        int found = 0;
        for (int i = 0; i < 400 && found < 3; i++) {
            GreatShafts.Nearest shaft = shafts.nearest(i % 20 * 3072, i / 20 * 3072);
            if (shaft == null) continue;
            int x = (int) shaft.x() >> 4, z = (int) shaft.z() >> 4, y = shaft.top() + DEEPEST;
            Made near = make(plans, realms, x, z, y - 5, d -> {}, slab(8));
            Made clear = make(plans, realms, x, z, y + 5, d -> {}, slab(8));
            if (near.of == 0 || clear.of == 0) continue;
            found++;
            expect(false, "a floor 75 above a great shaft", faults, near);
            expect(true, "a floor 85 above a great shaft", faults, clear);
        }
        if (found == 0) faults.add("no great shaft lies under rock that can be unstable");
    }

    private static void expect(boolean weak, String name, List<String> faults, Made made) {
        System.out.printf("built, %s: %d of %d unstable%n", name, made.weak, made.of);
        if (made.of == 0) faults.add("no rock that can be unstable for " + name);
        else if (made.weak > 0 != weak)
            faults.add(name + (weak ? " is nowhere unstable" : " is unstable"));
        if (made.split) faults.add(name + " is a patch over lava part weak, part firm");
    }

    /** One floor a block thick at the height asked about, over so many blocks of air. */
    private static Function<Integer, Cave> slab(int drop) {
        return level ->
                (x, y, z) -> {
                    boolean open = y > level && y <= level + 5 || y < level && y >= level - drop;
                    return open ? CaveType.AIR : CaveType.ROCK;
                };
    }

    /** A room so high under solid rock, whose lowest layer is made of the given cell. */
    private static Function<Integer, Cave> roof(int at, byte own, int high) {
        return level ->
                (x, y, z) ->
                        y < at && y >= at - high ? CaveType.AIR : y == at ? own : CaveType.ROCK;
    }

    /**
     * Banks of rock along ditches three wide with lava so far below the bank's top, and along each
     * ditch a floor one wide over lava at a depth of its own, cut every so many blocks: by rock level
     * with it, from which the ditch shows, or by a wall, so that it shows from the bank behind the
     * floor alone.
     */
    private static Function<Integer, Cave> bank(
            int at, int under, int ditch, boolean level, int apart) {
        return ignored ->
                (x, y, z) -> {
                    int across = x & 7, depth = across == 3 ? under : ditch;
                    boolean cut = across == 3 && Math.floorMod(z, apart) == 0;
                    if (y > at + 5 || y < at - depth) return CaveType.ROCK;
                    if (y > at) return cut && !level ? CaveType.ROCK : CaveType.AIR;
                    if (across > 3 || cut || across == 3 && y == at) return CaveType.ROCK;
                    return y == at - depth ? CaveType.LAVA : CaveType.AIR;
                };
    }

    /**
     * Stairs so many steps long beside ditches three wide, over lava that lies so far below each
     * step and climbs or falls with them. The first step has a block at the height asked about: its
     * lowest where the stairs climb, its highest where they fall.
     */
    private static Function<Integer, Cave> stair(int steps, int thick, int depth, boolean up) {
        return level ->
                (x, y, z) -> {
                    int across = x & 7, step = Math.floorMod(z, steps + 1);
                    int over = y - (up ? level + thick - 2 + step : level + 1 - step);
                    if (over > 0) return CaveType.AIR;
                    if (across > 3 || step == 0 || across == 3 && over > -thick)
                        return CaveType.ROCK;
                    return over > -depth
                            ? CaveType.AIR
                            : over == -depth ? CaveType.LAVA : CaveType.ROCK;
                };
    }

    /** A bank whose floor over lava is made of the given cell. */
    private static Function<Integer, Cave> floor(byte own, Function<Integer, Cave> bank) {
        return level -> {
            Cave cave = bank.apply(level);
            return (x, y, z) -> {
                byte cell = cave.at(x, y, z);
                return y == level && (x & 7) == 3 && cell == CaveType.ROCK ? own : cell;
            };
        };
    }

    private static void keep(JsonObject definition, String key, double share) {
        for (int i = 0; i < UnstableStone.LEVELS; i++) level(definition, i).addProperty(key, share);
    }

    /** Builds a cave at the first place where all rock of the height can be unstable. */
    private static Made make(
            long seed, int y, Consumer<JsonObject> change, Function<Integer, Cave> cave) {
        CavePlans plans = new CavePlans(seed);
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(plans);
        RealmMap realms = new RealmMap(seed, TerrainHeightReference.DEFAULT);
        double[] tops = new double[RealmMap.realms().size()];
        for (int place = 0; place < 4000; place++) {
            int cubeX = 5 * (place % 64), cubeZ = 5 * (place / 64);
            boolean fit = true;
            for (int i = 0; fit && i < 9 * EDGE * EDGE; i++) {
                int x = cubeX * EDGE + i % (3 * EDGE), z = cubeZ * EDGE + i / (3 * EDGE);
                realms.tops(x, z, tops);
                fit =
                        UnstableStone.SETTINGS.rocks.contains(realms.block(x, y, z, tops, null))
                                && !shafts.near(x, y, z, DEEPEST);
            }
            if (fit) return make(plans, realms, cubeX, cubeZ, y, change, cave);
        }
        return new Made(0, 0, false, false);
    }

    /** Asks the rules about three by three cubes of a built cave, and counts at one height. */
    private static Made make(
            CavePlans real,
            RealmMap realms,
            int cubeX,
            int cubeZ,
            int y,
            Consumer<JsonObject> change,
            Function<Integer, Cave> built) {
        JsonObject json = definition();
        json.getAsJsonObject("lava").addProperty("share", 1);
        for (int i = 0; i < UnstableStone.LEVELS; i++) {
            set(level(json, i), "floor", "share", 1);
            set(level(json, i), "ceiling", "share", 0.5);
        }
        keep(json, "keepLethal", 1);
        keep(json, "keepSevere", 1);
        change.accept(json);
        UnstableStone.Settings settings = new UnstableStone.Settings(json);
        Cave cave = built.apply(y);
        CaveType.Carver carver =
                (x0, y0, z0, out) -> {
                    for (int i = 0; i < out.length; i++)
                        out[i] = cave.at(x0 + (i & 15), y0 + (i >> 8), z0 + (i >> 4 & 15));
                };
        // Plans of its own, as these cubes are no real ones.
        UnstableStone stone = new UnstableStone(new CavePlans(real.seed), carver, realms, settings);
        int wide = 3 * EDGE, of = 0, weak = 0;
        boolean[] host = new boolean[wide * wide], marked = new boolean[wide * wide];
        boolean[] lava = new boolean[wide * wide];
        double[] tops = new double[RealmMap.realms().size()];
        short[] bits = new short[EDGE * EDGE];
        for (int cube = 0; cube < 9; cube++) {
            int cx = cubeX + cube % 3, cz = cubeZ + cube / 3;
            stone.mark(cx, y >> 4, cz, bits);
            for (int i = 0; i < EDGE * EDGE; i++) {
                int x = cx * EDGE + i % EDGE, z = cz * EDGE + i / EDGE;
                realms.tops(x, z, tops);
                TerrainBlock rock = realms.block(x, y, z, tops, null);
                byte cell = cave.at(x, y, z);
                if (CaveType.open(cell) || !settings.rocks.contains(rock)) continue;
                int at = (cube / 3 * EDGE + i / EDGE) * wide + cube % 3 * EDGE + i % EDGE;
                host[at] = true;
                marked[at] = (bits[(y & 15) << 4 | i / EDGE] >> i % EDGE & 1) != 0;
                int foot = y - 1;
                while (y - foot <= LAVA_DEPTH && cave.at(x, foot, z) == CaveType.AIR) foot--;
                lava[at] = foot < y - 1 && cave.at(x, foot, z) == CaveType.LAVA;
                of++;
                if (marked[at]) weak++;
            }
        }
        // Every pattern holds over lava here, so neighbours there are of one patch.
        boolean split = false;
        for (int i = 0; i < lava.length; i++) {
            if (!lava[i]) continue;
            if (i % wide < wide - 1 && lava[i + 1]) split |= marked[i] != marked[i + 1];
            if (i + wide < lava.length && lava[i + wide]) split |= marked[i] != marked[i + wide];
        }
        for (int step : new int[] {EDGE, EDGE * wide}) {
            int pairs = 0, differ = 0;
            for (int i = 0; i < host.length - step; i++) {
                if (step == EDGE && i % wide >= wide - EDGE) continue;
                if (!host[i] || !host[i + step]) continue;
                pairs++;
                if (marked[i] != marked[i + step]) differ++;
            }
            if (pairs > 0 && differ == 0) return new Made(of, weak, true, split);
        }
        return new Made(of, weak, false, split);
    }

    /**
     * Whatever is missing, of another kind or out of its range must be refused with an error that
     * names the entry, and the packaged definition taken.
     */
    private static void refused(List<String> faults) {
        new UnstableStone.Settings(definition());
        for (int headroom : new int[] {2, 3}) {
            JsonObject json = definition();
            set(json, "floor", "headroomBlocks", headroom);
            new UnstableStone.Settings(json);
        }
        for (int window : new int[] {3, 4}) {
            JsonObject json = definition();
            set(json, "lava", "windowBlocks", window);
            new UnstableStone.Settings(json);
        }
        refuse("floor.headroomBlocks", faults, d -> set(d, "floor", "headroomBlocks", 1));
        refuse("floor.headroomBlocks", faults, d -> set(d, "floor", "headroomBlocks", 4));
        entries("unstable", definition(), new ArrayList<>(), faults);
        refuse("floor.maximumThickness", faults, d -> set(d, "floor", "maximumThickness", 3));
        refuse("floor.maximumThickness", faults, d -> set(d, "floor", "maximumThickness", 0));
        refuse("floor.maximumThickness", faults, d -> set(d, "floor", "maximumThickness", 1.5));
        refuse("floor.maximumDropBlocks", faults, d -> set(d, "floor", "maximumDropBlocks", 3));
        refuse("floor.severeFallBlocks", faults, d -> set(d, "floor", "severeFallBlocks", 10));
        refuse("ceiling.minimumRoomBlocks", faults, d -> set(d, "ceiling", "minimumRoomBlocks", 3));
        refuse("ceiling.minimumRockBlocks", faults, d -> set(d, "ceiling", "minimumRockBlocks", 1));
        refuse("ceiling.rimBlocks", faults, d -> set(d, "ceiling", "rimBlocks", 0));
        refuse("lava.windowBlocks", faults, d -> set(d, "lava", "windowBlocks", 2));
        refuse("lava.windowBlocks", faults, d -> set(d, "lava", "windowBlocks", 5));
        refuse("seed", faults, d -> d.addProperty("seed", "0xriven"));
        refuse("rocks", faults, d -> d.add("rocks", new JsonArray()));
        refuse("rocks.4", faults, d -> d.getAsJsonArray("rocks").add("rock.none"));
        // A rock of the deep caves, but one that has no unstable version.
        refuse("rocks.4", faults, d -> d.getAsJsonArray("rocks").add("rock.migmatite"));
        refuse("levels", faults, d -> d.getAsJsonArray("levels").remove(3));
        refuse("levels.2.id", faults, d -> level(d, 2).add("id", level(d, 1).get("id")));
        refuse("levels.1.id", faults, d -> d.getAsJsonArray("levels").set(1, level(d, 2)));
        for (int i = 0; i < UnstableStone.LEVELS; i++) {
            int level = i;
            String at = "levels." + i + ".";
            refuse(at + "floor.share", faults, d -> set(level(d, level), "floor", "share", -0.1));
            refuse(at + "floor.share", faults, d -> set(level(d, level), "floor", "share", 1.1));
            refuse(
                    at + "ceiling.share",
                    faults,
                    d -> set(level(d, level), "ceiling", "share", 0.6));
            refuse(
                    at + "ceiling.scaleBlocks",
                    faults,
                    d -> set(level(d, level), "ceiling", "scaleBlocks", 0));
            refuse(at + "keepLethal", faults, d -> level(d, level).addProperty("keepLethal", 2));
            refuse(
                    at + "floor.form",
                    faults,
                    d -> level(d, level).getAsJsonObject("floor").addProperty("form", "stripes"));
        }
    }

    /** Takes each entry out in turn, and makes it null, text and a number where it is neither. */
    private static void entries(
            String path, JsonElement json, List<Object> way, List<String> faults) {
        if (!way.isEmpty()) {
            List<JsonElement> others =
                    new ArrayList<>(List.of(JsonNull.INSTANCE, new JsonPrimitive("x")));
            if (!json.isJsonPrimitive() || json.getAsJsonPrimitive().isString())
                others.add(new JsonPrimitive(1));
            String entry = path.substring("unstable.".length());
            for (JsonElement other : others) refuse(entry, faults, d -> put(d, way, other));
            if (way.getLast() instanceof String) refuse(entry, faults, d -> put(d, way, null));
        }
        if (json instanceof JsonObject object)
            for (String key : object.keySet())
                entries(path + "." + key, object.get(key), with(way, key), faults);
        if (json instanceof JsonArray array)
            for (int i = 0; i < array.size(); i++)
                entries(path + "." + i, array.get(i), with(way, i), faults);
    }

    private static List<Object> with(List<Object> way, Object step) {
        List<Object> longer = new ArrayList<>(way);
        longer.add(step);
        return longer;
    }

    /** Puts a value where a way of keys and positions leads, or takes out what is there. */
    private static void put(JsonElement json, List<Object> way, JsonElement value) {
        for (Object step : way.subList(0, way.size() - 1))
            json =
                    step instanceof String key
                            ? json.getAsJsonObject().get(key)
                            : json.getAsJsonArray().get((int) step);
        Object last = way.getLast();
        if (last instanceof Integer i) json.getAsJsonArray().set(i, value);
        else if (value == null) json.getAsJsonObject().remove((String) last);
        else json.getAsJsonObject().add((String) last, value);
    }

    private static JsonObject definition() {
        return RealmMap.RULES.json.getAsJsonObject("unstable").deepCopy();
    }

    private static JsonObject level(JsonObject definition, int i) {
        JsonArray levels = definition.getAsJsonArray("levels");
        return levels.get(i).getAsJsonObject();
    }

    private static void set(JsonObject json, String part, String key, double value) {
        json.getAsJsonObject(part).addProperty(key, value);
    }

    private static void refuse(String entry, List<String> faults, Consumer<JsonObject> change) {
        JsonObject json = definition();
        change.accept(json);
        String error = "none";
        try {
            new UnstableStone.Settings(json);
        } catch (RuntimeException e) {
            error = e.toString();
            if (e instanceof IllegalStateException
                    && e.getMessage().startsWith("unstable." + entry + " ")) return;
        }
        faults.add("a bad " + entry + " gave the wrong error: " + error);
    }
}
