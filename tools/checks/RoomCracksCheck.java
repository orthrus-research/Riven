package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * Checks the cracks into crystal rooms, from the finished cells and with a search of its own. For
 * every crystal room of a wide area on three seeds:
 *
 * <ul>
 *   <li>a room with a crack can be walked into from the cave by a body of a player's size, 0.6 wide
 *       and 1.8 high, that jumps one block and never drops more;
 *   <li>every crack is narrow and low;
 *   <li>every floor of a crack has two blocks of rock under it, three where the crack itself runs
 *       below, and none is unstable stone;
 *   <li>a room without one stays sealed, and so does every room with no cave within 16 blocks;
 *   <li>cells outside the cracks are what the caves alone make them, no crack enters a room's own
 *       cells, where the beams are, and none opens a second cave;
 *   <li>every crack keeps inside the Upper Beneath;
 *   <li>cubes asked for in another order, on many threads, from stores that forget, and boxes that
 *       lie across cube borders hold the same cells.
 * </ul>
 */
public final class RoomCracksCheck {
    private static final int EDGE = CaveType.EDGE, CELLS = CaveType.CELLS;
    private static final long[] SEEDS = {8675309L, 2485331L, 101L};

    /** The most blocks of rock between a room with a crack and the cave. */
    private static final int NEAR = 16;

    /** The tallest a crack may be, and the widest, in open blocks. */
    private static final int TALLEST = 8, WIDEST = 3;

    /** The most squares two blocks wide a crack may have at one height, for each of its cells. */
    private static final double BROAD = 0.35;

    /** Blocks of rock under a crack's floor, and where the crack itself runs below. */
    private static final int UNDER = 2, BETWEEN = 3;

    /** Blocks round a room that are looked at. */
    private static final int ROUND = 32;

    /** Places a body is tried at along one block, and floor blocks it must reach in the cave. */
    private static final int FINE = 4, ROAM = 20;

    /** Blocks round a crack in which a body is walked. */
    private static final int SIGHT = 12;

    /** The shares of the sealed rooms that may be opened, in percent. */
    private static final double FEWEST = 10, MOST = 25;

    /** Plan cells from the middle to the area's edge; an argument sets another. */
    private static int area = 60;

    private record Room(PackedCells.Room m, long id, int cx, int cz) {}

    /**
     * What one room came to: faults, whether a cave touched it already, and its crack's length,
     * cells, floor blocks and how many of those are unstable.
     */
    private record Result(
            List<String> faults, boolean opened, int length, int cells, int floors, int unstable) {
        Result(List<String> faults, boolean opened) {
            this(faults, opened, 0, 0, 0, 0);
        }
    }

    public static void main(String[] args) {
        if (args.length > 0) area = Integer.parseInt(args[0]);
        List<String> faults = new ArrayList<>();
        int rooms = 0, before = 0, floors = 0, unstable = 0;
        List<Integer> lengths = new ArrayList<>();
        for (long seed : SEEDS) {
            List<Room> all = rooms(seed);
            CavePlans plans = new CavePlans(seed);
            ThreadLocal<Look> looks = ThreadLocal.withInitial(() -> new Look(seed, plans));
            List<Result> results =
                    all.parallelStream().map(r -> looks.get().at(seed, r, all)).toList();
            List<Room> cracked = new ArrayList<>();
            for (int i = 0; i < results.size(); i++) {
                Result r = results.get(i);
                faults.addAll(r.faults);
                rooms++;
                if (r.opened) before++;
                floors += r.floors;
                unstable += r.unstable;
                if (r.cells > 0) {
                    lengths.add(r.length);
                    cracked.add(all.get(i));
                }
            }
            faults.addAll(orders(seed, cracked, plans));
        }
        Collections.sort(lengths);
        int sealed = rooms - before, cracks = lengths.size();
        double share = 100.0 * cracks / sealed;
        System.out.printf(
                "%d crystal rooms: %d open to a cave already, %d cracked (%.1f%% of the sealed),"
                        + " %d stay sealed%n",
                rooms, before, cracks, share, sealed - cracks);
        if (cracks > 0)
            System.out.printf(
                    "crack length: least %d, median %d, 90%% within %d, most %d%n",
                    lengths.get(0),
                    lengths.get(cracks / 2),
                    lengths.get(cracks * 9 / 10),
                    lengths.get(cracks - 1));
        System.out.printf("floor blocks of the cracks: %d, unstable: %d%n", floors, unstable);
        if (!(share >= FEWEST && share <= MOST))
            faults.add(String.format("cracked share outside %.0f-%.0f%%", FEWEST, MOST));
        faults.stream().limit(20).forEach(f -> System.out.println("FAILED " + f));
        System.out.println(faults.isEmpty() ? "room cracks hold" : faults.size() + " faults");
        if (!faults.isEmpty()) System.exit(1);
    }

