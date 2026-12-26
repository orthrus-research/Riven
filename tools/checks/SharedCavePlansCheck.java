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
import java.util.concurrent.locks.LockSupport;
import java.util.zip.CRC32C;

/**
 * Deep cubes made by many threads at once, each in an order of its own over the plans they share,
 * equal the ones a single thread makes with plans of its own. Two worlds are always made at the same
 * time, half of the threads on each. Usage: SharedCavePlansCheck [break=place|torn|worlds] [seed
 * ...] (default 8675309, 2485331 and 101; from two up).
 *
 * <p>The rounds are: every cube of two windows, one at a great shaft; a few cubes from nothing
 * remembered, over and over; and stores so small that every plan is soon dropped. Each run also
 * proves that it sees a careless sharing, and must reject stores that forget which place a plan is
 * for (place), that keep keys and plans apart so that a thread sees one without the other (torn),
 * and that both worlds use (worlds). break= checks such stores in place of the real ones, and the
 * run must fail.
 *
 * <p>The torn stores wait between their two writes, so their rejection proves only that the check
 * sees a reader that comes into a wide gap. It does not prove that a missing memory fence would be
 * seen, least of all on x86; the real store is safe by its construction, not by this test.
 *
 * <p>For the default seeds the single thread's cells must also have the CRC committed here, so the
 * deep terrain cannot change without a new terrain version.
 */
public final class SharedCavePlansCheck {
    private static final int THREADS = 12;

    /** Side of a window in cubes, and the cubes in a stack. */
    private static final int SIDE = 6;

    private static final int EDGE = CaveType.EDGE, FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int TALL = (CollapseChambers.TOP - FLOOR) / EDGE;

    /** Rounds from nothing remembered, and the cubes each thread makes in one of them. */
    private static final int COLD = 24, FEW = 48;

    /** Cubes each thread makes with the smallest stores, where most plans are made again. */
    private static final int SMALL = 160;

    /** CRC32C of one thread's cells by seed: new values come with a new TerrainMap.VERSION. */
    private static final Map<Long, Long> COMMITTED =
            Map.of(8675309L, 0xe91f8a09L, 2485331L, 0x2a774623L, 101L, 0x1be531a0L);

    private SharedCavePlansCheck() {}

    /** A cube by its lowest corner. */
    private record Cube(int x, int y, int z) {}

    /** The cubes of one world, and their cells as one thread makes them. */
    private record Expected(long seed, List<Cube> cubes, byte[][] cells) {}

    /** How a round's worlds get their stores. */
    private interface Sharing {
        /** Stores for one more world, none with more room than given. */
        CavePlans.Stores world(int most);
    }

    public static void main(String[] args) throws InterruptedException {
        String broken = null;
        List<Long> seeds = new ArrayList<>();
        for (String arg : args)
            if (arg.startsWith("break=")) broken = arg.substring(6);
            else seeds.add(Long.parseLong(arg));
        if (seeds.isEmpty()) seeds = List.of(8675309L, 2485331L, 101L);
        if (seeds.size() < 2) throw new IllegalArgumentException("Two seeds or more");

        List<Expected> worlds = new ArrayList<>();
        for (long seed : seeds) worlds.add(expected(seed));
        List<String> faults = new ArrayList<>();
        for (Expected world : worlds) changed(world, faults);
        for (int i = 0; i < worlds.size(); i++) {
            Expected one = worlds.get(i), other = worlds.get((i + 1) % worlds.size());
            faults.addAll(rounds(broken, one, other));
        }
        if (broken == null)
            for (String how : List.of("place", "torn", "worlds")) {
                List<String> seen = rounds(how, worlds.get(0), worlds.get(1));
                System.out.println("self-test, broken " + how + ": " + seen);
                if (seen.isEmpty()) faults.add("stores broken by " + how + " were not rejected");
            }
        for (String fault : faults) System.out.println("FAILED " + fault);
        if (!faults.isEmpty()) System.exit(1);
        System.out.println("Cubes of many threads equal the cubes of one");
    }

