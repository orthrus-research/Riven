package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Branching melt channels of the Upper Infernal Deep: melt dissolves its way through rock, gathers
 * into fewer and wider paths, and drains. A lattice of plan cells decides where a network lies; a
 * plan is a tree grown upstream from one low outlet, so a box only measures the few pieces whose
 * bounds reach it.
 *
 * <p>Each segment of the tree is a curve that leaves its parent along the parent's heading and
 * swings to one side and back, cut into tapered capsules: wider the more branch tips drain through
 * it, swelling and narrowing along its length, lower than it is wide and flat-floored. A branch
 * that would run beside another of its own network is dropped. A channel climbs away from the
 * outlet, sometimes by a lava fall, and in some networks the trunk drops down one great shaft with
 * a ledge around part of its lip. Most outlets end in a lava reservoir with a shore and rubble
 * islands; some trunk ends carry a crust over the lava; some joints have lost their roof. Below the
 * layer's melt table every opening holds lava.
 */
final class MeltChannels implements CaveType {
    /** Plan lattice: blocks across a cell, and down one layer. */
    private static final int CELL = 256, LAYER = 144;

    private static final int WORLD_FLOOR = -1664;

    /** The two layers of the Upper Infernal Deep, counted from the world floor. */
    private static final int FIRST_LAYER = 2, LAST_LAYER = 3;

    /** Solid rock kept above the lower and below the upper edge of a layer. */
    private static final int MARGIN = 6;

    /** Chance of a network in a plan cell of middling openness. */
    private static final double PRESENCE = 1.0;

    /** That chance times this by the kind of province: foam, lakes, conduits. */
    private static final double[] NETWORKS = {0.55, 1.1, 1.8};

    private static final int GENERATIONS = 7, SEGMENTS = 48;

    /**
     * Furthest a node lies from its outlet. A box looks at the 3 x 3 cells around it, so a plan it
     * skips has its outlet over 312 blocks off. A plan reaches at most this far, plus the swing (8),
     * the bend of a curve between its nodes (8), the widest swollen radius (16.1, or 20.1 in a
     * widened tube) or roof fall (18.2), and CUT (4): 271 blocks at most. A reservoir and its
     * pond reach MOST_REACH and CUT, 308.
     */
    private static final double REACH = 230, MOST_REACH = 304;

    /** Radius: FLOW times the root of the tips that drain through, within these. */
    private static final double LOW_RADIUS = 3, HIGH_RADIUS = 14, FLOW = 3;

    /** Share by which the radius swells and narrows, and the blocks from swell to swell. */
    private static final double SWELL = 0.15, SWELL_LENGTH = 40;

    /** Sideways swing of a segment's middle. */
    private static final double SWING_LOW = 4, SWING_HIGH = 8;

    /** Capsules to a segment, and points along it at which braids are looked for. */
    private static final int PARTS = 4, PROBES = 8;

    /** Rock left between two channels of a network that do not join nearby. */
    private static final double GAP = 6;

    /** Height of a capsule against its width, and the depth of its flat floor, both in radii. */
    private static final double SQUASH = 0.8, FLOOR = 0.5;

    /** Blocks over which segments join, and the amplitude and wavelength of the walls' wobble, floors included. */
    private static final double JOIN = 3, WOBBLE = 1, GRAIN = 6;

    /** A capsule this far off a cell cannot change it: beyond the wobble and the joining. */
    private static final double CUT = 4;

    /** The most a lake's broken wall moves. */
    private static final double ROUGH = 2;

    /**
     * A tube is its channel's radius times a girth drawn per network, WIDEN blocks more at
     * most; its floor stays where the channel's own radius puts it, so the nodes still lie on it.
     */
    private static final double GIRTH_LOW = 1.4, GIRTH_HIGH = 1.7, CONDUIT_GIRTH = 0.3, WIDEN = 4;

    /**
     * The most a tube's wall moves, by whole blocks of about this width and height. With the
     * wobble (1) and the joining (0.75) that is 3.85, within CUT.
     */
    private static final double TUBE_ROUGH = 2.1, TUBE_WIDE = 4.5, TUBE_TALL = 4;

    /**
     * How a tube's widening changes from one capsule to the next, as a share of the girth's
     * own: below 0 it is narrower than its channel. The widest is still WIDEN blocks more.
     */
    private static final double PINCH = -0.6, BULGE = 1.8;

    /** How much of its width a network's outermost segment keeps at its tip. */
    private static final double TIP = 0.45;

    /**
     * Blind side tubes to a segment of a network, by the kind of province (foam, lakes,
     * conduits), a fraction being the chance of one more; and their lengths. A side tube ends within
     * REACH of the outlet and is no wider than a widened channel, so it adds no reach.
     */
    private static final double[] SIDES = {0.7, 0.2, 1.2};

    private static final double SIDE_SHORT = 22, SIDE_LONG = 60;

    /** A side tube's width against its channel's, and the radius it narrows to. */
    private static final double SIDE_NARROW = 0.7, SIDE_WIDE = 1.1, END_LOW = 1.4, END_HIGH = 2.8;

    /** Straight parts to a side tube, and the rock left between it and any other tube. */
    private static final int SIDE_PARTS = 4;

    private static final double SIDE_GAP = 7;

    /** Shelves to a segment, and how far a tube's shelf stands out from its wall. */
    private static final double SHELVES = 0.32, SHELF = 3;

    /** How far below its foot a network's rubble heap still fills. */
    private static final double HEAP_DEPTH = 6;

    /** The shapes of a pond. */
    private static final int LONG = 0, LOBED = 1, DRAINED = 2, UNEVEN = 3;

    /** How softly a pond's bays run into each other, in half-axes. */
    private static final double BLEND = 0.35;

    /** The most bays a pond has. */
    private static final int BAYS = 4;

    /** How a pond has crusted over: loose plates, a shelf round the rim, one side frozen. */
    private static final int PLATES = 0, RIM = 1, SHEET = 2;

    @Override
    public Carver open(CavePlans plans) {
        return new Channels(plans, false);
    }

