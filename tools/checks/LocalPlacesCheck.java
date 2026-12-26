package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The local places query (LocalPlaces): many threads over small shared stores answer as one thread
 * does; a gas pocket and a shaft of each seed are found where they lie; a dry pocket is clean, and
 * so is a pocket whose cut floor lies over the lava; a gas pocket holds exactly from the lava level
 * up to the rule's height; a shaft's span starts at its foot hall's lowest floor; and from most
 * gassed places to stand on, lava is in sight. Then the air the places give
 * (SubsurfaceClimate.local): a shaft never refills the meter, has no say past its reach and none in
 * gas, and temperature and humidity stay. Usage: LocalPlacesCheck
 */
public final class LocalPlacesCheck {
    /** The pocket rule's height over its lava and its dip into it, as the climate file has them. */
    private static final int ABOVE = SubsurfaceClimate.POCKET_ABOVE;

    private static final double DIP = SubsurfaceClimate.POCKET_DIP;

    /** The least columns of a seed that show each of the pocket rule's height limits. */
    private static final int LIMITS = 5;

    /** Half the side, in cells, of the sample of pockets looked at in finished cubes. */
    private static final int SAMPLE = 4;

    /** The least air that refills a meter, and the shafts of a seed whose air is looked at. */
    private static final double REFILLS = 0.25;

    private static final int SHAFTS = 40;

    private static final TerrainHeightReference H = TerrainHeightReference.DEFAULT;

    private static final int THREADS = 12;

    /** Blocks looked at around each known place. */
    private static final int AROUND = 600;

    /** Side of a carved window, its lowest block and its height, and the windows of a seed. */
    private static final int SIDE = 256, BOTTOM = -1376, TALL = 288, WINDOWS = 16;

    /** How far a standing player looks for lava, and the least share that must see it. */
    private static final int SIGHT = 16;

    private static final double SEEN = 0.6;

    /**
     * A gas pocket's block, a dry pocket's, a block by a shaft with the shaft's top, and blocks on
     * the cut floors of large pockets that reach under the lava level but open only over it.
     */
    private record Known(long seed, int[] gas, int[] dry, int[] shaft, int top, int[][] floored) {}

    private static final List<Known> KNOWN =
            List.of(
                    new Known(
                            8675309L,
                            new int[] {514, -1353, -1850},
                            new int[] {-1231, -1208, 154},
                            new int[] {4254, -1153, 1964},
                            -943,
                            new int[][] {{-172, -1358, 1193}, {-1175, -1213, 326}}),
                    new Known(
                            2485331L,
                            new int[] {2768, -1359, -3447},
                            new int[] {370, -1353, 95},
                            new int[] {566, -1165, 2492},
                            -966,
                            new int[][] {{1522, -1212, 1673}, {449, -1215, -133}}),
                    new Known(
                            101L,
                            new int[] {-2246, -1353, 1744},
                            new int[] {1185, -1208, 190},
                            new int[] {4694, -1175, 945},
                            -930,
                            new int[][] {{-986, -1356, -54}, {-1367, -1215, -1172}}));

    private static final List<String> FAULTS = new ArrayList<>();

    private LocalPlacesCheck() {}

    public static void main(String[] args) throws InterruptedException {
        for (Known known : KNOWN) {
            found(known);
            floored(known);
            footings(known);
            spans(known);
            threads(known);
            air(known);
            sight(known.seed);
        }
        for (String fault : FAULTS) System.out.println("FAILED " + fault);
        if (!FAULTS.isEmpty()) System.exit(1);
        System.out.println("Local places answer as they should");
    }

    private static void found(Known k) {
        LocalPlaces places = new LocalPlaces(new CavePlans(k.seed));
        if (!gas(places, k.gas)) FAULTS.add("seed " + k.seed + ": the known gas pocket is clean");
        if (gas(places, k.dry)) FAULTS.add("seed " + k.seed + ": the dry pocket is gassed");
        // With any depth of dip the dry point must be inside a pocket, or it proves nothing.
        if (!places.gasPocket(k.dry[0], k.dry[1], k.dry[2], ABOVE, -1000))
            FAULTS.add("seed " + k.seed + ": the dry point lies in no pocket");
        LocalPlaces.Shaft shaft = places.shaft(k.shaft[0], k.shaft[1], k.shaft[2]);
        if (shaft == null || shaft.top() != k.top || shaft.distance() > 60)
            FAULTS.add("seed " + k.seed + ": the known shaft answers " + shaft);
    }

