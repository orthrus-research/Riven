package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Packed cells: clusters of uneven openings. In the Upper Infernal Deep they are gas pockets,
 * trapped bubbles packed like foam, some standing in lava. In the Upper Beneath they are domes that hot water dissolved, scalloped, flat
 * floored, stacked and joined by chimneys and passages, and one cluster in twelve is a crystal room
 * instead. A lattice of plan cells decides where clusters lie; each plan is computed from its cell's
 * hash alone and holds its shapes as numbers.
 *
 * <p>A gas cluster is a foam: its pockets are squashed, stretched and tilted, and each buds
 * toward a place in the foam's form, so that rafts spread flat and trains stand tall. Neighbours
 * press deeply enough that the shared walls are wide and flat, and every pocket opens, near its
 * floor, into the one it grew from, so a foam is one space. A single block of rock with open space
 * on all six sides is opened too.
 *
 * <p>Most gas clusters move beside a melt channel where one crosses their cell. The window reaches at most the
 * channel's radius and a pocket's axis beyond the cluster.
 *
 * <p>Reach: a centre lies inside its plan cell, in the middle half unless a link moved it. Across,
 * a gas cluster's pocket centres lie within 52 of it in a raft, the widest foam, and within 40 in
 * the blisters. With its wobble (0.17 of the radius) and moved blocks (2.2) a pocket reaches at
 * most 12 x 1.3 x 1.6 x 1.2 + 4.3 < 35 from its own centre in a raft and 18 x 1.3 x 1.6 x 1.2 +
 * 5.3 < 51 in the blisters; the other foams' centres and pockets together reach less. So no pocket
 * is further than 100 from the cluster's centre, and a channel's window ends at the channel's node,
 * at most the channel's radius and a pocket's reach beyond that: under 160. A dome cluster stays within 70. A cube is searched from the cell of its
 * middle, so every cell outside the 3 x 3 searched lies at least a cell less half a cube, 216,
 * from the cube, and the 3 x 3 hold every cluster that can touch it. A gas cluster stays inside
 * its layer of 144; a dome cluster may cross into the next, so the layer above and below are
 * searched too.
 */
final class PackedCells implements CaveType {
    /** Plan lattice: blocks across a cell, and down one layer. */
    static final int CELL = 224;

    private static final int LAYER = 144;

    private static final int WORLD_FLOOR = CollapseChambers.WORLD_FLOOR;

    /** Layers counted up from the world floor: gas in the Upper Infernal, domes in the Beneath. */
    private static final int GAS_LOW = 2, GAS_HIGH = 3;

    static final int DOME_LOW = 6, DOME_HIGH = 7;

    /** Solid rock kept at a layer border, and under the crust. */
    private static final int MARGIN = 6;

    private static final int CRUST = -512;

    /** Expected clusters in a plan cell of middling openness, over two draws. */
    private static final double GAS_PRESENCE = 2.0, DOME_PRESENCE = 0.2;

    /** Times this by the kind of province: foam, lakes, conduits. */
    private static final double[] GAS_SHARE = {3.4, 0.25, 0.55};

    /** A cell's three half-axes, each a share of its radius. */
    private static final double AXIS_LOW = 0.75, AXIS_HIGH = 1.3;

    /** A dome's radius. */
    private static final double DOME_SMALL = 4, DOME_LARGE = 12;

    /** A gas pocket's size over its form's radius, to give back what pressing and walls take. */
    private static final double SWELL = 1.2;

    /** How far a bud strays from the way to its place, against a unit step. */
    private static final double SHAKE = 0.6;

    /** A door's height under its pockets' centres, a share of their half-height. */
    private static final double SILL = 0.5;

    /**
     * A gas pocket is no smooth bubble. Its wall wobbles by a share of the radius, whole blocks of it
     * are moved by up to CHIP of the radius or CHIP_MOST, and joints cut a few flat faces off it at FACE_LOW to
     * FACE_HIGH of the way out, one of them its floor.
     */
    private static final double WOBBLE = 0.17, CHIP = 0.2, CHIP_MOST = 2.2;

    private static final double FACE_LOW = 0.55, FACE_HIGH = 0.9;
    private static final int FACES_FEWEST = 2, FACES_MOST = 4;

    /** Half the thickness of the wall between two touching pockets; above half a block it seals. */
    private static final double WALL = 0.6;

    /** The radius of a window between two pockets. */
    private static final double WINDOW_LOW = 1.5, WINDOW_HIGH = 3;

    /** Share of gas clusters standing in lava, and of those with a ledge at its surface. */
    private static final double WET = 0.4, LEDGED = 0.5;

    /** A dome's floor, in half heights below its centre. */
    private static final double FLOOR_CUT = 0.5;

    private static final int STACKS_FEWEST = 2, STACKS_MOST = 4, DOMES_FEWEST = 5, DOMES_MOST = 8;

    /** A stack's distance from the cluster centre. */
    private static final double STACK_LOW = 12, STACK_HIGH = 24;

    /** How far a dome cluster reaches above and below its centre. */
    private static final double RISE = 65;

    /** Rock between a dome's roof and the floor of the one above. */
    private static final double CLIMB_LOW = 3, CLIMB_HIGH = 8;

    /** How far a dome's centre may stray from the one below, in radii of the one below. */
    private static final double DRIFT = 0.4;

    private static final double CHIMNEY_LOW = 1.5, CHIMNEY_HIGH = 3, CROOK = 2;

    /** Share of chimneys with ledges on their walls, and the narrowest such chimney. */
    private static final double SHELVED = 0.9, SHELF_RADIUS = 2.5;

    /** Blocks from one ledge's height to the next, and the share of them that are missing. */
    private static final int APART_LOW = 2, APART_HIGH = 5;

    private static final double MISSING = 0.2;

    /** How far a ledge reaches from the wall, and half the angle of wall it grows from. */
    private static final double REACH_LOW = 1.2, REACH_HIGH = 2.6, WRAP_LOW = 0.9, WRAP_HIGH = 2.2;

    /** Blocks around a chimney's axis that no ledge closes. */
    private static final double CORE = 1;

    /** A ledge's thickness at the wall. */
    private static final int THICK = 3;

    /** Share of the levels of neighbouring stacks joined by a passage. */
    private static final double JOINED = 0.6;

    private static final double PASSAGE_LOW = 1.6, PASSAGE_HIGH = 2.4;

    /** Scallops: spacing of the cup lattice, and cup radii. */
    private static final double CUP_SPACING = 4.5, CUP_LOW = 2, CUP_HIGH = 4;

    private static final double CRYSTAL = 1.0 / 12;

    /** The share of gas clusters that move beside a melt channel, when one crosses their cell. */
    private static final double LINKED = 0.75;

    /** The window from a channel into a cluster's largest pocket. */
    private static final double DOOR_LOW = 2, DOOR_HIGH = 3;

    private static final long LINK = 0x4c494e4b47415321L;

    /**
     * In a foam: the share of the smaller radius by which a pocket is pressed into the one it grows
     * from, and the most any two may overlap.
     */
    private static final double PRESS_LOW = 0.2, PRESS_HIGH = 0.5, PRESS_MOST = 0.55;

    /** Share of parent links whose wall burst, leaving the two pockets one opening. */
    private static final double BURST = 0.3;

    /** The hole in the wall of a parent link, as a share of the smaller radius, and its range. */
    private static final double HOLE = 0.55, HOLE_LOW = 1.8, HOLE_HIGH = 4.5;

    /** Share of the other touching pairs with a window. */
    private static final double SIDE_WINDOWED = 0.3;