    /**
     * A capsule from a to b, its radius running from ra to rb; a fall is upright and keeps the floor
     * of its foot. Along is how far along its tube it starts, in blocks. Capsules of one segment are one channel, so only segments join smoothly.
     */
    private record Piece(
            double ax,
            double ay,
            double az,
            double bx,
            double by,
            double bz,
            double ra,
            double rb,
            double fa,
            double fb,
            double along,
            int segment,
            boolean fall,
            boolean ledge,
            double x0,
            double x1,
            double y0,
            double y1,
            double z0,
            double z1) {

        static Piece of(double[] a, double[] b, double ra, double rb, int segment, boolean ledge) {
            return of(a, b, ra, rb, ra, rb, 0, segment, ledge);
        }

        /** A capsule whose flat floor lies where radii of fa to fb would put it. */
        static Piece of(
                double[] a,
                double[] b,
                double ra,
                double rb,
                double fa,
                double fb,
                double along,
                int segment,
                boolean ledge) {
            double side = Math.max(ra, rb) + CUT, high = SQUASH * side;
            return new Piece(
                    a[0],
                    a[1],
                    a[2],
                    b[0],
                    b[1],
                    b[2],
                    ra,
                    rb,
                    fa,
                    fb,
                    along,
                    segment,
                    a[0] == b[0] && a[2] == b[2],
                    ledge,
                    Math.min(a[0], b[0]) - side,
                    Math.max(a[0], b[0]) + side,
                    Math.min(a[1], b[1]) - high,
                    Math.max(a[1], b[1]) + high,
                    Math.min(a[2], b[2]) - side,
                    Math.max(a[2], b[2]) + side);
        }
    }

    /**
     * The lava lake at an outlet: an ellipsoid of half-axes a, b, c around (x, y, z). The shore is
     * the part of its rim facing (shoreX, shoreZ); islands are x, z, radius and height each.
     */
    private record Reservoir(
            double x,
            double y,
            double z,
            double a,
            double b,
            double c,
            double shoreX,
            double shoreZ,
            double[][] islands,
            double reach,
            double tall,
            long hash,
            Pond pond) {
        /**
         * Whether a point lies in the reservoir's box. A pond opens nothing outside it, so
         * the cells never depend on which boxes found the pond near.
         */
        boolean boxed(double px, double py, double pz) {
            return Math.abs(px - x) < reach + CUT
                    && Math.abs(py - y) < tall
                    && Math.abs(pz - z) < reach + CUT;
        }
    }

    /**
     * What sets a pond apart. Its own axes are turned by (cos, sin) from the world's, u along
     * the pond and w across, and bend curves the length into an arc. Bays are u, w, three half-axes
     * and the cosine and sine they are turned by, and warp is how far noise pulls the outline in and
     * out, as a share of it.
     */
    private record Pond(
            int shape,
            double cos,
            double sin,
            double bend,
            double warp,
            double[][] bays,
            int crust,
            double cover,
            double plate,
            double side,
            double turn,
            double low,
            double high,
            double thick,
            double shelf) {
        double u(double dx, double dz) {
            return dx * cos + dz * sin;
        }

        double w(double dx, double dz) {
            return dz * cos - dx * sin;
        }
    }

    /**
     * The great fall of a trunk: a shaft of radius r at (x, z), and the floor height of its lip,
     * where a ledge runs round the side facing (ledgeX, ledgeZ).
     */
    private record Shaft(double x, double z, double r, double lip, double ledgeX, double ledgeZ) {}

    /** A thin floor over the lava of a channel, a disc of radius r. */
    private record Crust(double x, double z, double r) {}

    /**
     * A joint whose roof came down: a dome of radius r raised by rise (in squashed blocks) above the
     * passage's axis at (x, y, z), over a heap of rubble that spreads to 1.3 r.
     */
    private record Collapse(double x, double y, double z, double r, double rise) {
        double spread() {
            return 1.3 * r;
        }

        double bottom() {
            return y - FLOOR * r;
        }

        double top() {
            return y + SQUASH * (rise + r + CUT);
        }
    }

    /**
     * The end of one kept segment of a network: the channel's centre there, its radius, the heading
     * it arrives on and whether it is on the trunk. Its floor lies FLOOR radii below the centre.
     */
    record Node(double x, double y, double z, double radius, double heading, boolean trunk) {
        double floor() {
            return y - FLOOR * radius;
        }
    }

    /**
     * The networks' nodes, for the caves that gather along them. What it answers depends on the seed
     * and the arguments alone. The networks
     * never read those caves back.
     *
     * <p>Provinces have no say here, though they thin or thicken the networks that are carved: a
     * node may belong to a network that a foam province left out, and a conduit province carves
     * networks that have none here.
     */
    static final class Nodes {
        private final Channels channels;

        Nodes(CavePlans shared) {
            channels = new Channels(shared, true);
        }

        /** The nodes of a layer inside a rectangle of ground, in the order of their cells. */
        List<Node> in(int layer, double x0, double z0, double x1, double z1) {
            List<Node> inside = new ArrayList<>();
            // An outlet lies within CELL / 4 of its cell's middle, and no node beyond REACH of it.
            double low = CELL / 4.0 - REACH, high = CELL * 0.75 + REACH;
            for (int cz = (int) Math.floor((z0 - high) / CELL);
                    cz <= (int) Math.floor((z1 - low) / CELL);
                    cz++)
                for (int cx = (int) Math.floor((x0 - high) / CELL);
                        cx <= (int) Math.floor((x1 - low) / CELL);
                        cx++)
                    for (Node n : channels.plan(cx, layer, cz).nodes)
                        if (n.x() >= x0 && n.x() < x1 && n.z() >= z0 && n.z() < z1) inside.add(n);
            return inside;
        }
    }

    /** One cell's plan; absent plans are kept too, so an empty cell is decided once. */
    static final class Plan {
        int melt, floorLimit, roofLimit;
        Piece[] pieces = new Piece[0];
        Collapse[] falls = new Collapse[0];
        Reservoir reservoir;
        Shaft shaft;
        Crust crust;
        List<Node> nodes = List.of();
    }

    /** One segment of the growing tree. */
    private static final class Segment {
        Segment parent;
        int index, generation, tips;
        long hash;

        /** Start and end, the heading it leaves along and the heading of its chord. */
        double x, y, z, ex, ey, ez, from, heading;

        double length, swing, radius;

        /** Height of its fall and where along it the fall is; 0 high without one. */
        double step, stepAt;

        /** Blocks along the channel from the outlet to the start. */
        double distance;

        boolean kept = true, great;

        /** The point of the curve at t, at the height before the fall or after it. */
        double[] point(double t, boolean above) {
            double t2 = t * t, t3 = t2 * t;
            double h0 = 2 * t3 - 3 * t2 + 1, h1 = t3 - 2 * t2 + t;
            double h2 = 3 * t2 - 2 * t3, h3 = t3 - t2;
            double sine = StrictMath.sin(StrictMath.PI * t), side = swing * sine * sine;
            double px =
                    h0 * x
                            + h1 * length * StrictMath.cos(from)
                            + h2 * ex
                            + h3 * length * StrictMath.cos(heading)
                            - side * StrictMath.sin(heading);
            double pz =
                    h0 * z
                            + h1 * length * StrictMath.sin(from)
                            + h2 * ez
                            + h3 * length * StrictMath.sin(heading)
                            + side * StrictMath.cos(heading);
            double py = y + t * (ey - step - y) + (above ? step : 0);
            return new double[] {px, py, pz};
        }

