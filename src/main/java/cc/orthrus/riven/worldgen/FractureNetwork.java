package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * Broken rock: fissures along the faults of the Beneath. A lattice of plan cells holds up to two
 * fault zones each; a zone's plan is computed from its cell's hash alone. A zone is a set of steep
 * planes along the regional strike and crossing planes that each pass through two neighbours of the
 * set, all about one height. Each plane is bent by noise, open where noise says it dilated and
 * clogged where it sheared shut, pinched toward its edge and in serpentinite. Fallen rock fills the
 * bottom of the zone to a floor stepped along strike, and some crossings hold a small room with a
 * jointed roof. Zones cross layer borders, but nothing opens outside the Beneath, so no lava is ever
 * beside one.
 *
 * <p>A province picks the Upper Beneath's pattern: one long splayed fault,
 * jointed sets or shattered shards. Walls break into joint blocks, some of them wedged across the
 * crack. The floor lies higher and runs on at the foot of the walls, crossing planes hold each
 * other open only there, and shelves of wedged rubble break the drop down a fault.
 *
 * <p>A plan of the Lower Beneath turns its strike toward the nearest great
 * shaft that passes through its layer, more the closer the shaft. It reads the plan's centre alone.
 */
final class FractureNetwork implements CaveType {
    /** Plan lattice: blocks across a cell, and down one layer. */
    private static final int CELL = 192, LAYER = 144;

    private static final int WORLD_FLOOR = -1664, TOP = -512;

    /** Solid rock kept above the Infernal Deep and below the crust. */
    private static final int MARGIN = 6;

    private static final int LOWEST = WORLD_FLOOR + 4 * LAYER + MARGIN, HIGHEST = TOP - MARGIN;

    /** The layers that hold plans: the Lower Beneath's two, then the Upper's two. */
    private static final int FIRST = 4, UPPER = 6, LAST = 7;

    /** Zones expected in a plan cell of middling openness: the mean of a Poisson draw. */
    private static final double UPPER_PRESENCE = 3.0, LOWER_PRESENCE = 0.6;

    /** What each kind of province makes of the zones expected: a fault is several zones' worth. */
    private static final double[] ZONES = {0.5, 1.1, 1.5};

    /** The most zones in one cell. */
    private static final int MOST_ZONES = 5;

    /** A zone's lengths and plane spacing are scaled by a draw between this and one. */
    private static final double SMALLEST = 0.5;

    /** The salts of a cell's zone count and of its zones. */
    private static final long COUNT = 0x5345434f4e44L, ZONE = 0x9e3779b97f4a7c15L;

    /** Half-width of a crack before its noise and its pinch. */
    private static final double WIDTH_LOW = 1.6, WIDTH_HIGH = 3.2;

    /**
     * A crack's half-width is scaled by DILATION + CONTRAST x noise, kept between 0, where it is
     * clogged, and WIDEST.
     */
    private static final double DILATION = 0.55, CONTRAST = 2, WIDEST = 1.0;

    /** The half-opening held where planes cross, and how far from the other plane it is held. */
    private static final double HELD = 0.9, MEETING = 5;

    /** The narrowest half-opening that is carved. */
    private static final double THINNEST = 0.5;

    private static final double SWELLING = 0.4;

    private static final double BEND = 9, BEND_WAVE = 45, OPEN_WAVE = 28;

    /** Share of the shattered zones with a crushed pocket at their middle. */
    private static final double BURST = 0.7;

    private static final double ROOM_CHANCE = 0.18, ROOM_LOW = 5, ROOM_HIGH = 13, ROOM_FLOOR = 0.4;
    private static final int ROOM = 8;

    /** Roof sheet thickness, and the sides of a room's joint blocks along and across strike. */
    private static final int SHEET = 3, JOINT_ALONG = 7, JOINT_ACROSS = 5;

    /** How far below a zone's centre its floor lies, in mean half-heights of its main planes. */
    private static final double FLOOR_DEPTH = 0.1;

    /** The floor's steps along strike, and how far it wanders from its level. */
    private static final int STEP_LOW = 7, STEP_HIGH = 11, WANDER = 3;

    /** What a box's cell was found to be; the greater wins where two shapes overlap. */
    private static final byte FILLED = 1, UNLESS_SWOLLEN = 2, OPEN = 3;

    /*
     * Reach of a zone from its centre. Across the ground, at most 160: half of three main spacings
     * of 32, a main half-length of 85, a dip lean of 14 and 13 of width and bend. A crossing plane
     * reaches less: its centre lies at most 32 + 20 off; to pass both neighbours it needs a
     * half-length under 48 (at most 35 to the farther one, over 0.75), so its reach stays under
     * 130. Up or down, at most 57: a centre jitter of 4, a half-height of 40 and 13 of width and
     * bend. Zone scales only shorten these. A zone's centre lies anywhere in its cell and
     * a cube is searched from the cell of its middle, so every cell outside the 3 x 3 searched
     * lies at least a cell less half a cube, 184, from the cube: more than the 160 a zone reaches.
     * Floor passages and shelves lie within a plane's extent and slack, so they add no reach.
     */
    private static final int SPAN = 240;

    /** The distance from a shaft at which the signpost stops turning strikes. */
    private static final int SIGNPOST = 400;