    private static List<Room> rooms(long seed) {
        PackedCells.Cells packed = new PackedCells.Cells(new CavePlans(seed));
        List<Room> found = new ArrayList<>();
        for (int cz = -area; cz < area; cz++)
            for (int cx = -area; cx < area; cx++)
                for (int layer = PackedCells.DOME_LOW; layer <= PackedCells.DOME_HIGH; layer++) {
                    var clusters = packed.plan(cx, layer, cz).clusters();
                    for (int i = 0; i < clusters.size(); i++)
                        if (clusters.get(i).room != null)
                            found.add(new Room(clusters.get(i).room, layer * 2L + i, cx, cz));
                }
        return found;
    }

    /** Looks at the cells round one room after another. One thread. */
    private static final class Look {
        private final CaveType.Carver alone, whole;
        private final RoomCracks.Cracks cracks;
        private final DeepCaves finished;

        private int x0, y0, z0, wide, tall, deep;
        private byte[] caves, all;

        Look(long seed, CavePlans plans) {
            alone = DeepCaves.open(plans, DeepCaves.CAVES);
            whole = DeepCaves.open(plans, DeepCaves.MEMBERS);
            cracks = new RoomCracks.Cracks(plans);
            finished = new DeepCaves(plans, new RealmMap(seed, TerrainHeightReference.DEFAULT));
        }

        Result at(long seed, Room room, List<Room> rooms) {
            PackedCells.Room m = room.m;
            double r = Math.max(m.a(), m.c()) + ROUND;
            x0 = down(m.x() - r);
            z0 = down(m.z() - r);
            y0 = down(m.y() - m.b() - ROUND);
            wide = down(m.x() + r) + EDGE - x0;
            deep = down(m.z() + r) + EDGE - z0;
            tall = down(m.y() + m.b() + ROUND) + EDGE - y0;
            caves = cells(alone);
            all = cells(whole);

            List<String> faults = new ArrayList<>();
            String where =
                    String.format("seed %d, room %.0f %.0f %.0f: ", seed, m.x(), m.y(), m.z());
            RoomCracks.Crack crack = cracks.crack(m, room.id, room.cx, room.cz);
            boolean[] in = new boolean[all.length];
            boolean stray = false;
            for (int i = 0; i < in.length; i++) in[i] = inside(m, i);
            for (int c = 0; c < crack.cells().length; c += 3) {
                int x = crack.cells()[c], y = crack.cells()[c + 1], z = crack.cells()[c + 2];
                if (y < CollapseChambers.WORLD_FLOOR + 6 * CollapseChambers.LAYER + 2
                        || y >= CollapseChambers.TOP - 6) {
                    faults.add(where + "the crack leaves the Upper Beneath at " + y);
                    return new Result(faults, false);
                }
                int i = at(x - x0, y - y0, z - z0);
                if (all[i] != CaveType.AIR || CaveType.open(caves[i])) stray = true;
                if (in[i]) faults.add(where + "the crack enters the room's own cells");
            }
            // Cracks of other rooms in sight are cracks too.
            boolean[] cut = new boolean[all.length];
            for (Room other : rooms) {
                if (Math.abs(other.m.x() - m.x()) > 160 || Math.abs(other.m.z() - m.z()) > 160)
                    continue;
                int[] cells = cracks.crack(other.m, other.id, other.cx, other.cz).cells();
                for (int c = 0; c < cells.length; c += 3) {
                    int x = cells[c] - x0, y = cells[c + 1] - y0, z = cells[c + 2] - z0;
                    if (x < 0 || x >= wide || y < 0 || y >= tall || z < 0 || z >= deep) continue;
                    cut[at(x, y, z)] = true;
                }
            }
            if (stray) faults.add(where + "a cell of the crack is not air cut from rock");
            for (int i = 0; i < all.length; i++)
                if (all[i] != caves[i] && !cut[i]) {
                    faults.add(where + "a cell outside every crack changed");
                    break;
                }

            boolean opened = meets(caves, in);
            int near = nearest(in);
            boolean cracked = crack.cells().length > 0;
            if (opened && cracked) faults.add(where + "an open room got a crack");
            if (!cracked) {
                if (!opened && meets(all, in)) faults.add(where + "a sealed room is open");
                return new Result(faults, opened);
            }
            if (near > NEAR)
                faults.add(where + "a crack, but the nearest cave is " + near + " blocks away");
            if (bodies(crack, in) != 1) faults.add(where + "the crack opens another cave");
            int length = walk(crack, in);
            if (length < 0) faults.add(where + "a player cannot walk in from the cave");
            if (length > NEAR + 2) faults.add(where + "the crack is " + length + " long");
            String shape = shape(crack);
            if (shape != null) faults.add(where + shape);
            int[] floors = floors(crack, where, faults);
            return new Result(
                    faults, opened, length, crack.cells().length / 3, floors[0], floors[1]);
        }