    /** A dry floor, read from finished cubes, is not gassed by the pocket's uncut bottom. */
    private static void floored(Known k) {
        CavePlans plans = new CavePlans(k.seed);
        LocalPlaces places = new LocalPlaces(plans);
        CaveType.Carver caves = DeepCaves.open(plans, DeepCaves.MEMBERS);
        for (int[] at : k.floored) {
            String where = "seed " + k.seed + ": the floor at " + at[0] + " " + at[1] + " " + at[2];
            if (cell(caves, at[0], at[1], at[2]) != CaveType.AIR
                    || cell(caves, at[0], at[1] - 1, at[2]) != CaveType.ROCK)
                FAULTS.add(where + " is not a dry floor in the cubes");
            if (!places.gasPocket(at[0], at[1], at[2], ABOVE, -1000))
                FAULTS.add(where + " lies in no pocket");
            if (gas(places, at)) FAULTS.add(where + " is gassed");
        }
    }

    /**
     * In finished cubes, every gassed pocket of a sample has lava in its own floor, and no pocket
     * without it is gassed.
     */
    private static void footings(Known k) {
        CavePlans plans = new CavePlans(k.seed);
        PackedCells.Cells cells = new PackedCells.Cells(plans);
        CaveType.Carver caves = DeepCaves.open(plans, DeepCaves.MEMBERS);
        Map<List<Integer>, byte[]> cubes = new HashMap<>();
        int gassed = 0, lavaless = 0, dry = 0, wrong = 0;
        for (int layer = 2; layer <= 3; layer++)
            for (int cx = -SAMPLE; cx < SAMPLE; cx++)
                for (int cz = -SAMPLE; cz < SAMPLE; cz++)
                    for (PackedCells.Footing f : cells.footings(cx, layer, cz, DIP)) {
                        boolean lava = false;
                        for (int[] at : f.below()) {
                            List<Integer> key = List.of(at[0] >> 4, at[1] >> 4, at[2] >> 4);
                            byte[] cube =
                                    cubes.computeIfAbsent(
                                            key,
                                            u -> {
                                                byte[] out = new byte[CaveType.CELLS];
                                                caves.carve(
                                                        at[0] & ~15, at[1] & ~15, at[2] & ~15, out);
                                                return out;
                                            });
                            lava |=
                                    cube[CaveType.index(at[0] & 15, at[1] & 15, at[2] & 15)]
                                            == CaveType.LAVA;
                        }
                        if (f.gassed()) gassed++;
                        if (f.gassed() && !lava) lavaless++;
                        if (f.below().isEmpty()) dry++;
                        if (f.below().isEmpty() && f.gassed()) wrong++;
                    }
        System.out.printf(
                "seed %d: %d gassed pockets, %d without lava in the cubes; %d dry, %d gassed%n",
                k.seed, gassed, lavaless, dry, wrong);
        if (gassed < 50 || dry < 10) FAULTS.add("seed " + k.seed + ": too few pockets sampled");
        if (lavaless > 0 || wrong > 0)
            FAULTS.add("seed " + k.seed + ": the gassed pockets' floors are wrong");
    }

    private static byte cell(CaveType.Carver caves, int x, int y, int z) {
        byte[] out = new byte[CaveType.CELLS];
        caves.carve(x & ~15, y & ~15, z & ~15, out);
        return out[CaveType.index(x & 15, y & 15, z & 15)];
    }