    private static final TerrainBlock CRUST = TerrainBlock.of("rock.gabbro");

    /**
     * Joint blocks of a broken wall, along and up a plane, the most one moves, and the share that
     * wedged across the crack.
     */
    private static final double BLOCK = 7, COURSE = 5, MOVE = 2.6, WEDGED = 0.3;

    /** How high above the floor a broken wall keeps at least its unbroken width. */
    private static final int FOOTING = 3;

    /**
     * The middling half-width a broken plane keeps just above its floor, and how far out from the
     * plane's centre, as a squared share of its extent, that holds even where the plane is clogged.
     */
    private static final double PASSAGE = 1.3, PASSAGE_REACH = 0.7;

    /** How far a floor passage is set aside from one joint block to the next. */
    private static final double KINK = 0.9;

    /** The most a passage's block widens it, and what a bound allows for rounding. */
    private static final double WIDEST_PASSAGE = 1.7, SPARE = 1e-3;

    /** How much a joint of a jointed province bends, against any other crack: it runs straight. */
    private static final double STRAIGHT = 0.3;

    /**
     * Rubble wedged in shelves across a faulted plane: the least height from one shelf to the next,
     * how much more it may be, a shelf's thickness, its steepest slope and the length of one piece.
     * No drop down a fault runs much past twenty blocks.
     */
    private static final double SHELF_GAP = 18, SHELF_SPREAD = 4, SHELF = 2.5, SHELF_SLOPE = 0.9;

    private static final int SHELF_PIECE = 9;

    @Override
    public Carver open(CavePlans plans) {
        return new Network(plans);
    }

    /** One plane of a zone: its centre, its frame, its half-extents and its width. */
    private static final class Plane {
        double x, y, z;

        /** Unit vectors: along strike (level), up the dip, and normal. */
        double sx, sz, tx, ty, tz, nx, ny, nz;

        double length, height, width, shiftA, shiftU, bend = 1;
        boolean crossing, faulted;
        int x0, x1, y0, y1, z0, z1;
    }

    /** One zone's plan. */
    static final class Plan {
        /** The centre and the unit strike. */
        double x, z, cos, sin;

        /** The floor's height at each block along strike, from SPAN behind the centre. */
        int[] floor;

        Plane[] planes = new Plane[0];

        /** Rooms as x, y, z, radii along, across and up, then the unit strike as x and z. */
        double[] rooms = new double[0];

        int x0, x1, y0, y1, z0, z1;
    }

    private static final class Network implements Carver {
        private final long seed;
        private final SeededNoise openness, strike;
        private final NearNoise bend, dilation;
        private final RealmMap realms;

        /** The great shafts that turn the strikes near them. */
        private final GreatShafts.Shafts shafts;

        private final double[] tops = new double[RealmMap.realms().size()];
        private final SharedPlans<Plan[]> cells;

        /** The joint block last looked up: its centre and hash. */
        private double jointU, jointV;

        private long jointHash;

        /** The box's cells: 0 none, or what they were found to be. */
        private final byte[] found = new byte[CELLS];

        private final Provinces provinces;

        private final Jagged jagged = new Jagged();

        /** The edge of the parts of a box that are bounded one by one. */
        private static final int PART = 8;

        /** Blocks of the plane at hand, by the low bits of their hash: bend and both half-widths. */
        private final long[] known = new long[64];

        private final double[] bends = new double[64], lefts = new double[64];
        private final double[] rights = new double[64], opens = new double[64];

        /** How far off the plane at hand its crack can open in the box at hand. */
        private double least, most;

        Network(CavePlans shared) {
            long worldSeed = shared.seed;
            cells = shared.fractures;
            provinces = new Provinces(worldSeed);
            shafts = new GreatShafts.Shafts(shared);
            seed = SeededNoise.mix(worldSeed ^ 0x4652414354555245L);
            openness = CollapseChambers.opennessField(worldSeed);
            strike = CollapseChambers.strikeField(worldSeed);
            bend = new NearNoise(new SeededNoise(SeededNoise.mix(seed + 1)));
            dilation = new NearNoise(new SeededNoise(SeededNoise.mix(seed + 2)));
            realms = new RealmMap(worldSeed, TerrainHeightReference.DEFAULT);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            if (y >= HIGHEST || y + EDGE <= LOWEST) return;
            Arrays.fill(found, (byte) 0);
            boolean any = false;
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            int low = Math.max(FIRST, Math.floorDiv(y - WORLD_FLOOR, LAYER) - 1);
            int high = Math.min(LAST, Math.floorDiv(y + EDGE - 1 - WORLD_FLOOR, LAYER) + 1);
            for (int layer = low; layer <= high; layer++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (Plan p : cell(cx + dx, layer, cz + dz)) any |= zone(p, x, y, z);
            if (any) settle(x, y, z, out);
        }

        private boolean zone(Plan p, int x, int y, int z) {
            if (p.planes.length == 0
                    || x > p.x1
                    || x + EDGE <= p.x0
                    || y > p.y1
                    || y + EDGE <= p.y0
                    || z > p.z1
                    || z + EDGE <= p.z0) return false;
            boolean any = false;
            for (Plane plane : p.planes) any |= crack(p, plane, x, y, z);
            for (int i = 0; i < p.rooms.length; i += ROOM) any |= room(p, i, x, y, z);
            return any;
        }

        private static int floor(Plan p, double x, double z) {
            int s = (int) Math.floor((x - p.x) * p.cos + (z - p.z) * p.sin);
            return p.floor[Math.max(0, Math.min(2 * SPAN, s + SPAN))];
        }

        private void find(int lx, int ly, int lz, byte kind) {
            int at = CaveType.index(lx, ly, lz);
            if (found[at] < kind) found[at] = kind;
        }

        /** Writes what was found, asking the realm's rock only where it decides. */
        private void settle(int x, int y, int z, byte[] out) {
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    boolean known = false;
                    for (int ly = 0; ly < EDGE; ly++) {
                        int at = CaveType.index(lx, ly, lz), by = y + ly;
                        if (found[at] == 0 || by < LOWEST || by >= HIGHEST) continue;
                        if (found[at] == FILLED) {
                            out[at] = RUBBLE;
                            continue;
                        }
                        if (found[at] == UNLESS_SWOLLEN) {
                            if (!known) realms.tops(x + lx, z + lz, tops);
                            known = true;
                            TerrainBlock rock = realms.block(x + lx, by, z + lz, tops, CRUST);
                            if (rock.id.endsWith("serpentinite")) continue;
                        }
                        out[at] = AIR;
                    }
                }
        }