        /** Blocks along the channel from the outlet to the point at t. */
        double along(double t, boolean above) {
            return distance + t * length + (above ? step : 0);
        }
    }

    /** A piece near the box being carved, with what all the box's cells ask of it. */
    private static final class Near {
        Piece piece;
        double abx, aby, abz, length;

        /** How far the layer of cells being carved lies above the piece's start. */
        double apy;

        void take(Piece s) {
            piece = s;
            abx = s.bx - s.ax;
            aby = (s.by - s.ay) / SQUASH;
            abz = s.bz - s.az;
            length = abx * abx + aby * aby + abz * abz;
        }
    }

    private static final class Channels implements Carver {
        private final long seed;
        private final SeededNoise openness;
        private final SharedPlans<Plan> plans;
        private static final int MOST_NEAR = SEGMENTS * (PARTS + 2 + 2 * SIDE_PARTS);

        /** The pieces near the box, those of them near its layer, and near its row of cells. */
        private final Near[] near = new Near[MOST_NEAR];

        private final Near[] layer = new Near[MOST_NEAR], row = new Near[MOST_NEAR];

        /**
         * A column's place in the pond and in each of its bays, as squared shares of their
         * half-axes, and how far noise moves the outline there (NaN until asked). A column's
         * numbers hold for the plan and box they were worked out in, counted by drawing.
         */
        private static final int PLACES = 2 * (1 + BAYS);

        private final double[] places = new double[EDGE * EDGE * PLACES];
        private final double[] moved = new double[EDGE * EDGE];
        private final int[] drawn = new int[EDGE * EDGE];
        private int drawing;

        /** What makes networks differ; null where only their nodes are asked for. */
        private final Provinces provinces;

        private final Jagged jagged = new Jagged();

        Channels(CavePlans shared, boolean nodesOnly) {
            long worldSeed = shared.seed;
            plans = nodesOnly ? shared.channelNodes : shared.channels;
            provinces = nodesOnly ? null : new Provinces(worldSeed);
            openness = CollapseChambers.opennessField(worldSeed);
            seed = SeededNoise.mix(worldSeed ^ 0x4d454c5443484e4cL);
        }

        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            int low = Math.max(FIRST_LAYER, Math.floorDiv(y - WORLD_FLOOR, LAYER));
            int high = Math.min(LAST_LAYER, Math.floorDiv(y + EDGE - 1 - WORLD_FLOOR, LAYER));
            for (int layer = low; layer <= high; layer++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++)
                        carve(plan(cx + dx, layer, cz + dz), x, y, z, out);
        }

        private void carve(Plan p, int x, int y, int z, byte[] out) {
            int count = 0;
            for (Piece s : p.pieces)
                if (x + EDGE > s.x0
                        && x < s.x1
                        && y + EDGE > s.y0
                        && y < s.y1
                        && z + EDGE > s.z0
                        && z < s.z1) {
                    if (near[count] == null) near[count] = new Near();
                    near[count++].take(s);
                }
            boolean other = false;
            for (Collapse c : p.falls) {
                double side = c.r + CUT;
                other |=
                        x + EDGE > c.x - side
                                && x < c.x + side
                                && y + EDGE > c.bottom()
                                && y < c.top()
                                && z + EDGE > c.z - side
                                && z < c.z + side;
            }
            Reservoir lake = p.reservoir;
            if (lake != null)
                other |=
                        x + EDGE > lake.x - lake.reach - CUT
                                && x < lake.x + lake.reach + CUT
                                && y + EDGE > lake.y - lake.tall
                                && y < lake.y + lake.tall
                                && z + EDGE > lake.z - lake.reach - CUT
                                && z < lake.z + lake.reach + CUT;
            if (count == 0 && !other) return;
            int from = Math.max(y, p.floorLimit), to = Math.min(y + EDGE, p.roofLimit);
            drawing++;
            for (int at = from; at < to; at++) {
                double py = at + 0.5;
                int high = 0;
                for (int i = 0; i < count; i++) {
                    Near n = near[i];
                    if (py < n.piece.y0 || py > n.piece.y1) continue;
                    n.apy = (py - n.piece.ay) / SQUASH;
                    layer[high++] = n;
                }
                for (int lz = 0; lz < EDGE; lz++) {
                    double pz = z + lz + 0.5;
                    int wide = 0;
                    for (int i = 0; i < high; i++) {
                        Near n = layer[i];
                        if (pz >= n.piece.z0 && pz <= n.piece.z1) row[wide++] = n;
                    }
                    for (int lx = 0; lx < EDGE; lx++)
                        cell(
                                p,
                                wide,
                                lz * EDGE + lx,
                                x + lx + 0.5,
                                py,
                                pz,
                                out,
                                CaveType.index(lx, at - y, lz));
                }
            }
        }

        /**
         * Below 1 inside the pond, at a height in a column of the box. Only the height changes down
         * a column, so the rest is worked out once.
         */
        private double norm(Reservoir lake, int column, double px, double py, double pz) {
            Pond pond = lake.pond;
            int at = column * PLACES;
            if (drawn[column] != drawing) {
                drawn[column] = drawing;
                moved[column] = Double.NaN;
                double dx = px - lake.x, dz = pz - lake.z;
                double u = pond.u(dx, dz), w = pond.w(dx, dz) - pond.bend * u * u / lake.a;
                double p = u / lake.a, q = w / lake.c;
                places[at] = p * p;
                places[at + 1] = q * q;
                int next = at + 2;
                for (double[] bay : pond.bays) {
                    double du = u - bay[0], dw = w - bay[1];
                    p = (du * bay[5] + dw * bay[6]) / bay[2];
                    q = (dw * bay[5] - du * bay[6]) / bay[4];
                    places[next++] = p * p;
                    places[next++] = q * q;
                }
            }
            double up = py - lake.y, v = up / lake.b;
            double norm = StrictMath.sqrt(places[at] + v * v + places[at + 1]);
            for (double[] bay : pond.bays) {
                at += 2;
                v = up / bay[3];
                double other = StrictMath.sqrt(places[at] + v * v + places[at + 1]);
                // Bays run into each other without a sharp neck.
                double h = Math.max(0, BLEND - Math.abs(norm - other)) / BLEND;
                norm = Math.min(norm, other) - h * h * BLEND / 4;
            }
            // Far off, the noise cannot bring a point back inside.
            if (norm > 1.8) return norm;
            double move = moved[column];
            if (move != move) {
                double coarse = noise3(lake.hash + 3, px / 17, 0, pz / 17);
                double fine = noise3(lake.hash + 8, px / 6, 0, pz / 6);
                moved[column] = move = pond.warp * (0.7 * coarse + 0.3 * fine);
            }
            return norm + move;
        }