    /** How far a ledge in a foam reaches from rock over the lava. */
    private static final double RIM_LOW = 1.5, RIM_HIGH = 3.5;

    @Override
    public Carver open(CavePlans plans) {
        return new Cells(plans);
    }

    /** A tube of one radius around the line between two points. */
    private record Shape(
            double x0, double y0, double z0, double x1, double y1, double z1, double radius) {
        Shape moved(double dx, double dy, double dz) {
            return new Shape(x0 + dx, y0 + dy, z0 + dz, x1 + dx, y1 + dy, z1 + dz, radius);
        }

        boolean holds(double x, double y, double z) {
            double ax = x1 - x0, ay = y1 - y0, az = z1 - z0;
            double px = x - x0, py = y - y0, pz = z - z0;
            double length = ax * ax + ay * ay + az * az;
            double t = length == 0 ? 0 : (px * ax + py * ay + pz * az) / length;
            t = Math.max(0, Math.min(1, t));
            px -= t * ax;
            py -= t * ay;
            pz -= t * az;
            return px * px + py * py + pz * pz < radius * radius;
        }
    }

    /** A gas pocket for checks: gassed or not, and its own blocks just under the lava level. */
    record Footing(boolean gassed, List<int[]> below) {}

    /** One opening: an ellipsoid turned about the vertical, and tilted in a foam. */
    private static final class Pocket {
        double x, y, z;
        final double r;
        double a, b, c;

        /** The directions of the three half-axes. */
        private double ax, ay, az, bx, by = 1, bz, cx, cy, cz;

        /** How far the ellipsoid reaches from its centre along x, y and z. */
        double hx, hy, hz;

        /** Planes toward touching neighbours: the normal and how far the opening goes. */
        final List<double[]> walls = new ArrayList<>(0);

        /** How far below the centre a gas pocket's floor is cut. */
        double sole;

        /** In a foam, the pocket this one grew from, or null. */
        Pocket parent;

        /** How far a gas pocket's wall wobbles and how far its broken blocks moved, in blocks. */
        double wobble, chip;

        /** What sets this pocket's broken blocks apart. */
        long hash;

        /** The furthest the opening goes past the ellipsoid. */
        double rough() {
            return wobble + chip;
        }

        Pocket(Draw draw, double r) {
            this.r = r;
            a = r * draw.between(AXIS_LOW, AXIS_HIGH);
            b = r * draw.between(AXIS_LOW, AXIS_HIGH);
            c = r * draw.between(AXIS_LOW, AXIS_HIGH);
            double heading = draw.between(0, 2 * StrictMath.PI);
            ax = StrictMath.cos(heading);
            az = StrictMath.sin(heading);
            cx = -az;
            cz = ax;
            hx = hz = Math.max(a, c);
            hy = b;
        }

        /**
         * Stretches the pocket along, up and across, then tilts it about the level line at the given
         * bearing.
         */
        void shape(double wide, double tall, double narrow, double bearing, double tilt) {
            a *= wide;
            b *= tall;
            c *= narrow;
            double kx = StrictMath.cos(bearing), kz = StrictMath.sin(bearing);
            double cos = StrictMath.cos(tilt), sin = StrictMath.sin(tilt);
            double[][] axes = {{ax, ay, az}, {bx, by, bz}, {cx, cy, cz}};
            for (double[] v : axes) {
                double along = (kx * v[0] + kz * v[2]) * (1 - cos);
                double x1 = v[0] * cos - kz * v[1] * sin + kx * along;
                double y1 = v[1] * cos + (kz * v[0] - kx * v[2]) * sin;
                double z1 = v[2] * cos + kx * v[1] * sin + kz * along;
                v[0] = x1;
                v[1] = y1;
                v[2] = z1;
            }
            ax = axes[0][0];
            ay = axes[0][1];
            az = axes[0][2];
            bx = axes[1][0];
            by = axes[1][1];
            bz = axes[1][2];
            cx = axes[2][0];
            cy = axes[2][1];
            cz = axes[2][2];
            hx = Math.sqrt(a * a * ax * ax + b * b * bx * bx + c * c * cx * cx);
            hy = Math.sqrt(a * a * ay * ay + b * b * by * by + c * c * cy * cy);
            hz = Math.sqrt(a * a * az * az + b * b * bz * bz + c * c * cz * cz);
        }

        /** Distance from the centre to the surface along a unit direction. */
        double toward(double nx, double ny, double nz) {
            double u = (nx * ax + ny * ay + nz * az) / a;
            double v = (nx * bx + ny * by + nz * bz) / b;
            double w = (nx * cx + ny * cy + nz * cz) / c;
            return 1 / Math.sqrt(u * u + v * v + w * w);
        }

        /** Blocks from the surface to a point, along the line from the centre; inside below 0. */
        double outside(double dx, double dy, double dz) {
            double u = (dx * ax + dy * ay + dz * az) / a;
            double v = (dx * bx + dy * by + dz * bz) / b;
            double w = (dx * cx + dy * cy + dz * cz) / c;
            double q = Math.sqrt(u * u + v * v + w * w);
            if (q < 1e-6) return -r;
            return Math.sqrt(dx * dx + dy * dy + dz * dz) * (1 - 1 / q);
        }

        double floor() {
            return y - FLOOR_CUT * b;
        }
    }

    /** A rough shelf of rock on a chimney's wall: its top, thickness, bearing, span and reach. */
    private record Ledge(
            Shape lower,
            Shape upper,
            int top,
            int thick,
            double bearing,
            double wrap,
            double reach) {}

    /** The crystal room: an ellipsoid with its long axis along strike. */
    record Room(
            double x, double y, double z, double cos, double sin, double a, double b, double c) {
        /** Below 1 inside the ellipsoid grown by the given blocks. */
        double reach(double px, double py, double pz, double grown) {
            double dx = px - x, dz = pz - z;
            double u = (dx * cos + dz * sin) / (a + grown), w = (dz * cos - dx * sin) / (c + grown);
            double v = (py - y) / (b + grown);
            return u * u + v * v + w * w;
        }
    }

    /** One cluster's shapes. */
    static final class Cluster {
        boolean gas, ledged;
        int floorLimit, roofLimit, melt;
        final List<Pocket> pockets = new ArrayList<>();

        /** Windows, chimneys and passages. */
        final List<Shape> tubes = new ArrayList<>();

        final List<Ledge> shelves = new ArrayList<>();
        final List<Shape> beams = new ArrayList<>();
        Room room;
        double x0 = 1e18, y0 = 1e18, z0 = 1e18, x1 = -1e18, y1 = -1e18, z1 = -1e18;

        void bound(double x, double y, double z, double across, double up) {
            x0 = Math.min(x0, x - across);
            x1 = Math.max(x1, x + across);
            y0 = Math.min(y0, y - up);
            y1 = Math.max(y1, y + up);
            z0 = Math.min(z0, z - across);
            z1 = Math.max(z1, z + across);
        }
    }

    /** One cell's plan; an empty one is kept too, so an empty cell is decided once. */
    record Plan(List<Cluster> clusters) {}

    /**
     * A foam: the half-axes its pockets lie in, their number, their radii, and how the
     * pockets are stretched across and up and tilted.
     */
    private record Foam(
            double across,
            double up,
            int fewest,
            int most,
            double small,
            double large,
            double first,
            double wideLow,
            double wideHigh,
            double tallLow,
            double tallHigh,
            double tilt) {}