        private boolean crack(Plan plan, Plane p, int x, int y, int z) {
            if (x > p.x1
                    || x + EDGE <= p.x0
                    || y > p.y1
                    || y + EDGE <= p.y0
                    || z > p.z1
                    || z + EDGE <= p.z0) return false;
            // The widest the plane opens, and the farthest its bend and its moved blocks carry it.
            double slack = Math.max(HELD, p.width * WIDEST) + BEND + MOVE;
            double half = EDGE / 2 - 0.5;
            double mid =
                    (x + half + 0.5 - p.x) * p.nx
                            + (y + half + 0.5 - p.y) * p.ny
                            + (z + half + 0.5 - p.z) * p.nz;
            double span = half * (Math.abs(p.nx) + Math.abs(p.ny) + Math.abs(p.nz));
            if (Math.abs(mid) > span + slack) return false;
            Arrays.fill(known, 0);
            boolean any = false;
            // Over a part of the box the noises vary less, so fewer cells are looked at.
            for (int ly = 0; ly < EDGE; ly += PART)
                for (int lz = 0; lz < EDGE; lz += PART)
                    for (int lx = 0; lx < EDGE; lx += PART)
                        if (bound(plan, p, x + lx, y + ly, z + lz, slack))
                            any |= broken(plan, p, x, y, z, lx, ly, lz);
            return any;
        }

        /**
         * Sets how far off its plane, from least to most, a crack can open in the part of a box
         * whose lowest cell is (x, y, z); false if it cannot. The noises are as great and as small
         * as anywhere in the part at its ends and on their lattices' lines.
         */
        private boolean bound(Plan plan, Plane p, int x, int y, int z, double slack) {
            double half = 0.5 * (PART - 1);
            double dx = x + half + 0.5 - p.x, dy = y + half + 0.5 - p.y, dz = z + half + 0.5 - p.z;
            double mid = dx * p.nx + dy * p.ny + dz * p.nz;
            double span = half * (Math.abs(p.nx) + Math.abs(p.ny) + Math.abs(p.nz));
            if (Math.abs(mid) > span + slack) return false;
            double along = dx * p.sx + dz * p.sz, up = dx * p.tx + dy * p.ty + dz * p.tz;
            double a = half * (Math.abs(p.sx) + Math.abs(p.sz));
            double u = half * (Math.abs(p.tx) + Math.abs(p.ty) + Math.abs(p.tz));
            double ra = Math.max(0, Math.abs(along) - a) / p.length;
            double rb = Math.max(0, Math.abs(up) - u) / p.height;
            if (ra * ra + rb * rb > 1 + 1e-9) return false;
            // A block's centre, where its bend and width are taken, lies up to 0.7 of it farther.
            a += 0.7 * BLOCK + SPARE;
            u += 0.7 * COURSE + SPARE;
            dilation.range(
                    (along - a) / OPEN_WAVE + p.shiftA,
                    (along + a) / OPEN_WAVE + p.shiftA,
                    (up - u) / OPEN_WAVE + p.shiftU,
                    (up + u) / OPEN_WAVE + p.shiftU);
            double open = Math.max(0, Math.min(WIDEST, DILATION + CONTRAST * dilation.high));
            open = p.width * open + SPARE;
            double wide = open < THINNEST ? 0 : open + Math.min(MOVE, 1.3 * open);
            if (footed(plan, x, y, z))
                wide = Math.max(Math.max(wide, HELD), PASSAGE * WIDEST_PASSAGE) + KINK;
            if (wide == 0) return false;
            bend.range(
                    (along - a) / BEND_WAVE + p.shiftA,
                    (along + a) / BEND_WAVE + p.shiftA,
                    (up - u) / BEND_WAVE + p.shiftU,
                    (up + u) / BEND_WAVE + p.shiftU);
            least = Math.max(-slack, BEND * p.bend * bend.low - wide - SPARE);
            most = Math.min(slack, BEND * p.bend * bend.high + wide + SPARE);
            return mid - span <= most && mid + span >= least;
        }