        /**
         * Decides one cell from the count pieces of its row and the other shapes near it; (x, y, z)
         * is its centre.
         */
        private void cell(
                Plan p,
                int count,
                int column,
                double x,
                double y,
                double z,
                byte[] out,
                int index) {
            double sdf = Double.POSITIVE_INFINITY, channel = Double.POSITIVE_INFINITY;
            double closest = Double.POSITIVE_INFINITY, floor = 0, radius = 0;
            Piece owner = null;
            int segment = -1;
            for (int i = 0; i < count; i++) {
                Near n = row[i];
                Piece s = n.piece;
                if (x < s.x0 || x > s.x1) continue;
                double abx = n.abx, aby = n.aby, abz = n.abz, length = n.length;
                double apx = x - s.ax, apy = n.apy, apz = z - s.az;
                double t = length == 0 ? 0 : (apx * abx + apy * aby + apz * abz) / length;
                t = Math.max(0, Math.min(1, t));
                double qx = apx - t * abx, qy = apy - t * aby, qz = apz - t * abz;
                double r = s.ra + t * (s.rb - s.ra);
                double d = StrictMath.sqrt(qx * qx + qy * qy + qz * qz) - r;
                // A tube's walls broke along joints; its floor stays level. A block runs
                // straight out from the tube's side, so none hangs free.
                if (d < TUBE_ROUGH && d > -TUBE_ROUGH) {
                    boolean left = abx * qz > abz * qx;
                    double along = s.along + t * StrictMath.sqrt(abx * abx + abz * abz);
                    jagged.block(
                            seed + 2 * s.segment + (left ? 1 : 0), along, y, TUBE_WIDE, TUBE_TALL);
                    d -= TUBE_ROUGH * Jagged.moved(jagged.hash);
                }
                double sill = s.fa + t * (s.fb - s.fa);
                double base = (s.fall ? s.ay : s.ay + t * (s.by - s.ay)) - FLOOR * sill;
                d = Math.max(d, base - y);
                if (d >= CUT) continue;
                if (d < closest) {
                    closest = d;
                    owner = s;
                    floor = base;
                    radius = r;
                }
                // Pieces of a segment lie together: take the nearest, then join the segments.
                if (s.segment != segment) {
                    sdf = join(sdf, channel);
                    channel = d;
                    segment = s.segment;
                } else channel = Math.min(channel, d);
            }
            sdf = join(sdf, channel);
            Collapse collapse = null;
            for (Collapse c : p.falls) {
                double r = StrictMath.hypot(x - c.x, z - c.z);
                if (r >= c.spread() || y >= c.top()) continue;
                if (y < c.bottom()) {
                    // A wider tube dips under the heap's foot; the heap goes down with it.
                    if (y >= c.bottom() - HEAP_DEPTH) collapse = c;
                    continue;
                }
                double up = (y - c.y) / SQUASH;
                sdf = Math.min(sdf, StrictMath.hypot(r, Math.max(0, up - c.rise)) - c.r);
                collapse = c;
            }
            Reservoir lake = p.reservoir;
            double inLake = Double.POSITIVE_INFINITY;
            if (lake != null && lake.boxed(x, y, z)) {
                inLake = norm(lake, column, x, y, z);
                double wall = (inLake - 1) * Math.min(lake.b, Math.min(lake.a, lake.c));
                Pond pond = lake.pond;
                if (Math.abs(wall) < ROUGH + 4) {
                    // Walls the sinking lava undercut, with the ledges it left at two older levels.
                    double a = 0.8 * (x - lake.x) + 0.6 * (z - lake.z);
                    double b = 0.8 * (z - lake.z) - 0.6 * (x - lake.x);
                    wall -= ROUGH * jagged.body(lake.hash, a, y, b, 6, 5);
                    double above = y - p.melt;
                    boolean low = above > pond.low && above < pond.low + pond.thick;
                    boolean high = above > pond.high && above < pond.high + pond.thick;
                    // A ledge runs part of the way round, the two on different sides.
                    if ((low || high)
                            && noise3(lake.hash + (low ? 4 : 5), x / 22, 0, z / 22) > -0.25)
                        wall += pond.shelf;
                }
                sdf = Math.min(sdf, wall);
            }
            // A tube's shelf is its wall moved in, so it cannot break off and float.
            if (owner != null
                    && owner.ledge
                    && (lake == null || norm(lake, column, x, y, z) >= 1)
                    && (Math.floor(y) == Math.floor(floor + 0.3 * radius)
                            || Math.floor(y) == Math.floor(floor + 0.3 * radius) - 1)) sdf += SHELF;
            if (sdf >= WOBBLE) return;
            if (sdf > -WOBBLE && sdf + WOBBLE * noise3(seed, x / GRAIN, y / GRAIN, z / GRAIN) >= 0)
                return;

            if (lake != null && y < p.melt + 3 && standing(p, lake, column, x, y, z, out, index))
                return;

            // The way round the lip of a great fall.
            Shaft shaft = p.shaft;
            if (shaft != null && y < shaft.lip && y > shaft.lip - 2) {
                double dx = x - shaft.x, dz = z - shaft.z, r = StrictMath.hypot(dx, dz);
                if (r > shaft.r - 3.5
                        && r < shaft.r + 2
                        && dx * shaft.ledgeX + dz * shaft.ledgeZ > -0.2 * r) return;
            }

            if (collapse != null) {
                double r = StrictMath.hypot(x - collapse.x, z - collapse.z);
                double heap = FLOOR * collapse.r * (1 - r / collapse.spread());
                heap += noise3(seed + 1, x / 4, 0, z / 4);
                if (y < collapse.bottom() + heap) {
                    if (out[index] == ROCK) out[index] = RUBBLE;
                    return;
                }
            }
            int at = (int) Math.floor(y);
            Crust crust = p.crust;
            if (crust != null
                    && (at == p.melt + 1 || at == p.melt + 2)
                    && StrictMath.hypot(x - crust.x, z - crust.z) < crust.r) out[index] = UNSTABLE;
            else out[index] = at < p.melt ? LAVA : AIR;
        }

