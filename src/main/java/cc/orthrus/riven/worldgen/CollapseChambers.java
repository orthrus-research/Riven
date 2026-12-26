package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Planned chambers with collapse: magma chambers that drained and then fell in. A lattice of plan
 * cells decides where a chamber lies; each plan is computed from its cell's hash alone and holds
 * every shape as numbers, so a box only evaluates the few plans whose bounds reach it.
 *
 * <p>{@link #FORMS} gives each level three kinds of hall by province. A Lower Beneath cell
 * holds any number of halls anywhere in it, thinned so that no two crowd each other; the Lowest
 * Infernal's ring collapses are closed rings, uneven rings or arcs, some with a causeway.
 *
 * <p>A plan is a cluster of flat-floored lobes along the regional strike (the drained sills), walls
 * and roof that broke bed by bed ({@link HallBeds}), collapse shafts that stoped upward and widen
 * downward, the talus cones their rock left on the floor, talus along the walls, a few worn
 * pillars, a frozen crust left hanging over a drained pit (the unstable floor), and emptied dikes
 * that leave along strike. Below the melt table of its layer every opening holds lava.
 */
final class CollapseChambers implements CaveType {
    /** Plan lattice: blocks across a cell, and down one layer (two layers to a level). */
    static final int CELL = 256;

    static final int LAYER = 144;

    static final int WORLD_FLOOR = -1664, TOP = -512, LAYERS = (TOP - WORLD_FLOOR) / LAYER;

    /** Solid rock kept above the lower and below the upper edge of a layer. */
    static final int MARGIN = 6;

    /**
     * The farthest a plan carves from its centre along x or z; columns beyond are left alone,
     * so this holds by construction. A box is searched from the cell of its middle, so every cell
     * outside the 3 x 3 searched is at least a cell less half a box from the box: a centre anywhere
     * in its cell then reaches no box that does not search it.
     */
    private static final int REACH = CELL - EDGE / 2;

    /** Lower Beneath candidates a plan cell of middling openness draws before thinning. */
    private static final double CROWD = 2.3;

    /** The most candidates in one cell. */
    private static final int MOST_HALLS = 4;

    /**
     * A candidate's room: it yields to a neighbour of higher rank whose centre is nearer than both
     * rooms together. Two rooms come to less than a cell, so 3 x 3 cells hold every rival.
     */
    private static final double ROOM = 36, ROOM_SIZE = 52;

    /** The salts of a crowded cell's candidate count and of its candidates. */
    private static final long COUNT = 0x48414c4c53L, HALL = 0x9e3779b97f4a7c15L;

    /**
     * The highest a Lowest Infernal hall's floor starts above the lowest; the lava stands 10
     * above that, so near half the halls are dry but for their pits.
     */
    private static final double DRY = 22;

    /** The share of ring province halls that are ring collapses; the rest are slag halls. */
    private static final double RING_SHARE = 0.4;

    /** Regional openness: wavelength, and the factors on presence at its ends. */
    private static final double OPENNESS = 1500, TIGHT = 0.35, WIDE = 1.65;

    /** The salt of every seed-derived number here, the two shared fields among them. */
    private static final long SALT = 0x434f4c4c41505345L;

    /** The openness field of a world seed, the same for every algorithm. */
    static SeededNoise opennessField(long worldSeed) {
        return new SeededNoise(SeededNoise.mix(SeededNoise.mix(worldSeed ^ SALT) + 1));
    }

    /** The strike field of a world seed: the regional direction of fractures and dikes. */
    static SeededNoise strikeField(long worldSeed) {
        return new SeededNoise(SeededNoise.mix(SeededNoise.mix(worldSeed ^ SALT) + 2));
    }

    /** The factor regional openness puts on presence at a column. */
    static double openness(SeededNoise field, double x, double z) {
        return openness(field.sample(x / OPENNESS, z / OPENNESS));
    }

    /** The same from a field that remembers the ground near its last column. */
    static double openness(NearNoise field, double x, double z) {
        return openness(field.sample(x / OPENNESS, z / OPENNESS));
    }

    private static double openness(double sample) {
        double open = 0.5 + 0.5 * sample;
        return TIGHT + (WIDE - TIGHT) * open;
    }

    /** The regional strike at a column, an angle from the x axis. */
    static double strike(SeededNoise field, double x, double z) {
        return StrictMath.PI * field.sample(x / 2100, z / 2100);
    }

    /**
     * One level: chance of a chamber in a plan cell of middling openness, half-length range, height
     * range, chance of a shaft, its longest rise, chance of a hanging crust, and dike height.
     */
    private record Level(
            double presence,
            double lengthLow,
            double lengthHigh,
            double heightLow,
            double heightHigh,
            double shaft,
            double rise,
            double crust,
            double dike) {}

    /** The melt table of each level above its layers' floors, from the top level down; 0: none. */
    private static final int[] MELT = {0, 0, 16, 30};

    /** Lava height above the floor of a layer counted up from the world floor, 0 where none. */
    static int meltAbove(int layer) {
        return MELT[depth(layer)];
    }

    /** The level of a layer, counted from the top level down. */
    private static int depth(int layer) {
        return MELT.length - 1 - layer / 2;
    }

    /** The share of Upper Infernal chambers that look for a melt channel's trunk. */
    private static final double LINKED = 0.6;

    /** A chamber on a trunk keeps this share of the length and height it would have had. */
    private static final double LINKED_SIZE = 0.75;

    private static final long LINK = 0x4c494e4b43484d42L;

    /**
     * What a chamber is in each kind of province, from the top level down: the numbers of a level,
     * the slope of its floor and roof, whether it is a ring, and its width against its length. Rings are the Lowest Infernal's first kind.
     */
    private record Form(Level level, double tilt, boolean ring, double thin, double wide) {}

    private static Form form(double tilt, boolean ring, double... n) {
        return new Form(
                new Level(n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8]),
                tilt,
                ring,
                0.42,
                0.7);
    }

    /** The same form with another range of widths. */
    private static Form shaped(Form f, double thin, double wide) {
        return new Form(f.level, f.tilt, f.ring, thin, wide);
    }

    private static final Form[][] FORMS = {
        {
            form(0.35, false, 0.20, 14, 34, 7, 13, 0.1, 20, 0.1, 30),
            form(0, false, 0.35, 14, 34, 9, 20, 0.25, 26, 0.15, 22),
            form(0, false, 0.45, 11, 24, 10, 26, 0.5, 34, 0.05, 14),
        },
        {
            shaped(form(0, false, 2.0, 60, 124, 58, 112, 0.75, 40, 0.25, 40), 0.5, 0.8),
            shaped(form(0.35, false, 2.4, 64, 130, 18, 38, 0.55, 60, 0.1, 40), 0.2, 0.38),
            shaped(form(0, false, 3.2, 27, 50, 60, 100, 1, 40, 0.2, 56), 0.75, 1),
        },
        {
            form(0, false, 0.7, 16, 34, 9, 18, 0.2, 24, 0.2, 20),
            form(0, false, 1.4, 34, 62, 17, 32, 0.35, 30, 0.6, 26),
            form(0.3, false, 2.3, 22, 48, 10, 24, 0.5, 40, 0.2, 48),
        },
        {
            form(0, true, 0.27, 44, 112, 36, 72, 0, 0, 0, 40),
            form(0.2, false, 0.24, 48, 112, 36, 68, 0.4, 44, 0.3, 60),
            form(0, false, 0.22, 46, 108, 48, 84, 0.6, 44, 0.5, 34),
        },
    };

    /** The names of the forms, as {@link #FORMS} lists them. */
    private static final String[][] NAMES = {
        {"faulted", "jointed", "shattered"},
        {"breakdown", "slabs", "stoped"},
        {"foam", "lakes", "conduits"},
        {"rings", "rifts", "halls"},
    };

    @Override
    public Carver open(CavePlans plans) {
        return new Chambers(plans);
    }

    /** One hall's plan; absent plans are kept too, so an empty cell is decided once. */
    static final class Plan {
        int cx, layer, cz;
        boolean present;

        /** The form's name, as reports count it. */
        String name;

        long hash;
        double x, z, cos, sin;
        int base, melt, floorLimit, roofLimit;
        int x0, x1, y0, y1, z0, z1;
        int lobes, shafts, piles, pillars, dikes;
        final double[] lobeU = new double[6], lobeV = new double[6];
        final double[] lobeA = new double[6], lobeB = new double[6], lobeH = new double[6];
        final double[] shaftU = new double[3], shaftV = new double[3];
        final double[] shaftR = new double[3], shaftTop = new double[3];
        final double[] pileU = new double[4], pileV = new double[4], pileH = new double[4];
        final double[] pillarU = new double[3], pillarV = new double[3], pillarR = new double[3];

        /** The floor's slope across strike. */
        double tilt;

        /** The plan's reach from its centre along x and z, or 0 to leave columns unclipped. */
        double reach;

        /**
         * A ring collapse: its outer radius, the radius and centre of the block that sank, and half
         * the mean width of the moat between them. ringR is 0 for any other hall.
         */
        double ringR, sunkR, sunkU, sunkV, ringW;

        /** The amplitudes and phases of the three waves that bend a ring's two walls. */
        final double[] waveA = new double[6], waveC = new double[6], waveS = new double[6];

        /** An arc's middle direction and half angle, pi where the ring is closed. */
        double arcC, arcS, arc = Math.PI;

        /** Causeways across a moat: their directions. */
        int bridges;

        final double[] bridgeC = new double[2], bridgeS = new double[2];

        /** The province that picked the form. */
        int province;

        boolean pit;
        double pitU, pitV, pitR, pitDepth;
        final double[] dikeU = new double[2], dikeV = new double[2], dikeTurn = new double[2];
        final double[] dikeLength = new double[2], dikeWidth = new double[2];
        final double[] dikeHeight = new double[2], dikeBase = new double[2];

        /** The runs a dike is broken into: their mean length, and 0 for a smooth one. */
        final double[] dikeRun = new double[2];

        /** The beds its walls broke along; null for a smooth hall. */
        HallBeds.Beds beds;
    }

    static final class Chambers implements Carver {
        /** The most a stone in a heap lies off its slope. */
        private static final double UNEVEN = 0.9;

        private final long seed;
        private final SeededNoise openness, rim, grain, ground;
        final SeededNoise strike;
        private final RealmMap realms;
        private final double[] tops = new double[RealmMap.realms().size()];
        private final SharedPlans<Plan[]> cells;
        private final SharedPlans<Columns> columns;

        /** No pit under a column. */
        private static final int NONE = Integer.MIN_VALUE;

        /** Every bed open. */
        private static final long ALL = -1;

        /** The joint block a column lies in: its centre and hash. */
        double jointU, jointV;

        long jointHash;

        /**
         * Whether walls and roofs stay whole instead of breaking along the joints, as the feet of
         * {@link GreatShafts} do, which that class plans itself.
         */
        private final boolean smooth;

        /** What {@link #plans} asks: the melt channels chambers move onto, and the provinces. */
        private final MeltChannels.Nodes channels;

        private final HallBeds walls = new HallBeds();
        private final HallBeds.Way way;
        private final Jagged joints = new Jagged();
        private final Provinces provinces;

        /** A carver of planned chambers. */
        Chambers(CavePlans shared) {
            this(shared, false);
        }

        /** A carver of plans made elsewhere, with smooth walls; it can plan no chamber itself. */
        static Chambers feet(CavePlans shared) {
            return new Chambers(shared, true);
        }

        private Chambers(CavePlans shared, boolean smooth) {
            this.smooth = smooth;
            long worldSeed = shared.seed;
            cells = shared.chambers;
            columns = smooth ? shared.footColumns : shared.chamberColumns;
            channels = smooth ? null : new MeltChannels.Nodes(shared);
            provinces = smooth ? null : new Provinces(worldSeed);
            seed = SeededNoise.mix(worldSeed ^ SALT);
            openness = opennessField(worldSeed);
            strike = strikeField(worldSeed);
            rim = new SeededNoise(SeededNoise.mix(seed + 3));
            way = new HallBeds.Way(rim);
            grain = new SeededNoise(SeededNoise.mix(seed + 4));
            ground = new SeededNoise(SeededNoise.mix(seed + 5));
            realms = new RealmMap(worldSeed, TerrainHeightReference.DEFAULT);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            int low = Math.max(0, Math.floorDiv(y - WORLD_FLOOR, LAYER));
            int high = Math.min(LAYERS - 1, Math.floorDiv(y + EDGE - 1 - WORLD_FLOOR, LAYER));
            for (int layer = low; layer <= high; layer++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (Plan p : plans(cx + dx, layer, cz + dz))
                            if (p.present
                                    && x <= p.x1
                                    && x + EDGE > p.x0
                                    && y <= p.y1
                                    && y + EDGE > p.y0
                                    && z <= p.z1
                                    && z + EDGE > p.z0) carve(p, x, y, z, out);
        }

        void carve(Plan p, int x, int y, int z, byte[] out) {
            Columns c = columns(p, x, z);
            if (c == Columns.NOTHING) return;
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    int i = lz << 4 | lx;
                    int bottom = c.bottom[i], top = c.top[i];
                    // Kept to the layer like the rest: boxes wholly in the next do not see this
                    // plan.
                    int last = Math.min(Math.min(bottom, p.roofLimit), y + EDGE);
                    if (c.rubble[i] && bottom < top) {
                        for (int ly = Math.max(Math.max(c.base[i] - 2, p.floorLimit) - y, 0);
                                y + ly < last;
                                ly++) {
                            int at = CaveType.index(lx, ly, lz);
                            if (out[at] == ROCK
                                    && y + ly < top
                                    && (c.beds[i] == ALL
                                            || p.beds.open(c.beds[i], y + ly - c.base[i])))
                                out[at] = RUBBLE;
                        }
                    }
                    if (c.beds[i] == ALL) fill(p, bottom, top, y, lx, lz, out);
                    else beds(p, c, i, y, lx, lz, out);
                    if (c.gapTop != null) fill(p, c.gapBottom[i], c.gapTop[i], y, lx, lz, out);
                    int deep = c.pit == null ? NONE : c.pit[i];
                    if (deep != NONE) {
                        boolean broken = c.broken[i];
                        fill(p, deep, broken ? bottom : bottom - 2, y, lx, lz, out);
                        if (!broken && deep < bottom - 2)
                            for (int at = Math.max(Math.max(bottom - 2, p.floorLimit), y);
                                    at < last;
                                    at++) out[CaveType.index(lx, at - y, lz)] = UNSTABLE;
                    }
                    for (int d = 0; d < p.dikes; d++)
                        fill(p, c.dikeBottom[d][i], c.dikeTop[d][i], y, lx, lz, out);
                }
        }

        /**
         * What one plan does to the 256 columns of a box: none of it depends on the box's height, so
         * the boxes stacked over one another share it. An empty range is a column left alone.
         */
        static final class Columns {
            /** Stands for the columns of every box a plan leaves alone. */
            private static final Columns NOTHING = new Columns(new Plan());

            final int[] bottom = new int[EDGE * EDGE], top = new int[EDGE * EDGE];
            final int[] base = new int[EDGE * EDGE];

            /** The beds open between bottom and top, a bit each. */
            final long[] beds = new long[EDGE * EDGE];

            final boolean[] rubble = new boolean[EDGE * EDGE];

            /** The pit under each column, and whether its crust broke; null without a pit. */
            final int[] pit;

            final boolean[] broken;

            /** The gap over a ring's sunken block; null for any other hall. */
            final int[] gapBottom, gapTop;

            final int[][] dikeBottom, dikeTop;

            Columns(Plan p) {
                Arrays.fill(beds, ALL);
                pit = p.pit ? new int[EDGE * EDGE] : null;
                broken = p.pit ? new boolean[EDGE * EDGE] : null;
                if (p.pit) Arrays.fill(pit, NONE);
                gapBottom = p.ringR > 0 ? new int[EDGE * EDGE] : null;
                gapTop = p.ringR > 0 ? new int[EDGE * EDGE] : null;
                dikeBottom = new int[p.dikes][EDGE * EDGE];
                dikeTop = new int[p.dikes][EDGE * EDGE];
            }

            /** Whether every column is left alone. */
            private boolean nothing() {
                for (int i = 0; i < EDGE * EDGE; i++) {
                    if (bottom[i] < top[i] || pit != null && pit[i] != NONE) return false;
                    if (gapTop != null && gapBottom[i] < gapTop[i]) return false;
                    for (int d = 0; d < dikeTop.length; d++)
                        if (dikeBottom[d][i] < dikeTop[d][i]) return false;
                }
                return true;
            }
        }

        private Columns columns(Plan p, int x, int z) {
            Columns c = columns.get(p.hash, x, z);
            if (c != null) return c;
            c = new Columns(p);
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    int i = lz << 4 | lx;
                    double dx = x + lx + 0.5 - p.x, dz = z + lz + 0.5 - p.z;
                    double u = dx * p.cos + dz * p.sin, v = dz * p.cos - dx * p.sin;
                    if (p.reach > 0 && (Math.abs(dx) > p.reach || Math.abs(dz) > p.reach)) continue;
                    if (smooth) foot(p, x + lx, z + lz, u, v, c, i);
                    else hall(p, x + lx, z + lz, u, v, c, i);
                    for (int d = 0; d < p.dikes; d++) dike(p, d, x + lx, z + lz, u, v, c, i);
                }
            return columns.keep(p.hash, x, z, c.nothing() ? Columns.NOTHING : c);
        }

        /** The hall at a shaft's foot: a floor and a roof height, its walls whole and smooth. */
        private void foot(Plan p, int x, int z, double u, double v, Columns c, int i) {
            double wu = warp(u, x, z, 0), wv = warp(v, x, z, 91);
            double edge = within(p, wu, wv);
            int base = p.base;
            c.base[i] = base;
            if (edge <= 0) return;
            // The roof broke along joints: one height for each joint block, in sheets three thick.
            joint(p.hash, wu, wv, 11, 7);
            double roof = 0;
            for (int k = 0; k < p.lobes; k++) {
                double in = inside(p, k, jointU, jointV);
                if (in <= 0) continue;
                double t = 1 - in / p.lobeB[k];
                roof = Math.max(roof, p.lobeH[k] * StrictMath.sqrt(Math.max(0, 1 - t * t * t)));
            }
            double drop = SeededNoise.unit(SeededNoise.mix(jointHash + 1));
            roof += 5 * drop * drop - 2;
            roof = base + 3 * Math.floor(Math.max(roof, 4 + 3 * drop) / 3);
            roof = Math.min(roof, base + 5 + edge * 4.5);

            // Fallen rock: cones under the shafts, an apron along the walls, boulders on both.
            double talus = 7 - 0.7 * edge + 2 * grain.sample(x / 17.0, z / 17.0);
            for (int k = 0; k < p.piles; k++) {
                double r = StrictMath.hypot(wu - p.pileU[k], wv - p.pileV[k]);
                talus = Math.max(talus, p.pileH[k] - 0.62 * r);
            }
            double floor = base + 1.2 * ground.sample(x / 23.0, z / 23.0);
            boolean rubble = talus > 0.5;
            if (rubble) floor += talus + stone(p.hash, x, z, 0.16);
            // Pillars the collapse left, flared where they meet the floor and the roof.
            for (int k = 0; k < p.pillars; k++) {
                double r = StrictMath.hypot(jointU - p.pillarU[k], jointV - p.pillarV[k]);
                double fine = StrictMath.hypot(wu - p.pillarU[k], wv - p.pillarV[k]);
                double gap = 0.5 * (r + fine) - p.pillarR[k];
                if (gap <= 0) return;
                if (gap < 7) {
                    double flare = (7 - gap) * (7 - gap) / 5;
                    floor += flare;
                    roof -= flare;
                }
            }
            c.bottom[i] = (int) Math.floor(floor);
            c.top[i] = (int) Math.floor(roof);
            c.rubble[i] = rubble;
        }

        /** A coordinate along or across strike moved so that no wall follows an ellipse. */
        private double warp(double a, int x, int z, int shift) {
            return a
                    + 9 * rim.sample(x / 37.0 + shift, z / 37.0)
                    + 3 * rim.sample(x / 11.0 + shift, z / 11.0);
        }

        /** A hall whose walls and roof broke bed by bed, see {@link HallBeds}. */
        private void hall(Plan p, int x, int z, double u, double v, Columns c, int i) {
            // Only the wide wander: the blocks of each bed do the rest, and none of it upright.
            way.find(p, x, z, u, v);
            double wu = way.u, wv = way.v;
            double edge = walls.place(p, wu, wv);
            // Off by more than a moved block: nothing to decide.
            if (edge <= -HallBeds.MOST) return;
            HallBeds.Beds b = p.beds;
            int base = p.base;
            if (p.tilt != 0) {
                // Floor, beds and roof step down the dip together, one joint block at a time; on
                // some blocks fallen rock evens the steps into a slope a player can climb.
                joint(p.hash, wu, wv, 11, 7);
                boolean ramp = (jointHash >>> 40 & 7) < 3;
                base += (int) Math.floor(p.tilt * (ramp ? wv : jointV));
            }
            c.base[i] = base;
            joints.block(p.hash + 11, x + 0.5, z + 0.5, 17, 11);
            long large = joints.hash;
            double midX = joints.u, midZ = joints.v;
            joints.block(p.hash + 12, x + 0.5, z + 0.5, 6, 4);
            long small = joints.hash;
            double wide = grain.sample(x / 41.0 + 7, z / 41.0);
            double high = grain.sample(midX / 41.0 + 7, midZ / 41.0);
            double rise = Math.max(0, Math.min(1, 0.5 + 0.8 * high + 0.25 * Jagged.moved(large)));
            double sway = 2 * SeededNoise.unit(SeededNoise.mix(large + 3)) - 1;
            // Some blocks hang far over the floor, others stand almost upright.
            double hang = SeededNoise.unit(SeededNoise.mix(large + 5));
            double lean =
                    0.1 + 0.1 * rim.sample(midX / 53.0, midZ / 53.0 + 19) + 0.25 * hang * hang;
            long open = walls.open(p, b, wu, wv, x + 0.5, z + 0.5, way, rise, lean, sway);
            if (p.ringR > 0 && edge <= 0) plug(p, x, z, wu, wv, large, c, i);
            if (open == 0) return;
            int roof = base + b.top(open);

            // Fallen rock: an apron along the walls, higher under high ones, heaps and boulders.
            double most = 4 + 0.05 * p.lobeH[0] * (1 + 1.4 * wide);
            double talus =
                    most
                            - 0.7 * edge
                            + 2 * grain.sample(x / 17.0, z / 17.0)
                            + 1.5 * Jagged.moved(small);
            double lump = p.piles == 0 ? 0 : grain.sample(x / 21.0 + 13, z / 21.0);
            for (int k = 0; k < p.piles; k++) {
                double r = StrictMath.hypot(wu - p.pileU[k], wv - p.pileV[k]);
                // Heaps of slabs, not cones: each block of the heap lies higher or lower.
                r += 3.5 * Jagged.moved(small) + 5 * lump;
                talus = Math.max(talus, p.pileH[k] - 0.62 * r);
            }
            double floor = base + 1.2 * ground.sample(x / 23.0, z / 23.0);
            boolean rubble = talus > 0.5;
            if (rubble) floor += talus + stone(p.hash, x, z, p.layer / 2 == 2 ? 0.14 : 0.06);

            if (p.layer / 2 != 1) {
                // Breakdown: slabs along the walls and here and there, a few as big as rooms.
                double fell = SeededNoise.unit(SeededNoise.mix(small + 1));
                double near = Math.max(0.08, 0.35 - 0.06 * edge);
                double share = fell / near;
                // Not in the Lowest Infernal, where a slab over a fissure is left hanging.
                boolean slab = fell < near && p.layer >= 2;
                if (slab) floor += 1 + 3 * share * share * share;
                double block = SeededNoise.unit(SeededNoise.mix(large + 2));
                if (block < 0.07 && roof - base > 20) floor += 4 + 30 * block;
            }
            if (p.layer < 2) floor = shore(p, x, z, wu, wv, edge, floor, roof);
            int bottom = (int) Math.floor(floor);
            if (bottom >= roof) return;
            // Here and there a flake of the roof still hangs.
            double flake = SeededNoise.unit(SeededNoise.mix(small + 5));
            if (flake < 0.3 && roof - bottom > 6) roof -= 1 + (int) (7 * flake);
            c.bottom[i] = bottom;
            c.top[i] = roof;
            c.beds[i] = b.whole(open, bottom - base, roof - base) ? ALL : open;
            c.rubble[i] = rubble;
            if (p.pit && !rubble && b.open(open, bottom - base)) pit(p, x, z, wu, wv, bottom, c, i);
        }

        /**
         * What a stone of the fallen rock adds to the height of a heap here: a boulder's height for
         * a chance of one, else a little up or down, so that no slope runs on in even steps.
         */
        private static double stone(long hash, int x, int z, double chance) {
            int row = Math.floorDiv(z, 3);
            int across = x + (int) (SeededNoise.cell(hash + 7, row, 0) >>> 62);
            long stone = SeededNoise.cell(hash + 9, Math.floorDiv(across, 4), row);
            if (SeededNoise.unit(stone) < chance)
                return 1 + 3 * SeededNoise.unit(SeededNoise.mix(stone + 1));
            // Half of them broke in two, each half lying at its own height.
            int half = (stone & 1) == 0 ? 0 : (across & 2) << 2;
            return UNEVEN * ((stone >>> 1 + half & 127) / 63.5 - 1);
        }

        /** Opens the open beds of one column between its floor and its roof. */
        private static void beds(Plan p, Columns c, int i, int y, int lx, int lz, byte[] out) {
            int from = Math.max(Math.max(c.bottom[i], p.floorLimit), y);
            int to = Math.min(Math.min(c.top[i], p.roofLimit), y + EDGE);
            for (int at = from; at < to; at++)
                if (p.beds.open(c.beds[i], at - c.base[i]))
                    out[CaveType.index(lx, at - y, lz)] = at < p.melt ? LAVA : AIR;
        }

        /**
         * The floor of a Lowest Infernal hall raised to dry ground: a shore along stretches of the
         * wall, and in a moat its causeways, climbing from the wall to the sunken block.
         */
        private double shore(
                Plan p, int x, int z, double u, double v, double edge, double floor, double roof) {
            double dry = p.melt + 1;
            double wide = 9 + 8 * ground.sample(x / 53.0 + 31, z / 53.0);
            // Every hall keeps one dry side, and has shores along other stretches of its wall.
            double r = StrictMath.hypot(u, v);
            double side = 2 * SeededNoise.unit(SeededNoise.mix(p.hash + 13)) - 1;
            boolean kept = u * side + v * StrictMath.sqrt(1 - side * side) > 0.6 * r;
            if (edge < wide
                    && roof > dry + 5
                    && (kept || ground.sample(x / 71.0 + 77, z / 71.0) > -0.2))
                floor = Math.max(floor, dry + 1.2 * ground.sample(x / 13.0, z / 13.0));
            for (int k = 0; k < p.bridges; k++) {
                if (u * p.bridgeC[k] + v * p.bridgeS[k] <= 0) continue;
                double off = Math.abs(v * p.bridgeC[k] - u * p.bridgeS[k]);
                if (off > 3.5 + 1.5 * grain.sample(r / 9, k * 13 + p.cx)) continue;
                double in = StrictMath.hypot(u - p.sunkU, v - p.sunkV) - p.sunkR;
                double up = 1 - Math.max(0, Math.min(1, in / (2 * p.ringW)));
                double high = p.base + 0.55 * p.lobeH[0] - 4;
                floor = Math.max(floor, dry + Math.max(0, high - dry) * up);
            }
            return Math.min(floor, Math.max(roof - 4, p.base));
        }

        /** One wall's bend in the direction (c, s): three waves round the ring, as a share. */
        private static double wave(Plan p, int wall, double c, double s) {
            double c2 = c * c - s * s, s2 = 2 * c * s;
            double c3 = c2 * c - s2 * s, s3 = s2 * c + c2 * s;
            int i = 3 * wall;
            return p.waveA[i] * (c * p.waveC[i] + s * p.waveS[i])
                    + p.waveA[i + 1] * (c2 * p.waveC[i + 1] + s2 * p.waveS[i + 1])
                    + p.waveA[i + 2] * (c3 * p.waveC[i + 2] + s3 * p.waveS[i + 2]);
        }

        /** Blocks inside a chamber's outline, or a ring's, negative outside. */
        static double within(Plan p, double u, double v) {
            if (p.ringR > 0) {
                double r = Math.max(1, StrictMath.hypot(u, v));
                double outer = p.ringR * (1 + wave(p, 0, u / r, v / r)) - r;
                double du = u - p.sunkU, dv = v - p.sunkV;
                double q = Math.max(1, StrictMath.hypot(du, dv));
                double in = Math.min(outer, q - p.sunkR * (1 + wave(p, 1, du / q, dv / q)));
                if (p.arc >= Math.PI || in < -16) return in;
                double turn = (u * p.arcC + v * p.arcS) / r;
                double off = StrictMath.acos(Math.max(-1, Math.min(1, turn)));
                // The fault dies out toward an arc's ends: the moat narrows to a crack there.
                double t = Math.min(1, off / p.arc);
                return Math.min(in - p.ringW * t * t, (p.arc - off) * r * 0.6);
            }
            double edge = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < p.lobes; k++) edge = Math.max(edge, inside(p, k, u, v));
            return edge;
        }

        /** The block inside a ring fault sank askew: a low broken gap over it, above the lava. */
        private void plug(Plan p, int x, int z, double u, double v, long block, Columns c, int i) {
            double du = u - p.sunkU, dv = v - p.sunkV;
            if (du * du + dv * dv >= p.sunkR * p.sunkR) return;
            double sunk = 4 * Jagged.moved(block) + 0.06 * u;
            double gap = 5 + 5 * SeededNoise.unit(SeededNoise.mix(block + 4));
            gap += 5 * grain.sample(x / 29.0, z / 29.0);
            if (gap < 3) return;
            int top = p.base + (int) Math.floor(0.55 * p.lobeH[0] + 4);
            c.gapBottom[i] = (int) Math.floor(top - sunk - gap);
            c.gapTop[i] = top;
        }

        /** The drained pit below a frozen crust: open under it, the crust broken through in places. */
        private void pit(Plan p, int x, int z, double wu, double wv, int floor, Columns c, int i) {
            double in = p.pitR - StrictMath.hypot(wu - p.pitU, wv - p.pitV);
            if (in <= 0) return;
            c.pit[i] =
                    (int)
                            Math.floor(
                                    floor
                                            - 2
                                            - Math.min(p.pitDepth, in * 2.2)
                                            + 1.5 * grain.sample(x / 9.0, z / 9.0));
            c.broken[i] = in > 3 && grain.sample(x / 14.0 + 57, z / 14.0) > 0.38;
        }

        /** An emptied dike: a tall slot along strike that pinches out at its far end. */
        private void dike(Plan p, int i, int x, int z, double u, double v, Columns out, int at) {
            double du = u - p.dikeU[i], dv = v - p.dikeV[i];
            double turn = p.dikeTurn[i];
            double c = StrictMath.sqrt(1 - turn * turn), side = i == 0 ? 1 : -1;
            double along = side * (du * c + dv * turn), across = dv * c - du * turn;
            if (along < 0 || along > p.dikeLength[i]) return;
            double f = along / p.dikeLength[i];
            double bend = 7 * rim.sample(along / 47, i * 17 + p.cx * 31 + p.cz * 7);
            double pinch = StrictMath.sqrt(1 - f);
            double width =
                    p.dikeWidth[i] * pinch * (1 + 0.45 * grain.sample(along / 13, i + p.cz * 5))
                            + 0.4 * grain.sample(x / 5.0, z / 5.0);
            double shift = 0;
            if (p.dikeRun[i] > 0) {
                // It follows one joint after another, stepping aside, wider in some than in others.
                double run = p.dikeRun[i];
                int at0 = (int) Math.floor(along / run);
                double t = along / run - at0;
                double from = knot(p, i, at0), to = knot(p, i, at0 + 1);
                bend = 9 * (from + (to - from) * t);
                long block = SeededNoise.cell(p.hash + 23 + i, (int) Math.floor(along / 5), 3);
                bend += 0.8 * Jagged.moved(block);
                shift = 3 * Jagged.moved(SeededNoise.mix(block + 1));
                width =
                        p.dikeWidth[i]
                                * (0.35 + 0.65 * pinch)
                                * (0.6
                                        + 0.8
                                                * SeededNoise.unit(
                                                        SeededNoise.cell(p.hash + 29, at0, i)));
            }
            double gap = Math.abs(across - bend * Math.min(1, along / 30)) - width;
            if (gap > 0) return;
            double rise = 5 * ground.sample(along / 41, 40 + i);
            double floor =
                    p.dikeBase[i] + f * p.dikeHeight[i] * 0.35 + rise * Math.min(1, along / 40);
            double height = p.dikeHeight[i] * (0.45 + 0.55 * pinch);
            // The slot narrows upward to an edge.
            double roof = floor + height * Math.min(1, 0.45 - gap / Math.max(1, width) * 0.9);
            if (shift != 0) roof = Math.max(floor + 3, roof + shift);
            out.dikeBottom[i][at] = (int) Math.floor(floor);
            out.dikeTop[i][at] = (int) Math.floor(roof);
        }

        /** Where a dike's path bends, from -1 to 1 aside. */
        private static double knot(Plan p, int i, int at) {
            return 2 * SeededNoise.unit(SeededNoise.cell(p.hash + 19 + i, at, 1)) - 1;
        }

        /** Opens [bottom, top) in one column: lava below the melt table, air above it. */
        private static void fill(Plan p, int bottom, int top, int y, int lx, int lz, byte[] out) {
            int from = Math.max(Math.max(bottom, p.floorLimit), y);
            int to = Math.min(Math.min(top, p.roofLimit), y + EDGE);
            for (int at = from; at < to; at++)
                out[CaveType.index(lx, at - y, lz)] = at < p.melt ? LAVA : AIR;
        }

        /** Blocks inside lobe i's wall at (u, v), negative outside. */
        private static double inside(Plan p, int i, double u, double v) {
            double a = (u - p.lobeU[i]) / p.lobeA[i], b = (v - p.lobeV[i]) / p.lobeB[i];
            return (1 - StrictMath.sqrt(a * a + b * b)) * p.lobeB[i];
        }

        /** The nearest centre of a jittered lattice du x dv, whose cells are the joint blocks. */
        void joint(long hash, double u, double v, double du, double dv) {
            int iu = (int) Math.floor(u / du), iv = (int) Math.floor(v / dv);
            double best = Double.POSITIVE_INFINITY;
            for (int b = iv - 1; b <= iv + 1; b++)
                for (int a = iu - 1; a <= iu + 1; a++) {
                    long h = SeededNoise.cell(hash, a, b);
                    double pu = (a + 0.15 + 0.7 * SeededNoise.unit(h)) * du;
                    double pv = (b + 0.15 + 0.7 * SeededNoise.unit(SeededNoise.mix(h))) * dv;
                    double d = Math.abs(u - pu) / du + Math.abs(v - pv) / dv;
                    if (d >= best) continue;
                    best = d;
                    jointU = pu;
                    jointV = pv;
                    jointHash = h;
                }
        }

        /** The plans of one cell of a layer, the absent ones among them. */
        Plan[] plans(int cx, int layer, int cz) {
            Plan[] plans = cells.get(layer, cx, cz);
            if (plans != null) return plans;
            long h = SeededNoise.mix(SeededNoise.cell(seed, cx, cz) + layer);
            plans =
                    depth(layer) == 1
                            ? halls(cx, layer, cz)
                            : new Plan[] {build(cx, layer, cz, h, null)};
            return cells.keep(layer, cx, cz, plans);
        }

        /** A Lower Beneath hall before it is planned: where, how much it asks, and its rank. */
        private record Seat(long hash, double x, double z, double size, double rank) {
            double room() {
                return ROOM + ROOM_SIZE * size;
            }
        }

        /** The candidates of a cell, anywhere in it, their number a Poisson draw. */
        private Seat[] seats(int cx, int layer, int cz) {
            long h = SeededNoise.mix(SeededNoise.cell(seed ^ COUNT, cx, cz) + layer);
            double open = openness(openness, (cx + 0.5) * CELL, (cz + 0.5) * CELL);
            double mean = CROWD * open, term = StrictMath.exp(-mean), sum = term;
            double value = SeededNoise.unit(h);
            int count = 0;
            while (count < MOST_HALLS && value >= sum) {
                term *= mean / ++count;
                sum += term;
            }
            Seat[] seats = new Seat[count];
            for (int i = 0; i < count; i++) {
                long hash = SeededNoise.mix(h + (i + 1) * HALL);
                Draw draw = new Draw(SeededNoise.mix(hash + 1));
                double x = (cx + draw.next()) * CELL, z = (cz + draw.next()) * CELL;
                double size = Math.min(1, draw.next() * (0.55 + 0.45 * open));
                seats[i] = new Seat(hash, x, z, StrictMath.pow(size, 1.3), draw.next());
            }
            return seats;
        }

        /** The plans of the candidates of a cell that no neighbour of higher rank crowds out. */
        private Plan[] halls(int cx, int layer, int cz) {
            Seat[][] near = new Seat[9][];
            for (int k = 0; k < 9; k++) near[k] = seats(cx + k % 3 - 1, layer, cz + k / 3 - 1);
            List<Plan> plans = new ArrayList<>();
            for (Seat s : near[4]) {
                boolean crowded = false;
                for (Seat[] rivals : near)
                    for (Seat o : rivals) {
                        double room = s.room() + o.room(), dx = o.x - s.x, dz = o.z - s.z;
                        crowded |= o.rank > s.rank && dx * dx + dz * dz < room * room;
                    }
                if (!crowded) plans.add(build(cx, layer, cz, s.hash, s));
            }
            return plans.toArray(new Plan[0]);
        }

        /**
         * Moves an Upper Infernal chamber onto a trunk of a melt channel, so that the channel runs
         * into the hall at floor height. Only nodes in the middle half of the cell count, where the
         * reach of a plan allows its centre, and only those low enough for the roof; wide ones are
         * preferred. Drawn apart from the chamber, whose presence is decided where it first lay.
         */
        private boolean toTrunk(Plan p, double height) {
            if (p.layer != 2 && p.layer != 3) return false;
            Draw draw = new Draw(SeededNoise.mix(p.hash ^ LINK));
            if (draw.next() >= LINKED) return false;
            double x0 = (p.cx + 0.25) * CELL, z0 = (p.cz + 0.25) * CELL;
            List<MeltChannels.Node> trunks = new ArrayList<>();
            double total = 0;
            for (MeltChannels.Node n : channels.in(p.layer, x0, z0, x0 + CELL / 2, z0 + CELL / 2)) {
                if (!n.trunk() || n.floor() < p.melt || n.floor() + height + 8 > p.roofLimit)
                    continue;
                trunks.add(n);
                total += weight(n);
            }
            if (trunks.isEmpty()) return false;
            double pick = draw.next() * total;
            MeltChannels.Node node = trunks.get(trunks.size() - 1);
            for (MeltChannels.Node n : trunks) {
                pick -= weight(n);
                if (pick < 0) {
                    node = n;
                    break;
                }
            }
            p.x = node.x();
            p.z = node.z();
            p.base = (int) Math.round(node.floor());
            return true;
        }

        private static double weight(MeltChannels.Node n) {
            double r = n.radius();
            return r * r * r;
        }

        /** A cell's one plan, or with a seat the Lower Beneath hall that takes it. */
        private Plan build(int cx, int layer, int cz, long h, Seat seat) {
            Plan p = new Plan();
            p.cx = cx;
            p.cz = cz;
            p.layer = layer;
            p.hash = h;
            Draw draw = new Draw(h);
            p.x = (cx + draw.between(0.25, 0.75)) * CELL;
            p.z = (cz + draw.between(0.25, 0.75)) * CELL;
            int depth = depth(layer);
            if (seat != null) {
                p.x = seat.x;
                p.z = seat.z;
            }
            p.province = provinces.at(layer, p.x, p.z);
            Form form = FORMS[depth][p.province];
            p.name = NAMES[depth][p.province];
            // Most of a ring province's halls are slag halls; a ring collapse is the exception.
            if (form.ring && SeededNoise.unit(SeededNoise.mix(h + 11)) >= RING_SHARE) {
                form = FORMS[depth][Provinces.HALLS];
                p.name = NAMES[depth][Provinces.HALLS];
            }
            Level level = form.level;
            double open = openness(openness, p.x, p.z);
            int floor = WORLD_FLOOR + layer * LAYER;
            double size = Math.min(1, draw.next() * (0.55 + 0.45 * open));
            // Many small chambers, few near the largest.
            size = StrictMath.pow(size, depth == 1 ? 1.3 : form.ring ? 1 : 1.7);
            if (seat != null) size = seat.size;
            double height = level.heightLow + (level.heightHigh - level.heightLow) * size;
            p.floorLimit = floor + MARGIN;
            p.roofLimit = floor + LAYER - MARGIN;
            // A melt table is one height for the whole layer, so lava never stands beside air.
            p.melt = MELT[depth] > 0 ? floor + MELT[depth] : Integer.MIN_VALUE;
            double room = LAYER - 2 * MARGIN - height - 24;
            p.base =
                    floor
                            + MARGIN
                            + 14
                            + (int)
                                    (MELT[depth] > 0
                                            ? draw.between(-4, depth == 3 ? DRY : 10)
                                            : draw.between(0, room));
            // A seated hall is already one of a crowd: its form's presence only thins it.
            double chance =
                    seat == null
                            ? level.presence * open * host(p)
                            : level.presence / FORMS[depth][Provinces.STOPED].level.presence;
            if (draw.next() >= (seat == null ? chance : chance * (0.5 + 0.5 * host(p)))) return p;
            p.present = true;
            double onTrunk = 1;
            if (toTrunk(p, height * LINKED_SIZE)) onTrunk = LINKED_SIZE;
            height *= onTrunk;
            double angle = strike(strike, p.x, p.z);
            double stray = stray(depth, p.province);
            angle += draw.between(-stray, stray);
            p.cos = StrictMath.cos(angle);
            p.sin = StrictMath.sin(angle);
            double length = level.lengthLow + (level.lengthHigh - level.lengthLow) * size;
            length *= onTrunk;
            double width = length * draw.between(form.thin, form.wide);

            // A main lobe and smaller ones that overlap it, strung along strike.
            p.lobes = 3 + (int) (draw.next() * 3.99);
            for (int i = 0; i < p.lobes; i++) {
                double shrink = i == 0 ? 0.8 : draw.between(0.35, 0.62);
                p.lobeA[i] = length * shrink;
                p.lobeB[i] = width * (i == 0 ? 0.85 : shrink);
                p.lobeH[i] = height * (i == 0 ? 1 : draw.between(0.4, 0.85));
                if (i == 0) continue;
                double side = (i & 1) == 0 ? 1 : -1;
                p.lobeU[i] = side * draw.between(0.35, 0.65) * length;
                p.lobeV[i] = draw.between(-0.6, 0.6) * width;
            }
            if (!form.ring) lay(p, length, width, depth, draw);
            double highest = p.base + height * 1.4 + 6;
            p.tilt = form.tilt * draw.between(0.6, 1) * (draw.next() < 0.5 ? -1 : 1);
            double sway = Math.abs(p.tilt) * (1.3 * width + 16);
            if (form.ring) ring(p, length, draw);
            for (int i = 0; i < 2; i++) {
                if (draw.next() >= level.shaft * (i == 0 ? 1 : 0.35)) continue;
                int n = p.shafts++;
                p.shaftU[n] = draw.between(-0.4, 0.4) * length;
                p.shaftV[n] = draw.between(-0.3, 0.3) * width;
                p.shaftR[n] = draw.between(3.5, 5) + 0.05 * width;
                double rise = level.rise * draw.between(0.45, 1);
                p.shaftTop[n] = Math.min(p.base + height + rise, p.roofLimit);
                highest = Math.max(highest, p.shaftTop[n]);
                // The rock that left the shaft, looser by a third, as a cone at its slope.
                double r = p.shaftR[n] + rise / 11;
                double volume = 1.33 * StrictMath.PI * r * r * rise;
                double cone = StrictMath.cbrt(3 * volume * 0.62 * 0.62 / StrictMath.PI);
                pile(p, p.shaftU[n], p.shaftV[n], Math.min(cone, 0.62 * height));
            }
            if (draw.next() < 0.7)
                pile(
                        p,
                        draw.between(-0.55, 0.55) * length,
                        draw.between(-0.5, 0.5) * width,
                        height * draw.between(0.2, 0.42));
            if (p.ringR > 0) p.piles = 0;
            p.pillars = length < 40 || p.ringR > 0 ? 0 : (int) (draw.next() * 3.4);
            for (int i = 0; i < p.pillars; i++) {
                p.pillarU[i] = draw.between(-0.6, 0.6) * length;
                p.pillarV[i] = draw.between(-0.55, 0.55) * width;
                p.pillarR[i] = draw.between(2.5, 5.5);
            }
            if (draw.next() < level.crust) {
                p.pit = true;
                p.pitU = draw.between(-0.45, 0.45) * length;
                p.pitV = draw.between(-0.4, 0.4) * width;
                p.pitR = width * draw.between(0.3, 0.5);
                p.pitDepth = draw.between(5, 11) + 0.08 * height;
            }
            // Drawn but not used, like the three below: every later number keeps its place.
            if (p.shafts == 0) draw.next();
            // A hall has a tail as often as not; the second is kept for the shafts.
            p.dikes = p.shafts > 0 && draw.next() < 0.6 ? 2 : draw.next() < 0.45 ? 1 : 0;
            double reach = length * 1.45 + 14;
            for (int i = 0; i < p.dikes; i++) {
                double side = i == 0 ? 1 : -1;
                p.dikeU[i] = side * 0.45 * length;
                p.dikeV[i] = draw.between(-0.2, 0.2) * width;
                for (int unused = 0; unused < 3; unused++) draw.next();
                double longest = REACH - 10 - 0.45 * length;
                double u = draw.next();
                p.dikeRun[i] = draw.between(9, 22);
                p.dikeTurn[i] = draw.between(-0.75, 0.75);
                p.dikeLength[i] = Math.min(longest, 0.4 * length + 15 + 95 * u * u);
                p.dikeWidth[i] = draw.between(1.2, 3.4) + 0.012 * length;
                p.dikeHeight[i] = level.dike * draw.between(0.55, 1);
                reach = Math.max(reach, 0.45 * length + p.dikeLength[i] + 10);
                p.dikeBase[i] = p.base;
                if (i == 1 && p.shafts > 0) {
                    // The fracture the shaft stoped along: open from its side, high over the floor.
                    p.dikeU[i] = p.shaftU[0];
                    p.dikeV[i] = p.shaftV[0];
                    double above = p.shaftTop[0] - p.base - height;
                    p.dikeBase[i] = p.base + height + above * draw.between(0.05, 0.5);
                    p.dikeHeight[i] = Math.max(8, Math.min(p.dikeHeight[i], above));
                }
                highest = Math.max(highest, p.dikeBase[i] + 1.35 * p.dikeHeight[i] + 6);
            }
            reach = Math.min(REACH, Math.max(reach, extent(p)));
            p.reach = reach;
            p.x0 = (int) Math.floor(p.x - reach);
            p.x1 = (int) Math.ceil(p.x + reach);
            p.z0 = (int) Math.floor(p.z - reach);
            p.z1 = (int) Math.ceil(p.z + reach);
            p.y0 = Math.max(p.floorLimit, p.base - 26 - (int) Math.ceil(sway));
            // The roof is the top of a whole bed, which may lie well above the shapes' estimate.
            p.beds = new HallBeds.Beds(p, depth);
            highest = Math.max(highest, p.base + p.beds.at.length);
            p.y1 = Math.min(p.roofLimit, (int) Math.ceil(highest + sway));
            return p;
        }

        /** How far off the regional strike a form's halls may turn. */
        private static double stray(int depth, int kind) {
            if (depth == 1)
                return kind == Provinces.SLABS ? 0.3 : kind == Provinces.STOPED ? 1.6 : 1;
            if (depth == 3) return kind == Provinces.RIFTS ? 0.3 : 1.3;
            return 0.6;
        }

        /**
         * Rearranges a hall's side lobes, so that halls are not one shape at many sizes: the
         * string along strike as drawn, a bent string, a fork with arms to the sides, or a round
         * cluster. Slabs keep to a string, bent or not.
         */
        private static void lay(Plan p, double length, double width, int depth, Draw draw) {
            boolean slabs = depth == 1 && p.province == Provinces.SLABS;
            int shape = (int) (draw.next() * (slabs ? 2 : 4));
            if (shape == 1) {
                double bend = draw.between(0.7, 1.5) * (draw.next() < 0.5 ? -1 : 1) * length;
                for (int i = 0; i < p.lobes; i++) {
                    double along = p.lobeU[i] / length;
                    p.lobeV[i] = 0.4 * p.lobeV[i] + bend * (along * along - 0.15);
                    if (i == 0) continue;
                    p.lobeA[i] *= 0.85;
                }
            } else if (shape == 2) {
                p.lobeA[0] *= 0.75;
                for (int i = 1; i < p.lobes; i++) {
                    // Arms: each a lobe turned about the middle and drawn out from it.
                    double turn = i * 2.2 + draw.between(-0.4, 0.4);
                    double out = draw.between(0.4, 0.75) * length;
                    p.lobeU[i] = out * StrictMath.cos(turn);
                    p.lobeV[i] = out * StrictMath.sin(turn);
                    double arm = draw.between(0.2, 0.34) * length;
                    boolean across = Math.abs(StrictMath.sin(turn)) > 0.7;
                    p.lobeA[i] = across ? 0.7 * arm : 1.4 * arm;
                    p.lobeB[i] = across ? 1.4 * arm : 0.7 * arm;
                }
            } else if (shape == 3) {
                double round = draw.between(0.55, 0.7) * length;
                p.lobeA[0] = round;
                p.lobeB[0] = 0.85 * round;
                for (int i = 1; i < p.lobes; i++) {
                    p.lobeU[i] *= 0.8;
                    p.lobeV[i] = draw.between(-0.5, 0.5) * length;
                    p.lobeA[i] = p.lobeB[i] = draw.between(0.25, 0.45) * length;
                }
            }
        }

        /**
         * A ring collapse of outer radius about length: the exception closed and even, more often
         * closed but uneven with the sunken block off its middle, mostly an arc of a third to three
         * quarters of the circle. Some moats have a causeway or two.
         */
        private static void ring(Plan p, double length, Draw draw) {
            double kind = draw.next();
            boolean even = kind < 0.08;
            p.ringR = length;
            p.ringW = draw.between(3.5, 9) + draw.between(0.03, 0.11) * length;
            p.sunkR = length - 2 * p.ringW;
            if (!even) {
                double way = draw.between(-Math.PI, Math.PI);
                double off = draw.between(0.35, 0.85) * p.ringW;
                p.sunkU = off * StrictMath.cos(way);
                p.sunkV = off * StrictMath.sin(way);
            }
            for (int i = 0; i < 6; i++) {
                double phase = draw.between(-Math.PI, Math.PI);
                p.waveA[i] = even ? 0 : draw.between(0.03, i % 3 == 0 ? 0.08 : 0.13);
                p.waveC[i] = StrictMath.cos(phase);
                p.waveS[i] = StrictMath.sin(phase);
            }
            p.name = even ? "rings-even" : "rings-uneven";
            if (kind >= 0.35) {
                double way = draw.between(-Math.PI, Math.PI);
                p.arcC = StrictMath.cos(way);
                p.arcS = StrictMath.sin(way);
                p.arc = draw.between(1.0 / 3, 0.75) * Math.PI;
                p.name = "rings-arc";
            }
            int bridges = draw.next() < 0.5 ? (draw.next() < 0.3 ? 2 : 1) : 0;
            for (int i = 0; i < bridges; i++) {
                double way = draw.between(-1, 1) * p.arc;
                if (p.arc < Math.PI) way += StrictMath.atan2(p.arcS, p.arcC);
                p.bridgeC[p.bridges] = StrictMath.cos(way);
                p.bridgeS[p.bridges++] = StrictMath.sin(way);
            }
        }

        /** How far a hall's outline, with its wandering and moved blocks, may lie. */
        private static double extent(Plan p) {
            if (p.ringR > 0) return 1.3 * p.ringR + 30;
            double far = 0;
            for (int i = 0; i < p.lobes; i++) {
                double a = p.lobeA[i], b = p.lobeB[i];
                double major = Math.max(a, b), stretch = major / Math.min(a, b);
                double off = StrictMath.hypot(p.lobeU[i], p.lobeV[i]);
                far = Math.max(far, off + major + 10 * stretch);
            }
            return far + 30;
        }

        static void pile(Plan p, double u, double v, double height) {
            p.pileU[p.piles] = u;
            p.pileV[p.piles] = v;
            p.pileH[p.piles++] = height;
        }

        /** How readily the rock at the plan's centre holds a chamber: strong rock and lava rock do. */
        private double host(Plan p) {
            int x = (int) Math.floor(p.x), z = (int) Math.floor(p.z);
            realms.tops(x, z, tops);
            TerrainBlock rock = realms.block(x, p.base, z, tops, TerrainBlock.of("rock.gabbro"));
            return WEAK.contains(rock.id) ? 0.6 : 1;
        }
    }

    /** Rock that shears, swells or crumbles instead of bridging a span. */
    private static final List<String> WEAK =
            List.of("rock.serpentinite", "rock.blueschist", "rock.ash_shale", "rock.soul_ash");

    /** Successive draws from one hash. */
    static final class Draw {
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