        /** Whether the zone's floor, with the footing above it, may pass through a part of a box. */
        private static boolean footed(Plan p, int x, int y, int z) {
            double s = (x + 0.5 * PART - p.x) * p.cos + (z + 0.5 * PART - p.z) * p.sin;
            double reach = 0.5 * PART * (Math.abs(p.cos) + Math.abs(p.sin)) + 1;
            int from = Math.max(0, Math.min(2 * SPAN, (int) Math.floor(s - reach) + SPAN));
            int to = Math.max(0, Math.min(2 * SPAN, (int) Math.floor(s + reach) + SPAN));
            for (int i = from; i <= to; i++)
                if (y + PART >= p.floor[i] && y < p.floor[i] + FOOTING) return true;
            return false;
        }

        /** A plane whose two walls moved block by block; bend and width hold for a whole block. */
        private boolean broken(
                Plan plan, Plane p, int x, int y, int z, int partX, int partY, int partZ) {
            boolean any = false;
            long salt = Double.doubleToLongBits(p.shiftA);
            double perLength = 1 / p.length, perHeight = 1 / p.height;
            for (int ly = partY; ly < partY + PART; ly++)
                for (int lz = partZ; lz < partZ + PART; lz++) {
                    // The cells of the row that may lie within the bounds, a block to spare.
                    double start =
                            (x + 0.5 - p.x) * p.nx
                                    + (y + ly + 0.5 - p.y) * p.ny
                                    + (z + lz + 0.5 - p.z) * p.nz;
                    int from = partX, to = partX + PART;
                    if (Math.abs(p.nx) > 1e-6) {
                        double one = (least - start) / p.nx, two = (most - start) / p.nx;
                        from = Math.max(from, (int) Math.floor(Math.min(one, two)) - 1);
                        to = Math.min(to, (int) Math.ceil(Math.max(one, two)) + 2);
                    }
                    for (int lx = from; lx < to; lx++) {
                        double dx = x + lx + 0.5 - p.x,
                                dy = y + ly + 0.5 - p.y,
                                dz = z + lz + 0.5 - p.z;
                        double flat = dx * p.nx + dy * p.ny + dz * p.nz;
                        if (flat <= least || flat >= most) continue;
                        double along = dx * p.sx + dz * p.sz;
                        double up = dx * p.tx + dy * p.ty + dz * p.tz;
                        // Most cells are clearly in or out without the two divisions.
                        double ra = along * perLength, rb = up * perHeight, r = ra * ra + rb * rb;
                        if (r > 1 + 1e-9) continue;
                        if (r > 1 - 1e-9) {
                            double a = along / p.length, b = up / p.height;
                            if (a * a + b * b >= 1) continue;
                        }
                        jagged.block(salt, along, up, BLOCK, COURSE);
                        int slot = (int) (jagged.hash >>> 58);
                        if (known[slot] != jagged.hash) {
                            known[slot] = jagged.hash;
                            learn(p, slot);
                        }
                        double off = flat - bends[slot];
                        double open = off < 0 ? lefts[slot] : rights[slot];
                        int above = y + ly - floor(plan, x + lx + 0.5, z + lz + 0.5);
                        boolean footing = above >= -1 && above < FOOTING;
                        double a = footing ? along / p.length : 0, b = footing ? up / p.height : 0;
                        if (footing && (opens[slot] >= THINNEST || a * a + b * b < PASSAGE_REACH)) {
                            // Loose blocks have left the foot of the walls, so the floor runs on.
                            off = flat - bend(p, along, up);
                            // Its width steps from block to block, no smoother than the walls.
                            double share = SeededNoise.unit(SeededNoise.mix(jagged.hash + 4));
                            double passage = PASSAGE * (0.4 + 1.3 * share);
                            // It kinks at the joints and pinches out unevenly, not in a spur.
                            off += KINK * Jagged.moved(SeededNoise.mix(jagged.hash + 5));
                            passage *= Math.min(1, 1.5 - 1.5 * (a * a + b * b) / PASSAGE_REACH);
                            open = Math.max(Math.max(open, opens[slot]), passage);
                        }
                        off = Math.abs(off);
                        // Only along the floor: held open higher up, a meeting cuts slivers loose.
                        if (footing
                                && open < HELD
                                && off < HELD
                                && meets(plan, p, x + lx + 0.5, y + ly + 0.5, z + lz + 0.5))
                            open = HELD;
                        if (open < THINNEST || off >= open) continue;
                        if (p.faulted && above >= FOOTING && shelved(salt, along, up)) continue;
                        double swollen = SWELLING * open;
                        byte kind = swollen >= THINNEST && off < swollen ? OPEN : UNLESS_SWOLLEN;
                        if (above < 0) kind = FILLED;
                        find(lx, ly, lz, kind);
                        any = true;
                    }
                }
            return any;
        }