    /** Rafts under a roof, trains, blisters, froth, and a loose ball budding any way it can. */
    private static final Foam[] FOAMS = {
        new Foam(52, 6, 22, 44, 3.5, 12, 8, 0.85, 1.6, 0.6, 0.8, 0.2),
        new Foam(15, 42, 10, 24, 2.6, 10, 6, 0.65, 1.2, 1.25, 1.7, 0.45),
        new Foam(40, 20, 4, 10, 4, 18, 12, 0.8, 1.6, 0.6, 0.9, 0.6),
        new Foam(26, 15, 20, 40, 2.2, 6.5, 4, 0.7, 1.5, 0.7, 1.35, 1.2),
        new Foam(40, 24, 12, 40, 2.5, 14, 9, 0.8, 1.25, 0.65, 1.2, 0.8),
    };

    private static final Foam BALL = FOAMS[4];

    /** Foam provinces hold every sort; elsewhere gas rose in trains or small froth. */
    private static Foam foam(int province, long hash) {
        double pick = SeededNoise.unit(SeededNoise.mix(hash + 77));
        if (province != Provinces.FOAM) return pick < 0.5 ? FOAMS[1] : FOAMS[3];
        return FOAMS[pick < 0.32 ? 0 : pick < 0.5 ? 1 : pick < 0.72 ? 2 : pick < 0.88 ? 3 : 4];
    }

    static final class Cells implements Carver {
        private final Provinces provinces;
        private final long seed;
        private final SeededNoise openness, strike;
        private final Jagged jagged = new Jagged();
        private final SharedPlans<Plan> plans;

        /** The melt channels gas clusters move beside. */
        private final MeltChannels.Nodes channels;

        Cells(CavePlans shared) {
            long worldSeed = shared.seed;
            plans = shared.packed;
            provinces = new Provinces(worldSeed);
            channels = new MeltChannels.Nodes(shared);
            seed = SeededNoise.mix(worldSeed ^ 0x5041434b45444345L);
            openness = CollapseChambers.opennessField(worldSeed);
            strike = CollapseChambers.strikeField(worldSeed);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            boolean foam = false;
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            // A dome may cross a layer border, so the layers above and below are searched too.
            int low = Math.floorDiv(y - WORLD_FLOOR, LAYER) - 1;
            int high = Math.floorDiv(y + EDGE - 1 - WORLD_FLOOR, LAYER) + 1;
            for (int layer = low; layer <= high; layer++) {
                if (!(layer >= GAS_LOW && layer <= GAS_HIGH)
                        && !(layer >= DOME_LOW && layer <= DOME_HIGH)) continue;
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (Cluster c : plan(cx + dx, layer, cz + dz).clusters)
                            if (x <= c.x1
                                    && x + EDGE > c.x0
                                    && y <= c.y1
                                    && y + EDGE > c.y0
                                    && z <= c.z1
                                    && z + EDGE > c.z0) {
                                carve(c, x, y, z, out);
                                foam |= c.gas;
                            }
            }
            if (!foam) return;
            specks(x, y, z, out);
            // Last, so that what counts as a speck never depends on where the cube ends.
            for (int layer = Math.max(low, GAS_LOW); layer <= Math.min(high, GAS_HIGH); layer++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (Cluster c : plan(cx + dx, layer, cz + dz).clusters)
                            if (c.ledged) rim(c, x, y, z, out);
        }

        /** Opens every block of rock that has open space on all six sides. */
        private void specks(int x, int y, int z, byte[] out) {
            for (int ly = 0; ly < EDGE; ly++) {
                int layer = Math.floorDiv(y + ly - WORLD_FLOOR, LAYER);
                if (layer < GAS_LOW || layer > GAS_HIGH) continue;
                int melt = WORLD_FLOOR + layer * LAYER + CollapseChambers.meltAbove(layer);
                for (int lz = 0; lz < EDGE; lz++)
                    for (int lx = 0; lx < EDGE; lx++) {
                        int at = CaveType.index(lx, ly, lz);
                        if (out[at] != ROCK) continue;
                        // Those inside the cube first: nearly every block of rock ends here.
                        boolean speck = true;
                        for (int side = 0; speck && side < 6; side++) {
                            int[] n = SIDES[side];
                            int i = lx + n[0], j = ly + n[1], k = lz + n[2];
                            if (inside(i, j, k))
                                speck = CaveType.open(out[CaveType.index(i, j, k)]);
                        }
                        for (int side = 0; speck && side < 6; side++) {
                            int[] n = SIDES[side];
                            int i = lx + n[0], j = ly + n[1], k = lz + n[2];
                            if (!inside(i, j, k))
                                speck = foamOpens(x + i + 0.5, y + j + 0.5, z + k + 0.5);
                        }
                        if (speck) out[at] = y + ly < melt ? LAVA : AIR;
                    }
            }
        }

        private static boolean inside(int x, int y, int z) {
            return ((x | y | z) & -EDGE) == 0;
        }

        /** Whether any gas cluster opens the block around a point, before specks and ledges. */
        private boolean foamOpens(double x, double y, double z) {
            int layer = Math.floorDiv((int) Math.floor(y) - WORLD_FLOOR, LAYER);
            if (layer < GAS_LOW || layer > GAS_HIGH) return false;
            int cx = Math.floorDiv((int) Math.floor(x), CELL);
            int cz = Math.floorDiv((int) Math.floor(z), CELL);
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++)
                    for (Cluster c : plan(cx + dx, layer, cz + dz).clusters)
                        if (x >= c.x0
                                && x <= c.x1
                                && y >= c.y0
                                && y <= c.y1
                                && z >= c.z0
                                && z <= c.z1
                                && opens(c, x, y, z)) return true;
            return false;
        }

        /** The same test as carving one gas cluster, for one block. */
        private boolean opens(Cluster c, double x, double y, double z) {
            if (y < c.floorLimit || y > c.roofLimit) return false;
            for (int k = 0; k < c.pockets.size(); k++) {
                Pocket p = c.pockets.get(k);
                if (holds(p, x, y, z)) return true;
            }
            for (int k = 0; k < c.tubes.size(); k++) if (c.tubes.get(k).holds(x, y, z)) return true;
            return false;
        }

        /** Whether a gas pocket opens the block around a point: its ellipsoid and its walls. */
        private boolean holds(Pocket p, double px, double py, double pz) {
            double amplitude = p.wobble;
            double dx = px - p.x, dy = py - p.y, dz = pz - p.z;
            double d = p.outside(dx, dy, dz);
            if (d >= amplitude + p.chip) return false;
            // By index: an iterator for every cell would be garbage.
            for (int k = 0; k < p.walls.size(); k++) {
                double[] w = p.walls.get(k);
                if (dx * w[0] + dy * w[1] + dz * w[2] > w[3]) return false;
            }
            if (d <= -amplitude - p.chip) return true;
            // Blocks run straight out from the pocket's middle, so none hangs free.
            double round = StrictMath.atan2(dz, dx) * (p.hx + p.hz) / 2;
            jagged.block(p.hash, round, dy, 6, 4);
            d -= p.chip * Jagged.moved(jagged.hash);
            double grain = Math.max(3, 0.7 * p.r);
            double n = noise(px / grain, py / grain, pz / grain);
            return d < amplitude * Math.max(-1, Math.min(1, 1.6 * n));
        }

