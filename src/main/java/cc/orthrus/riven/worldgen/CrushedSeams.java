package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * Crushed seams: hot rock flowed and closed, and what stayed open is a flattened, broken sheet. The
 * sheets lie in planned shear zones, long lenses along the regional strike; a cell is open where one
 * warped noise field passes close to zero (the seam), a second one lets it (the breaks) and a zone
 * holds it. Where a zone steps sideways the rock between pulls apart into a steep slot, a gash that
 * cuts the sheets and ends a crawl in a drop.
 *
 * <p>Each zone takes its lens, the lie of its sheets and its gashes from the province at the
 * middle of its plan cell ({@link Country}), and its gashes' walls break along joints.
 */
final class CrushedSeams implements CaveType {
    private static final long SALT = 0x4352555348454453L;

    private static final int LAYER = CollapseChambers.LAYER;
    private static final int FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final int MARGIN = CollapseChambers.MARGIN;
    private static final int LAYERS = CollapseChambers.LAYERS;

    /** A seam stays open only where the break noise is closer to zero than this. */
    private static final double BREAK = 0.15;

    /**
     * The seam and break noise are each read in a frame turned from the map's, and from each
     * other's, so the noise lattice draws no square mesh.
     */
    private static final double SEAM_COS = StrictMath.cos(0.55), SEAM_SIN = StrictMath.sin(0.55);

    private static final double BREAK_COS = StrictMath.cos(1.31), BREAK_SIN = StrictMath.sin(1.31);

    /** Zones are planned in cells of this side, each layer on its own. */
    private static final int CELL = 384;

    /** Most zones of one cell. */
    private static final int MOST = 4;

    /** The gate is 1 inside CORE of the lens and 0 at its rim, which noise moves by ROUGH + FINE. */
    private static final double CORE = 0.6, ROUGH = 0.25, FINE = 0.1;

    /** The lens's middle line wanders sideways this far. */
    private static final double BEND = 12;

    /**
     * No column beyond these multiples of a lens's half-length and half-width (the latter plus BEND)
     * holds any of it: there the plain ellipse distance is at least 1 + ROUGH + FINE, so the gate is
     * zero whatever the noise says.
     */
    private static final double SPREAD = 1 + ROUGH + FINE;

    /** A gash's height ranges, and the steepest and flattest dip. */
    private static final double TALL_LOW = 25, TALL_HIGH = 105, DIP_LOW = 75, DIP_HIGH = 90;

    /**
     * The gashes a province makes very tall run from TALL_LONG up, where severe falls (64 blocks and
     * more) come from. The others stop at TALL_MOST.
     */
    private static final double TALL_MOST = 64, TALL_LONG = 85;

    /** Each column this long of a gash has its own floor and roof. */
    private static final double BLOCK_ALONG = 5;

    /** A side-step of a gash's centre line, at least and at most. */
    private static final double JOG_LOW = 2, JOG_HIGH = 4;

    /** Where, as a share of the half-length, the tips begin. */
    private static final double TIP = 0.62;

    /** Gashes at least this tall keep one or two ledges. */
    private static final int LEDGED = 45;

    /** The warp's reach along and across the layers, and its wavelength. */
    private static final double WARP = 24, WARP_UP = 3, WARP_SCALE = 40;

    /** Blocks between the nodes the warp is computed at; between them it is linear. */
    private static final int STEP = 4;

    private static final double FADE = 10;

    /**
     * What the zones of one kind of province are. zones is their mean number a
     * cell, turn how far their strike strays from the regional one, dip (in degrees) how steeply the
     * sheets lie, along and up the sheets' wavelengths, thick their half-width in the noise's units.
     * The gashes follow: how many, half-length, half-width (skewed to the narrow end), the share
     * that is very tall, the share that reaches the lava, and the shape.
     */
    private record Country(
            double zones,
            double halfLow,
            double halfHigh,
            double wideLow,
            double wideHigh,
            double turn,
            double dipLow,
            double dipHigh,
            double along,
            double up,
            double thick,
            int gashLow,
            int gashHigh,
            double longLow,
            double longHigh,
            double openLow,
            double openHigh,
            double great,
            double lava,
            int shape) {}

    /** Gash shapes: short and scattered, a staggered row, bent like an S with a wide middle. */
    private static final int SCATTERED = 0, STAGGERED = 1, BENT = 2;

    /**
     * The Lowest Infernal Deep by province. Rings: shattered patches, small sheets tilted any way,
     * short gashes strewn at any angle. Rifts: long narrow zones of steep sheets, crossed by
     * staggered rows of long, tall slots. Halls: wide zones of high, gently dipping sheets round one
     * or two broad gashes.
     */
    private static final Country[] LOWEST = {
        new Country(
                1.15,
                60,
                110,
                40,
                70,
                StrictMath.PI / 2,
                5,
                28,
                40,
                7,
                0.08,
                1,
                3,
                8,
                20,
                1.5,
                3.5,
                0.25,
                0.15,
                SCATTERED),
        new Country(
                1.9,
                150,
                260,
                22,
                48,
                StrictMath.PI / 4.5,
                35,
                55,
                60,
                9,
                0.12,
                2,
                4,
                20,
                45,
                1.5,
                4,
                0.6,
                0.25,
                STAGGERED),
        new Country(
                1.05,
                120,
                200,
                50,
                95,
                StrictMath.PI / 9,
                6,
                20,
                80,
                13,
                0.17,
                1,
                2,
                26,
                45,
                4,
                9,
                0.5,
                0.5,
                BENT),
    };