    /** One thread's cubes, in the order of their places. */
    private static Expected expected(long seed) {
        GreatShafts.Plan shaft = shaft(seed);
        int x = (int) shaft.x, z = (int) shaft.z;
        List<Cube> cubes = new ArrayList<>();
        window(cubes, x, z);
        window(cubes, x + 1024, z - 640);
        CaveType.Carver caves = open(new CavePlans(seed));
        byte[][] cells = new byte[cubes.size()][CaveType.CELLS];
        long open = 0;
        for (int i = 0; i < cells.length; i++) {
            Cube c = cubes.get(i);
            caves.carve(c.x, c.y, c.z, cells[i]);
            for (byte cell : cells[i]) if (CaveType.open(cell)) open++;
        }
        System.out.printf("seed %d: %d cubes, %d open blocks%n", seed, cells.length, open);
        if (open == 0) throw new AssertionError("Nothing is open, so nothing would be compared");
        return new Expected(seed, cubes, cells);
    }

    /** Compares a seed's cells with the committed CRC, where there is one. */
    private static void changed(Expected world, List<String> faults) {
        CRC32C crc = new CRC32C();
        for (byte[] cells : world.cells) crc.update(cells);
        System.out.printf("seed %d: cells crc %08x%n", world.seed, crc.getValue());
        Long committed = COMMITTED.get(world.seed);
        if (committed != null && committed != crc.getValue())
            faults.add(
                    String.format(
                            "seed %d: the deep caves' cells have crc %08x, not the committed %08x:"
                                    + " the terrain changed, so raise TerrainMap.VERSION and"
                                    + " commit the new values in SharedCavePlansCheck",
                            world.seed, crc.getValue(), committed));
    }

    /** The generator's caves, whose cells tell more than whether a block is open. */
    private static CaveType.Carver open(CavePlans plans) {
        return DeepCaves.open(plans, DeepCaves.MEMBERS);
    }

    /** The great shaft of the first cell that has one. */
    private static GreatShafts.Plan shaft(long seed) {
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(new CavePlans(seed));
        for (int cell = 0; ; cell++) {
            GreatShafts.Plan plan = shafts.plan(0, cell, 0);
            if (plan.present) return plan;
        }
    }

    private static void window(List<Cube> cubes, int x, int z) {
        int x0 = Math.floorDiv(x, EDGE) - SIDE / 2, z0 = Math.floorDiv(z, EDGE) - SIDE / 2;
        for (int cy = 0; cy < TALL; cy++)
            for (int cz = 0; cz < SIDE; cz++)
                for (int cx = 0; cx < SIDE; cx++)
                    cubes.add(new Cube((x0 + cx) * EDGE, FLOOR + cy * EDGE, (z0 + cz) * EDGE));
    }

    private static List<String> rounds(String broken, Expected one, Expected other)
            throws InterruptedException {
        List<String> faults = new ArrayList<>();
        round("all cubes", broken, one, other, Integer.MAX_VALUE, Integer.MAX_VALUE, 1, faults);
        round("nothing remembered", broken, one, other, Integer.MAX_VALUE, FEW, COLD, faults);
        round("smallest stores", broken, one, other, 4, SMALL, 1, faults);
        return faults;
    }

    /** Runs one kind of round some times, each from nothing remembered. */
    private static void round(
            String name,
            String broken,
            Expected one,
            Expected other,
            int most,
            int cubes,
            int times,
            List<String> faults)
            throws InterruptedException {
        AtomicInteger made = new AtomicInteger(), wrong = new AtomicInteger();
        for (int time = 0; time < times; time++) {
            Sharing sharing = sharing(broken);
            List<Expected> worlds = List.of(one, other);
            List<CavePlans> plans = new ArrayList<>();
            for (Expected world : worlds) plans.add(new CavePlans(world.seed, sharing.world(most)));
            CountDownLatch start = new CountDownLatch(1);
            List<Thread> threads = new ArrayList<>();
            // All threads of a world take the same cubes, so that they want the same plans at once.
            long pick = one.seed + time;
            for (int t = 0; t < THREADS; t++) {
                Expected world = worlds.get(t % 2);
                CavePlans shared = plans.get(t % 2);
                Random order = new Random(31 * pick + t);
                threads.add(
                        new Thread(
                                () -> {
                                    List<Integer> mine = new ArrayList<>();
                                    for (int i = 0; i < world.cubes.size(); i++) mine.add(i);
                                    Collections.shuffle(mine, new Random(pick));
                                    mine = mine.subList(0, Math.min(cubes, mine.size()));
                                    Collections.shuffle(mine, order);
                                    CaveType.Carver caves = open(shared);
                                    byte[] out = new byte[CaveType.CELLS];
                                    try {
                                        start.await();
                                    } catch (InterruptedException e) {
                                        throw new IllegalStateException(e);
                                    }
                                    for (int i : mine) {
                                        if (!same(caves, world, i, out)) wrong.incrementAndGet();
                                        made.incrementAndGet();
                                    }
                                }));
            }
            for (Thread thread : threads) thread.start();
            start.countDown();
            for (Thread thread : threads) thread.join();
        }
        int expected =
                times
                        * THREADS
                        / 2
                        * (Math.min(cubes, one.cells.length) + Math.min(cubes, other.cells.length));
        String result =
                String.format(
                        "%s, seeds %d and %d: %d of %d cubes differ",
                        name, one.seed, other.seed, wrong.get(), expected);
        if (broken == null) System.out.println(result);
        if (wrong.get() > 0 || made.get() != expected) faults.add(result);
    }