        /** Ledges over the lava of a foam: rock wherever more rock stands a few blocks outward. */
        private void rim(Cluster c, int x, int y, int z, byte[] out) {
            int ay = from(c.melt - 2, y), by = to(c.melt - 1, y);
            if (ay > by) return;
            for (int q = 0; q < c.pockets.size(); q++) {
                Pocket p = c.pockets.get(q);
                double past = p.rough();
                int ax = from(p.x - p.hx - past, x), bx = to(p.x + p.hx + past, x);
                int az = from(p.z - p.hz - past, z), bz = to(p.z + p.hz + past, z);
                for (int ly = ay; ly <= by; ly++)
                    for (int lz = az; lz <= bz; lz++)
                        for (int lx = ax; lx <= bx; lx++) {
                            int at = CaveType.index(lx, ly, lz);
                            if (out[at] != LAVA) continue;
                            double px = x + lx + 0.5, py = y + ly + 0.5, pz = z + lz + 0.5;
                            if (!holds(p, px, py, pz) || tubed(c, px, py, pz)) continue;
                            double dx = px - p.x, dz = pz - p.z;
                            double length = Math.sqrt(dx * dx + dz * dz);
                            if (length < 1) continue;
                            double reach =
                                    (RIM_LOW + RIM_HIGH) / 2
                                            + (RIM_HIGH - RIM_LOW) * noise(px / 5, 0.5, pz / 5);
                            for (int t = 1; t <= reach; t++) {
                                double ox = Math.floor(px + t * dx / length) + 0.5;
                                double oz = Math.floor(pz + t * dz / length) + 0.5;
                                if (foamOpens(ox, py, oz)) continue;
                                out[at] = ROCK;
                                break;
                            }
                        }
            }
        }

        private static boolean tubed(Cluster c, double x, double y, double z) {
            for (int k = 0; k < c.tubes.size(); k++) if (c.tubes.get(k).holds(x, y, z)) return true;
            return false;
        }

        private void carve(Cluster c, int x, int y, int z, byte[] out) {
            if (c.room != null) {
                room(c, x, y, z, out);
                for (Shape s : c.beams) tube(c, s, x, y, z, out, true);
                return;
            }
            for (Pocket p : c.pockets) pocket(c, p, x, y, z, out);
            if (!c.gas) for (Pocket p : c.pockets) rubble(p, x, y, z, out);
            for (Shape s : c.tubes) tube(c, s, x, y, z, out, false);
            for (Ledge l : c.shelves) shelf(c, l, x, y, z, out);
        }

        /** Opens one pocket or dome: its ellipsoid, roughened, and cut by its walls or floor. */
        private void pocket(Cluster c, Pocket p, int x, int y, int z, byte[] out) {
            double amplitude = c.gas ? p.rough() : CUP_HIGH / 2;
            double up = p.hy + amplitude;
            int ax = from(p.x - p.hx - amplitude, x), bx = to(p.x + p.hx + amplitude, x);
            int az = from(p.z - p.hz - amplitude, z), bz = to(p.z + p.hz + amplitude, z);
            double bottom = c.gas ? c.floorLimit : Math.max(c.floorLimit, p.floor() - 0.5);
            int ay = from(Math.max(p.y - up, bottom), y);
            int by = to(Math.min(p.y + up, c.roofLimit - 1), y);
            for (int ly = ay; ly <= by; ly++)
                for (int lz = az; lz <= bz; lz++)
                    for (int lx = ax; lx <= bx; lx++) {
                        double px = x + lx + 0.5, py = y + ly + 0.5, pz = z + lz + 0.5;
                        if (c.gas) {
                            if (!holds(p, px, py, pz)) continue;
                        } else {
                            if (py < p.floor()) continue;
                            double d = p.outside(px - p.x, py - p.y, pz - p.z);
                            if (d >= CUP_HIGH / 2 - 0.5) continue;
                            if (d >= -0.5 && d >= cups(px, py, pz) - 0.5) continue;
                        }
                        out[CaveType.index(lx, ly, lz)] = y + ly < c.melt ? LAVA : AIR;
                    }
        }

        /** Loose blocks, none to two high, on a dome's floor. */
        private void rubble(Pocket p, int x, int y, int z, byte[] out) {
            double across = Math.max(p.a, p.c) + 2;
            int floor = (int) Math.ceil(p.floor() - 0.5);
            int ax = from(p.x - across, x), bx = to(p.x + across, x);
            int az = from(p.z - across, z), bz = to(p.z + across, z);
            int ay = from(floor, y), by = to(floor + 1, y);
            for (int lz = az; lz <= bz; lz++)
                for (int lx = ax; lx <= bx; lx++) {
                    double n = noise((x + lx + 0.5) / 3.5, 0.5, (z + lz + 0.5) / 3.5);
                    int height = n > 0.5 ? 2 : n > 0.2 ? 1 : 0;
                    for (int ly = ay; ly <= by; ly++) {
                        int at = CaveType.index(lx, ly, lz);
                        if (y + ly - floor < height && out[at] == AIR) out[at] = RUBBLE;
                    }
                }
        }

        /**
         * Fills the open cells of one ledge. It reaches in from the chimney's wall, thinner toward
         * its tip and its ends, and only where rock stands behind it, so none hangs in a dome.
         */
        private void shelf(Cluster c, Ledge l, int x, int y, int z, byte[] out) {
            double r = l.lower.radius;
            double near = Math.min(l.lower.x0, Math.min(l.lower.x1, l.upper.x1)) - r;
            double far = Math.max(l.lower.x0, Math.max(l.lower.x1, l.upper.x1)) + r;
            int ax = from(near, x), bx = to(far, x);
            near = Math.min(l.lower.z0, Math.min(l.lower.z1, l.upper.z1)) - r;
            far = Math.max(l.lower.z0, Math.max(l.lower.z1, l.upper.z1)) + r;
            int az = from(near, z), bz = to(far, z);
            // One block more above, for the top's unevenness.
            int ay = from(l.top - l.thick + 1, y), by = to(l.top + 1, y);
            for (int ly = ay; ly <= by; ly++)
                for (int lz = az; lz <= bz; lz++)
                    for (int lx = ax; lx <= bx; lx++) {
                        int at = CaveType.index(lx, ly, lz);
                        if (out[at] != AIR) continue;
                        double px = x + lx + 0.5, py = y + ly + 0.5, pz = z + lz + 0.5;
                        Shape s = py < l.lower.y1 ? l.lower : l.upper;
                        double sx = s.x1 - s.x0, sy = s.y1 - s.y0, sz = s.z1 - s.z0;
                        double length = sx * sx + sy * sy + sz * sz;
                        double t = (px - s.x0) * sx + (py - s.y0) * sy + (pz - s.z0) * sz;
                        t = length == 0 ? 0 : Math.max(0, Math.min(1, t / length));
                        double qx = s.x0 + t * sx, qy = s.y0 + t * sy, qz = s.z0 + t * sz;
                        double dx = px - qx, dy = py - qy, dz = pz - qz;
                        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (d >= r || d < CORE) continue;
                        double turn = StrictMath.atan2(dz, dx) - l.bearing;
                        turn -= 2 * StrictMath.PI * Math.floor(turn / (2 * StrictMath.PI) + 0.5);
                        double end = turn / l.wrap;
                        if (end * end >= 1) continue;
                        double grain = noise(px / 1.7, py / 1.7, pz / 1.7);
                        double reach = l.reach * (1 - 0.6 * end * end) + grain;
                        double in = r - d;
                        if (in >= reach) continue;
                        int thick = Math.max(1, (int) Math.round(l.thick * (1 - 0.7 * in / reach)));
                        int top = l.top + (noise(px / 2.3, 0.5, pz / 2.3) > 0.35 ? 1 : 0);
                        if (y + ly > top || y + ly <= top - thick) continue;
                        double wall = (r + 1) / d;
                        if (opened(c, s, qx + wall * dx, qy + wall * dy, qz + wall * dz)) continue;
                        out[at] = RUBBLE;
                    }
        }