    /** The Lower Beneath in every province: few zones, their gashes short breaks in broken rock. */
    private static final Country BROKEN =
            new Country(
                    0.35,
                    120,
                    260,
                    30,
                    80,
                    StrictMath.PI / 9,
                    0,
                    12,
                    55,
                    6.5,
                    0.115,
                    0,
                    1,
                    10,
                    24,
                    2,
                    5,
                    0.2,
                    0,
                    SCATTERED);

    /** Joint blocks of a gash's wall: large ones, and small ones that fall out by 1. */
    private static final double LARGE_ALONG = 8, LARGE_UP = 11, SMALL_ALONG = 3, SMALL_UP = 4;

    /** The most a large joint block moves a wall. */
    private static final double LARGE_STEP = 3.5;

    /** How often a place clear of the zone's other gashes is sought for each gash. */
    private static final int TRIES = 3;

    @Override
    public Carver open(CavePlans plans) {
        return new Seams(plans);
    }

    /** A shear zone: a lens at (x, z) along its own strike, with its gashes. */
    static final class Zone {
        int count;
        final Lens[] lenses = new Lens[MOST];
    }

    private static final class Lens {
        double x, z, cos, sin, a, b, phase;
        Gash[] gashes;

        /** What its province makes of it, and the lie of its sheets. */
        Country country;

        double dipCos, dipSin;
    }

    /**
     * A pull-apart slot: centred at (x, z) half-way up, its strike (cos, sin), leaning sideways by
     * lean blocks a block, from bottom to top. Its centre line runs in straight segments, side-step
     * by side-step, its tips are ragged, and a shelf or two stand on its walls.
     */
    private static final class Gash {
        double x, z, cos, sin, lean, half, width;
        int bottom, top;
        long hash;
        int segments;

        /** Where segment k + 1 begins along the strike, and each segment's offset across it. */
        final double[] jog = new double[3], offset = new double[4];

        int ledges;
        final int[] ledgeY = new int[2];
        final double[] ledgeFrom = new double[2],
                ledgeTo = new double[2],
                ledgeDeep = new double[2];
        final int[] ledgeSide = new int[2];
        int x0, x1, z0, z1;

        /** SCATTERED, STAGGERED or BENT. */
        int shape;

        /** How far the middle line bows to each side, and the most a wall stands from it. */
        double bow, out;

        /** The rise of each ledge along the strike, a block. */
        final double[] ledgeRise = new double[2];

        /** A heap of fallen rock on the floor: its place along the strike and height. */
        double heapAt, heapHigh;
    }

    static final class Seams implements Carver {
        private final long plans;
        private final SeededNoise strike;
        private final NearNoise openness, rough, fine;
        private final Noise3 warpX, warpY, warpZ, seam, breaks;
        private final Provinces provinces;

        /** The lens whose gate was greatest at the column last asked for. */
        private Lens chosen;

        private final Jagged joints = new Jagged();
        private final SharedPlans<Zone> zones;
        private Lens[] near = new Lens[16];
        private int nearCount;

        private static final int NODES = (EDGE + 2 * STEP) / STEP + 2;
        private final double[][] nodes = new double[3][NODES * NODES * NODES];

        /** The warp up the column at hand, at the height of each level of nodes. */
        private final double[][] column = new double[3][NODES];

        private final boolean[] raw = new boolean[EDGE + 2];

        Seams(CavePlans shared) {
            long worldSeed = shared.seed;
            zones = shared.seams;
            long seed = SeededNoise.mix(worldSeed ^ SALT);
            provinces = new Provinces(worldSeed);
            openness = new NearNoise(CollapseChambers.opennessField(worldSeed));
            strike = CollapseChambers.strikeField(worldSeed);
            plans = SeededNoise.mix(seed + 1);
            rough = new NearNoise(new SeededNoise(SeededNoise.mix(seed + 7)));
            fine = new NearNoise(new SeededNoise(SeededNoise.mix(seed + 8)));
            warpX = new Noise3(SeededNoise.mix(seed + 2));
            warpY = new Noise3(SeededNoise.mix(seed + 3));
            warpZ = new Noise3(SeededNoise.mix(seed + 4));
            seam = new Noise3(SeededNoise.mix(seed + 5));
            breaks = new Noise3(SeededNoise.mix(seed + 6));
        }