        /** Whether a point of a faulted plane lies in a shelf of wedged rubble. */
        private boolean shelved(long salt, double along, double up) {
            int piece = (int) Math.floor(along / SHELF_PIECE);
            long hash = SeededNoise.mix(salt + piece);
            double gap = SHELF_GAP + SHELF_SPREAD * SeededNoise.unit(hash);
            double slope = SHELF_SLOPE * (2 * SeededNoise.unit(SeededNoise.mix(hash)) - 1);
            double rise =
                    up
                            + slope * (along - SHELF_PIECE * piece)
                            + gap * SeededNoise.unit(SeededNoise.mix(hash + 1));
            return rise - gap * Math.floor(rise / gap) < SHELF;
        }

        private void learn(Plane p, int slot) {
            double along = jagged.u, up = jagged.v, a = along / p.length, b = up / p.height;
            double r = Math.min(1, a * a + b * b);
            double n = dilation.sample(along / OPEN_WAVE + p.shiftA, up / OPEN_WAVE + p.shiftU);
            double scale = Math.min(WIDEST, DILATION + CONTRAST * n);
            double open = p.width * (1 - r * r) * Math.max(0, scale);
            bends[slot] = bend(p, along, up);
            lefts[slot] = rights[slot] = opens[slot] = open;
            if (open < THINNEST) return;
            // Blocks that fell from above and wedged: they break the drop and give footholds.
            if (SeededNoise.unit(SeededNoise.mix(jagged.hash + 3)) < WEDGED) {
                lefts[slot] = rights[slot] = 0;
                return;
            }
            // Blocks taller than the crack is wide do not leave it: thin cracks stay thin.
            double most = Math.min(MOVE, 1.3 * open);
            lefts[slot] += most * Jagged.moved(SeededNoise.mix(jagged.hash + 1));
            rights[slot] += most * Jagged.moved(SeededNoise.mix(jagged.hash + 2));
        }

        /** Whether a plane of the other set passes beside a point. */
        private boolean meets(Plan plan, Plane p, double x, double y, double z) {
            for (Plane q : plan.planes) {
                if (q.crossing == p.crossing) continue;
                double dx = x - q.x, dy = y - q.y, dz = z - q.z;
                double flat = dx * q.nx + dy * q.ny + dz * q.nz;
                if (Math.abs(flat) < MEETING + BEND
                        && Math.abs(flat - bendAt(q, x, y, z)) < MEETING) return true;
            }
            return false;
        }

        private double bend(Plane p, double along, double up) {
            return BEND
                    * p.bend
                    * bend.sample(along / BEND_WAVE + p.shiftA, up / BEND_WAVE + p.shiftU);
        }

        /** A room on the zone's floor: an oval in plan under a roof that broke along joints. */
        private boolean room(Plan p, int i, int x, int y, int z) {
            double[] rooms = p.rooms;
            double cx = rooms[i], cy = rooms[i + 1], cz = rooms[i + 2];
            double ra = rooms[i + 3], rc = rooms[i + 4], ry = rooms[i + 5];
            double sx = rooms[i + 6], sz = rooms[i + 7], r = Math.max(ra, rc);
            if (x > cx + r
                    || x + EDGE <= cx - r
                    || y > cy + ry + SHEET
                    || y + EDGE <= cy - ry
                    || z > cz + r
                    || z + EDGE <= cz - r) return false;
            long hash = Double.doubleToLongBits(cx) ^ SeededNoise.mix(Double.doubleToLongBits(cz));
            boolean any = false;
            int base = (int) Math.floor(cy - ROOM_FLOOR * ry);
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    double dx = x + lx + 0.5 - cx, dz = z + lz + 0.5 - cz;
                    double u = dx * sx + dz * sz, v = dz * sx - dx * sz;
                    double a = u / ra, c = v / rc;
                    if (a * a + c * c >= 1) continue;
                    // One roof height for each joint block, in sheets.
                    joint(hash, u, v);
                    double ja = jointU / ra, jc = jointV / rc;
                    double drop = SeededNoise.unit(SeededNoise.mix(jointHash + 1));
                    double rise =
                            cy
                                    - base
                                    + ry * StrictMath.sqrt(Math.max(0, 1 - ja * ja - jc * jc))
                                    + 4 * drop * drop
                                    - 1.5;
                    int roof =
                            base + SHEET * (int) Math.floor(Math.max(rise, 3 + 3 * drop) / SHEET);
                    int floor = floor(p, x + lx + 0.5, z + lz + 0.5);
                    int from = Math.max(y, floor - 2), to = Math.min(y + EDGE, roof);
                    for (int by = from; by < to; by++) {
                        find(lx, by - y, lz, by < floor ? FILLED : OPEN);
                        any = true;
                    }
                }
            return any;
        }

        /** The nearest centre of a jittered lattice, whose cells are a room's joint blocks. */
        private void joint(long hash, double u, double v) {
            int iu = (int) Math.floor(u / JOINT_ALONG), iv = (int) Math.floor(v / JOINT_ACROSS);
            double best = Double.POSITIVE_INFINITY;
            for (int b = iv - 1; b <= iv + 1; b++)
                for (int a = iu - 1; a <= iu + 1; a++) {
                    long h = SeededNoise.cell(hash, a, b);
                    double pu = (a + 0.15 + 0.7 * SeededNoise.unit(h)) * JOINT_ALONG;
                    double pv =
                            (b + 0.15 + 0.7 * SeededNoise.unit(SeededNoise.mix(h))) * JOINT_ACROSS;
                    double d = Math.abs(u - pu) / JOINT_ALONG + Math.abs(v - pv) / JOINT_ACROSS;
                    if (d >= best) continue;
                    best = d;
                    jointU = pu;
                    jointV = pv;
                    jointHash = h;
                }
        }