    private static boolean same(CaveType.Carver caves, Expected world, int i, byte[] out) {
        Cube c = world.cubes.get(i);
        try {
            caves.carve(c.x, c.y, c.z, out);
            return Arrays.equals(out, world.cells[i]);
        } catch (RuntimeException e) {
            // A plan for another place or world may not even fit the cube.
            return false;
        }
    }

    private static Sharing sharing(String broken) {
        if (broken == null) return most -> stores(most, SharedPlans::new);
        return switch (broken) {
            case "place" -> most -> stores(most, Misplaced::new);
            case "torn" -> most -> stores(most, Torn::new);
            case "worlds" -> {
                Map<Integer, SharedPlans<?>> kept = new HashMap<>();
                yield most -> new BothWorlds(most, kept);
            }
            default -> throw new IllegalArgumentException("break=place, torn or worlds");
        };
    }

    private interface Maker {
        SharedPlans<Object> of(int capacity);
    }

    private static CavePlans.Stores stores(int most, Maker maker) {
        return new CavePlans.Stores() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> SharedPlans<T> of(int capacity) {
                return (SharedPlans<T>) maker.of(Math.min(most, capacity));
            }
        };
    }

    /** Takes a plan for the one beside it. */
    private static final class Misplaced extends SharedPlans<Object> {
        Misplaced(int capacity) {
            super(capacity);
        }

        @Override
        Object get(long id, int x, int z) {
            return super.get(id, x & ~1, z);
        }

        @Override
        Object keep(long id, int x, int z, Object plan) {
            return super.keep(id, x & ~1, z, plan);
        }
    }

    /** Writes the key and the plan one after the other, where a reader may come in between. */
    private static final class Torn extends SharedPlans<Object> {
        /** Nanoseconds between the two writes. */
        private static final long GAP = 100_000;

        private final String[] keys;
        private final Object[] plans;

        Torn(int capacity) {
            super(capacity);
            keys = new String[capacity];
            plans = new Object[capacity];
        }

        private int slot(String key) {
            return key.hashCode() & keys.length - 1;
        }

        @Override
        Object get(long id, int x, int z) {
            String key = id + " " + x + " " + z;
            int slot = slot(key);
            return key.equals(keys[slot]) ? plans[slot] : null;
        }

        @Override
        Object keep(long id, int x, int z, Object plan) {
            String key = id + " " + x + " " + z;
            int slot = slot(key);
            keys[slot] = key;
            // Long enough that a reader comes in between in every run, not only in a lucky one.
            LockSupport.parkNanos(GAP);
            plans[slot] = plan;
            return plan;
        }
    }

    /** Hands the second world the stores of the first. */
    private static final class BothWorlds implements CavePlans.Stores {
        private final int most;
        private final Map<Integer, SharedPlans<?>> kept;
        private int next;

        BothWorlds(int most, Map<Integer, SharedPlans<?>> kept) {
            this.most = most;
            this.kept = kept;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> SharedPlans<T> of(int capacity) {
            return (SharedPlans<T>)
                    kept.computeIfAbsent(next++, i -> new SharedPlans<>(Math.min(most, capacity)));
        }
    }
}