        /** Whether a dome, or a tube other than the chimney's own half, opens the point. */
        private static boolean opened(Cluster c, Shape own, double x, double y, double z) {
            for (int k = 0; k < c.pockets.size(); k++) {
                Pocket p = c.pockets.get(k);
                if (y >= p.floor() - 0.5 && p.outside(x - p.x, y - p.y, z - p.z) < 0) return true;
            }
            for (int k = 0; k < c.tubes.size(); k++) {
                Shape s = c.tubes.get(k);
                if (s != own && s.holds(x, y, z)) return true;
            }
            return false;
        }

        /** Opens the cells of a tube, or grows a crystal beam through the open ones. */
        private static void tube(
                Cluster c, Shape s, int x, int y, int z, byte[] out, boolean beam) {
            double r = s.radius;
            int ax = from(Math.min(s.x0, s.x1) - r, x), bx = to(Math.max(s.x0, s.x1) + r, x);
            int az = from(Math.min(s.z0, s.z1) - r, z), bz = to(Math.max(s.z0, s.z1) + r, z);
            int ay = from(Math.max(Math.min(s.y0, s.y1) - r, c.floorLimit), y);
            int by = to(Math.min(Math.max(s.y0, s.y1) + r, c.roofLimit - 1), y);
            for (int ly = ay; ly <= by; ly++)
                for (int lz = az; lz <= bz; lz++)
                    for (int lx = ax; lx <= bx; lx++) {
                        if (!s.holds(x + lx + 0.5, y + ly + 0.5, z + lz + 0.5)) continue;
                        int at = CaveType.index(lx, ly, lz);
                        if (!beam) out[at] = y + ly < c.melt ? LAVA : AIR;
                        else if (CaveType.open(out[at])) out[at] = BEAM;
                    }
        }

        /** The room, and the lining one block thick on whatever rock surrounds it. */
        private static void room(Cluster c, int x, int y, int z, byte[] out) {
            Room m = c.room;
            double r = Math.max(m.a, m.c) + 1;
            int ax = from(m.x - r, x), bx = to(m.x + r, x);
            int az = from(m.z - r, z), bz = to(m.z + r, z);
            int ay = from(Math.max(m.y - m.b - 1, c.floorLimit), y);
            int by = to(Math.min(m.y + m.b + 1, c.roofLimit - 1), y);
            for (int ly = ay; ly <= by; ly++)
                for (int lz = az; lz <= bz; lz++)
                    for (int lx = ax; lx <= bx; lx++) {
                        double px = x + lx + 0.5, py = y + ly + 0.5, pz = z + lz + 0.5;
                        int at = CaveType.index(lx, ly, lz);
                        if (m.reach(px, py, pz, 0) < 1) out[at] = AIR;
                        else if (out[at] == ROCK && m.reach(px, py, pz, 1) < 1) out[at] = LINING;
                    }
        }

        private static int from(double low, int origin) {
            return Math.max(0, (int) Math.floor(low) - origin);
        }

        private static int to(double high, int origin) {
            return Math.min(EDGE - 1, (int) Math.floor(high) - origin);
        }

        /** Value noise in three dimensions, -1 to 1. */
        private double noise(double x, double y, double z) {
            int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
            double fx = x - ix, fy = y - iy, fz = z - iz;
            fx *= fx * (3 - 2 * fx);
            fy *= fy * (3 - 2 * fy);
            fz *= fz * (3 - 2 * fz);
            double sum = 0;
            for (int k = 0; k < 8; k++) {
                int dx = k & 1, dy = k >> 1 & 1, dz = k >> 2;
                double weight = (dx == 0 ? 1 - fx : fx) * (dy == 0 ? 1 - fy : fy);
                weight *= dz == 0 ? 1 - fz : fz;
                sum += weight * SeededNoise.unit(corner(ix + dx, iy + dy, iz + dz));
            }
            return 2 * sum - 1;
        }

        private long corner(int x, int y, int z) {
            return SeededNoise.mix(
                    seed
                            ^ x * 0x9e3779b97f4a7c15L
                            ^ y * 0xc2b2ae3d27d4eb4fL
                            ^ z * 0x165667b19e3779f9L);
        }

        /** How deep the deepest scallop over a point reaches: cups on a jittered lattice. */
        private double cups(double x, double y, double z) {
            int ix = (int) Math.floor(x / CUP_SPACING), iy = (int) Math.floor(y / CUP_SPACING);
            int iz = (int) Math.floor(z / CUP_SPACING);
            double deepest = 0;
            for (int i = 0; i < 27; i++) {
                int cx = ix + i % 3 - 1, cy = iy + i / 3 % 3 - 1, cz = iz + i / 9 - 1;
                long h = corner(cx, cy, cz);
                double dx = x - (cx + (h >>> 48) * 0x1p-16) * CUP_SPACING;
                double dy = y - (cy + (h >>> 32 & 0xffff) * 0x1p-16) * CUP_SPACING;
                double dz = z - (cz + (h >>> 16 & 0xffff) * 0x1p-16) * CUP_SPACING;
                double r = CUP_LOW + (CUP_HIGH - CUP_LOW) * (h & 0xffff) * 0x1p-16;
                double depth = r / 2 * (1 - (dx * dx + dy * dy + dz * dz) / (r * r));
                if (depth > deepest) deepest = depth;
            }
            return deepest;
        }

        /**
         * Whether the block at (x, y, z) is inside a gas pocket with lava in its own floor, at most
         * above blocks over its layer's lava.
         */
        boolean gas(int x, int y, int z, int above, double dip) {
            int layer = Math.floorDiv(y - WORLD_FLOOR, LAYER);
            if (layer < GAS_LOW || layer > GAS_HIGH) return false;
            int melt = WORLD_FLOOR + layer * LAYER + CollapseChambers.meltAbove(layer);
            if (y < melt || y > melt + above) return false;
            int cx = Math.floorDiv(x, CELL), cz = Math.floorDiv(z, CELL);
            double px = x + 0.5, py = y + 0.5, pz = z + 0.5;
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++)
                    for (Cluster c : plan(cx + dx, layer, cz + dz).clusters) {
                        if (x < c.x0 || x > c.x1 || y < c.y0 || y > c.y1 || z < c.z0 || z > c.z1)
                            continue;
                        for (Pocket p : c.pockets)
                            if (lava(p, melt, dip) && p.outside(px - p.x, py - p.y, pz - p.z) < 1)
                                return true;
                    }
            return false;
        }

        /**
         * Whether a pocket has lava in its own floor: its ellipsoid reaches at least dip blocks
         * into the lava, and its cut floor lies low enough, half a block under the lava level, to
         * open the highest layer of lava blocks.
         */
        private static boolean lava(Pocket p, int melt, double dip) {
            return p.y - p.hy <= melt - dip && p.y - p.sole <= melt - Math.min(0.5, dip);
        }

        /**
         * For checks: every gas pocket planned for a cell that opens a block at its lava level, as
         * whether the rule gasses it and the blocks it opens itself in the layer of lava under that.
         */
        List<Footing> footings(int cx, int layer, int cz, double dip) {
            int y = WORLD_FLOOR + layer * LAYER + CollapseChambers.meltAbove(layer) - 1;
            List<Footing> footings = new ArrayList<>();
            for (Cluster c : plan(cx, layer, cz).clusters)
                for (Pocket p : c.pockets) {
                    List<int[]> below = new ArrayList<>();
                    int wide = (int) Math.ceil(Math.max(p.hx, p.hz) + p.rough());
                    int px = (int) Math.floor(p.x), pz = (int) Math.floor(p.z);
                    boolean over = false;
                    for (int z = pz - wide; z <= pz + wide; z++)
                        for (int x = px - wide; x <= px + wide; x++) {
                            if (holds(p, x + 0.5, y + 0.5, z + 0.5)) below.add(new int[] {x, y, z});
                            over |= holds(p, x + 0.5, y + 1.5, z + 0.5);
                        }
                    if (over) footings.add(new Footing(lava(p, y + 1, dip), below));
                }
            return footings;
        }