        /** Whether a layer, counted up from the world floor, holds seams. */
        private static boolean holds(int layer) {
            // Two layers to a level: the Lowest Infernal Deep and the Lower Beneath.
            return layer >= 0 && layer < LAYERS && (layer / 2 == 0 || layer / 2 == 2);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            int first = Math.floorDiv(y - FLOOR, LAYER);
            int last = Math.floorDiv(y + EDGE - 1 - FLOOR, LAYER);
            for (int layer = first; layer <= last; layer++)
                if (holds(layer)) carve(layer, x, y, z, out);
        }

        private void carve(int layer, int x, int y, int z, byte[] out) {
            int floor = FLOOR + layer * LAYER;
            // The box's rows that lie in this layer, inside its margins.
            int from = Math.max(y, floor + MARGIN), to = Math.min(y + EDGE, floor + LAYER - MARGIN);
            if (from >= to) return;
            gather(layer, x, z);
            if (nearCount == 0) return;
            int melt = CollapseChambers.meltAbove(layer);
            int lava = melt > 0 ? floor + melt : Integer.MIN_VALUE;
            seams(floor, lava, from, to, x, y, z, out);
            for (int n = 0; n < nearCount; n++)
                for (Gash g : near[n].gashes)
                    if (g.x0 < x + EDGE
                            && g.x1 >= x
                            && g.z0 < z + EDGE
                            && g.z1 >= z
                            && g.bottom - 3 < to
                            && g.top > from) gash(g, lava, from, to, x, y, z, out);
        }

        /**
         * The lenses that may touch the box at (x, z), into near. A lens and all of its gashes reach
         * under CELL from its centre, so the cells next to the box's own hold every one. The longest
         * lenses are 260 by 48 (SPREAD x 260 = 351 along the strike and SPREAD x 48 + BEND = 77
         * across, 360 together), the widest 200 by 95 (270 and 141, 305 together), those of the
         * Lower Beneath 260 by 80 (351 and 120, 371 together). A gash's centre is at most 0.75 x 260
         * = 195 along and 12 + 0.55 x 48 = 39 across, or 0.75 x 200 = 150 and 12 + 0.3 x 95 = 41:
         * under 199 from the lens's. In the Lower Beneath it is 195 and 52, 202 together. From there
         * it goes at most 45 along its strike and 39 to the side: its bow 10 (or its side-steps 6),
         * its wall 1.15 x 9 + 4.5 and its lean 0.27 x 53. That is 60 together, so 262 in all. A lens
         * whose SPREAD limits (with the box's half-diagonal, under 11) miss the box, and none of
         * whose gashes' bounds meet it, carves nothing there and is left out.
         */
        private void gather(int layer, int x, int z) {
            nearCount = 0;
            int x0 = Math.floorDiv(x, CELL) - 1, x1 = Math.floorDiv(x + EDGE - 1, CELL) + 1;
            int z0 = Math.floorDiv(z, CELL) - 1, z1 = Math.floorDiv(z + EDGE - 1, CELL) + 1;
            for (int cz = z0; cz <= z1; cz++)
                for (int cx = x0; cx <= x1; cx++) {
                    Zone zone = zone(cx, layer, cz);
                    for (int i = 0; i < zone.count; i++) {
                        Lens l = zone.lenses[i];
                        if (!reaches(l, x, z)) continue;
                        if (nearCount == near.length) near = Arrays.copyOf(near, 2 * nearCount);
                        near[nearCount++] = l;
                    }
                }
        }

        private static boolean reaches(Lens l, int x, int z) {
            double dx = x + EDGE / 2 - l.x, dz = z + EDGE / 2 - l.z;
            double u = Math.abs(dx * l.cos + dz * l.sin), v = Math.abs(dz * l.cos - dx * l.sin);
            if (u < SPREAD * l.a + 11 && v < SPREAD * l.b + BEND + 11) return true;
            for (Gash g : l.gashes)
                if (g.x0 < x + EDGE && g.x1 >= x && g.z0 < z + EDGE && g.z1 >= z) return true;
            return false;
        }

        /** The greatest gate of the lenses over a column: 0 in closed country, 1 in a core. */
        private double gate(double x, double z) {
            double best = 0;
            chosen = null;
            for (int n = 0; n < nearCount && best < 1; n++) {
                Lens l = near[n];
                double dx = x - l.x, dz = z - l.z;
                double u = dx * l.cos + dz * l.sin, v = dz * l.cos - dx * l.sin;
                if (Math.abs(u) >= SPREAD * l.a || Math.abs(v) >= SPREAD * l.b + BEND) continue;
                double a = u / l.a, b = (v - bend(l, u)) / l.b;
                double d = StrictMath.sqrt(a * a + b * b);
                if (d >= SPREAD) continue;
                if (d > CORE - ROUGH - FINE)
                    d +=
                            ROUGH * rough.sample(x / 45.0, z / 45.0)
                                    + FINE * fine.sample(x / 14.0, z / 14.0);
                double gate = Math.min(1, (1 - d) / (1 - CORE));
                if (gate <= best) continue;
                best = gate;
                chosen = l;
            }
            return best;
        }