        /**
         * Whether rock stands in a pond at an open cell below its crust: the shore, an
         * island, a dried bed or a crust. All are decided by the column, so each reaches down to the
         * pond's floor and none floats.
         */
        private boolean standing(
                Plan p,
                Reservoir lake,
                int column,
                double x,
                double y,
                double z,
                byte[] out,
                int index) {
            Pond pond = lake.pond;
            // How far out the column lies on the pond's surface.
            double edge = norm(lake, column, x, lake.y, z);
            if (edge >= 1.15) return false;
            double dx = x - lake.x, dz = z - lake.z, r = StrictMath.hypot(dx, dz);
            double facing = (dx * lake.shoreX + dz * lake.shoreZ) / r;
            if (y < p.melt + 1 && edge > 0.66 && facing > 0.2) return true;
            for (double[] island : lake.islands) {
                double share = StrictMath.hypot(x - island[0], z - island[1]) / island[2];
                if (share < 1 && y < p.melt + 1 + island[3] * (1 - share)) {
                    if (out[index] == ROCK) out[index] = RUBBLE;
                    return true;
                }
            }
            if (edge >= 1) return false;
            // How far the column lies past a line drawn across the pond, in pond widths, ragged.
            double across =
                    (pond.u(dx, dz) * StrictMath.cos(pond.turn)
                                    + pond.w(dx, dz) * StrictMath.sin(pond.turn))
                            / StrictMath.sqrt(lake.a * lake.c);
            across += 0.22 * noise3(lake.hash + 6, x / 7, 0, z / 7) - pond.side;
            if (pond.shape == DRAINED && across > 0) return y < p.melt + (across > 0.45 ? 2 : 1);
            if (pond.crust == RIM) {
                double in = 1 - edge - 0.3 * pond.cover * noise3(lake.hash + 7, x / 9, 0, z / 9);
                return in < 0.6 * pond.cover && y < p.melt + (in < 0.25 * pond.cover ? 2 : 1);
            }
            if (pond.crust == SHEET && across < -0.1) {
                // One frozen sheet with a few holes, its plates tipped a block here and there.
                jagged.block(lake.hash + 9, x + 0.3 * z, z - 0.3 * x, pond.plate, pond.plate - 1);
                double raft = SeededNoise.unit(SeededNoise.mix(jagged.hash + 5));
                return raft < 0.4 + 0.6 * pond.cover && y < p.melt + (raft < 0.2 ? 2 : 1);
            }
            // Plates lie together in rafts with open leads between; few stand a block higher.
            double a = x + 0.3 * z, c = z - 0.3 * x;
            jagged.block(lake.hash + 9, a, c, pond.plate, pond.plate - 1);
            double loose = SeededNoise.unit(SeededNoise.mix(jagged.hash + 5));
            double raft = noise3(lake.hash + 12, (a + jagged.u) / 30, 0, jagged.v / 30);
            double share = pond.crust == SHEET ? 0.12 : pond.cover;
            return 0.5 + 0.6 * raft + 0.3 * (loose - 0.5) < share
                    && y < p.melt + (loose > 0.8 ? 2 : 1);
        }

        private static double join(double a, double b) {
            if (b == Double.POSITIVE_INFINITY) return a;
            double h = Math.max(0, JOIN - Math.abs(a - b)) / JOIN;
            return Math.min(a, b) - h * h * JOIN / 4;
        }

        private Plan plan(int cx, int layer, int cz) {
            Plan p = plans.get(layer, cx, cz);
            if (p != null) return p;
            long h = SeededNoise.mix(SeededNoise.cell(seed, cx, cz) + layer);
            return plans.keep(layer, cx, cz, build(cx, layer, cz, h));
        }

        private Plan build(int cx, int layer, int cz, long h) {
            Plan p = new Plan();
            int floor = WORLD_FLOOR + layer * LAYER;
            p.floorLimit = floor + MARGIN;
            p.roofLimit = floor + LAYER - MARGIN;
            p.melt = floor + CollapseChambers.meltAbove(layer);
            double x = (cx + 0.5) * CELL + 128 * SeededNoise.unit(SeededNoise.mix(h + 1)) - 64;
            double z = (cz + 0.5) * CELL + 128 * SeededNoise.unit(SeededNoise.mix(h + 2)) - 64;
            double open = CollapseChambers.openness(openness, x, z);
            int kind = provinces == null ? -1 : provinces.at(layer, x, z);
            if (kind >= 0) open *= NETWORKS[kind];
            if (SeededNoise.unit(SeededNoise.mix(h + 3)) >= PRESENCE * open) return p;
            grow(p, x, p.melt - 2, z, SeededNoise.mix(h + 4), kind);
            return p;
        }

        /** Grows the tree upstream from the outlet, breadth first, then lays its shapes. */
        private void grow(Plan p, double x, double y, double z, long hash, int kind) {
            Segment[] tree = new Segment[SEGMENTS];
            Draw draw = new Draw(hash);
            Segment root = new Segment();
            root.x = x;
            root.y = y;
            root.z = z;
            root.heading = draw.between(-StrictMath.PI, StrictMath.PI);
            root.from = root.heading;
            root.hash = SeededNoise.mix(hash + 1);
            int count = 0;
            if (extend(p, root, x, z)) tree[count++] = root;
            for (int i = 0; i < count && count < SEGMENTS; i++) {
                Segment parent = tree[i];
                if (parent.generation == GENERATIONS - 1) continue;
                Draw node = new Draw(parent.hash);
                double turn = StrictMath.toRadians(node.between(-35, 35));
                int children = node.next() < 0.45 ? 2 : 1;
                for (int k = 0; k < children && count < SEGMENTS; k++) {
                    Segment s = new Segment();
                    s.parent = parent;
                    s.x = parent.ex;
                    s.y = parent.ey;
                    s.z = parent.ez;
                    s.from = parent.heading;
                    s.heading = parent.heading + turn;
                    if (k == 1)
                        s.heading -=
                                Math.copySign(StrictMath.toRadians(node.between(35, 65)), turn);
                    s.generation = parent.generation + 1;
                    s.distance = parent.distance + parent.length + parent.step;
                    s.hash = SeededNoise.mix(parent.hash + 101 + k);
                    if (extend(p, s, x, z)) {
                        s.index = count;
                        tree[count++] = s;
                    }
                }
            }
            if (count == 0) return;

            flow(tree, count);
            if (draw.next() < 0.35) greatFall(p, tree, count, draw);
            prune(tree, count);
            flow(tree, count);
            double phase = draw.between(0, 2 * StrictMath.PI);
            if (provinces == null) p.nodes = nodes(tree, count, phase);
            else lay(p, tree, count, draw, phase, kind);
        }

        /** Counts the branch tips that drain through each kept segment, and widens it by them. */
        private static void flow(Segment[] tree, int count) {
            for (int i = 0; i < count; i++) tree[i].tips = 0;
            for (int i = count - 1; i >= 0; i--) {
                Segment s = tree[i];
                if (!s.kept) continue;
                if (s.tips == 0) s.tips = 1;
                if (s.parent != null) s.parent.tips += s.tips;
                double r = FLOW * StrictMath.sqrt(s.tips);
                s.radius = Math.max(LOW_RADIUS, Math.min(HIGH_RADIUS, r));
            }
        }