        /** The window's cells that belong to a crack. */
        private boolean[] own(RoomCracks.Crack crack) {
            boolean[] own = new boolean[all.length];
            int[] c = crack.cells();
            for (int i = 0; i < c.length; i += 3)
                own[at(c[i] - x0, c[i + 1] - y0, c[i + 2] - z0)] = true;
            return own;
        }

        /** What makes a crack no narrow one, or null. */
        private String shape(RoomCracks.Crack crack) {
            boolean[] own = own(crack);
            int flat = wide * deep, squares = 0, cells = crack.cells().length / 3;
            for (int i = 0; i < own.length; i++) {
                if (!own[i]) continue;
                int up = 1;
                while (i + up * flat < own.length && own[i + up * flat]) up++;
                if (up > TALLEST) return "the crack is " + up + " high";
                if (square(own, i, WIDEST + 1)) return "the crack is over " + WIDEST + " wide";
                if (square(own, i, 2)) squares++;
            }
            if (squares <= BROAD * cells) return null;
            return "the crack is broad: " + squares + " squares in " + cells + " cells";
        }

        /** Whether a square of cells at one height is a crack's, i its lowest corner. */
        private boolean square(boolean[] own, int i, int side) {
            for (int z = 0; z < side; z++)
                for (int x = 0; x < side; x++) if (!own[i + z * wide + x]) return false;
            return true;
        }

        /** Looks under every floor of a crack: how many floor blocks, and how many unstable. */
        private int[] floors(RoomCracks.Crack crack, String where, List<String> faults) {
            boolean[] own = own(crack);
            int flat = wide * deep, floors = 0, unstable = 0;
            for (int i = 0; i < own.length; i++) {
                if (!own[i] || CaveType.open(all[i - flat])) continue;
                floors++;
                int rock = 1;
                while (rock < BETWEEN && !CaveType.open(all[i - (rock + 1) * flat])) rock++;
                int x = x0 + i % wide, y = y0 + i / flat - 1, z = z0 + i / wide % deep;
                String place = " at " + x + " " + y + " " + z;
                if (rock < UNDER || rock < BETWEEN && own[i - (rock + 1) * flat])
                    faults.add(where + "too little rock under the crack: " + rock + place);
                finished.carve(x >> 4, y >> 4, z >> 4);
                if (!finished.unstable(x & 15, y & 15, z & 15)) continue;
                unstable++;
                faults.add(where + "the crack's floor is unstable" + place);
            }
            return new int[] {floors, unstable};
        }

        private static int down(double v) {
            return Math.floorDiv((int) Math.floor(v), EDGE) * EDGE;
        }

