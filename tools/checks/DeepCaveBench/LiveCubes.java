package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Compares cubes made by the live generator with the cells of the bench's own windows. It knows
 * nothing of Minecraft: DeepCaveCubesCheck hands it the cubes.
 */
public final class LiveCubes {
    private static final int EDGE = CaveType.EDGE, FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int TALL = (CollapseChambers.TOP - FLOOR) / EDGE;

    /** The cubes with beams {@link #beams} takes at least, and the columns out it goes for them. */
    private static final int BEAM_CUBES = 200, BEAM_REACH = 200;

    /** The generator under test. */
    public interface Source {
        /**
         * The cells of a cube by {@link #SOLID}, {@link #BEAM}, {@link #AIR} and {@link #LAVA}, in
         * the order y, z, x. Called on several threads at once.
         */
        byte[] cube(int cubeX, int cubeY, int cubeZ);
    }

    public static final byte SOLID = CaveType.ROCK,
            BEAM = CaveType.BEAM,
            AIR = CaveType.AIR,
            LAVA = CaveType.LAVA;

    private LiveCubes() {}

    /**
     * The faults found at one seed, in the bench's window there and in the one at a great shaft:
     * every cube of it, made in a shuffled order on every processor, then some again backwards; and
     * boxes straddling cube borders carved by the bench over the cells the live cubes hold.
     */
    public static List<String> compare(long seed, int size, Source live) {
        List<String> faults = new ArrayList<>();
        for (boolean atShaft : new boolean[] {false, true}) {
            CaveCandidate bench = Members.all(atShaft, java.util.Set.of());
            DeepCaveBench.Window w = new DeepCaveBench.Window(bench, seed, size);
            int across = size / EDGE;
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < across * across * TALL; i++) order.add(i);
            Random random = new Random(seed);
            Collections.shuffle(order, random);
            byte[] cells = new byte[w.cells.length];
            AtomicInteger wrong = new AtomicInteger(), again = new AtomicInteger();
            IntStream.range(0, order.size())
                    .parallel()
                    .forEach(
                            i -> {
                                if (!same(w, across, order.get(i), live, cells))
                                    wrong.incrementAndGet();
                            });
            for (int i = 499; i >= 0; i--)
                if (!same(w, across, order.get(i), live, null)) again.incrementAndGet();
            int straddling = 0;
            CaveType.Carver carver = bench.open(seed);
            byte[] box = new byte[CaveType.CELLS];
            for (int i = 0; i < 2000; i++) {
                int x = random.nextInt(size - EDGE), z = random.nextInt(size - EDGE);
                int y = random.nextInt((TALL - 1) * EDGE);
                carver.carve(w.x0 + x, FLOOR + y, w.z0 + z, box);
                for (int c = 0; c < box.length; c++)
                    if (kind(box[c])
                            != cells[w.at(x + (c & 15), y + (c >> 8), z + (c >> 4 & 15))]) {
                        straddling++;
                        break;
                    }
            }
            int open = 0;
            for (byte cell : cells) if (CaveType.open(cell)) open++;
            String where = "seed " + seed + (atShaft ? " at a shaft: " : ": ");
            System.out.printf(
                    "%s%d cubes from (%d, %d), %d open blocks; differing: %d cubes, %d of 500 made"
                            + " again, %d of 2000 boxes across cube borders%n",
                    where, order.size(), w.x0, w.z0, open, wrong.get(), again.get(), straddling);
            if (open == 0) faults.add(where + "nothing is open, so nothing was compared");
            if (wrong.get() + again.get() + straddling > 0) faults.add(where + "cells differ");
        }
        return faults;
    }

    private static boolean same(
            DeepCaveBench.Window w, int across, int cube, Source live, byte[] cells) {
        int bx = cube % across * EDGE, bz = cube / across % across * EDGE;
        int by = cube / (across * across) * EDGE;
        byte[] got =
                live.cube((w.x0 + bx) / EDGE, Math.floorDiv(FLOOR + by, EDGE), (w.z0 + bz) / EDGE);
        boolean same = true;
        for (int c = 0; c < got.length; c++) {
            int at = w.at(bx + (c & 15), by + (c >> 8), bz + (c >> 4 & 15));
            same &= got[c] == kind(w.cells[at]);
            if (cells != null) cells[at] = got[c];
        }
        return same;
    }

    /**
     * The faults found in cubes that hold crystal beams, which are too rare for {@link #compare}'s
     * windows: columns of cubes are searched outwards from the origin until there are beams enough,
     * among them a cube with no open cell and a beam that another cave crosses. A beam must be
     * selenite in the live cube and nothing else may be, and no cell another cave opens may be a
     * beam. Returns the cubes with beams and no open cell, which are too rare to ask of every seed.
     */
    public static int beams(long seed, Source live, List<String> faults) {
        CavePlans plans = new CavePlans(seed);
        CaveType.Carver crystals = new PackedCells().open(plans);
        CaveType.Carver merged = DeepCaves.open(plans, DeepCaves.MEMBERS);
        List<CaveType.Carver> others = new ArrayList<>();
        for (DeepCaves.Member member : DeepCaves.MEMBERS)
            if (!(member.type() instanceof PackedCells)) others.add(member.type().open(plans));
        DeepCaves caves = new DeepCaves(plans, new RealmMap(seed, TerrainHeightReference.DEFAULT));
        byte[] own = new byte[CaveType.CELLS], all = new byte[CaveType.CELLS];
        byte[] other = new byte[CaveType.CELLS];
        int cubes = 0, sealed = 0, crossed = 0, differing = 0, blocked = 0;
        long cells = 0;
        search:
        for (int ring = 0; ring <= BEAM_REACH; ring++)
            for (int cz = -ring; cz <= ring; cz++)
                for (int cx = -ring; cx <= ring; cx++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != ring) continue;
                    for (int y = FLOOR / EDGE; y < CollapseChambers.TOP / EDGE; y++) {
                        crystals.carve(cx * EDGE, y * EDGE, cz * EDGE, own);
                        if (!holds(own, CaveType.BEAM)) continue;
                        merged.carve(cx * EDGE, y * EDGE, cz * EDGE, all);
                        boolean open = false, beam = false, unstable = false, cross = false;
                        for (byte cell : all) {
                            open |= CaveType.open(cell);
                            beam |= cell == CaveType.BEAM;
                        }
                        for (CaveType.Carver carver : others) {
                            carver.carve(cx * EDGE, y * EDGE, cz * EDGE, other);
                            for (int c = 0; c < other.length; c++) {
                                if (!CaveType.open(other[c])) continue;
                                cross |= own[c] == CaveType.BEAM;
                                if (all[c] == CaveType.BEAM) blocked++;
                            }
                        }
                        caves.carve(cx, y, cz);
                        for (int c = 0; c < CaveType.CELLS; c++)
                            unstable |= caves.unstable(c & 15, c >> 8, c >> 4 & 15);
                        byte[] got = live.cube(cx, y, cz);
                        for (int c = 0; c < got.length; c++) {
                            if (all[c] == CaveType.BEAM) cells++;
                            if (got[c] != kind(all[c])) {
                                differing++;
                                break;
                            }
                        }
                        cubes++;
                        if (beam && !open && !unstable) sealed++;
                        if (cross) crossed++;
                        if (cubes >= BEAM_CUBES && sealed > 0 && crossed > 0) break search;
                    }
                }
        System.out.printf(
                "seed %d: %d cubes with beams, %d beam blocks, %d cubes with beams and no open"
                        + " cell, %d crossed by another cave; differing: %d cubes; beam cells"
                        + " another cave opens: %d%n",
                seed, cubes, cells, sealed, crossed, differing, blocked);
        String where = "seed " + seed + " at the beams: ";
        if (cells == 0 || crossed == 0) faults.add(where + "not every kind of cube was found");
        if (differing > 0) faults.add(where + "cells differ");
        if (blocked > 0) faults.add(where + "beams block another cave");
        return sealed;
    }

    private static boolean holds(byte[] cells, byte value) {
        for (byte cell : cells) if (cell == value) return true;
        return false;
    }

    /**
     * What a cell is in the world: rubble, thin floors and linings are the realm's rock, and beams
     * are a block of their own.
     */
    private static byte kind(byte cell) {
        return CaveType.open(cell) || cell == CaveType.BEAM ? cell : SOLID;
    }
}