        private double bend(Lens l, double u) {
            return BEND * fine.sample(u / 90, l.phase);
        }

        private void seams(int floor, int lava, int from, int to, int x, int y, int z, byte[] out) {
            int nx = Math.floorDiv(x, STEP), ny = Math.floorDiv(from - 1, STEP);
            int nz = Math.floorDiv(z, STEP);
            boolean warped = false;
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    double gate = gate(x + lx + 0.5, z + lz + 0.5);
                    if (gate <= 0) continue;
                    Lens l = chosen;
                    double t =
                            l.country.thick
                                    * gate
                                    * CollapseChambers.openness(openness, x + lx, z + lz);
                    if (!warped) {
                        warp(
                                nx,
                                ny,
                                nz,
                                Math.floorDiv(x + EDGE - 1, STEP) - nx + 2,
                                Math.floorDiv(to, STEP) - ny + 2,
                                Math.floorDiv(z + EDGE - 1, STEP) - nz + 2);
                        warped = true;
                    }
                    int levels = Math.floorDiv(to, STEP) - ny + 2;
                    column(x + lx, z + lz, nx, nz, levels);
                    // One row below and above, so a row knows its neighbours without the output.
                    // A row opens only beside an open one, so every other row is tried first and
                    // the rows between only where they can matter.
                    int last = to - from + 1;
                    for (int i = 1; i <= last; i += 2)
                        raw[i] = open(l, floor, t, x + lx, from - 1 + i, z + lz, ny);
                    for (int i = 0; i <= last; i += 2)
                        raw[i] =
                                (i > 0 && raw[i - 1] || i < last && raw[i + 1])
                                        && open(l, floor, t, x + lx, from - 1 + i, z + lz, ny);
                    for (int at = from; at < to; at++) {
                        int i = at - from + 1;
                        if (raw[i] && (raw[i - 1] || raw[i + 1]))
                            out[CaveType.index(lx, at - y, lz)] = at < lava ? LAVA : AIR;
                    }
                }
        }