        private byte[] cells(CaveType.Carver carver) {
            byte[] into = new byte[wide * tall * deep], cube = new byte[CELLS];
            for (int y = 0; y < tall; y += EDGE)
                for (int z = 0; z < deep; z += EDGE)
                    for (int x = 0; x < wide; x += EDGE) {
                        if (y0 + y >= CollapseChambers.TOP) continue;
                        if (y0 + y < CollapseChambers.WORLD_FLOOR) continue;
                        carver.carve(x0 + x, y0 + y, z0 + z, cube);
                        for (int i = 0; i < CELLS; i++)
                            into[at(x + (i & 15), y + (i >> 8), z + (i >> 4 & 15))] = cube[i];
                    }
            return into;
        }

        private int at(int x, int y, int z) {
            return (y * deep + z) * wide + x;
        }

        private boolean inside(PackedCells.Room m, int i) {
            double px = x0 + i % wide + 0.5, pz = z0 + i / wide % deep + 0.5;
            return m.reach(px, y0 + i / (wide * deep) + 0.5, pz, 0) < 1;
        }

        /** The neighbours of a cell on six sides that lie in the window. */
        private int[] beside(int i) {
            int x = i % wide, z = i / wide % deep, y = i / (wide * deep), n = 0;
            int[] found = new int[6];
            if (x > 0) found[n++] = i - 1;
            if (x < wide - 1) found[n++] = i + 1;
            if (z > 0) found[n++] = i - wide;
            if (z < deep - 1) found[n++] = i + wide;
            if (y > 0) found[n++] = i - wide * deep;
            if (y < tall - 1) found[n++] = i + wide * deep;
            return Arrays.copyOf(found, n);
        }

        /** Whether open cells inside the room touch open cells outside it. */
        private boolean meets(byte[] cells, boolean[] in) {
            for (int i = 0; i < cells.length; i++)
                if (in[i] && CaveType.open(cells[i]))
                    for (int n : beside(i)) if (!in[n] && CaveType.open(cells[n])) return true;
            return false;
        }

        /** Blocks of rock, corner to corner allowed, between the room and the nearest cave. */
        private int nearest(boolean[] in) {
            // Each cell's distance from the room, from those before it, then from those after it.
            byte[] far = new byte[in.length];
            int most = NEAR + 2, found = most;
            for (int i = 0; i < in.length; i++) far[i] = (byte) (in[i] ? 0 : most);
            for (int way = 1; way >= -1; way -= 2)
                for (int n = 0; n < in.length; n++) {
                    int i = way > 0 ? n : in.length - 1 - n;
                    int x = i % wide, z = i / wide % deep, y = i / (wide * deep);
                    if (x == 0 || x == wide - 1 || z == 0 || z == deep - 1) continue;
                    if (y == 0 || y == tall - 1) continue;
                    int least = far[i];
                    for (int side = 0; side < 13; side++) {
                        // The 13 neighbours earlier in the window.
                        int by = side / 9 - 1, bz = side / 3 % 3 - 1, bx = side % 3 - 1;
                        least = Math.min(least, far[i + way * at(bx, by, bz)] + 1);
                    }
                    far[i] = (byte) least;
                }
            for (int i = 0; i < in.length; i++)
                if (!in[i] && CaveType.open(caves[i])) found = Math.min(found, far[i] - 1);
            return found;
        }

        /** How many caves the crack's cells touch, counted by what joins them in the window. */
        private int bodies(RoomCracks.Crack crack, boolean[] in) {
            boolean[] seen = new boolean[caves.length];
            int found = 0;
            for (int c = 0; c < crack.cells().length; c += 3) {
                int i =
                        at(
                                crack.cells()[c] - x0,
                                crack.cells()[c + 1] - y0,
                                crack.cells()[c + 2] - z0);
                for (int n : beside(i)) {
                    if (seen[n] || in[n] || !CaveType.open(caves[n])) continue;
                    found++;
                    List<Integer> queue = new ArrayList<>(List.of(n));
                    seen[n] = true;
                    for (int head = 0; head < queue.size(); head++)
                        for (int o : beside(queue.get(head)))
                            if (!seen[o] && !in[o] && CaveType.open(caves[o])) {
                                seen[o] = true;
                                queue.add(o);
                            }
                }
            }
            return found;
        }

