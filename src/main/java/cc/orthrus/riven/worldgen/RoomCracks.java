package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * Cracks into crystal rooms. A crystal room that no cave touches gets one crack when the search
 * finds a way to a cave floor close by: a fissure one block wide and at least three high that a
 * player walks through upright, from the cave's floor to the room's. Every other sealed room stays
 * sealed. Some with a cave floor close by do too: the floor must have {@link #FLOOR} cells to stand
 * on, and the search keeps only the cheapest way to each cell, which can be too long where a dearer
 * one is not.
 *
 * <p>The way is searched through the rock round the room, over the merged cells of the other caves,
 * and prefers the rock's joints: uneven planes along the room's long axis, which follows strike, and
 * across it. Blocks beside and above it fell out here and there. It leaves the room's own cells
 * alone, so no beam is cut, and touches no open space but the room and the one cave it leads to.
 *
 * <p>Reach: a room's centre lies in the middle half of its plan cell, at least 56 from the cell's
 * edge, and a crack ends at most 26 + {@link #NEAR} + 2 from it across. So a room's crack never leaves
 * its cell, and a cube asks one cell. A crack is planned whole, from the room alone: neither the
 * cube asked for nor any other crack plays a part.
 */
final class RoomCracks implements CaveType {
    /** The most blocks of rock a crack leads through: a cave further away leaves a room sealed. */
    static final int NEAR = 16;

    /** Blocks past a crack's reach that are looked at, to tell a cave's floor from a niche. */
    private static final int PAST = 4;

    /** Floor cells within sight that make a floor worth leading to. */
    private static final int FLOOR = 40;

    /** Headroom everywhere, which also lets a player jump up a step, and the most added to it. */
    private static final int HIGH = 3, TALLER = 3;

    /** Cost of a step along a joint, through whole rock, and added for a step up or down. */
    private static final int JOINT = 2, WHOLE = 4, STEP = 1;

    /** Mean distance between two joints of a set. */
    private static final double SPACING = 5;

    /** Share of the blocks beside a crack that fell out. */
    private static final double FALLEN = 0.25;

    /**
     * Blocks of rock that stone falling out leaves under a crack's floors: one more than the
     * thickest floor that can be unstable ({@link UnstableStone}).
     */
    private static final int UNDER = 3;

    /** The heights a crack keeps to: clear of the realm below and of the crust. */
    static final int LOW = CollapseChambers.WORLD_FLOOR + 6 * CollapseChambers.LAYER + 4,
            HIGHEST = CollapseChambers.TOP - 8;

    /** The cells of one crack as x, y, z in turn, and the box round them. None: a sealed room. */
    record Crack(int[] cells, int x0, int y0, int z0, int x1, int y1, int z1) {
        static final Crack NONE = new Crack(new int[0], 0, 0, 0, -1, -1, -1);

        static Crack of(int[] cells) {
            int[] low = {cells[0], cells[1], cells[2]}, high = low.clone();
            for (int i = 0; i < cells.length; i++) {
                low[i % 3] = Math.min(low[i % 3], cells[i]);
                high[i % 3] = Math.max(high[i % 3], cells[i]);
            }
            return new Crack(cells, low[0], low[1], low[2], high[0], high[1], high[2]);
        }
    }

    @Override
    public Carver open(CavePlans plans) {
        return new Cracks(plans);
    }

    static final class Cracks implements Carver {
        private final CavePlans plans;
        private final PackedCells.Cells rooms;

        /** The other caves, opened with the first plan: most threads never make one. */
        private Carver caves;

        Cracks(CavePlans plans) {
            this.plans = plans;
            rooms = new PackedCells.Cells(plans);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            int cell = PackedCells.CELL, end = EDGE - 1;
            for (int layer = PackedCells.DOME_LOW; layer <= PackedCells.DOME_HIGH; layer++)
                for (int cz = Math.floorDiv(z, cell); cz <= Math.floorDiv(z + end, cell); cz++)
                    for (int cx = Math.floorDiv(x, cell);
                            cx <= Math.floorDiv(x + end, cell);
                            cx++) {
                        var clusters = rooms.plan(cx, layer, cz).clusters();
                        for (int i = 0; i < clusters.size(); i++) {
                            PackedCells.Room m = clusters.get(i).room;
                            if (m == null || !near(m, x, y, z)) continue;
                            draw(crack(m, layer * 2L + i, cx, cz), x, y, z, out);
                        }
                    }
        }

        /** Whether a room's crack may reach a box. */
        private static boolean near(PackedCells.Room m, int x, int y, int z) {
            double r = Math.max(m.a(), m.c()) + NEAR + 2, up = m.b() + NEAR + 2;
            return x < m.x() + r
                    && x + EDGE > m.x() - r
                    && z < m.z() + r
                    && z + EDGE > m.z() - r
                    && y < m.y() + NEAR + HIGH + TALLER + 2
                    && y + EDGE > m.y() - up;
        }

        private static void draw(Crack c, int x, int y, int z, byte[] out) {
            if (x > c.x1 || x + EDGE <= c.x0 || y > c.y1 || y + EDGE <= c.y0) return;
            if (z > c.z1 || z + EDGE <= c.z0) return;
            for (int i = 0; i < c.cells.length; i += 3) {
                int lx = c.cells[i] - x, ly = c.cells[i + 1] - y, lz = c.cells[i + 2] - z;
                if (((lx | ly | lz) & -EDGE) == 0) out[CaveType.index(lx, ly, lz)] = AIR;
            }
        }

        /** The crack of the room that is number id of a plan cell. */
        Crack crack(PackedCells.Room m, long id, int cx, int cz) {
            Crack c = plans.cracks.get(id, cx, cz);
            if (c != null) return c;
            if (caves == null) caves = DeepCaves.open(plans, DeepCaves.CAVES);
            long seed =
                    SeededNoise.mix(SeededNoise.cell(plans.seed ^ 0x637261636b73L, cx, cz) + id);
            return plans.cracks.keep(id, cx, cz, new Search(m, seed).crack());
        }

        /** The rock round one room, and the way through it. */
        private final class Search {
            private static final byte CAVE = 1, ROOM = 2, OTHER = 3;

            private final PackedCells.Room m;
            private final long seed;

            /**
             * The window: a crack climbs no more than its length, and leaves by the room's floor, in
             * the lower half. Its lowest corner, its edges, and the cells of one height.
             */
            private final int x0, y0, z0, wide, tall, deep, flat;

            /** For each cell: rock, or whose open space it is. */
            private final byte[] space;

            /** The floor each cell belongs to, and the open space, or 0. */
            private final int[] floor, body;

            private final int[] queue;
            private final int[] sides;

            Search(PackedCells.Room m, long seed) {
                this.m = m;
                this.seed = seed;
                double r = Math.max(m.a(), m.c()) + NEAR + PAST;
                double under = m.b() + NEAR + PAST, over = NEAR + HIGH + TALLER + 2;
                x0 = Math.floorDiv((int) Math.floor(m.x() - r), EDGE) * EDGE;
                z0 = Math.floorDiv((int) Math.floor(m.z() - r), EDGE) * EDGE;
                y0 = Math.max(LOW - 4, Math.floorDiv((int) Math.floor(m.y() - under), EDGE) * EDGE);
                wide = cubes(m.x() + r - x0);
                deep = cubes(m.z() + r - z0);
                tall = Math.min(CollapseChambers.TOP - y0, cubes(m.y() + over - y0));
                flat = wide * deep;
                sides = new int[] {1, -1, wide, -wide};
                space = new byte[flat * tall];
                floor = new int[space.length];
                body = new int[space.length];
                queue = new int[space.length];
            }

            private static int cubes(double length) {
                return ((int) Math.ceil(length) + EDGE - 1) / EDGE * EDGE;
            }

            Crack crack() {
                fill();
                if (!sealed()) return Crack.NONE;
                int main = floors();
                if (main == 0) return Crack.NONE;
                bodies();
                int[] way = way(main);
                return way == null ? Crack.NONE : widen(way);
            }

            private void fill() {
                byte[] cube = new byte[CELLS];
                for (int y = 0; y < tall; y += EDGE)
                    for (int z = 0; z < deep; z += EDGE)
                        for (int x = 0; x < wide; x += EDGE) {
                            // A cube's middle is 14 from its corners.
                            double half = EDGE / 2.0, px = x0 + x + half, pz = z0 + z + half;
                            if (m.reach(px, y0 + y + half, pz, NEAR + PAST + 14) >= 1) continue;
                            caves.carve(x0 + x, y0 + y, z0 + z, cube);
                            for (int i = 0; i < CELLS; i++)
                                if (CaveType.open(cube[i]))
                                    space[at(x + (i & 15), y + (i >> 8), z + (i >> 4 & 15))] = CAVE;
                        }
                // A room's cell holds every room that reaches the window but those of its
                // neighbours,
                // which lie further than a crack leads.
                int cell = PackedCells.CELL;
                int cx = Math.floorDiv((int) Math.floor(m.x()), cell);
                int cz = Math.floorDiv((int) Math.floor(m.z()), cell);
                for (int layer = PackedCells.DOME_LOW; layer <= PackedCells.DOME_HIGH; layer++)
                    for (PackedCells.Cluster c : rooms.plan(cx, layer, cz).clusters())
                        if (c.room != null && !c.room.equals(m)) claim(c.room, OTHER);
                claim(m, ROOM);
            }

            private void claim(PackedCells.Room of, byte as) {
                for (int i = 0; i < space.length; i++)
                    if (space[i] != ROCK && inside(of, i)) space[i] = as;
            }

            private boolean inside(PackedCells.Room of, int i) {
                double px = x0 + i % wide + 0.5, pz = z0 + i / wide % deep + 0.5;
                return of.reach(px, y0 + i / flat + 0.5, pz, 0) < 1;
            }

            private int at(int x, int y, int z) {
                return (y * deep + z) * wide + x;
            }

            /** Whether a cell has cells of the window on every side, and two below, four above. */
            private boolean within(int i) {
                int x = i % wide, z = i / wide % deep, y = i / flat;
                return x > 0
                        && x < wide - 1
                        && z > 0
                        && z < deep - 1
                        && y > 1
                        && y < tall - HIGH - 1;
            }

            /** Whether no cave opens into the room. */
            private boolean sealed() {
                for (int i = 0; i < space.length; i++)
                    if (space[i] == ROOM && within(i) && touches(i, CAVE)) return false;
                return true;
            }

            private boolean touches(int i, byte what) {
                for (int side : sides) if (space[i + side] == what) return true;
                return space[i + flat] == what || space[i - flat] == what;
            }

            /** Whether a player can stand with their feet in a cell. */
            private boolean stands(int i) {
                return within(i)
                        && space[i] != ROCK
                        && space[i + flat] == space[i]
                        && space[i - flat] == ROCK;
            }

            /** Numbers the floors a player can walk, small ones 0; the room's largest is returned. */
            private int floors() {
                int[] sizes = new int[2];
                int main = 0, most = 0, made = 0;
                for (int i = 0; i < space.length; i++) {
                    if (floor[i] != 0 || space[i] == ROCK || !stands(i)) continue;
                    made++;
                    int head = 0, tail = 0;
                    queue[tail++] = i;
                    floor[i] = made;
                    while (head < tail) {
                        int c = queue[head++];
                        for (int side : sides)
                            for (int up = -1; up <= 1; up++) {
                                int e = c + side + up * flat;
                                if (e < 0 || e >= space.length || floor[e] != 0) continue;
                                if (space[e] != space[c] || !stands(e)) continue;
                                // The lower of the two needs room for the jump.
                                int low = up > 0 ? c : e;
                                if (up != 0 && space[low + 2 * flat] == ROCK) continue;
                                floor[e] = made;
                                queue[tail++] = e;
                            }
                    }
                    if (made >= sizes.length) sizes = Arrays.copyOf(sizes, 2 * made);
                    sizes[made] = tail;
                    if (space[i] == ROOM && tail > most) {
                        most = tail;
                        main = made;
                    }
                }
                for (int i = 0; i < floor.length; i++)
                    if (floor[i] != 0 && floor[i] != main && sizes[floor[i]] < FLOOR) floor[i] = 0;
                return main;
            }

            /** Numbers the open spaces of the other caves. */
            private void bodies() {
                int made = 0;
                int[] all = {1, -1, wide, -wide, flat, -flat};
                for (int i = 0; i < space.length; i++) {
                    if (space[i] != CAVE || body[i] != 0) continue;
                    made++;
                    int head = 0, tail = 0;
                    queue[tail++] = i;
                    body[i] = made;
                    while (head < tail) {
                        int c = queue[head++];
                        if (!within(c)) continue;
                        for (int side : all)
                            if (space[c + side] == CAVE && body[c + side] == 0) {
                                body[c + side] = made;
                                queue[tail++] = c + side;
                            }
                    }
                }
            }

            /** Whether a crack may open a cell: rock, outside the room, at the realm's own heights. */
            private boolean rock(int i) {
                int y = y0 + i / flat;
                return within(i) && y >= LOW && y < HIGHEST && space[i] == ROCK && !inside(m, i);
            }

            /**
             * For each column of the window, the fewest steps from it to a column with a cave's floor
             * in it, or more than a crack has.
             */
            private byte[] steps() {
                byte[] far = new byte[flat];
                Arrays.fill(far, (byte) (NEAR + 1));
                int head = 0, tail = 0;
                for (int i = 0; i < space.length; i++)
                    if (space[i] == CAVE && floor[i] != 0 && far[i % flat] != 0) {
                        far[i % flat] = 0;
                        queue[tail++] = i % flat;
                    }
                while (head < tail) {
                    int c = queue[head++], x = c % wide, z = c / wide;
                    if (far[c] == NEAR) break;
                    for (int s = 0; s < sides.length; s++) {
                        if (s == 0 ? x == wide - 1 : s == 1 && x == 0) continue;
                        if (s == 2 ? z == deep - 1 : s == 3 && z == 0) continue;
                        int e = c + sides[s];
                        if (far[e] <= NEAR) continue;
                        far[e] = (byte) (far[c] + 1);
                        queue[tail++] = e;
                    }
                }
                return far;
            }

            /**
             * The cheapest way from the room's floor to a cave's, as cells to stand in, or null. The
             * first is the room's.
             */
            private int[] way(int main) {
                byte[] far = steps();
                int[] cost = new int[space.length], from = new int[space.length];
                int[] steps = new int[space.length];
                Arrays.fill(cost, Integer.MAX_VALUE);
                Arrays.fill(from, -1);
                // Costs are small whole numbers: one list for each, first in first out.
                int dearest = NEAR * (WHOLE + STEP);
                Steps[] at = new Steps[dearest + 1];
                for (int c = 0; c < at.length; c++) at[c] = new Steps();
                for (int i = 0; i < floor.length; i++)
                    // From the lower half, so that no crack climbs out of the window.
                    if (floor[i] == main && y0 + i / flat < m.y()) {
                        cost[i] = 0;
                        at[0].add(i);
                    }
                for (int now = 0; now <= dearest; now++)
                    for (int n = 0; n < at[now].size; n++) {
                        int c = at[now].cells[n];
                        if (cost[c] != now) continue;
                        if (steps[c] > 0 && leads(c)) return back(c, from, steps[c]);
                        if (steps[c] == NEAR || steps[c] > 0 && opens(c)) continue;
                        for (int side : sides)
                            for (int up = -1; up <= 1; up++) {
                                int e = c + side + up * flat;
                                if (e < 0 || e >= space.length || space[e] != ROCK) continue;
                                // The last step, onto the cave's floor, is not in the rock.
                                if (steps[c] + far[e % flat] > NEAR) continue;
                                if (up > 0 && steps[c] == 0 && space[c + 2 * flat] == ROCK)
                                    continue;
                                int next = now + (joint(e) ? JOINT : WHOLE) + (up == 0 ? 0 : STEP);
                                if (next >= cost[e] || !passes(e)) continue;
                                cost[e] = next;
                                from[e] = c;
                                steps[e] = steps[c] + 1;
                                at[next].add(e);
                            }
                    }
                return null;
            }

            private static int[] back(int c, int[] from, int length) {
                int[] way = new int[length + 1];
                for (int i = length; i >= 0; i--, c = from[c]) way[i] = c;
                return way;
            }

            /** Whether a player can stand in a cell once it is opened, on two blocks of rock. */
            private boolean passes(int i) {
                for (int h = 0; h < HIGH; h++) if (!rock(i + h * flat)) return false;
                if (space[i - flat] != ROCK || space[i - 2 * flat] != ROCK) return false;
                for (int h = 0; h < HIGH; h++) if (touches(i + h * flat, OTHER)) return false;
                return true;
            }

            /** Whether opening a cell to stand in opens a cave. */
            private boolean opens(int i) {
                for (int h = 0; h < HIGH; h++) if (touches(i + h * flat, CAVE)) return true;
                return false;
            }

            /** Whether a cave's floor is one step from a cell, and the cell opens no other cave. */
            private boolean leads(int i) {
                int to = 0;
                for (int side : sides)
                    for (int up = -1; up <= 1; up++) {
                        int e = i + side + up * flat;
                        if (floor[e] == 0 || space[e] != CAVE) continue;
                        if (up < 0 && space[e + 2 * flat] == ROCK) continue;
                        if (to == 0) to = body[e];
                    }
                if (to == 0) return false;
                for (int h = 0; h < HIGH; h++) {
                    int c = i + h * flat;
                    for (int side : sides)
                        if (body[c + side] != 0 && body[c + side] != to) return false;
                    if (body[c + flat] != 0 && body[c + flat] != to) return false;
                }
                return true;
            }

            /** Whether a joint runs through a column: of the set along strike, or the one across. */
            private boolean joint(int i) {
                double dx = x0 + i % wide + 0.5 - m.x(), dz = z0 + i / wide % deep + 0.5 - m.z();
                return joint(dx * m.cos() + dz * m.sin(), 1)
                        || joint(dz * m.cos() - dx * m.sin(), 2);
            }

            private boolean joint(double across, int set) {
                long n = (long) Math.floor(across / SPACING);
                double place = (n + 0.2 + 0.6 * SeededNoise.unit(hash(set, n, 0))) * SPACING;
                return Math.abs(across - place) < 0.71;
            }

            private long hash(long a, long b, long c) {
                return SeededNoise.mix(
                        SeededNoise.mix(SeededNoise.mix(seed + a) ^ b * 0x9e3779b97f4a7c15L)
                                ^ c * 0xc2b2ae3d27d4eb4fL);
            }

            /**
             * Opens the way, and what fell out beside and above it. A floor beside the way has
             * {@link #UNDER} blocks of rock under it, and so has the way where the crack itself runs
             * below; over a cave the way has at least two.
             */
            private Crack widen(int[] way) {
                boolean[] open = new boolean[space.length], kept = new boolean[space.length];
                for (int c : way)
                    for (int h = 1; h <= UNDER && h * flat <= c; h++) kept[c - h * flat] = true;
                for (int n = 1; n < way.length; n++)
                    for (int h = 0; h < HIGH; h++) open[way[n] + h * flat] = true;
                // A way that winds under itself, or under the room's edge, would lose its floor.
                for (int c : way)
                    for (int h = 1; h <= UNDER && h * flat <= c; h++)
                        if (open[c - h * flat]) return Crack.NONE;
                for (int k = 1; k < way.length; k++) {
                    int c = way[k];
                    int x = x0 + c % wide, z = z0 + c / wide % deep;
                    double more = SeededNoise.unit(hash(3, x >> 1, z >> 1));
                    int high = HIGH + (int) (more * (TALLER + 1));
                    for (int h = 0; h < high; h++) {
                        int i = c + h * flat;
                        if (!open[i] && !falls(i, kept)) break;
                        open[i] = true;
                        for (int side : sides) {
                            int e = i + side;
                            int ex = x0 + e % wide, ey = y0 + e / flat, ez = z0 + e / wide % deep;
                            long block = hash(4 + (ey >> 1), ex >> 1, ez >> 1);
                            if (SeededNoise.unit(block) < FALLEN && falls(e, kept)) open[e] = true;
                        }
                    }
                }
                settle(way, open);
                int n = 0;
                for (boolean o : open) if (o) n += 3;
                int[] cells = new int[n];
                n = 0;
                for (int i = 0; i < open.length; i++)
                    if (open[i]) {
                        cells[n++] = x0 + i % wide;
                        cells[n++] = y0 + i / flat;
                        cells[n++] = z0 + i / wide % deep;
                    }
                return Crack.of(cells);
            }

            /**
             * Closes every cell beside the way that would be a floor with too little rock under it,
             * then what no longer joins the way.
             */
            private void settle(int[] way, boolean[] open) {
                boolean[] steps = new boolean[open.length];
                for (int c : way) steps[c] = true;
                // Upwards, once: closing a cell changes the floors above it only.
                for (int i = flat; i < open.length; i++)
                    if (open[i] && !open[i - flat] && !steps[i] && !carried(i, open))
                        open[i] = false;
                int head = 0, tail = 0;
                boolean[] joined = new boolean[open.length];
                joined[way[1]] = true;
                queue[tail++] = way[1];
                int[] all = {1, -1, wide, -wide, flat, -flat};
                while (head < tail) {
                    int c = queue[head++];
                    for (int side : all)
                        if (open[c + side] && !joined[c + side]) {
                            joined[c + side] = true;
                            queue[tail++] = c + side;
                        }
                }
                System.arraycopy(joined, 0, open, 0, open.length);
            }

            /** Whether a cell has rock enough under it. */
            private boolean carried(int i, boolean[] open) {
                for (int h = 1; h <= UNDER && h * flat <= i; h++)
                    if (space[i - h * flat] != ROCK || open[i - h * flat]) return false;
                return true;
            }

            /** Whether a cell beside the way may open too: it carries no step and opens nothing. */
            private boolean falls(int i, boolean[] kept) {
                return rock(i)
                        && !kept[i]
                        && !touches(i, CAVE)
                        && !touches(i, ROOM)
                        && !touches(i, OTHER);
            }
        }
    }

    /** A list of cells that grows. */
    private static final class Steps {
        private int[] cells = new int[16];
        private int size;

        void add(int cell) {
            if (size == cells.length) cells = Arrays.copyOf(cells, 2 * size);
            cells[size++] = cell;
        }
    }
}