        /** The zones of one cell of one layer, decided once even when there are none. */
        private Plan[] cell(int cx, int layer, int cz) {
            Plan[] kept = cells.get(layer, cx, cz);
            if (kept != null) return kept;
            long h = SeededNoise.mix(SeededNoise.cell(seed, cx, cz) + layer);
            double presence = layer >= UPPER ? UPPER_PRESENCE : LOWER_PRESENCE;
            double mean =
                    presence
                            * CollapseChambers.openness(
                                    openness, (cx + 0.5) * CELL, (cz + 0.5) * CELL);
            // One province for the whole plan cell, taken at its middle.
            int province = provinces.at(layer, (cx + 0.5) * CELL, (cz + 0.5) * CELL);
            if (province >= 0) mean *= ZONES[province];
            Plan[] zones = new Plan[poisson(mean, SeededNoise.unit(SeededNoise.mix(h ^ COUNT)))];
            for (int i = 0; i < zones.length; i++)
                zones[i] = build(cx, layer, cz, SeededNoise.mix(h + (i + 1) * ZONE), province);
            return cells.keep(layer, cx, cz, zones);
        }

        /** The Poisson draw of a mean that a uniform value picks, capped at MOST_ZONES. */
        private static int poisson(double mean, double value) {
            double term = StrictMath.exp(-mean), sum = term;
            int count = 0;
            while (count < MOST_ZONES && value >= sum) {
                term *= mean / ++count;
                sum += term;
            }
            return count;
        }

        /**
         * The strike turned toward the nearest shaft that passes through the layer. A strike has no
         * direction, so it takes the smaller of the two turns.
         */
        private double toward(double strikeAt, int layer, double x, double z) {
            GreatShafts.Nearest n = shafts.nearest((int) Math.floor(x), (int) Math.floor(z));
            int floor = WORLD_FLOOR + layer * LAYER;
            if (n == null
                    || n.distance() >= SIGNPOST
                    || n.top() <= floor
                    || n.foot() >= floor + LAYER) return strikeAt;
            double turn = StrictMath.atan2(n.z() - z, n.x() - x) - strikeAt;
            turn -= StrictMath.PI * Math.floor(turn / StrictMath.PI + 0.5);
            return strikeAt + (1 - n.distance() / SIGNPOST) * turn;
        }

        private Plan build(int cx, int layer, int cz, long h, int province) {
            Plan p = new Plan();
            Draw draw = new Draw(h);
            double x = (cx + draw.next()) * CELL;
            double z = (cz + draw.next()) * CELL;
            double y = WORLD_FLOOR + (layer + draw.next()) * LAYER;
            double scale = draw.between(SMALLEST, 1);
            boolean straight = province == Provinces.JOINTED && layer >= UPPER;
            if (straight) scale = 0.4 + 0.6 * scale;

            double strikeAt = CollapseChambers.strike(strike, x, z);
            if (layer < UPPER) strikeAt = toward(strikeAt, layer, x, z);
            p.x = x;
            p.z = z;
            p.cos = StrictMath.cos(strikeAt);
            p.sin = StrictMath.sin(strikeAt);
            int kind = layer < UPPER ? Provinces.JOINTED : province;
            int main = 2 + (int) (draw.next() * 3);
            // Two joint sets rarely meet at one angle everywhere.
            double meeting = draw.between(straight ? 62 : 35, 88) * StrictMath.PI / 180;
            // Enough crossing planes to tie each main plane to the next.
            int cross = Math.max(main - 1, 1 + (int) (draw.next() * 3));
            if (kind == Provinces.FAULTED) {
                main = 1;
                cross = 2 + (int) (draw.next() * 3);
            } else if (kind == Provinces.SHATTERED) {
                main = 5 + (int) (draw.next() * 4);
                cross = main - 2;
            }
            p.planes = new Plane[main + cross];

            double[] across = new double[main];
            for (int i = 1; i < main; i++) across[i] = across[i - 1] + scale * draw.between(14, 32);
            double heights = 0;
            if (kind != Provinces.JOINTED) {
                for (int i = 0; i < main + cross; i++) {
                    Plane q =
                            p.planes[i] =
                                    kind == Provinces.FAULTED
                                            ? fault(p, i, strikeAt, y, draw)
                                            : shard(x, y, z, i >= main, draw);
                    if (i < main) heights += q.height;
                    bound(q);
                }
            } else
                for (int i = 0; i < main; i++) {
                    double offset = across[i] - across[main - 1] / 2;
                    Plane q = p.planes[i] = plane(strikeAt, draw);
                    q.x = x - p.sin * offset;
                    q.y = y + draw.between(-4, 4);
                    q.z = z + p.cos * offset;
                    q.length = scale * draw.between(50, 85);
                    if (straight) q.bend = STRAIGHT;
                    heights += q.height;
                    bound(q);
                }
            for (int j = 0; j < cross && kind == Provinces.JOINTED; j++) {
                Plane q = p.planes[main + j] = plane(strikeAt + meeting, draw);
                Plane a = p.planes[j % (main - 1)], b = p.planes[j % (main - 1) + 1];
                double shift = scale * draw.between(-20, 20);
                q.crossing = true;
                if (straight) q.bend = STRAIGHT;
                q.x = (a.x + b.x) / 2 + p.cos * shift;
                q.y = y + draw.between(-4, 4);
                q.z = (a.z + b.z) / 2 + p.sin * shift;
                double pass = Math.max(distance(q, a), distance(q, b)) / 0.75;
                q.length = Math.max(scale * draw.between(20, 45), pass);
                bound(q);
            }

            int level = (int) Math.floor(y - FLOOR_DEPTH * heights / main);
            p.floor = new int[2 * SPAN + 1];
            for (int at = 0, step = 0; at < p.floor.length; ) {
                int to = at + STEP_LOW + (int) (draw.next() * (STEP_HIGH - STEP_LOW + 1));
                step = Math.max(-WANDER, Math.min(WANDER, step + (int) (draw.next() * 3) - 1));
                for (; at < to && at < p.floor.length; at++) p.floor[at] = level + step;
            }

            if (kind == Provinces.SHATTERED) {
                p.rooms = burst(p, draw);
                bound(p);
                return p;
            }
            double[] rooms = new double[ROOM * main * cross];
            int count = 0;
            for (int i = 0; i < main; i++)
                for (int j = main; j < main + cross; j++) {
                    boolean chosen = draw.next() < ROOM_CHANCE;
                    double ra = draw.between(ROOM_LOW, ROOM_HIGH);
                    double rc = draw.between(ROOM_LOW, ROOM_HIGH);
                    double ry = draw.between(ROOM_LOW, ROOM_HIGH);
                    if (!chosen) continue;
                    // The crossing at the height that puts the room's floor on the zone's.
                    double[] at = crossing(p.planes[i], p.planes[j], level + ROOM_FLOOR * ry);
                    if (at == null) continue;
                    double cy = floor(p, at[0], at[2]) + ROOM_FLOOR * ry;
                    at = crossing(p.planes[i], p.planes[j], cy);
                    if (at == null) continue;
                    rooms[count] = at[0];
                    rooms[count + 1] = at[1];
                    rooms[count + 2] = at[2];
                    rooms[count + 3] = ra;
                    rooms[count + 4] = rc;
                    rooms[count + 5] = ry;
                    rooms[count + 6] = p.cos;
                    rooms[count + 7] = p.sin;
                    count += ROOM;
                }
            p.rooms = Arrays.copyOf(rooms, count);
            bound(p);
            return p;
        }