        /** The trunk: from the outlet, always the branch with the most tips. */
        private static List<Segment> trunk(Segment[] tree, int count) {
            List<Segment> trunk = new ArrayList<>();
            trunk.add(tree[0]);
            Segment end = tree[0];
            while (end != null) {
                Segment next = null;
                for (int i = end.index + 1; i < count; i++)
                    if (tree[i].parent == end
                            && tree[i].kept
                            && (next == null || tree[i].tips > next.tips)) next = tree[i];
                if (next != null) trunk.add(next);
                end = next;
            }
            return trunk;
        }

        /** Drops one trunk segment down a great step, where the network's height has room for it. */
        private static void greatFall(Plan p, Segment[] tree, int count, Draw draw) {
            List<Segment> trunk = trunk(tree, count);
            double high = draw.between(24, 40);
            int at = Math.min(trunk.size() - 1, 2 + (int) (draw.next() * 2));
            if (at < 1) return;
            Segment s = trunk.get(at);
            double lift = high - s.step;
            boolean[] above = new boolean[count];
            double top = Double.NEGATIVE_INFINITY;
            for (int i = s.index; i < count; i++) {
                above[i] = i == s.index || above[tree[i].parent.index];
                if (above[i]) top = Math.max(top, tree[i].ey + lift);
            }
            if (top + SQUASH * HIGH_RADIUS > p.roofLimit) return;
            for (int i = s.index; i < count; i++) {
                if (!above[i]) continue;
                tree[i].ey += lift;
                if (i == s.index) continue;
                tree[i].y += lift;
                tree[i].distance += lift;
            }
            if (s.stepAt == 0) s.stepAt = 0.5;
            s.step = high;
            s.great = true;
        }

        /**
         * Drops every branch whose channel would run within GAP of another of the network, wall to
         * wall, unless the two join close by.
         */
        private static void prune(Segment[] tree, int count) {
            double[][][] probes = new double[count][PROBES + 1][];
            for (int i = 0; i < count; i++) {
                Segment s = tree[i];
                for (int k = 0; k <= PROBES; k++) {
                    double t = (double) k / PROBES;
                    boolean above = t > s.stepAt;
                    double[] q = s.point(t, above);
                    probes[i][k] = new double[] {q[0], q[1], q[2], s.along(t, above)};
                }
            }
            for (int i = 1; i < count; i++) {
                Segment s = tree[i];
                s.kept = s.parent.kept;
                for (int j = 0; j < i && s.kept; j++) {
                    Segment o = tree[j];
                    if (!o.kept) continue;
                    Segment a = s, b = o;
                    while (a != b)
                        if (a.index > b.index) a = a.parent;
                        else b = b.parent;
                    // Where the two channels part, along from the outlet.
                    double fork = a == o ? -1 : a.distance + a.length + a.step;
                    double room = s.radius + o.radius + GAP;
                    for (double[] u : probes[i])
                        for (double[] v : probes[j]) {
                            double dx = u[0] - v[0], dy = (u[1] - v[1]) / SQUASH, dz = u[2] - v[2];
                            if (dx * dx + dy * dy + dz * dz >= room * room) continue;
                            double path = fork < 0 ? u[3] - v[3] : u[3] + v[3] - 2 * fork;
                            if (path > 3 * room) s.kept = false;
                        }
                }
            }
        }

        /**
         * How far a pond reaches from its root along either axis. A body reaches its offset
         * and half-axes, across by the bend as well, all stretched by the warp and by the blocks its
         * wall moves. The bound stops at MOST_REACH, where the few ponds that could pass it are cut:
         * 304 and CUT is 308, and a root is at least 312 from a cube outside the cells searched.
         */
        private static double farthest(double a, double b, double c, Pond pond) {
            double wide =
                    1 + pond.warp + BLEND / 2 + (ROUGH + WOBBLE) / Math.min(b, Math.min(a, c));
            double along = a, across = c;
            for (double[] bay : pond.bays) {
                double half = Math.max(bay[2], bay[4]);
                along = Math.max(along, Math.abs(bay[0]) + half);
                across = Math.max(across, Math.abs(bay[1]) + half);
            }
            along *= wide;
            across = across * wide + Math.abs(pond.bend) * along * along / a;
            return Math.min(MOST_REACH, StrictMath.hypot(along, across));
        }

        /**
         * Turns the kept segments into capsules, and places the plan's other shapes. The kind of
         * province says how likely and how large the lake is.
         */
        private static void lay(
                Plan p, Segment[] tree, int count, Draw draw, double phase, int kind) {
            Segment root = tree[0];
            double girth = new Draw(SeededNoise.mix(root.hash + 13)).between(GIRTH_LOW, GIRTH_HIGH);
            if (kind == Provinces.CONDUITS) girth += CONDUIT_GIRTH;
            List<Piece> pieces = new ArrayList<>();
            List<Collapse> falls = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Segment s = tree[i];
                if (!s.kept) continue;
                Draw lay = new Draw(SeededNoise.mix(s.hash + 7));
                boolean ledge = lay.next() < SHELVES;
                double[] uneven = new double[PARTS + 1];
                Draw own = new Draw(SeededNoise.mix(s.hash + 23));
                for (int k = 0; k <= PARTS; k++) uneven[k] = own.between(PINCH, BULGE);
                // A segment starts as wide as the one it left ends.
                if (s.parent != null) uneven[0] = ending(s.parent);
                uneven[PARTS] = ending(s);
                if (s.tips == 1) uneven[PARTS] = Double.NEGATIVE_INFINITY;
                double along = 0;
                double[] last = s.point(0, false);
                double width = swollen(s, s.along(0, false), phase);
                boolean above = s.step == 0;
                for (int k = 1; k <= PARTS; k++) {
                    double t = (double) k / PARTS;
                    if (!above && t > s.stepAt) {
                        double[] foot = s.point(s.stepAt, false), head = s.point(s.stepAt, true);
                        double at = swollen(s, s.along(s.stepAt, false), phase);
                        double shaft = s.great ? s.radius : at;
                        pieces.add(tube(last, foot, width, at, girth, i, ledge, uneven, k, along));
                        pieces.add(Piece.of(foot, head, shaft, shaft, i, false));
                        if (s.great) {
                            double open =
                                    s.heading + (lay.next() < 0.5 ? 1 : -1) * StrictMath.PI / 2;
                            p.shaft =
                                    new Shaft(
                                            foot[0],
                                            foot[2],
                                            shaft,
                                            Math.floor(head[1] - FLOOR * shaft) + 0.999,
                                            StrictMath.cos(open),
                                            StrictMath.sin(open));
                        }
                        along += StrictMath.hypot(foot[0] - last[0], foot[2] - last[2]);
                        last = head;
                        width = at;
                        above = true;
                    }
                    double[] next = s.point(t, above);
                    double r = swollen(s, s.along(t, above), phase);
                    pieces.add(tube(last, next, width, r, girth, i, ledge, uneven, k, along));
                    along += StrictMath.hypot(next[0] - last[0], next[2] - last[2]);
                    last = next;
                    width = r;
                }
                if (lay.next() < 0.1) {
                    double rise = lay.between(4, 9);
                    rise = Math.min(rise, p.roofLimit - s.ey - SQUASH * s.radius);
                    if (rise > 0)
                        falls.add(new Collapse(s.ex, s.ey, s.ez, s.radius, rise / SQUASH));
                }
            }
            // The side tubes last, so each can keep clear of every other tube.
            double sides = SIDES[kind];
            for (int i = 0; i < count; i++)
                for (int k = 0; k < sides && tree[i].kept; k++)
                    side(p, tree[i], root, girth, phase, count * (k + 1) + i, k, sides - k, pieces);
            p.pieces = pieces.toArray(Piece[]::new);
            p.falls = falls.toArray(Collapse[]::new);