        Plan plan(int cx, int layer, int cz) {
            Plan p = plans.get(layer, cx, cz);
            if (p != null) return p;
            long h = SeededNoise.mix(SeededNoise.cell(seed, cx, cz) + layer);
            List<Cluster> clusters = new ArrayList<>(2);
            for (int k = 0; k < 2; k++) {
                Cluster c = build(cx, layer, cz, SeededNoise.mix(h + k));
                if (c != null) clusters.add(c);
            }
            return plans.keep(layer, cx, cz, new Plan(clusters));
        }

        private Cluster build(int cx, int layer, int cz, long h) {
            Draw draw = new Draw(h);
            boolean gas = layer <= GAS_HIGH;
            double x = (cx + draw.between(0.25, 0.75)) * CELL;
            double z = (cz + draw.between(0.25, 0.75)) * CELL;
            double open = CollapseChambers.openness(openness, x, z);
            double presence = gas ? GAS_PRESENCE : DOME_PRESENCE;
            // One province for the whole cluster, taken before it may move beside a channel.
            int province = gas ? provinces.at(layer, x, z) : -1;
            if (gas) presence *= GAS_SHARE[province];
            if (draw.next() >= presence * open / 2) return null;

            Cluster c = new Cluster();
            c.gas = gas;
            int floor = WORLD_FLOOR + layer * LAYER;
            if (gas) {
                // No lava may sit on the next layer's air, so the whole cluster fits its layer.
                c.floorLimit = floor + MARGIN;
                c.roofLimit = floor + LAYER - MARGIN;
                c.melt = floor + CollapseChambers.meltAbove(layer);
                pockets(c, draw, x, z, foam(province, h));
                link(c, cx, layer, cz, x, z, new Draw(h ^ LINK));
            } else {
                c.floorLimit = WORLD_FLOOR;
                c.roofLimit = CRUST - MARGIN;
                c.melt = Integer.MIN_VALUE;
                double y = Math.min(floor + draw.between(30, LAYER), c.roofLimit - 45);
                if (draw.next() < CRYSTAL) crystal(c, draw, x, y, z);
                else domes(c, draw, x, y, z);
            }
            for (Pocket p : c.pockets) {
                double past = c.gas ? Math.max(2, p.rough()) : 2;
                c.bound(p.x, p.y, p.z, Math.max(p.hx, p.hz) + past, p.hy + past);
            }
            for (Shape s : c.tubes) {
                c.bound(s.x0, s.y0, s.z0, s.radius, s.radius);
                c.bound(s.x1, s.y1, s.z1, s.radius, s.radius);
            }
            if (c.room != null) {
                double r = Math.max(c.room.a, c.room.c) + 1;
                c.bound(c.room.x, c.room.y, c.room.z, r, c.room.b + 1);
            }
            // A beam may end at the room's wall, and its radius then reaches past the room.
            for (Shape s : c.beams) {
                c.bound(s.x0, s.y0, s.z0, s.radius, s.radius);
                c.bound(s.x1, s.y1, s.z1, s.radius, s.radius);
            }
            return c;
        }

        /**
         * Moves a gas cluster beside a melt channel that has a node in its cell: its largest pocket
         * against the channel's wall, at the channel's height as far as the layer allows, with a
         * window between them to walk or crawl through. The centre stays inside the cell. Drawn
         * apart from the cluster, whose own shapes do not change.
         */
        private void link(Cluster c, int cx, int layer, int cz, double x, double z, Draw draw) {
            if (draw.next() >= LINKED) return;
            Pocket large = c.pockets.get(0);
            double bottom = 1e18, top = -1e18;
            for (Pocket p : c.pockets) {
                if (p.r > large.r) large = p;
                double past = p.rough();
                bottom = Math.min(bottom, p.y - p.hy - past);
                top = Math.max(top, p.y + p.hy + past);
            }
            double x0 = (double) cx * CELL, z0 = (double) cz * CELL;
            // Each way a node offers: its sides, where the cluster's centre stays in its cell.
            List<MeltChannels.Node> nodes = new ArrayList<>();
            List<double[]> places = new ArrayList<>();
            for (MeltChannels.Node n : channels.in(layer, x0, z0, x0 + CELL, z0 + CELL))
                for (int side = -1; side <= 1; side += 2) {
                    double nx = -side * StrictMath.sin(n.heading());
                    double nz = side * StrictMath.cos(n.heading());
                    double away = n.radius() + large.toward(-nx, 0, -nz) - 1;
                    double px = n.x() + nx * away, pz = n.z() + nz * away;
                    double toX = px - large.x + x, toZ = pz - large.z + z;
                    if (toX < x0 || toX >= x0 + CELL || toZ < z0 || toZ >= z0 + CELL) continue;
                    nodes.add(n);
                    places.add(new double[] {px, pz});
                }
            if (nodes.isEmpty()) return;
            int pick = (int) (draw.next() * nodes.size());
            MeltChannels.Node node = nodes.get(pick);
            double door = draw.between(DOOR_LOW, DOOR_HIGH), height = node.floor() + door;
            double dx = places.get(pick)[0] - large.x, dz = places.get(pick)[1] - large.z;
            double lift = node.floor() + 0.6 * large.hy - large.y;
            double dy = Math.max(c.floorLimit - bottom, Math.min(c.roofLimit - top, lift));
            for (Pocket p : c.pockets) {
                p.x += dx;
                p.y += dy;
                p.z += dz;
            }
            for (int i = 0; i < c.tubes.size(); i++)
                c.tubes.set(i, c.tubes.get(i).moved(dx, dy, dz));
            double low = large.y - large.hy + door, high = large.y + large.hy - door;
            double into = Math.max(low, Math.min(high, height));
            c.tubes.add(new Shape(node.x(), height, node.z(), large.x, into, large.z, door));
        }

        /**
         * Gas: a large pocket, then each new one set against an earlier one, so that they press
         * into a foam. Touching pairs get a wall between them; every pocket opens into the one it
         * grew from, some walls are gone, and a few other walls have a window.
         */
        private static void pockets(Cluster c, Draw draw, double x, double z, Foam foam) {
            List<Pocket> all = c.pockets;
            // One lean for the whole foam, as bubbles squeezed together share one.
            double bearing = draw.between(0, 2 * StrictMath.PI);
            double lean = draw.between(-foam.tilt, foam.tilt);
            Pocket first = new Pocket(draw, draw.between(foam.first, foam.large));
            shape(first, draw, foam, bearing, lean);
            double[] start = inBall(draw);
            first.x = x + start[0] * foam.across / 2;
            first.y = start[1] * foam.up / 2;
            first.z = z + start[2] * foam.across / 2;
            all.add(first);
            int count = foam.fewest + (int) (draw.next() * (foam.most - foam.fewest + 1));
            for (int tries = 0; all.size() < count && tries < count * 8; tries++) {
                Pocket p = new Pocket(draw, radius(draw, foam.small, foam.large));
                shape(p, draw, foam, bearing, lean);
                Pocket by;
                double[] n;
                if (foam != BALL) {
                    // Bud toward a place in the form, so that the foam fills its shape.
                    double[] to = inBall(draw);
                    to[0] = x + to[0] * foam.across;
                    to[1] *= foam.up;
                    to[2] = z + to[2] * foam.across;
                    by = nearest(all, to, foam);
                    n = toward(draw, by, to);
                } else {
                    by = all.get((int) (draw.next() * all.size()));
                    n = direction(draw);
                }
                double gap = by.toward(n[0], n[1], n[2]) + p.toward(-n[0], -n[1], -n[2]);
                gap -= draw.between(PRESS_LOW, PRESS_HIGH) * Math.min(by.r, p.r);
                p.x = by.x + n[0] * gap;
                p.y = by.y + n[1] * gap;
                p.z = by.z + n[2] * gap;
                double u = (p.x - x) / foam.across, v = p.y / foam.up, w = (p.z - z) / foam.across;
                if (tall(all, p) > c.roofLimit - c.melt - 4) continue;
                if (u * u + v * v + w * w <= 1 && !crowds(all, p, PRESS_MOST)) {
                    p.parent = by;
                    all.add(p);
                }
            }
            settle(c, draw);
            for (Pocket p : all) faces(p, draw);
            for (int i = 0; i < all.size(); i++)
                for (int j = i + 1; j < all.size(); j++) join(c, draw, all.get(i), all.get(j));
        }

