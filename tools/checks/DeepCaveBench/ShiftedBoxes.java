package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Carves boxes shifted off the cube grid near open cubes and compares them with the cubes, for each
 * type alone and for all merged. A plan bound that is too tight cuts a cave off flat at a cube
 * border: the cubes beyond skip the plan, a box that starts before the border does not. Cubes made
 * in other orders or on other threads are wrong in the same way and cannot show it. The seeds and
 * places are fixed, so every run compares the same boxes.
 */
final class ShiftedBoxes {
    private static final int EDGE = CaveType.EDGE, FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int TALL = (CollapseChambers.TOP - FLOOR) / EDGE;

    /** Cubes across a place's window. */
    private static final int SIDE = 10;

    /** Canonical seeds and random ones, each looked at where its number says. */
    private static final long[] SEEDS = {
        8675309L,
        2485331L,
        101L,
        4877351361785365745L,
        -6523154209970680249L,
        7391046025518327114L,
        -2206558810424713902L,
        1580937246601195483L
    };

    /** How many such places each seed gets. */
    private static final int PLACES = 2;

    /** A window's centre. */
    private record Place(long seed, int x, int z) {}

    private ShiftedBoxes() {}

    /** Whether every box held what the cubes hold. */
    static boolean run() {
        List<Place> places = new ArrayList<>();
        // Halls whose roofs the plan bound once cut off.
        places.add(new Place(2485331L, 6056, 7056));
        places.add(new Place(4877351361785365745L, -9079, 11059));
        places.add(new Place(-6523154209970680249L, 5998, 6073));
        // Cracks into crystal rooms, too rare for places drawn at random.
        places.add(new Place(8675309L, -10645, -13087));
        places.add(new Place(2485331L, -2424, 2130));
        places.add(new Place(2485331L, 276, 2738));
        for (long seed : SEEDS) {
            // Great shafts are too rare for places drawn at random.
            CaveCandidate.Focus shaft = ShaftFocus.of(seed);
            places.add(new Place(seed, shaft.x(), shaft.z()));
            Random random = new Random(seed);
            for (int i = 0; i < PLACES; i++)
                places.add(
                        new Place(
                                seed,
                                random.nextInt(32768) - 16384,
                                random.nextInt(32768) - 16384));
        }
        List<CaveCandidate> candidates = new ArrayList<>();
        for (DeepCaves.Member member : DeepCaves.MEMBERS) candidates.add(Members.alone(member));
        candidates.add(Members.all(false, Set.of()));

        boolean same = true;
        for (CaveCandidate candidate : candidates) {
            AtomicInteger boxes = new AtomicInteger(), wrong = new AtomicInteger();
            List<String> first =
                    IntStream.range(0, places.size())
                            .parallel()
                            .mapToObj(i -> compare(candidate, places.get(i), boxes, wrong))
                            .filter(fault -> fault != null)
                            .toList();
            System.out.printf(
                    "%s: %d boxes across cube borders, %d differ%n",
                    candidate.name(), boxes.get(), wrong.get());
            first.forEach(fault -> System.out.println("FAILED " + fault));
            if (boxes.get() == 0) System.out.println("FAILED nothing is open, nothing compared");
            same &= wrong.get() == 0 && boxes.get() > 0;
        }
        return same;
    }

    /** Compares the boxes round each open cube of one window; the first that differs, or null. */
    private static String compare(
            CaveCandidate candidate, Place place, AtomicInteger boxes, AtomicInteger wrong) {
        CaveType.Carver carver = candidate.open(place.seed);
        // One cube more on every side than is looked at, for the boxes that reach out of it.
        int across = SIDE + 2;
        int x0 = Math.floorDiv(place.x, EDGE) - across / 2;
        int z0 = Math.floorDiv(place.z, EDGE) - across / 2;
        byte[][] cubes = new byte[across * across * TALL][CaveType.CELLS];
        for (int i = 0; i < cubes.length; i++)
            carver.carve(
                    (x0 + i % across) * EDGE,
                    FLOOR + i / (across * across) * EDGE,
                    (z0 + i / across % across) * EDGE,
                    cubes[i]);
        Random random = new Random(place.seed ^ place.x * 31L ^ place.z);
        byte[] box = new byte[CaveType.CELLS];
        String first = null;
        for (int i = 0; i < cubes.length; i++) {
            int cx = i % across, cz = i / across % across, cy = i / (across * across);
            if (cx == 0 || cx == across - 1 || cz == 0 || cz == across - 1 || !open(cubes[i]))
                continue;
            // Half a cube up, half a cube down, and somewhere else round it.
            int[][] shifts = {
                {0, EDGE / 2, 0},
                {0, -EDGE / 2, 0},
                {shift(random), shift(random), shift(random)}
            };
            for (int[] s : shifts) {
                // Box corner in blocks from the window's lowest corner, inside the cubes made.
                int x = cx * EDGE + s[0], z = cz * EDGE + s[2];
                int y = Math.max(0, Math.min((TALL - 1) * EDGE, cy * EDGE + s[1]));
                carver.carve(x0 * EDGE + x, FLOOR + y, z0 * EDGE + z, box);
                boxes.incrementAndGet();
                for (int c = 0; c < box.length; c++) {
                    int bx = x + (c & 15), by = y + (c >> 8), bz = z + (c >> 4 & 15);
                    byte[] cube = cubes[(by / EDGE * across + bz / EDGE) * across + bx / EDGE];
                    if (box[c] == cube[CaveType.index(bx % EDGE, by % EDGE, bz % EDGE)]) continue;
                    wrong.incrementAndGet();
                    if (first == null)
                        first =
                                String.format(
                                        "%s, seed %d: block (%d, %d, %d) differs between a box"
                                                + " and its cube",
                                        candidate.name(),
                                        place.seed,
                                        x0 * EDGE + bx,
                                        FLOOR + by,
                                        z0 * EDGE + bz);
                    break;
                }
            }
        }
        return first;
    }

    private static int shift(Random random) {
        return random.nextInt(2 * EDGE - 1) - (EDGE - 1);
    }

    private static boolean open(byte[] cube) {
        for (byte cell : cube) if (CaveType.open(cell)) return true;
        return false;
    }
}