            double reach = 0;
            double chance = kind == Provinces.LAKES ? 0.8 : 0.2;
            if (draw.next() < chance) {
                // Drawn but not used, so every later number keeps its place.
                for (int unused = 0; unused < 3; unused++) draw.next();
                Draw own = new Draw(SeededNoise.mix(root.hash + 11));
                double u = own.next(),
                        size = kind == Provinces.LAKES ? 30 + 22 * u * u : 12 + 10 * u;
                double b = Math.min(0.55 * size, 24);
                Pond pond = pond(own, size, b);
                // Long ponds trade width for length, so the area stays about the same.
                double stretch = pond.shape == LONG ? own.between(1.9, 3.2) : 1;
                if (pond.shape >= DRAINED) stretch = own.between(1, 1.7);
                double whole = pond.shape == LOBED ? 0.7 : 1;
                double a = size * whole * StrictMath.sqrt(stretch);
                double c = size * whole / StrictMath.sqrt(stretch);
                double[][] islands = new double[1 + (int) (draw.next() * 3)][];
                for (int i = 0; i < islands.length; i++) {
                    double angle = draw.between(-StrictMath.PI, StrictMath.PI);
                    double out = draw.between(0.15, 0.5);
                    double along = out * a * StrictMath.cos(angle);
                    double across = out * c * StrictMath.sin(angle);
                    across += pond.bend * along * along / a;
                    double ix = root.x + along * pond.cos - across * pond.sin;
                    double iz = root.z + along * pond.sin + across * pond.cos;
                    islands[i] = new double[] {ix, iz, draw.between(4, 8), draw.between(1, 4)};
                }
                // The shore lies on the side the trunk comes in from.
                p.reservoir =
                        new Reservoir(
                                root.x,
                                p.melt + 2,
                                root.z,
                                a,
                                b,
                                c,
                                StrictMath.cos(root.heading),
                                StrictMath.sin(root.heading),
                                islands,
                                farthest(a, b, c, pond),
                                b * (1 + pond.warp + BLEND / 2) + CUT,
                                root.hash,
                                pond);
                reach = Math.max(a, c);
            }
            if (draw.next() < 0.25) p.crust = crust(p, trunk(tree, count), reach + 10);
        }

        /** The ends of the kept segments. */
        private static List<Node> nodes(Segment[] tree, int count, double phase) {
            List<Segment> trunk = trunk(tree, count);
            List<Node> nodes = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Segment s = tree[i];
                if (!s.kept) continue;
                double radius = swollen(s, s.along(1, true), phase);
                nodes.add(new Node(s.ex, s.ey, s.ez, radius, s.heading, trunk.contains(s)));
            }
            return nodes;
        }

        /** The width a segment ends with, which the ones it feeds start with. */
        private static double ending(Segment s) {
            return new Draw(SeededNoise.mix(s.hash + 29)).between(PINCH, BULGE);
        }

        /**
         * A capsule of a channel, the k-th of its segment, widened by the girth of its network and
         * unevenly from end to end.
         */
        private static Piece tube(
                double[] a,
                double[] b,
                double ra,
                double rb,
                double girth,
                int segment,
                boolean ledge,
                double[] uneven,
                int k,
                double along) {
            double wa = widened(ra, girth, uneven[k - 1]), wb = widened(rb, girth, uneven[k]);
            return Piece.of(a, b, wa, wb, ra, rb, along, segment, ledge);
        }

        private static double widened(double r, double girth, double share) {
            if (share == Double.NEGATIVE_INFINITY) return TIP * r;
            return Math.max(0.7 * r, r + Math.min(share * (girth - 1) * r, WIDEN));
        }

        /**
         * A blind side tube off the middle of a segment: narrower, curving, its floor starting on
         * the channel's and climbing a little. It is no part of the tree and has no node.
         */
        private static void side(
                Plan p,
                Segment s,
                Segment root,
                double girth,
                double phase,
                int segment,
                int which,
                double chance,
                List<Piece> pieces) {
            Draw draw = new Draw(SeededNoise.mix(s.hash + 17 + 2 * which));
            if (draw.next() >= chance) return;
            double t = draw.between(0.25, 0.75);
            boolean above = s.step == 0 || t > s.stepAt;
            // None off a flooded passage: at an outlet the lava would draw a star round the pond.
            if (s.point(t, above)[1] < p.melt + 1) return;
            double[] from = s.point(t, above), ahead = s.point(t + 0.02, above);
            double own = swollen(s, s.along(t, above), phase);
            double wide = own * girth * draw.between(SIDE_NARROW, SIDE_WIDE);
            double first = Math.max(3, Math.min(own + WIDEN, wide));
            double last = draw.between(END_LOW, END_HIGH);
            double heading = StrictMath.atan2(ahead[2] - from[2], ahead[0] - from[0]);
            heading += (draw.next() < 0.5 ? 1 : -1) * StrictMath.toRadians(draw.between(40, 105));
            double length = draw.between(SIDE_SHORT, SIDE_LONG);
            double floor = from[1] - FLOOR * own, ra = first, along = 0;
            double[] a = {from[0], floor + FLOOR * first, from[2]};
            for (int k = 1; k <= SIDE_PARTS; k++) {
                // It narrows by fits and starts, and turns at each part as joints led it.
                double r = first + (last - first) * k / SIDE_PARTS;
                if (k < SIDE_PARTS) r = Math.min(first, r * draw.between(0.7, 1.45));
                double part = length / SIDE_PARTS * draw.between(0.6, 1.4);
                floor += part * draw.between(0, 0.16);
                double[] b = {
                    a[0] + part * StrictMath.cos(heading),
                    floor + FLOOR * r,
                    a[2] + part * StrictMath.sin(heading)
                };
                if (StrictMath.hypot(b[0] - root.x, b[2] - root.z) > REACH
                        || b[1] + SQUASH * (r + TUBE_ROUGH) > p.roofLimit
                        || crowded(b, r, s.index, segment, k == 1, pieces)) return;
                pieces.add(Piece.of(a, b, ra, r, ra, r, along, segment, false));
                along += part;
                a = b;
                ra = r;
                heading += StrictMath.toRadians(draw.between(-50, 50));
            }
        }

        /**
         * Whether a point of a side tube comes too near another tube. Its own parts do not count,
         * nor its channel at the part that leaves it.
         */
        private static boolean crowded(
                double[] q, double r, int channel, int own, boolean leaving, List<Piece> pieces) {
            for (Piece s : pieces) {
                if (s.segment == own || leaving && s.segment == channel) continue;
                double abx = s.bx - s.ax, abz = s.bz - s.az, apx = q[0] - s.ax, apz = q[2] - s.az;
                double length = abx * abx + abz * abz;
                double t = length == 0 ? 0 : (apx * abx + apz * abz) / length;
                t = Math.max(0, Math.min(1, t));
                double room = r + s.ra + t * (s.rb - s.ra) + SIDE_GAP;
                double dx = apx - t * abx, dz = apz - t * abz;
                double dy = (q[1] - s.ay - t * (s.by - s.ay)) / SQUASH;
                if (dx * dx + dy * dy + dz * dz < room * room) return true;
            }
            return false;
        }

        /** Draws a pond's shape and crust, for a pond of this size and half-height. */
        private static Pond pond(Draw draw, double size, double b) {
            int shape = (int) (draw.next() * 4);
            double line = draw.between(0, 2 * StrictMath.PI);
            double bend = shape == LONG ? draw.between(-0.35, 0.35) : draw.between(-0.1, 0.1);
            double warp = shape == UNEVEN ? draw.between(0.4, 0.6) : draw.between(0.25, 0.45);
            int lobes = (int) (draw.next() * 3);
            if (shape == LOBED) lobes += 2;
            else if (shape >= DRAINED) lobes += 1;
            double[][] bays = new double[lobes][];
            double start = draw.between(0, 2 * StrictMath.PI);
            for (int i = 0; i < lobes; i++) {
                double turn = start + 2 * StrictMath.PI * i / lobes + draw.between(-0.8, 0.8);
                double out = size * draw.between(0.55, 0.95), r = size * draw.between(0.25, 0.6);
                double lie = turn + draw.between(-0.7, 0.7);
                if (shape != LOBED) out = size * draw.between(0.5, 0.9);
                bays[i] =
                        new double[] {
                            out * StrictMath.cos(turn),
                            out * StrictMath.sin(turn),
                            r * draw.between(1.1, 1.8),
                            b * draw.between(0.45, 0.9),
                            r * draw.between(0.45, 0.9),
                            StrictMath.cos(lie),
                            StrictMath.sin(lie)
                        };
            }
            int crust = (int) (draw.next() * 3);
            double cover = draw.between(0.08, 0.45);
            double plate = draw.between(9, 16);
            // A drained pond keeps lava on the far side of a line drawn across it.
            double side = draw.between(-0.35, 0.2);
            double turn = draw.between(0, 2 * StrictMath.PI);
            return new Pond(
                    shape,
                    StrictMath.cos(line),
                    StrictMath.sin(line),
                    bend,
                    warp,
                    bays,
                    crust,
                    cover,
                    plate,
                    side,
                    turn,
                    draw.between(4, 5),
                    draw.between(10, 11),
                    draw.between(1, 2),
                    draw.between(2, 3.5));
        }

        private static double swollen(Segment s, double along, double phase) {
            double wave = StrictMath.sin(2 * StrictMath.PI * along / SWELL_LENGTH + phase);
            return s.radius * (1 + SWELL * wave);
        }

        /** A crust over the trunk so far from the outlet, if lava still lies under it there. */
        private static Crust crust(Plan p, List<Segment> trunk, double from) {
            for (Segment s : trunk) {
                if (from > s.distance + s.length) continue;
                double t = Math.max(0, (from - s.distance) / s.length);
                double[] q = s.point(t, t > s.stepAt && s.step > 0);
                if (q[1] - FLOOR * s.radius > p.melt - 1) return null;
                // A wide tube's crust reaches from wall to wall, or it would hang over the lava.
                return new Crust(q[0], q[2], 1.6 * s.radius + 4);
            }
            return null;
        }

        /** Sets the segment's far end; false where it would leave the network's bounds. */
        private boolean extend(Plan p, Segment s, double outletX, double outletZ) {
            Draw draw = new Draw(SeededNoise.mix(s.hash + 11));
            s.length = draw.between(28, 48);
            s.ex = s.x + s.length * StrictMath.cos(s.heading);
            s.ez = s.z + s.length * StrictMath.sin(s.heading);
            Draw fall = new Draw(SeededNoise.mix(s.hash + 9));
            s.step = fall.next() < 0.2 ? fall.between(5, 12) : 0;
            s.stepAt = s.step > 0 ? fall.between(0.25, 0.75) : 0;
            s.ey = s.y + s.length * draw.between(0.05, 0.18) + s.step;
            // Each segment swings to the other side from the one it left, so a channel meanders.
            double side = s.parent == null || s.parent.swing < 0 ? 1 : -1;
            s.swing = side * draw.between(SWING_LOW, SWING_HIGH);
            return StrictMath.hypot(s.ex - outletX, s.ez - outletZ) <= REACH
                    && s.ey + SQUASH * HIGH_RADIUS <= p.roofLimit;
        }
    }

    /** Smooth 3D value noise in [-1, 1], as CaveMap's. */
    private static double noise3(long seed, double x, double y, double z) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        double fx = x - ix, fy = y - iy, fz = z - iz;
        double u = fade(fx), v = fade(fy), w = fade(fz);
        double c000 = corner(seed, ix, iy, iz),
                c100 = corner(seed, ix + 1, iy, iz),
                c010 = corner(seed, ix, iy + 1, iz),
                c110 = corner(seed, ix + 1, iy + 1, iz),
                c001 = corner(seed, ix, iy, iz + 1),
                c101 = corner(seed, ix + 1, iy, iz + 1),
                c011 = corner(seed, ix, iy + 1, iz + 1),
                c111 = corner(seed, ix + 1, iy + 1, iz + 1);
        double x00 = c000 + (c100 - c000) * u,
                x10 = c010 + (c110 - c010) * u,
                x01 = c001 + (c101 - c001) * u,
                x11 = c011 + (c111 - c011) * u;
        double y0 = x00 + (x10 - x00) * v, y1 = x01 + (x11 - x01) * v;
        return y0 + (y1 - y0) * w;
    }

    private static double corner(long seed, int x, int y, int z) {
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