        /** How tall a foam is once a pocket joins it; one too tall would be cut flat at its layer. */
        private static double tall(List<Pocket> all, Pocket p) {
            double low = p.y - p.hy - p.rough(), high = p.y + p.hy + p.rough();
            for (Pocket q : all) {
                low = Math.min(low, q.y - q.hy - q.rough());
                high = Math.max(high, q.y + q.hy + q.rough());
            }
            return high - low;
        }

        /** Cuts a pocket off along a floor and a few upright joints. */
        private static void faces(Pocket p, Draw draw) {
            p.sole = p.hy * draw.between(FACE_LOW, FACE_HIGH);
            p.walls.add(new double[] {0, -1, 0, p.sole});
            int count = FACES_FEWEST + (int) (draw.next() * (FACES_MOST - FACES_FEWEST + 1));
            double turn = draw.between(0, 2 * StrictMath.PI);
            for (int k = 0; k < count; k++) {
                turn += 2 * StrictMath.PI / count + draw.between(-0.5, 0.5);
                double up = draw.between(-0.35, 0.35), flat = Math.sqrt(1 - up * up);
                double nx = flat * StrictMath.cos(turn), nz = flat * StrictMath.sin(turn);
                double out = p.toward(nx, up, nz) * draw.between(FACE_LOW, FACE_HIGH);
                p.walls.add(new double[] {nx, up, nz, out});
            }
        }

        private static void shape(Pocket p, Draw draw, Foam foam, double bearing, double lean) {
            p.shape(
                    SWELL * draw.between(foam.wideLow, foam.wideHigh),
                    SWELL * draw.between(foam.tallLow, foam.tallHigh),
                    SWELL * draw.between(foam.wideLow, foam.wideHigh),
                    bearing + draw.between(-0.6, 0.6),
                    lean + draw.between(-0.35, 0.35) * foam.tilt);
            p.wobble = WOBBLE * p.r;
            p.chip = Math.min(CHIP * p.r, CHIP_MOST);
            p.hash = SeededNoise.mix(Double.doubleToLongBits(p.r));
        }

        /** The pocket nearest a place, measured in the form's own half-axes. */
        private static Pocket nearest(List<Pocket> all, double[] to, Foam foam) {
            Pocket found = null;
            double least = 1e18;
            for (Pocket p : all) {
                double u = (p.x - to[0]) / foam.across, v = (p.y - to[1]) / foam.up;
                double w = (p.z - to[2]) / foam.across, d = u * u + v * v + w * w;
                if (d < least) {
                    least = d;
                    found = p;
                }
            }
            return found;
        }

        /** The unit direction from a pocket to a place, shaken so that no chain runs straight. */
        private static double[] toward(Draw draw, Pocket from, double[] to) {
            double[] n = {to[0] - from.x, to[1] - from.y, to[2] - from.z};
            double[] shake = direction(draw);
            double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            for (int k = 0; k < 3; k++) n[k] = n[k] / Math.max(1e-9, length) + SHAKE * shake[k];
            length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            for (int k = 0; k < 3; k++) n[k] /= length;
            return n;
        }

        /** Sets the cluster's height: in the lava, or clear above it. */
        private static void settle(Cluster c, Draw draw) {
            double bottom = 1e18, top = -1e18;
            for (Pocket p : c.pockets) {
                double past = p.rough();
                bottom = Math.min(bottom, p.y - p.hy - past);
                top = Math.max(top, p.y + p.hy + past);
            }
            double lift;
            if (draw.next() < WET) {
                lift = c.melt - draw.between(3, 8) - bottom;
                c.ledged = draw.next() < LEDGED;
            } else {
                double room = c.roofLimit - (c.melt + 2) - (top - bottom);
                lift = c.melt + 2 + draw.next() * Math.max(0, room) - bottom;
            }
            for (Pocket p : c.pockets) p.y += lift;
        }

        private static void join(Cluster c, Draw draw, Pocket i, Pocket j) {
            double dx = j.x - i.x, dy = j.y - i.y, dz = j.z - i.z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double nx = dx / d, ny = dy / d, nz = dz / d;
            double ri = i.toward(nx, ny, nz), rj = j.toward(-nx, -ny, -nz);
            boolean grown = j.parent == i;
            if (d > ri + rj + 1 && !grown) return;
            if (grown && draw.next() < BURST) {
                // The film is gone; a neck keeps the way open where the overlap is slight.
                door(c, i, j, HOLE_LOW);
                return;
            }
            double plane = (d + ri - rj) / 2;
            i.walls.add(new double[] {nx, ny, nz, plane - WALL});
            j.walls.add(new double[] {-nx, -ny, -nz, d - plane - WALL});
            if (grown) {
                double r = HOLE * Math.min(i.r, j.r) * draw.between(0.8, 1.2);
                door(c, i, j, Math.max(HOLE_LOW, Math.min(HOLE_HIGH, r)));
            } else if (draw.next() < (SIDE_WINDOWED)) {
                double r = draw.between(WINDOW_LOW, WINDOW_HIGH);
                door(c, i, j, r);
            }
        }

        /**
         * A way through between two pockets of a foam, low enough to walk in from their floors and
         * raised clear of the lava where they allow.
         */
        private static void door(Cluster c, Pocket i, Pocket j, double r) {
            double yi = Math.max(i.y - SILL * i.hy, Math.min(c.melt + r, i.y + 0.6 * i.hy));
            double yj = Math.max(j.y - SILL * j.hy, Math.min(c.melt + r, j.y + 0.6 * j.hy));
            c.tubes.add(new Shape(i.x, yi, i.z, j.x, yj, j.z, r));
        }