        /** Carves one gash's part of the rows from to to, and marks the rubble under its floor. */
        private void gash(Gash g, int lava, int from, int to, int x, int y, int z, byte[] out) {
            double middle = 0.5 * (g.bottom + g.top);
            int tall = g.top - g.bottom;
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    double dx = x + lx + 0.5 - g.x, dz = z + lz + 0.5 - g.z;
                    double s = dx * g.cos + dz * g.sin, c = dz * g.cos - dx * g.sin;
                    double f = s / g.half, t = Math.abs(f);
                    if (t >= 1) continue;
                    // Leaning, a gash passes this column at some heights only.
                    int least = from, most = to;
                    if (Math.abs(g.lean) < 1e-3) {
                        if (Math.abs(c) > g.out + 1) continue;
                    } else {
                        double one = middle + (c - g.out - 1) / g.lean;
                        double two = middle + (c + g.out + 1) / g.lean;
                        least = Math.max(from, (int) Math.floor(Math.min(one, two)) - 1);
                        most = Math.min(to, (int) Math.ceil(Math.max(one, two)) + 1);
                        if (least >= most) continue;
                    }
                    int end = f < 0 ? 0 : 1;
                    // The centre line's offset; at a side-step both segments', which joins them.
                    int k = 0;
                    while (k < g.segments - 1 && s >= g.jog[k] + 1.5) k++;
                    double low = g.offset[k], high = low;
                    if (k < g.segments - 1 && s >= g.jog[k] - 1.5) {
                        low = Math.min(low, g.offset[k + 1]);
                        high = Math.max(high, g.offset[k + 1]);
                    }
                    if (g.shape == BENT) low = high = g.bow * StrictMath.sin(StrictMath.PI * f);
                    int block = (int) Math.floor(s / BLOCK_ALONG);
                    long column = SeededNoise.cell(g.hash, block, 0);
                    int floor =
                            g.bottom
                                    + (int) (0.12 * tall * f * f * f * f)
                                    + (int) (3 * SeededNoise.unit(column));
                    int bed = floor - 3;
                    floor += (int) Math.max(0, g.heapHigh - 0.7 * Math.abs(s - g.heapAt));
                    int roof =
                            g.top
                                    - (int) (0.25 * tall * f * f)
                                    - (int) (5 * SeededNoise.unit(SeededNoise.mix(column)));
                    for (int at = Math.max(least, bed); at < Math.min(most, roof); at++) {
                        double across = c - g.lean * (at + 0.5 - middle);
                        if (!slot(g, s, t, end, low, high, at, across)) continue;
                        int cell = CaveType.index(lx, at - y, lz);
                        if (at < floor) {
                            if (out[cell] == ROCK) out[cell] = RUBBLE;
                        } else if (!shelf(g, s, at, across, low, high))
                            out[cell] = at < lava ? LAVA : AIR;
                    }
                }
        }

        /**
         * Whether a point of a gash's plan is open at height y: s along its strike (t of the way to
         * a tip), across from its middle plane, the centre line there from low to high.
         */
        private boolean slot(
                Gash g,
                double s,
                double t,
                int end,
                double low,
                double high,
                int y,
                double across) {
            double tip = Math.max(0, (t - TIP) / (1 - TIP));
            int side = across < 0.5 * (low + high) ? 0 : 1;
            // Ragged: each strip of the tip breaks off at its own length.
            if (tip > 0
                    && t
                            > 1
                                    - 0.25
                                            * SeededNoise.unit(
                                                    SeededNoise.cell(
                                                            g.hash + 5,
                                                            (int) Math.floor(across / 2),
                                                            end))) return false;
            double half = reach(g, side, s, y);
            if (t < 0.8) half = Math.max(half, 1);
            return side == 0 ? across > low - half : across < high + half;
        }

        /**
         * How far a wall stands from the middle line at (s, y): the gash's width there, moved
         * by a large joint block and a small one.
         */
        private double reach(Gash g, int side, double s, int y) {
            double f = s / g.half, up = (double) (y - g.bottom) / (g.top - g.bottom);
            double half = g.width;
            if (g.shape == BENT) {
                // Wide in the middle and low down, closing toward both ends and the roof.
                half *= StrictMath.pow(Math.max(0, 1 - f * f), 0.8) * (1.15 - 0.6 * up * up);
            } else half *= 1 - 0.6 * Math.max(0, (Math.abs(f) - TIP) / (1 - TIP));
            long wall = g.hash + 1 + side;
            joints.block(wall, s, y + 0.5, LARGE_ALONG, LARGE_UP);
            half += Math.min(LARGE_STEP, 0.5 + 0.6 * g.width) * Jagged.moved(joints.hash);
            // One large block in four is crumbled: small blocks have fallen out of it. None stands
            // out, as the sheets would cut it loose.
            if ((joints.hash >>> 20 & 3) != 0) return half;
            joints.block(wall + 7, s, y + 0.5, SMALL_ALONG, SMALL_UP);
            return half + Math.max(0, Jagged.moved(joints.hash));
        }

        /**
         * Whether a shelf stands here: it runs up or down along its wall, its top falls
         * toward the gap and it is thickest at the wall that carries it.
         */
        private boolean shelf(Gash g, double s, int y, double across, double low, double high) {
            for (int k = 0; k < g.ledges; k++) {
                if (s < g.ledgeFrom[k] || s >= g.ledgeTo[k]) continue;
                double top = g.ledgeY[k] + g.ledgeRise[k] * (s - g.ledgeFrom[k]);
                if (y > top || y < top - 3 - g.ledgeDeep[k]) continue;
                int side = g.ledgeSide[k];
                double half = Math.max(1, reach(g, side, s, y));
                double out = side == 0 ? across - low + half : high + half - across;
                long block = SeededNoise.cell(g.hash + 11 + k, (int) Math.floor(s / 3), side);
                double deep = g.ledgeDeep[k] - 1.2 * SeededNoise.unit(block);
                if (out < deep && y <= top - 0.4 * out && y > top - 2 - (deep - out)) return true;
            }
            return false;
        }

        private Zone zone(int cx, int layer, int cz) {
            Zone zone = zones.get(layer, cx, cz);
            if (zone != null) return zone;
            long h = SeededNoise.mix(SeededNoise.cell(plans, cx, cz) + layer);
            return zones.keep(layer, cx, cz, build(cx, layer, cz, h));
        }

        private Zone build(int cx, int layer, int cz, long h) {
            Zone zone = new Zone();
            boolean beneath = layer >= 4;
            CollapseChambers.Draw draw = new CollapseChambers.Draw(h);
            // The one province lookup of the plan: every zone of the cell is of this kind.
            Country country =
                    beneath
                            ? BROKEN
                            : LOWEST[provinces.at(layer, (cx + .5) * CELL, (cz + .5) * CELL)];
            double mean =
                    country.zones
                            * CollapseChambers.openness(
                                    openness, (cx + .5) * CELL, (cz + .5) * CELL);
            // A Poisson number, by walking its distribution up to one draw.
            double pick = draw.next(), term = StrictMath.exp(-mean), sum = term;
            while (zone.count < MOST && pick >= sum) {
                term *= mean / ++zone.count;
                sum += term;
            }
            for (int i = 0; i < zone.count; i++)
                zone.lenses[i] =
                        lens(
                                cx,
                                layer,
                                cz,
                                country,
                                new CollapseChambers.Draw(SeededNoise.mix(h + i)));
            return zone;
        }

        /** A zone, of the kind its country says. */
        private Lens lens(int cx, int layer, int cz, Country c, CollapseChambers.Draw draw) {
            Lens l = new Lens();
            l.country = c;
            l.x = (cx + draw.next()) * CELL;
            l.z = (cz + draw.next()) * CELL;
            double angle =
                    CollapseChambers.strike(strike, l.x, l.z) + draw.between(-c.turn, c.turn);
            l.cos = StrictMath.cos(angle);
            l.sin = StrictMath.sin(angle);
            l.a = draw.between(c.halfLow, c.halfHigh);
            l.b = draw.between(c.wideLow, c.wideHigh);
            l.phase = draw.between(0, 1000);
            double dip = StrictMath.toRadians(draw.between(c.dipLow, c.dipHigh));
            l.dipCos = StrictMath.cos(dip);
            l.dipSin = (draw.next() < 0.5 ? -1 : 1) * StrictMath.sin(dip);
            int n = c.gashLow + (int) ((c.gashHigh - c.gashLow + 1) * draw.next());
            double sense = draw.next() < 0.5 ? -1 : 1;
            // A staggered row: one turn and one spacing for all, each gash a step along the row.
            double turn = sense * draw.between(StrictMath.PI / 6, StrictMath.PI / 3.6);
            double space = draw.between(1, 1.5) * 0.5 * (c.longLow + c.longHigh);
            double start = (l.a - 0.5 * space * n) * draw.between(-0.75, 0.75);
            double beside = draw.between(-0.4, 0.4);
            double leaning = draw.next() < 0.5 ? -1 : 1;
            Gash[] kept = new Gash[n];
            int count = 0;
            for (int at = 0; at < TRIES * n && count < n; at++) {
                int i = at % n;
                double u, v, turned;
                if (c.shape == STAGGERED) {
                    u = start + space * (i - 0.5 * (n - 1) + draw.between(-0.2, 0.2));
                    v = beside + draw.between(-0.15, 0.15);
                    turned = angle + turn + draw.between(-0.12, 0.12);
                } else if (c.shape == SCATTERED) {
                    u = l.a * draw.between(-0.7, 0.7);
                    v = draw.between(-0.5, 0.5);
                    turned = StrictMath.PI * draw.next();
                } else {
                    u = l.a * (-0.6 + 1.2 * (i + draw.next()) / n);
                    v = draw.between(-0.3, 0.3);
                    turned = angle + sense * draw.between(StrictMath.PI / 9, StrictMath.PI / 3);
                }
                u = Math.max(-0.75 * l.a, Math.min(0.75 * l.a, u));
                if (c.shape != STAGGERED) leaning = draw.next() < 0.5 ? -1 : 1;
                Gash g = gash(l, layer, u, bend(l, u) + l.b * v, turned, leaning, draw);
                boolean clear = true;
                for (int k = 0; k < count && clear; k++) clear = clear(g, kept[k]);
                if (clear) kept[count++] = g;
            }
            l.gashes = Arrays.copyOf(kept, count);
            return l;
        }

        /**
         * Whether two gashes keep a wall of rock between them at every height they share. Where they
         * cross, the corners between their stepped walls come loose.
         */
        private static boolean clear(Gash g, Gash o) {
            int low = Math.max(g.bottom, o.bottom), high = Math.min(g.top, o.top);
            for (int k = 0; k <= 4 && low < high; k++) {
                double y = low + 0.25 * k * (high - low);
                double a = (y - 0.5 * (g.bottom + g.top)) * g.lean;
                double b = (y - 0.5 * (o.bottom + o.top)) * o.lean;
                double dx = o.x - b * o.sin - g.x + a * g.sin;
                double dz = o.z + b * o.cos - g.z - a * g.cos;
                // The other gash's middle line in this one's frame, tried every few blocks.
                double u = dx * g.cos + dz * g.sin, v = dz * g.cos - dx * g.sin;
                double cos = o.cos * g.cos + o.sin * g.sin, sin = o.sin * g.cos - o.cos * g.sin;
                double least = g.out + o.out;
                for (double s = -o.half; s <= o.half; s += 2) {
                    double beyond = Math.max(0, Math.abs(u + s * cos) - g.half);
                    double across = v + s * sin;
                    if (beyond * beyond + across * across < least * least) return false;
                }
            }
            return true;
        }

        private static Gash gash(
                Lens l,
                int layer,
                double u,
                double v,
                double angle,
                double leaning,
                CollapseChambers.Draw draw) {
            Country c = l.country;
            Gash g = new Gash();
            g.shape = c.shape;
            g.x = l.x + u * l.cos - v * l.sin;
            g.z = l.z + u * l.sin + v * l.cos;
            g.cos = StrictMath.cos(angle);
            g.sin = StrictMath.sin(angle);
            g.half = draw.between(c.longLow, c.longHigh);
            double open = draw.next();
            g.width = c.openLow + (c.openHigh - c.openLow) * open * open;
            double flat = draw.next();
            double dip = StrictMath.toRadians(DIP_HIGH - (DIP_HIGH - DIP_LOW) * flat * flat);
            g.lean = leaning * StrictMath.cos(dip) / StrictMath.sin(dip);
            int tall =
                    (int)
                            (draw.next() < c.great
                                    ? draw.between(TALL_LONG, TALL_HIGH)
                                    : draw.between(TALL_LOW, TALL_MOST));
            int floor = FLOOR + layer * LAYER;
            int melt = CollapseChambers.meltAbove(layer);
            int low = MARGIN + 3, high = LAYER - MARGIN - tall;
            if (melt > 0) {
                if (draw.next() < c.lava) {
                    low = melt - 18;
                    high = Math.min(high, melt - 6);
                } else low = melt + 2;
            }
            g.bottom = floor + (int) draw.between(low, Math.max(low, high) + 1);
            g.top = Math.min(g.bottom + tall, floor + LAYER - MARGIN);
            tall = g.top - g.bottom;
            g.hash = (long) (draw.next() * (1L << 52));
            CollapseChambers.Draw shape = new CollapseChambers.Draw(SeededNoise.mix(g.hash));
            double out = shape(g, shape);
            // Both joint blocks of the widest wall fallen out.
            double wall = 1.15 * g.width + 4.5;
            if (g.shape == BENT) {
                g.bow = (shape.next() < 0.5 ? -1 : 1) * shape.between(4, 10);
                out = Math.abs(g.bow);
            } else wall = Math.max(wall, 1.8 * g.width + 1.75); // Room round the widest.
            out += wall;
            g.out = out;
            g.heapAt = g.half * shape.between(-0.6, 0.6);
            g.heapHigh = shape.next() < 0.6 ? shape.between(3, 5 + g.width) : 0;
            if (tall >= LEDGED) {
                g.ledges = 1 + (int) (2 * shape.next());
                for (int k = 0; k < g.ledges; k++) {
                    double at = shape.between(0.2, 0.75);
                    if (g.ledges == 2) at = 0.475 + 0.5 * (at - 0.475) + (k == 0 ? -0.14 : 0.14);
                    g.ledgeY[k] = g.bottom + (int) (tall * at);
                    if (melt > 0) g.ledgeY[k] = Math.max(g.ledgeY[k], floor + melt + 8);
                    double length = shape.between(8, Math.max(8, 0.9 * g.half));
                    g.ledgeFrom[k] = -TIP * g.half + shape.next() * (2 * TIP * g.half - length);
                    g.ledgeTo[k] = g.ledgeFrom[k] + length;
                    g.ledgeRise[k] = shape.between(-0.35, 0.35);
                    g.ledgeSide[k] = shape.next() < 0.5 ? 0 : 1;
                    // Three to five blocks out, less where the gash would be closed by it.
                    g.ledgeDeep[k] = Math.min(shape.between(4, 6), 1 + 1.4 * g.width);
                }
            }
            double side = out + Math.abs(g.lean) * 0.5 * tall;
            double rx = g.half * Math.abs(g.cos) + side * Math.abs(g.sin);
            double rz = g.half * Math.abs(g.sin) + side * Math.abs(g.cos);
            g.x0 = (int) Math.floor(g.x - rx);
            g.x1 = (int) Math.ceil(g.x + rx);
            g.z0 = (int) Math.floor(g.z - rz);
            g.z1 = (int) Math.ceil(g.z + rz);
            return g;
        }

        /**
         * Draws a gash's side-steps; returns the greatest offset of its segments from its middle
         * plane.
         */
        private static double shape(Gash g, CollapseChambers.Draw draw) {
            g.segments = 2 + (int) (3 * draw.next());
            double mean = 0;
            for (int k = 1; k < g.segments; k++) {
                double at = (k + draw.between(-0.2, 0.2)) / g.segments;
                g.jog[k - 1] = g.half * (2 * at - 1);
                double jog = draw.between(JOG_LOW, JOG_HIGH);
                g.offset[k] = g.offset[k - 1] + (draw.next() < 0.5 ? -jog : jog);
                mean += g.offset[k] / g.segments;
            }
            double most = 0;
            for (int k = 0; k < g.segments; k++) {
                g.offset[k] -= mean;
                most = Math.max(most, Math.abs(g.offset[k]));
            }
            // Drawn but not used, so every later number keeps its place.
            for (int unused = 0; unused < 6; unused++) draw.next();
            return most;
        }

        /**
         * The warp at the nodes around a box whose lowest node is (nx, ny, nz), as many along each
         * axis as the box's cells read.
         */
        private void warp(int nx, int ny, int nz, int across, int up, int along) {
            for (int j = 0; j < up; j++)
                for (int k = 0; k < along; k++)
                    for (int i = 0; i < across; i++) {
                        double x = (nx + i) * STEP / WARP_SCALE;
                        double y = (ny + j) * STEP / WARP_SCALE;
                        double z = (nz + k) * STEP / WARP_SCALE;
                        int n = (j * NODES + k) * NODES + i;
                        nodes[0][n] = WARP * warpX.sample(x, y, z);
                        nodes[1][n] = WARP_UP * warpY.sample(x, y, z);
                        nodes[2][n] = WARP * warpZ.sample(x, y, z);
                    }
        }

        /** Reads the warp at the levels of nodes of one column, straight between the nodes. */
        private void column(int x, int z, int nx, int nz, int levels) {
            double fx = (Math.floorMod(x, STEP) + 0.5) / STEP;
            double fz = (Math.floorMod(z, STEP) + 0.5) / STEP;
            int first = (Math.floorDiv(z, STEP) - nz) * NODES + Math.floorDiv(x, STEP) - nx;
            for (int axis = 0; axis < 3; axis++) {
                double[] v = nodes[axis], up = column[axis];
                for (int j = 0, n = first; j < levels; j++, n += NODES * NODES) {
                    double a = v[n] + (v[n + 1] - v[n]) * fx;
                    double b = v[n + NODES] + (v[n + NODES + 1] - v[n + NODES]) * fx;
                    up[j] = a + (b - a) * fz;
                }
            }
        }

        private boolean open(Lens l, int floor, double t, int x, int y, int z, int ny) {
            double middle = y + 0.5 - floor;
            double room = Math.min(middle - MARGIN, LAYER - MARGIN - middle);
            if (room <= 0) return false;
            if (room < FADE) t *= room / FADE;
            int j = Math.floorDiv(y, STEP) - ny;
            double fy = (Math.floorMod(y, STEP) + 0.5) / STEP;
            double px = x + 0.5 + between(column[0], j, fy);
            double py = y + 0.5 + between(column[1], j, fy);
            double pz = z + 0.5 + between(column[2], j, fy);
            return tilted(l, t, px, py, pz);
        }

        /** The seam and break noise read along a lens's own tilted sheets. */
        private boolean tilted(Lens l, double t, double px, double py, double pz) {
            double u = px * l.cos + pz * l.sin, v = pz * l.cos - px * l.sin;
            double w = v * l.dipCos + py * l.dipSin;
            double up = (py * l.dipCos - v * l.dipSin) / l.country.up;
            double along = l.country.along;
            // Each lens looks at its own part of the noise.
            u += 97 * l.phase;
            if (Math.abs(
                            seam.sample(
                                    (SEAM_COS * u - SEAM_SIN * w) / along,
                                    up,
                                    (SEAM_SIN * u + SEAM_COS * w) / along))
                    >= t) return false;
            return Math.abs(
                            breaks.sample(
                                    (BREAK_COS * u - BREAK_SIN * w) / along,
                                    up,
                                    (BREAK_SIN * u + BREAK_COS * w) / along))
                    < BREAK;
        }

        private static double between(double[] up, int j, double y) {
            return up[j] + (up[j + 1] - up[j]) * y;
        }
    }

    /**
     * CaveMap's smooth 3D value noise in [-1, 1], keeping the corners of the lattice cells last
     * used: a row sweep crosses a few cells again and again.
     */
    private static final class Noise3 {
        private static final int SLOTS = 32;

        private final long seed;
        private final double[] kept = new double[8 * SLOTS];
        private final int[] cx = new int[SLOTS], cy = new int[SLOTS], cz = new int[SLOTS];
        private final boolean[] held = new boolean[SLOTS];

        Noise3(long seed) {
            this.seed = seed;
        }

        double sample(double x, double y, double z) {
            int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
            int slot = (ix & 1) << 4 | (iz & 1) << 3 | iy & 7;
            int at = 8 * slot;
            if (!held[slot] || ix != cx[slot] || iy != cy[slot] || iz != cz[slot]) {
                for (int k = 0; k < 8; k++)
                    kept[at + k] = corner(ix + (k & 1), iy + (k >> 1 & 1), iz + (k >> 2));
                cx[slot] = ix;
                cy[slot] = iy;
                cz[slot] = iz;
                held[slot] = true;
            }
            double u = fade(x - ix), v = fade(y - iy), w = fade(z - iz);
            double c0 = kept[at], c2 = kept[at + 2], c4 = kept[at + 4], c6 = kept[at + 6];
            double x00 = c0 + (kept[at + 1] - c0) * u, x10 = c2 + (kept[at + 3] - c2) * u;
            double x01 = c4 + (kept[at + 5] - c4) * u, x11 = c6 + (kept[at + 7] - c6) * u;
            double y0 = x00 + (x10 - x00) * v, y1 = x01 + (x11 - x01) * v;
            return y0 + (y1 - y0) * w;
        }

        private double corner(int x, int y, int z) {
            long h =
                    SeededNoise.mix(
                            seed
                                    ^ SeededNoise.mix(x * 0x9e3779b97f4a7c15L)
                                    ^ SeededNoise.mix(y * 0xc2b2ae3d27d4eb4fL)
                                    ^ SeededNoise.mix(z * 0xd1b54a32d192ed03L));
            return SeededNoise.unit(h) * 2 - 1;
        }

        private static double fade(double t) {
            return t * t * t * (t * (t * 6 - 15) + 10);
        }
    }
}