    /**
     * A shaft answers down to two blocks under its chamber's base and no further, and its own carver
     * opens nothing under that.
     */
    private static void spans(Known k) {
        CavePlans plans = new CavePlans(k.seed);
        LocalPlaces places = new LocalPlaces(plans);
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(plans);
        byte[] out = new byte[CaveType.CELLS];
        int found = 0, deepest = 0, wrong = 0;
        for (int cell = 0; found < SHAFTS; cell++) {
            GreatShafts.Plan p = shafts.plan(0, cell, 0);
            if (!p.present) continue;
            found++;
            int x = (int) Math.floor(p.axisX[0]), z = (int) Math.floor(p.axisZ[0]);
            if (places.shaft(x, p.foot - 2, z) == null || places.shaft(x, p.foot - 3, z) != null)
                wrong++;
            int y = p.foot - 8 & ~15;
            for (int cz = z - 32 & ~15; cz <= z + 32; cz += 16)
                for (int cx = x - 32 & ~15; cx <= x + 32; cx += 16)
                    for (int base = y; base < p.foot; base += 16) {
                        Arrays.fill(out, CaveType.ROCK);
                        shafts.carve(cx, base, cz, out);
                        for (int i = 0; i < CaveType.CELLS; i++)
                            if (out[i] == CaveType.AIR)
                                deepest = Math.max(deepest, p.foot - (base + (i >> 8)));
                    }
        }
        System.out.printf(
                "seed %d: %d spans wrong, hall floors at most %d under the base%n",
                k.seed, wrong, deepest);
        if (wrong > 0) FAULTS.add("seed " + k.seed + ": " + wrong + " shafts span wrongly");
        if (deepest < 1 || deepest > 2)
            FAULTS.add("seed " + k.seed + ": hall floors reach " + deepest + " under the base");
    }

    private static boolean gas(LocalPlaces places, int[] at) {
        return places.gasPocket(at[0], at[1], at[2], ABOVE, DIP);
    }

    private static String answer(LocalPlaces places, int[] at) {
        return gas(places, at) + " " + places.shaft(at[0], at[1], at[2]);
    }