        /** The crushed pocket the shards of a shattered zone run out from; some zones have none. */
        private static double[] burst(Plan p, Draw draw) {
            if (draw.next() >= BURST) return new double[0];
            double x = p.x + draw.between(-9, 9), z = p.z + draw.between(-9, 9);
            double ry = draw.between(4, 10), turn = draw.between(0, StrictMath.PI);
            double[] room = {
                x,
                floor(p, x, z) + ROOM_FLOOR * ry,
                z,
                draw.between(5, 13),
                draw.between(3.5, 8),
                ry,
                StrictMath.cos(turn),
                StrictMath.sin(turn)
            };
            return room;
        }

        /**
         * The planes of a faulted province: first the fault, then splays that leave it at a low angle.
         * Across, a fault reaches 125, 19 of lean and 16 of bend, width and blocks; a splay lies at
         * most 81 out and reaches 45 and 21 more. Up and down, 72 and 16.
         */
        private static Plane fault(Plan p, int i, double strike, double y, Draw draw) {
            if (i == 0) {
                Plane q = plane(strike, draw);
                double u = draw.next();
                q.length = 55 + 70 * u * u;
                q.height = 24 + 46 * u * u;
                q.width = draw.between(2, 3.2) + 1.6 * u;
                q.x = p.x;
                q.y = y;
                q.z = p.z;
                q.faulted = true;
                return q;
            }
            double angle = draw.between(14, 38) * StrictMath.PI / 180;
            Plane q = plane(strike + (draw.next() < 0.5 ? -angle : angle), draw), of = p.planes[0];
            double at = draw.between(-0.65, 0.65) * of.length, up = draw.between(-0.3, 0.3);
            q.x = p.x + of.sx * at + of.tx * up * of.height;
            q.y = y + of.ty * up * of.height;
            q.z = p.z + of.sz * at + of.tz * up * of.height;
            q.length = draw.between(18, 45);
            q.height = draw.between(9, 28);
            q.width = draw.between(1.4, 2.4);
            q.crossing = true;
            q.faulted = true;
            return q;
        }

        /** A plane of shattered rock: short, thin and turned any way, close to the zone's centre. */
        private static Plane shard(double x, double y, double z, boolean crossing, Draw draw) {
            Plane q = plane(draw.between(0, StrictMath.PI), draw);
            q.x = x + draw.between(-18, 18);
            q.y = y + draw.between(-15, 15);
            q.z = z + draw.between(-18, 18);
            double u = draw.next();
            q.length = 7 + 23 * u * u;
            q.height = draw.between(7, 24);
            q.width = draw.between(1.3, 3);
            q.crossing = crossing;
            return q;
        }