        /**
         * Domes: a few stacks around the centre, each dome joined to the one below by a crooked
         * chimney, and neighbouring stacks joined by short passages at some levels.
         */
        private static void domes(Cluster c, Draw draw, double x, double y, double z) {
            int count = STACKS_FEWEST + (int) (draw.next() * (STACKS_MOST - STACKS_FEWEST + 1));
            double heading = draw.between(0, 2 * StrictMath.PI);
            double top = Math.min(y + RISE, c.roofLimit);
            List<List<Pocket>> stacks = new ArrayList<>();
            for (int k = 0; k < count; k++) {
                double turn = heading + 2 * StrictMath.PI * (k + draw.between(-0.2, 0.2)) / count;
                double out = draw.between(STACK_LOW, STACK_HIGH);
                List<Pocket> stack = new ArrayList<>();
                Pocket last = new Pocket(draw, radius(draw, DOME_SMALL, DOME_LARGE));
                last.x = x + out * StrictMath.cos(turn);
                last.y = y - draw.between(25, 45);
                last.z = z + out * StrictMath.sin(turn);
                stack.add(last);
                int domes = DOMES_FEWEST + (int) (draw.next() * (DOMES_MOST - DOMES_FEWEST + 1));
                while (stack.size() < domes) {
                    Pocket next = new Pocket(draw, radius(draw, DOME_SMALL, DOME_LARGE));
                    double way = draw.between(0, 2 * StrictMath.PI), drift = DRIFT * last.r;
                    next.x = last.x + drift * StrictMath.cos(way);
                    next.y = last.y + last.b + draw.between(CLIMB_LOW, CLIMB_HIGH);
                    next.y += FLOOR_CUT * next.b;
                    next.z = last.z + drift * StrictMath.sin(way);
                    if (next.y + next.b > top) break;
                    chimney(c, draw, last, next);
                    stack.add(next);
                    last = next;
                }
                c.pockets.addAll(stack);
                stacks.add(stack);
            }
            for (int k = 0; k < (count == 2 ? 1 : count); k++)
                passages(c, draw, stacks.get(k), stacks.get((k + 1) % count));
        }

        private static void chimney(Cluster c, Draw draw, Pocket low, Pocket high) {
            boolean shelved = draw.next() < SHELVED;
            double r = draw.between(shelved ? SHELF_RADIUS : CHIMNEY_LOW, CHIMNEY_HIGH);
            double mx = (low.x + high.x) / 2 + draw.between(-CROOK, CROOK);
            double my = (low.y + high.y) / 2;
            double mz = (low.z + high.z) / 2 + draw.between(-CROOK, CROOK);
            Shape lower = new Shape(low.x, low.y, low.z, mx, my, mz, r);
            Shape upper = new Shape(mx, my, mz, high.x, high.y, high.z, r);
            c.tubes.add(lower);
            c.tubes.add(upper);
            if (shelved) ledges(c, lower, upper, low.floor(), high.floor());
        }

        /**
         * The ledges of one chimney, at uneven heights and any bearing. They are drawn apart from
         * the cluster, so what the cluster draws afterwards does not depend on their number.
         */
        private static void ledges(
                Cluster c, Shape lower, Shape upper, double floor, double ceiling) {
            long h = SeededNoise.mix(Double.doubleToLongBits(lower.x1));
            Draw draw = new Draw(SeededNoise.mix(h ^ Double.doubleToLongBits(lower.z1)));
            int top = (int) Math.ceil(floor - 0.5);
            while (true) {
                top += APART_LOW + (int) (draw.next() * (APART_HIGH - APART_LOW + 1));
                if (top >= ceiling - 1) return;
                if (draw.next() < MISSING) continue;
                int thick = 1 + (int) (draw.next() * THICK);
                double bearing = draw.between(-StrictMath.PI, StrictMath.PI);
                double wrap = draw.between(WRAP_LOW, WRAP_HIGH);
                double reach = draw.between(REACH_LOW, REACH_HIGH);
                c.shelves.add(new Ledge(lower, upper, top, thick, bearing, wrap, reach));
            }
        }

        /** Passages between two stacks, at least one, where the floors are near enough to walk. */
        private static void passages(Cluster c, Draw draw, List<Pocket> one, List<Pocket> two) {
            Pocket bestA = null, bestB = null;
            double best = 1e18;
            int made = 0;
            for (Pocket a : one) {
                Pocket near = null;
                double slope = 1e18;
                for (Pocket b : two) {
                    double across = StrictMath.hypot(a.x - b.x, a.z - b.z);
                    double s = Math.abs(a.floor() - b.floor()) / Math.max(1, across);
                    if (s < slope) {
                        slope = s;
                        near = b;
                    }
                }
                if (slope < best) {
                    best = slope;
                    bestA = a;
                    bestB = near;
                }
                if (slope <= 0.7 && draw.next() < JOINED) {
                    passage(c, draw, a, near);
                    made++;
                }
            }
            if (made == 0 && bestA != null) passage(c, draw, bestA, bestB);
        }

        private static void passage(Cluster c, Draw draw, Pocket a, Pocket b) {
            double r = draw.between(PASSAGE_LOW, PASSAGE_HIGH);
            c.tubes.add(new Shape(a.x, a.floor() + r, a.z, b.x, b.floor() + r, b.z, r));
        }

        private void crystal(Cluster c, Draw draw, double x, double y, double z) {
            double angle = CollapseChambers.strike(strike, x, z);
            angle += draw.between(-0.2, 0.2);
            Room m =
                    new Room(
                            x,
                            y,
                            z,
                            StrictMath.cos(angle),
                            StrictMath.sin(angle),
                            draw.between(14, 26),
                            draw.between(8, 14),
                            draw.between(10, 18));
            c.room = m;
            int beams = 10 + (int) (draw.next() * 11);
            for (int i = 0; i < beams; i++) {
                // From a point of the floor or a wall; every fourth one runs right across.
                boolean across = i % 4 == 0;
                double turn = draw.between(0, 2 * StrictMath.PI);
                double dip = draw.between(-1.45, across ? -0.5 : 0.25);
                double flat = StrictMath.cos(dip);
                double u = m.a * flat * StrictMath.cos(turn), v = m.b * StrictMath.sin(dip);
                double w = m.c * flat * StrictMath.sin(turn);
                double eu, ev, ew;
                if (across) {
                    eu = -u + draw.between(-0.3, 0.3) * m.a;
                    ev = -v;
                    ew = -w + draw.between(-0.3, 0.3) * m.c;
                } else {
                    double du = draw.between(-0.5, 0.5) * m.a - u;
                    double dv = draw.between(-0.2, 0.8) * m.b - v;
                    double dw = draw.between(-0.5, 0.5) * m.c - w;
                    double scale = draw.between(8, 24) / Math.sqrt(du * du + dv * dv + dw * dw);
                    eu = u + du * scale;
                    ev = v + dv * scale;
                    ew = w + dw * scale;
                }
                c.beams.add(
                        new Shape(
                                x + u * m.cos - w * m.sin,
                                y + v,
                                z + u * m.sin + w * m.cos,
                                x + eu * m.cos - ew * m.sin,
                                y + ev,
                                z + eu * m.sin + ew * m.cos,
                                draw.between(1, 2.5)));
            }
        }

        /** A point of the unit ball, every part of it as likely. */
        private static double[] inBall(Draw draw) {
            while (true) {
                double a = draw.between(-1, 1), b = draw.between(-1, 1), c = draw.between(-1, 1);
                if (a * a + b * b + c * c <= 1) return new double[] {a, b, c};
            }
        }

        private static double[] direction(Draw draw) {
            double[] n = inBall(draw);
            double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            if (length < 0.1) return direction(draw);
            return new double[] {n[0] / length, n[1] / length, n[2] / length};
        }

        /** Many small openings and few large ones. */
        private static double radius(Draw draw, double small, double large) {
            return Math.min(large, small * StrictMath.pow(1 - draw.next(), -0.45));
        }

        private static boolean crowds(List<Pocket> pockets, Pocket p, double most) {
            for (Pocket o : pockets) {
                double dx = o.x - p.x, dy = o.y - p.y, dz = o.z - p.z;
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double nx = dx / d, ny = dy / d, nz = dz / d;
                double overlap = p.toward(nx, ny, nz) + o.toward(-nx, -ny, -nz) - d;
                if (overlap > most * Math.min(o.r, p.r) + 0.01) return true;
            }
            return false;
        }
    }

    private static final int[][] SIDES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}
    };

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