    private static void threads(Known k) throws InterruptedException {
        List<int[]> blocks = new ArrayList<>();
        Random near = new Random(k.seed);
        for (int[] place : new int[][] {k.gas, k.dry, k.shaft})
            for (int i = 0; i < AROUND; i++) {
                int wide = place == k.shaft ? 160 : 24;
                blocks.add(
                        new int[] {
                            place[0] + near.nextInt(2 * wide) - wide,
                            place[1] + near.nextInt(16) - 8,
                            place[2] + near.nextInt(2 * wide) - wide
                        });
            }
        LocalPlaces alone = new LocalPlaces(new CavePlans(k.seed));
        List<String> expected = new ArrayList<>();
        int gassed = 0, shafts = 0;
        for (int[] at : blocks) {
            String a = answer(alone, at);
            expected.add(a);
            if (a.startsWith("true")) gassed++;
            if (!a.endsWith("null")) shafts++;
        }
        if (gassed == 0 || shafts == 0)
            FAULTS.add("seed " + k.seed + ": the threads' blocks miss gas or shafts");
        CavePlans small =
                new CavePlans(
                        k.seed,
                        new CavePlans.Stores() {
                            @Override
                            public <T> SharedPlans<T> of(int capacity) {
                                return new SharedPlans<>(Math.min(4, capacity));
                            }
                        });
        // One instance for all of a thread's blocks, as a server thread keeps one.
        AtomicInteger wrong = new AtomicInteger(), made = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < blocks.size(); i++) order.add(i);
            Collections.shuffle(order, new Random(t));
            threads.add(
                    new Thread(
                            () -> {
                                LocalPlaces places = new LocalPlaces(small);
                                try {
                                    start.await();
                                } catch (InterruptedException e) {
                                    throw new IllegalStateException(e);
                                }
                                for (int i : order) {
                                    if (!answer(places, blocks.get(i)).equals(expected.get(i)))
                                        wrong.incrementAndGet();
                                    made.incrementAndGet();
                                }
                            }));
        }
        for (Thread thread : threads) thread.start();
        start.countDown();
        for (Thread thread : threads) thread.join();
        System.out.printf(
                "seed %d: %d of %d answers of %d threads differ (%d gassed, %d by a shaft)%n",
                k.seed, wrong.get(), made.get(), THREADS, gassed, shafts);
        if (wrong.get() > 0 || made.get() != THREADS * blocks.size())
            FAULTS.add("seed " + k.seed + ": threads answer unlike one thread");
    }

    private static void air(Known k) {
        CavePlans plans = new CavePlans(k.seed);
        LocalPlaces places = new LocalPlaces(plans);
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(plans);
        GenerationMaps maps = new GenerationMaps(k.seed);
        RealmMap realms = new RealmMap(k.seed, H);
        TerrainMap.Sample s = new TerrainMap.Sample();
        double[] tops = new double[RealmMap.realms().size()];
        int refilling = 0, far = 0, faded = 0, lifted = 0, changed = 0, found = 0;
        double highest = 0;
        int full = (int) SubsurfaceClimate.SHAFT_FULL, none = (int) SubsurfaceClimate.SHAFT_NONE;
        int mid = (full + none) / 2;
        for (int cell = 0; found < SHAFTS; cell++) {
            GreatShafts.Plan p = shafts.plan(0, cell, 0);
            if (!p.present) continue;
            found++;
            for (int y = p.foot - 2; y < p.top; y += 24)
                for (int away : new int[] {0, full - 1, mid, none - 1, none + 2, 160, 300}) {
                    int axis = Math.max(p.foot, y) - p.foot;
                    int x = (int) Math.floor(p.axisX[axis]) + away;
                    int z = (int) Math.floor(p.axisZ[axis]);
                    maps.terrain.sample(x, z, s);
                    realms.tops(x, z, tops);
                    int realm = RealmMap.realm(y, tops);
                    SubsurfaceClimate.Reading r = new SubsurfaceClimate.Reading();
                    SubsurfaceClimate.at(y, s, realm, r);
                    double air = r.air, celsius = r.celsius, humidity = r.humidity;
                    LocalPlaces.Place place = SubsurfaceClimate.local(places, x, y, z, s, tops, r);
                    if (r.celsius != celsius || r.humidity != humidity) changed++;
                    if (place == LocalPlaces.Place.GAS_POCKET) continue;
                    double top = SubsurfaceClimate.shaftAir(p.top, s, tops);
                    highest = Math.max(highest, top);
                    if (away > none + 1 && (r.air != air || place != LocalPlaces.Place.NONE)) far++;
                    // Fully near the axis; part of the way between; next to nothing at the end.
                    double share = top > air ? (r.air - air) / (top - air) : -1;
                    if (share >= 0
                            && (away < full && share < 0.999
                                    || away == mid && (share < 0.45 || share > 0.55)
                                    || away == none - 1 && share > 0.04)) faded++;
                    if (away == 0 && r.air > air) lifted++;
                    // Beside a fault that has thrown, the same block again.
                    s.geology.faultThrow = 1;
                    s.geology.faultDistance = 0;
                    SubsurfaceClimate.at(y, s, realm, r);
                    double natural = r.air;
                    SubsurfaceClimate.local(places, x, y, z, s, tops, r);
                    if (natural < REFILLS && r.air >= REFILLS) refilling++;
                }
        }
        System.out.printf(
                "seed %d: %d shafts, %d blocks lifted at the axis, shaft air at most %.3f%n",
                k.seed, found, lifted, highest);
        if (lifted == 0) FAULTS.add("seed " + k.seed + ": no shaft lifts the air");
        if (highest >= REFILLS || refilling > 0)
            FAULTS.add("seed " + k.seed + ": shaft air refills the meter (" + refilling + ")");
        if (far > 0) FAULTS.add("seed " + k.seed + ": " + far + " blocks past reach changed");
        if (faded > 0) FAULTS.add("seed " + k.seed + ": " + faded + " blocks fade wrongly");
        if (changed > 0) FAULTS.add("seed " + k.seed + ": temperature or humidity changed");

        // A gas pocket at a shaft's axis: the gas decides.
        SubsurfaceClimate.Reading r = new SubsurfaceClimate.Reading();
        r.air = 0.02;
        LocalPlaces.Place place = SubsurfaceClimate.local(true, 0, 0.11, r);
        if (place != LocalPlaces.Place.GAS_POCKET
                || Math.abs(r.air - 0.02 * SubsurfaceClimate.POCKET_SHARE) > 1e-9)
            FAULTS.add("gas by a shaft gives " + place + " with air " + r.air);
        // And through the query, in the seed's known gas pocket.
        maps.terrain.sample(k.gas[0], k.gas[2], s);
        realms.tops(k.gas[0], k.gas[2], tops);
        SubsurfaceClimate.at(k.gas[1], s, RealmMap.realm(k.gas[1], tops), r);
        double air = r.air;
        place = SubsurfaceClimate.local(places, k.gas[0], k.gas[1], k.gas[2], s, tops, r);
        System.out.printf("seed %d: known gas pocket air %.4f, %.4f without%n", k.seed, r.air, air);
        if (place != LocalPlaces.Place.GAS_POCKET
                || Math.abs(r.air - SubsurfaceClimate.POCKET_SHARE * air) > 1e-9)
            FAULTS.add("seed " + k.seed + ": the known gas pocket's air is " + r.air);
    }

    /**
     * Over carved windows: the pocket rule holds from the lava level to its height over it, and lava
     * is in sight from most gassed places to stand on.
     */
    private static void sight(long seed) {
        CavePlans plans = new CavePlans(seed);
        LocalPlaces places = new LocalPlaces(plans);
        CaveType.Carver caves = DeepCaves.open(plans, DeepCaves.MEMBERS);
        byte[] out = new byte[CaveType.CELLS], cells = new byte[SIDE * SIDE * TALL];
        int gassed = 0, seen = 0;
        int[] limits = new int[3];
        for (int w = 0; w < WINDOWS; w++) {
            int ox = (w % 4) * 2300 - 4000 & ~15, oz = (w / 4) * 2300 - 4000 & ~15;
            for (int y = 0; y < TALL; y += 16)
                for (int z = 0; z < SIDE; z += 16)
                    for (int x = 0; x < SIDE; x += 16) {
                        caves.carve(ox + x, BOTTOM + y, oz + z, out);
                        for (int k = 0; k < CaveType.CELLS; k++)
                            cells[at(x + (k & 15), y + (k >> 8), z + (k >> 4 & 15))] = out[k];
                    }
            limits(seed, places, cells, ox, oz, limits);
            for (int y = 1; y < TALL - 2; y++)
                for (int z = SIGHT; z < SIDE - SIGHT; z++)
                    for (int x = SIGHT; x < SIDE - SIGHT; x++) {
                        if (cells[at(x, y, z)] != CaveType.AIR
                                || cells[at(x, y + 1, z)] != CaveType.AIR
                                || CaveType.open(cells[at(x, y - 1, z)])
                                || !places.gasPocket(ox + x, BOTTOM + y + 1, oz + z, ABOVE, DIP))
                            continue;
                        gassed++;
                        if (lavaSeen(cells, x, y, z)) seen++;
                    }
        }
        System.out.printf(
                "seed %d: %d columns at the lava level, %d at the height limit, %d wrong%n",
                seed, limits[0], limits[1], limits[2]);
        if (limits[0] < LIMITS || limits[1] < LIMITS)
            FAULTS.add("seed " + seed + ": too few columns show the pocket's height limits");
        if (limits[2] > 0)
            FAULTS.add("seed " + seed + ": " + limits[2] + " columns break the height limits");
        System.out.printf(
                "seed %d: lava in sight from %d of %d gassed places (%.0f%%)%n",
                seed, seen, gassed, 100.0 * seen / Math.max(1, gassed));
        if (gassed < 400 || seen < SEEN * gassed)
            FAULTS.add("seed " + seed + ": too few gassed places see lava");
    }

    /**
     * The columns of a window where a gassed pocket meets its lava, and where it reaches past the
     * rule's height: found at the lava level and one up, not one down; found at the height and one
     * under, not one over. Counts both kinds and the wrong ones into found.
     */
    private static void limits(
            long seed, LocalPlaces places, byte[] cells, int ox, int oz, int[] found) {
        GenerationMaps maps = new GenerationMaps(seed);
        RealmMap realms = new RealmMap(seed, H);
        TerrainMap.Sample s = new TerrainMap.Sample();
        double[] tops = new double[RealmMap.realms().size()];
        for (int layer = 2; layer <= 3; layer++) {
            int melt = CollapseChambers.WORLD_FLOOR + layer * 144;
            melt += CollapseChambers.meltAbove(layer);
            for (int z = 0; z < SIDE; z += 3)
                for (int x = 0; x < SIDE; x += 3) {
                    int bx = ox + x, bz = oz + z;
                    boolean low =
                            cells[at(x, melt - 1 - BOTTOM, z)] == CaveType.LAVA
                                    && places.gasPocket(bx, melt, bz, ABOVE, DIP);
                    boolean high =
                            places.gasPocket(bx, melt + ABOVE, bz, 1000, DIP)
                                    && places.gasPocket(bx, melt + ABOVE + 1, bz, 1000, DIP);
                    if (!low && !high) continue;
                    maps.terrain.sample(bx, bz, s);
                    realms.tops(bx, bz, tops);
                    boolean right = true;
                    if (low) {
                        found[0]++;
                        right =
                                placed(places, bx, melt, bz, s, tops)
                                        && !placed(places, bx, melt - 1, bz, s, tops);
                        if (places.gasPocket(bx, melt + 1, bz, 1000, DIP))
                            right &= placed(places, bx, melt + 1, bz, s, tops);
                    }
                    if (high) {
                        found[1]++;
                        right &=
                                placed(places, bx, melt + ABOVE, bz, s, tops)
                                        && !placed(places, bx, melt + ABOVE + 1, bz, s, tops);
                        if (places.gasPocket(bx, melt + ABOVE - 1, bz, 1000, DIP))
                            right &= placed(places, bx, melt + ABOVE - 1, bz, s, tops);
                    }
                    if (!right) found[2]++;
                }
        }
    }

    /** Whether the climate names the block a gas pocket. */
    private static boolean placed(
            LocalPlaces places, int x, int y, int z, TerrainMap.Sample s, double[] tops) {
        SubsurfaceClimate.Reading r = new SubsurfaceClimate.Reading();
        return SubsurfaceClimate.local(places, x, y, z, s, tops, r) == LocalPlaces.Place.GAS_POCKET;
    }

    private static int at(int x, int y, int z) {
        return (y * SIDE + z) * SIDE + x;
    }

    /** Whether eyes over (x, y, z) see the top of lava within SIGHT blocks, not below y - 18. */
    private static boolean lavaSeen(byte[] cells, int x, int y, int z) {
        for (int yy = Math.max(0, y - 18); yy <= y; yy++)
            for (int zz = z - SIGHT; zz <= z + SIGHT; zz++)
                for (int xx = x - SIGHT; xx <= x + SIGHT; xx++)
                    if (cells[at(xx, yy, zz)] == CaveType.LAVA
                            && cells[at(xx, yy + 1, zz)] != CaveType.LAVA
                            && clear(cells, x, y, z, xx - x, yy + 1.0 - (y + 1.6), zz - z))
                        return true;
        return false;
    }

    private static boolean clear(byte[] cells, int x, int y, int z, int dx, double dy, int dz) {
        int steps = (int) (2 * Math.sqrt(dx * dx + dy * dy + dz * dz)) + 1;
        for (int k = 1; k < steps; k++) {
            double t = k / (double) steps;
            int px = (int) Math.floor(x + 0.5 + dx * t);
            int py = (int) Math.floor(y + 1.6 + dy * t);
            int pz = (int) Math.floor(z + 0.5 + dz * t);
            if (!CaveType.open(cells[at(px, py, pz)])) return false;
        }
        return true;
    }
}