        /** A plane near a strike, yet to be placed and given its length. */
        private static Plane plane(double strike, Draw draw) {
            Plane q = new Plane();
            double angle = strike + draw.between(-1, 1) * StrictMath.PI / 18;
            double dip = draw.between(70, 88) * StrictMath.PI / 180;
            double side = draw.next() < 0.5 ? -1 : 1;
            double cos = StrictMath.cos(angle), sin = StrictMath.sin(angle);
            double lean = side * StrictMath.cos(dip), rise = StrictMath.sin(dip);
            q.sx = cos;
            q.sz = sin;
            q.tx = -sin * lean;
            q.ty = rise;
            q.tz = cos * lean;
            q.nx = -sin * rise;
            q.ny = -lean;
            q.nz = cos * rise;
            q.height = draw.between(12, 40);
            q.width = draw.between(WIDTH_LOW, WIDTH_HIGH);
            q.shiftA = 1000 * draw.next();
            q.shiftU = 1000 * draw.next();
            return q;
        }

        /** How far along a crossing plane's strike, at its centre height, another plane lies. */
        private static double distance(Plane cross, Plane main) {
            double gap =
                    (main.x - cross.x) * main.nx
                            + (main.y - cross.y) * main.ny
                            + (main.z - cross.z) * main.nz;
            return Math.abs(gap / (main.nx * cross.sx + main.nz * cross.sz));
        }

        private static void bound(Plane q) {
            double slack = Math.max(HELD, q.width * WIDEST) + BEND + MOVE;
            double ex = q.length * Math.abs(q.sx) + q.height * Math.abs(q.tx) + slack;
            double ey = q.height * q.ty + slack;
            double ez = q.length * Math.abs(q.sz) + q.height * Math.abs(q.tz) + slack;
            q.x0 = (int) Math.floor(q.x - ex);
            q.x1 = (int) Math.ceil(q.x + ex);
            q.y0 = (int) Math.floor(q.y - ey);
            q.y1 = (int) Math.ceil(q.y + ey);
            q.z0 = (int) Math.floor(q.z - ez);
            q.z1 = (int) Math.ceil(q.z + ez);
        }

        /** The point where two bent planes cross at a height, or null beyond either's edge. */
        private double[] crossing(Plane a, Plane b, double y) {
            double x = a.x, z = a.z, bendA = 0, bendB = 0;
            double det = a.nx * b.nz - a.nz * b.nx;
            for (int pass = 0; pass < 4; pass++) {
                double ra = bendA + a.nx * a.x + a.nz * a.z - a.ny * (y - a.y);
                double rb = bendB + b.nx * b.x + b.nz * b.z - b.ny * (y - b.y);
                x = (ra * b.nz - a.nz * rb) / det;
                z = (a.nx * rb - ra * b.nx) / det;
                bendA = bendAt(a, x, y, z);
                bendB = bendAt(b, x, y, z);
                if (Double.isNaN(bendA) || Double.isNaN(bendB)) return null;
            }
            return new double[] {x, y, z};
        }

        /** The bend of a plane beside a point, NaN beyond the plane's edge. */
        private double bendAt(Plane p, double x, double y, double z) {
            double dx = x - p.x, dy = y - p.y, dz = z - p.z;
            double along = dx * p.sx + dz * p.sz, up = dx * p.tx + dy * p.ty + dz * p.tz;
            double a = along / p.length, b = up / p.height;
            return a * a + b * b < 1 ? bend(p, along, up) : Double.NaN;
        }

        private static void bound(Plan p) {
            p.x0 = p.y0 = p.z0 = Integer.MAX_VALUE;
            p.x1 = p.y1 = p.z1 = Integer.MIN_VALUE;
            for (Plane q : p.planes) {
                p.x0 = Math.min(p.x0, q.x0);
                p.x1 = Math.max(p.x1, q.x1);
                p.y0 = Math.min(p.y0, q.y0);
                p.y1 = Math.max(p.y1, q.y1);
                p.z0 = Math.min(p.z0, q.z0);
                p.z1 = Math.max(p.z1, q.z1);
            }
            for (int i = 0; i < p.rooms.length; i += ROOM) {
                double r = Math.max(p.rooms[i + 3], p.rooms[i + 4]), ry = p.rooms[i + 5];
                p.x0 = Math.min(p.x0, (int) Math.floor(p.rooms[i] - r));
                p.x1 = Math.max(p.x1, (int) Math.ceil(p.rooms[i] + r));
                p.y0 = Math.min(p.y0, (int) Math.floor(p.rooms[i + 1] - ry));
                p.y1 = Math.max(p.y1, (int) Math.ceil(p.rooms[i + 1] + ry) + SHEET);
                p.z0 = Math.min(p.z0, (int) Math.floor(p.rooms[i + 2] - r));
                p.z1 = Math.max(p.z1, (int) Math.ceil(p.rooms[i + 2] + r));
            }
        }
    }

    /** Successive draws from one hash. */
    private static final class Draw {
        private long state;

        Draw(long hash) {
            state = hash;
        }

        double next() {
            state = SeededNoise.mix(state + 0x9e3779b97f4a7c15L);
            return SeededNoise.unit(state);
        }

        double between(double low, double high) {
            return low + (high - low) * next();
        }
    }
}