        /**
         * Walks a body from the cave, across a floor of some size, through the crack to a floor in
         * the room, in steps of a quarter block. Returns the blocks walked in the crack, or -1.
         */
        private int walk(RoomCracks.Crack crack, boolean[] in) {
            // The box round the crack, with some of the room and the cave.
            int bx = crack.x0() - x0 - SIGHT, bz = crack.z0() - z0 - SIGHT;
            int by = Math.max(1, crack.y0() - y0 - SIGHT);
            int w = (crack.x1() - crack.x0() + 2 * SIGHT + 1) * FINE;
            int d = (crack.z1() - crack.z0() + 2 * SIGHT + 1) * FINE;
            int h = Math.min(tall - 3, crack.y1() - y0 + SIGHT) - by;
            int[] walked = new int[w * d * h];
            Arrays.fill(walked, -1);
            // 0-1 search from the room's side: only steps inside the crack count.
            java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
            for (int i = 0; i < walked.length; i++) {
                int cell = cell(i, w, d, bx, by, bz);
                if (in[cell] && fits(i, w, d, bx, by, bz, 0) && holds(i, w, d, bx, by, bz)) {
                    walked[i] = 0;
                    queue.add(i);
                }
            }
            boolean[] done = new boolean[walked.length];
            java.util.Set<Integer> roamed = new java.util.HashSet<>();
            int first = -1;
            while (!queue.isEmpty()) {
                int c = queue.poll();
                if (done[c]) continue;
                done[c] = true;
                int cell = cell(c, w, d, bx, by, bz);
                if (!in[cell] && CaveType.open(caves[cell])) {
                    if (first < 0) first = walked[c];
                    if (roamed.add(cell) && roamed.size() >= ROAM) return (first + FINE - 1) / FINE;
                }
                int x = c % w, z = c / w % d, y = c / (w * d);
                for (int s = 0; s < 4; s++) {
                    int nx = x + (s == 0 ? 1 : s == 1 ? -1 : 0);
                    int nz = z + (s == 2 ? 1 : s == 3 ? -1 : 0);
                    if (nx < 0 || nx >= w || nz < 0 || nz >= d) continue;
                    for (int up = -1; up <= 1; up++) {
                        if (y + up < 0 || y + up >= h) continue;
                        int e = ((y + up) * d + nz) * w + nx;
                        if (done[e] || !fits(e, w, d, bx, by, bz, 0)) continue;
                        if (up != 0 && !fits(up > 0 ? c : e, w, d, bx, by, bz, 1)) continue;
                        if (!holds(e, w, d, bx, by, bz)) continue;
                        int cost = CaveType.open(caves[cell(e, w, d, bx, by, bz)]) ? 0 : 1;
                        if (walked[e] >= 0 && walked[e] <= walked[c] + cost) continue;
                        walked[e] = walked[c] + cost;
                        if (cost == 0) queue.addFirst(e);
                        else queue.addLast(e);
                    }
                }
            }
            return -1;
        }

        /** The cell of the window that holds the middle of a body's feet. */
        private int cell(int i, int w, int d, int bx, int by, int bz) {
            return at(bx + i % w / FINE, by + i / (w * d), bz + i / w % d / FINE);
        }

        /** Whether a body stands clear of rock, with room above it to rise the given blocks. */
        private boolean fits(int i, int w, int d, int bx, int by, int bz, int rise) {
            return clear(i, w, d, bx, by, bz, 0, (int) Math.ceil(1.8 + rise));
        }

        /** Whether some block under a body carries it. */
        private boolean holds(int i, int w, int d, int bx, int by, int bz) {
            return !clear(i, w, d, bx, by, bz, -1, 0);
        }

        private boolean clear(int i, int w, int d, int bx, int by, int bz, int from, int to) {
            double x = bx + (i % w + 0.5) / FINE, z = bz + (i / w % d + 0.5) / FINE;
            int y = by + i / (w * d);
            for (int cz = (int) Math.floor(z - 0.3); cz <= (int) Math.floor(z + 0.3); cz++)
                for (int cx = (int) Math.floor(x - 0.3); cx <= (int) Math.floor(x + 0.3); cx++)
                    for (int cy = y + from; cy < y + to; cy++)
                        if (!CaveType.open(all[at(cx, cy, cz)])) return false;
            return true;
        }
    }

    /** The cubes and shifted boxes round the first cracks, asked for in other ways. */
    private static List<String> orders(long seed, List<Room> cracked, CavePlans plans) {
        List<int[]> cubes = new ArrayList<>();
        List<Room> some = cracked.subList(0, Math.min(12, cracked.size()));
        CaveType.Carver first = DeepCaves.open(plans, DeepCaves.MEMBERS);
        RoomCracks.Cracks cracks = new RoomCracks.Cracks(plans);
        for (Room r : some) {
            RoomCracks.Crack c = cracks.crack(r.m, r.id, r.cx, r.cz);
            for (int y = Look.down(c.y0()); y <= c.y1(); y += EDGE)
                for (int z = Look.down(c.z0()) - EDGE; z <= c.z1() + EDGE; z += EDGE)
                    for (int x = Look.down(c.x0()) - EDGE; x <= c.x1() + EDGE; x += EDGE)
                        cubes.add(new int[] {x, y, z});
        }
        List<byte[]> cells = new ArrayList<>();
        for (int[] c : cubes) {
            byte[] out = new byte[CELLS];
            first.carve(c[0], c[1], c[2], out);
            cells.add(out);
        }
        List<Integer> order = new ArrayList<>(IntStream.range(0, cubes.size()).boxed().toList());
        List<String> faults = new ArrayList<>();
        CavePlans.Stores small =
                new CavePlans.Stores() {
                    @Override
                    public <T> SharedPlans<T> of(int capacity) {
                        return new SharedPlans<>(Math.max(4, capacity / 64));
                    }
                };
        for (int round = 0; round < 3; round++) {
            Collections.shuffle(order, new Random(seed + round));
            CavePlans fresh = round == 2 ? new CavePlans(seed, small) : new CavePlans(seed);
            ThreadLocal<CaveType.Carver> carvers =
                    ThreadLocal.withInitial(() -> DeepCaves.open(fresh, DeepCaves.MEMBERS));
            var asked = round == 0 ? order.stream() : order.parallelStream();
            long wrong =
                    asked.filter(
                                    i -> {
                                        int[] c = cubes.get(i);
                                        byte[] out = new byte[CELLS];
                                        carvers.get().carve(c[0], c[1], c[2], out);
                                        return !Arrays.equals(out, cells.get(i));
                                    })
                            .count();
            if (wrong > 0)
                faults.add("seed " + seed + ": " + wrong + " cubes differ in order " + round);
        }
        // Every box half a cube off, made of the cubes it crosses.
        java.util.Map<List<Integer>, byte[]> known = new java.util.HashMap<>();
        for (int i = 0; i < cubes.size(); i++) {
            int[] c = cubes.get(i);
            known.put(List.of(c[0], c[1], c[2]), cells.get(i));
        }
        byte[] box = new byte[CELLS];
        int wrong = 0;
        for (int[] c : cubes) {
            int x = c[0] + 8, y = c[1] + 8, z = c[2] + 8;
            first.carve(x, y, z, box);
            for (int i = 0; i < CELLS; i++) {
                int px = x + (i & 15), py = y + (i >> 8), pz = z + (i >> 4 & 15);
                byte[] cube = known.get(List.of(Look.down(px), Look.down(py), Look.down(pz)));
                if (cube == null) continue;
                if (cube[CaveType.index(px & 15, py & 15, pz & 15)] == box[i]) continue;
                wrong++;
                break;
            }
        }
        if (wrong > 0) faults.add("seed " + seed + ": " + wrong + " boxes across borders differ");
        System.out.printf("seed %d: %d cubes in 3 orders and shifted%n", seed, cubes.size());
        return faults;
    }
}
