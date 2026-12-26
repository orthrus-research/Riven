package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * Great shafts: rare wells that stoped upward along a fracture and cross a level boundary. A plan
 * owns its whole height, so it is the one opening that pays no heed to the margin at that border.
 *
 * <p>The radius grows downward and the axis leans and wanders. The wall is cut into beds of uneven
 * thickness, and every bed has its own joint blocks and its own place for the wall: some are cut
 * back, some stand out as ledges, and here and there a few beds fell together and left a scar, so no
 * joint runs on down the shaft. Broken ledges wind down part of it with gaps too long to take
 * unprepared. The
 * foot is a chamber built and carved by {@link CollapseChambers}, holding the cone of the fallen
 * rock. Nothing reaches the lava height of the layer below the boundary.
 */
final class GreatShafts implements CaveType {
    /** Plan lattice, one site a cell and boundary; the centre lies in the middle 80%. */
    static final int CELL = 3072;

    /**
     * A level border shafts cross: how far they rise above it, how far their foot lies below it,
     * and the lowest cell they may open, clear of the lava of the layer underneath.
     */
    private record Boundary(
            int y, double aboveLow, double aboveHigh, double belowLow, double belowHigh, int low) {}

    /** Y-512 stays off until the crust's cave generator accepts a shaft. */
    private static final Boundary[] BOUNDARIES = {
        new Boundary(-1088, 110, 190, 70, 110, -1088 - 144 + 16 + 6),
    };

    /**
     * How far a foot hall's floor may lie below the chamber's base: its columns stand at the base
     * plus 1.2 times a noise in -1 to 1, rounded down.
     */
    private static final int HALL_DIP = 2;

    private static final double PRESENCE = 0.5;

    private static final double NECK_LOW = 7, NECK_HIGH = 15, FLARE = 1.5;

    /** The size of the joint blocks the roof broke off in. */
    private static final int JOINT = 9;

    /** The wall's beds: how thin and thick they are, and how many fall together in a scar. */
    private static final int THIN = 2, THICK = 10, TOGETHER = 3;

    /**
     * How wide and how deep into the wall a bed's joint blocks are, before the bed's own size of
     * 0.6 to 1.4; a scar takes blocks 1.5 times that.
     */
    private static final double WIDE = 9, DEEP = 7;

    /** How far a bed as a whole, and a block of it, stand off the shaft's radius: blocks, share. */
    private static final double STEP = 1, STEPS = 0.08, MOVE = 1.2, MOVES = 0.08;

    /** The chance of a scar at a place, and its depth in radii of the neck. */
    private static final double SCAR = 0.12, SCARRED = 0.4;

    /** The shaft is this much longer along the fracture than the circle of its radius. */
    private static final double STRETCH = 1.18;

    private static final int DIKE = 30;

    /** The most the wall's face stands off its joint block's radius: the two noises' sum. */
    private static final double ROUGH = 1.8;

    /** No ledge reaches further in from the wall than this. */
    private static final double LEDGE_REACH = 9;

    @Override
    public Carver open(CavePlans plans) {
        return new Shafts(plans);
    }

    /** A shaft as another algorithm may see it: where it stands, its heights, how far away. */
    record Nearest(double x, double z, int foot, int top, double distance) {}

    static final class Plan {
        int cx, cz, which;
        boolean present;
        long hash;
        double x, z, cos, sin, neck, leanX, leanZ;
        int boundary, top, foot, chamberTop;
        double length, height, cone;
        int x0, x1, z0, z1, y0;
        CollapseChambers.Plan chamber;
        int ledges, left;
        final int[] ledgeY = new int[24], ledgeDrop = new int[24];
        final double[] ledgeAngle = new double[24], ledgeSector = new double[24];
        final double[] ledgeWidth = new double[24];

        /** Unit direction of each ledge's middle, and the cosine of half its sector. */
        final double[] ledgeX = new double[24], ledgeZ = new double[24];

        final double[] ledgeCos = new double[24];

        /** By bed, from the foot up: its lowest row, its blocks' hash and size, its wall's radius. */
        int[] plane;

        long[] bedHash;
        double[] bedSize, bedRadius, bedMove;

        /** By row, counted up from the foot, its bed. */
        int[] bed;

        /**
         * By row, counted up from the foot: the axis, bounds on the wall's distance from it that
         * hold for every joint block, the outer one with the face's roughness, and the ledges a
         * row may hold, one bit each.
         */
        double[] axisX, axisZ, inner, outer;

        int[] shelves;

        /** The most a cell's distance from the axis changes from one row to the next. */
        double sway;
    }

    /**
     * What a plan does to the 256 columns of a box, whatever the box's height: the joint block its
     * roof broke off with, how far up that was, and the row the cone reaches.
     */
    static final class Columns {
        final double[] jointX = new double[EDGE * EDGE], jointZ = new double[EDGE * EDGE];
        final double[] broke = new double[EDGE * EDGE];
        final int[] floor = new int[EDGE * EDGE];
    }

    /**
     * {@link #noise3} over one box, whose cells share few lattice corners: they are hashed once,
     * and a cell only blends the eight around it. The values are noise3's own.
     */
    private static final class Lattice {
        /** Corners an axis can need: 16 blocks at the shortest wavelength, 5, touch 5. */
        private static final int SIDE = 5;

        private final double[] corner = new double[SIDE * SIDE * SIDE];
        private final int[] cellX = new int[EDGE], cellY = new int[EDGE], cellZ = new int[EDGE];
        private final double[] blendX = new double[EDGE], blendY = new double[EDGE];
        private final double[] blendZ = new double[EDGE];

        void fill(long seed, int x, int y, int z, double across, double down) {
            int ix = axis(x + 0.5, across, cellX, blendX, 1);
            int iy = axis(y, down, cellY, blendY, SIDE * SIDE);
            int iz = axis(z + 0.5, across, cellZ, blendZ, SIDE);
            int nx = cellX[EDGE - 1] + 2, nz = cellZ[EDGE - 1] / SIDE + 2;
            int ny = cellY[EDGE - 1] / (SIDE * SIDE) + 2;
            for (int c = 0; c < ny; c++)
                for (int b = 0; b < nz; b++)
                    for (int a = 0; a < nx; a++)
                        corner[(c * SIDE + b) * SIDE + a] = corner(seed, ix + a, iy + c, iz + b);
        }

        private static int axis(double from, double length, int[] cell, double[] blend, int step) {
            int first = (int) Math.floor(from / length);
            for (int i = 0; i < EDGE; i++) {
                double at = (from + i) / length;
                int whole = (int) Math.floor(at);
                cell[i] = (whole - first) * step;
                blend[i] = fade(at - whole);
            }
            return first;
        }

        double at(int lx, int ly, int lz) {
            int i = cellX[lx] + cellY[ly] + cellZ[lz], up = SIDE * SIDE;
            double u = blendX[lx], v = blendY[ly], w = blendZ[lz];
            double x00 = corner[i] + (corner[i + 1] - corner[i]) * u;
            double x10 = corner[i + up] + (corner[i + up + 1] - corner[i + up]) * u;
            i += SIDE;
            double x01 = corner[i] + (corner[i + 1] - corner[i]) * u;
            double x11 = corner[i + up] + (corner[i + up + 1] - corner[i + up]) * u;
            double y0 = x00 + (x10 - x00) * v, y1 = x01 + (x11 - x01) * v;
            return y0 + (y1 - y0) * w;
        }
    }

    static final class Shafts implements Carver {
        private final long seed;
        private final long ragged, broken, wander;

        /** The foot chambers' carver, with the chambers' own salt so that both share a strike. */
        private final CollapseChambers.Chambers chambers;

        private final SharedPlans<Plan> plans;

        private final SharedPlans<Columns> columns;
        private final Lattice coarse = new Lattice(), fine = new Lattice();
        private final Jagged joints = new Jagged();

        Shafts(CavePlans shared) {
            long worldSeed = shared.seed;
            plans = shared.shafts;
            columns = shared.shaftColumns;
            seed = SeededNoise.mix(worldSeed ^ 0x4752454154534854L);
            ragged = SeededNoise.mix(seed + 1);
            broken = SeededNoise.mix(seed + 2);
            wander = SeededNoise.mix(seed + 3);
            chambers = CollapseChambers.Chambers.feet(shared);
        }

        /** The nearest shaft within one lattice cell's width of (x, z), or null. */
        Nearest nearest(int x, int z) {
            int cx = Math.floorDiv(x, CELL), cz = Math.floorDiv(z, CELL);
            Nearest best = null;
            for (int which = 0; which < BOUNDARIES.length; which++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) {
                        Plan p = plan(which, cx + dx, cz + dz);
                        if (!p.present) continue;
                        double d = StrictMath.hypot(p.x - x, p.z - z);
                        if (d <= CELL && (best == null || d < best.distance))
                            best = new Nearest(p.x, p.z, p.foot, p.top, d);
                    }
            return best;
        }

        /**
         * Whether a block lies within the bounds of a shaft and its foot hall, or within so many
         * blocks above them. As in {@link #carve}, one lattice cell holds the only plan that can.
         */
        boolean near(int x, int y, int z, int above) {
            int cx = Math.floorDiv(x, CELL), cz = Math.floorDiv(z, CELL);
            for (int which = 0; which < BOUNDARIES.length; which++) {
                Boundary b = BOUNDARIES[which];
                // Most blocks lie clear of every shaft of the border, whose plans need not be made.
                if (y < b.low - EDGE || y > b.y + b.aboveHigh + EDGE + above) continue;
                Plan p = plan(which, cx, cz);
                if (p.present
                        && x >= p.x0
                        && x <= p.x1
                        && z >= p.z0
                        && z <= p.z1
                        && y >= p.y0 - 1
                        && y <= p.top + above) return true;
            }
            return false;
        }

        /**
         * Asks one lattice cell only, because no plan reaches a box whose middle lies in another.
         * Along either axis a plan ends at its hall's reach from the foot: 0.45 + 0.55 of a length
         * of 90 at most, a dike's 130 and 10 more, 230. The foot lies 0.12 x 110 blocks of lean and
         * 5 of wander from the plan's centre, and a box's middle 8 from its side: 230 + 18.2 + 8,
         * with one for rounding, is 257.2. The centre keeps 0.1 x 3072 = 307.2 from its cell's
         * sides. The shaft itself stays within 92 blocks of the foot and the hall's reach is never
         * under 101, so the hall's bounds hold both.
         */
        @Override
        public void carve(int x, int y, int z, byte[] out) {
            Arrays.fill(out, ROCK);
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            for (int which = 0; which < BOUNDARIES.length; which++) {
                Plan p = plan(which, cx, cz);
                if (!p.present
                        || x > p.x1
                        || x + EDGE <= p.x0
                        || z > p.z1
                        || z + EDGE <= p.z0
                        || y > p.top
                        || y + EDGE <= p.y0) continue;
                CollapseChambers.Plan c = p.chamber;
                if (y <= c.y1 && y + EDGE > c.y0 && meets(c, x, z)) chambers.carve(c, x, y, z, out);
                shaft(p, x, y, z, out);
            }
        }

        /** The axis at height y: leaning, and wandering a few blocks. */
        double axisX(Plan p, int y) {
            return p.x + p.leanX * (y - p.boundary) + 5 * noise3(wander, y / 80.0, p.cx, p.cz);
        }

        double axisZ(Plan p, int y) {
            return p.z + p.leanZ * (y - p.boundary) + 5 * noise3(wander + 1, y / 80.0, p.cx, p.cz);
        }

        /**
         * Whether a box can hold a cell of the hall: false only for boxes clear of every lobe and
         * dike. The hall's outline wanders 12 blocks at most, a dike bends 7 and widens by 0.45 of
         * its width and 0.4, and no cell lies further than 10.7 from the box's middle.
         */
        private static boolean meets(CollapseChambers.Plan c, int x, int z) {
            double dx = x + EDGE / 2 - c.x, dz = z + EDGE / 2 - c.z;
            double u = dx * c.cos + dz * c.sin, v = dz * c.cos - dx * c.sin;
            for (int i = 0; i < c.lobes; i++)
                if (Math.abs(u - c.lobeU[i]) < c.lobeA[i] + 22.8
                        && Math.abs(v - c.lobeV[i]) < c.lobeB[i] + 22.8) return true;
            for (int i = 0; i < c.dikes; i++) {
                double du = u - c.dikeU[i], dv = v - c.dikeV[i], turn = c.dikeTurn[i];
                double cos = StrictMath.sqrt(1 - turn * turn);
                double along = (i == 0 ? 1 : -1) * (du * cos + dv * turn);
                if (along > -10.7
                        && along < c.dikeLength[i] + 10.7
                        && Math.abs(dv * cos - du * turn) < 1.45 * c.dikeWidth[i] + 18.2)
                    return true;
            }
            return false;
        }

        /**
         * Opens the shaft's cells in one box. Every short cut here rests on a bound: the wall of a
         * row lies between the plan's inner and outer distance, its face stands off by ROUGH at
         * most, and a cell's distance changes by sway a row, so one distance decides whole beds.
         */
        void shaft(Plan p, int x, int y, int z, byte[] out) {
            int from = Math.max(y, p.foot), to = Math.min(y + EDGE, p.top);
            if (from >= to) return;
            double lowX = Double.POSITIVE_INFINITY, highX = Double.NEGATIVE_INFINITY;
            double lowZ = lowX, highZ = highX;
            double widest = 0, narrowest = Double.POSITIVE_INFINITY;
            int shelves = 0;
            for (int row = from - p.foot; row < to - p.foot; row++) {
                lowX = Math.min(lowX, p.axisX[row]);
                highX = Math.max(highX, p.axisX[row]);
                lowZ = Math.min(lowZ, p.axisZ[row]);
                highZ = Math.max(highZ, p.axisZ[row]);
                shelves |= p.shelves[row];
                widest = Math.max(widest, p.outer[row]);
                narrowest = Math.min(narrowest, p.inner[row]);
            }
            // A column lies within 0.7 of a block's sides, 1.4 times as long as WIDE and DEEP at
            // most, from its block's centre, which counts 0.6.
            double reach = STRETCH * widest + 0.6 * 0.7 * 1.4 * (WIDE + DEEP);
            double gapX = Math.max(0, Math.max(x - highX, lowX - x - EDGE));
            double gapZ = Math.max(0, Math.max(z - highZ, lowZ - z - EDGE));
            if (gapX * gapX + gapZ * gapZ > reach * reach) return;

            Columns c = columns(p, x, z);
            double hollow = narrowest - ROUGH - (shelves == 0 ? 0 : LEDGE_REACH);
            boolean noise = false;
            for (int i = 0; i < EDGE * EDGE; i++) {
                int lx = i & EDGE - 1, lz = i >> 4;
                double wx = x + lx + 0.5, wz = z + lz + 0.5;
                // Joint blocks stand upright in the rock, whatever the axis does.
                double u = (wx - p.x) * p.cos + (wz - p.z) * p.sin;
                double v = (wz - p.z) * p.cos - (wx - p.x) * p.sin;
                int start = Math.max(from, c.floor[i]);
                for (int at = start, end; at < to; at = end) {
                    int bed = p.bed[at - p.foot];
                    end = Math.min(to, p.plane[bed + 1]);
                    int middle = at + end >> 1;
                    double slack = p.sway * (end - middle), here = away(p, middle, wx, wz);
                    // The block's centre may lie nearer by this much, or farther.
                    double off = 0.6 * STRETCH * 0.7 * p.bedSize[bed] * (WIDE + DEEP);
                    if (here - slack - off >= widest) continue;
                    double roof = away(p, middle, c.jointX[i], c.jointZ[i]);
                    boolean whole = end <= roof(p, roof + slack, c.broke[i]);
                    if (whole && here + slack + off < hollow) {
                        open(out, i, at - y, end - y);
                        continue;
                    }
                    double size = p.bedSize[bed];
                    joints.block(p.bedHash[bed], u, v, size * WIDE, size * DEEP);
                    double jx = wx + (joints.u - u) * p.cos - (joints.v - v) * p.sin;
                    double jz = wz + (joints.u - u) * p.sin + (joints.v - v) * p.cos;
                    double face = p.bedRadius[bed] + p.bedMove[bed] * Jagged.moved(joints.hash);
                    // Read on the wall, so that nothing is left standing in front of a scar.
                    int row = (p.plane[bed] + p.plane[bed + 1] >> 1) - p.foot;
                    double ex = wx - p.axisX[row], ez = wz - p.axisZ[row];
                    double scale = p.bedRadius[bed] / Math.max(1, StrictMath.hypot(ex, ez));
                    joints.block(
                            p.bedHash[bed / TOGETHER * TOGETHER] + 7,
                            scale * (ex * p.cos + ez * p.sin),
                            scale * (ez * p.cos - ex * p.sin),
                            1.5 * WIDE,
                            1.5 * DEEP);
                    if (SeededNoise.unit(joints.hash) < SCAR) face += SCARRED * p.neck;
                    double dist = 0.4 * here + 0.6 * away(p, middle, jx, jz);
                    if (dist - slack >= face + ROUGH) continue;
                    if (whole && dist + slack < face - ROUGH - LEDGE_REACH) {
                        open(out, i, at - y, end - y);
                        continue;
                    }
                    for (int cy = at; cy < end; cy++) {
                        int cell = cy - y << 8 | i;
                        if (out[cell] != ROCK) continue;
                        dist = 0.4 * away(p, cy, wx, wz) + 0.6 * away(p, cy, jx, jz);
                        if (dist >= face + ROUGH) continue;
                        if (!whole
                                && cy >= roof(p, away(p, cy, c.jointX[i], c.jointZ[i]), c.broke[i]))
                            continue;
                        double dx = wx - p.axisX[cy - p.foot], dz = wz - p.axisZ[cy - p.foot];
                        // Deeper in than any ledge reaches, the roughness cannot matter.
                        int near =
                                dist < face - ROUGH - LEDGE_REACH
                                        ? 0
                                        : facing(p, p.shelves[cy - p.foot], dx, dz);
                        if (near == 0 && dist < face - ROUGH) {
                            out[cell] = AIR;
                            continue;
                        }
                        if (!noise) {
                            coarse.fill(ragged, x, y, z, 17, 23);
                            fine.fill(ragged + 1, x, y, z, 5, 7);
                            noise = true;
                        }
                        // The unevenness of the wall's face, never more than ROUGH either way.
                        double wall =
                                face + coarse.at(lx, cy - y, lz) + 0.8 * fine.at(lx, cy - y, lz);
                        if (dist >= wall) continue;
                        out[cell] =
                                near == 0 ? AIR : ledge(p, near, dx, cy, dz, wx, wz, wall - dist);
                    }
                }
            }
        }

        /** Opens the rock of one column of a box from one row up to another, left out. */
        private static void open(byte[] out, int column, int from, int to) {
            for (int cell = from << 8 | column; cell < to << 8; cell += EDGE * EDGE)
                if (out[cell] == ROCK) out[cell] = AIR;
        }

        /** The distance from the axis at height y, shorter along the fracture. */
        private static double away(Plan p, int y, double x, double z) {
            double dx = x - p.axisX[y - p.foot], dz = z - p.axisZ[y - p.foot];
            double du = (dx * p.cos + dz * p.sin) / STRETCH;
            double dv = (dz * p.cos - dx * p.sin) * STRETCH;
            return StrictMath.sqrt(du * du + dv * dv);
        }

        /** The first solid row of the arch: each joint block broke off at its own height. */
        private static int roof(Plan p, double block, double broke) {
            double rise = block / (1.3 * p.neck);
            return 3 * (int) Math.floor((p.top - 18 * rise * rise - broke) / 3);
        }

        private Columns columns(Plan p, int x, int z) {
            Columns c = columns.get(p.hash, x, z);
            if (c != null) return c;
            c = new Columns();
            double footX = p.axisX[0], footZ = p.axisZ[0];
            for (int i = 0; i < EDGE * EDGE; i++) {
                double wx = x + (i & EDGE - 1) + 0.5, wz = z + (i >> 4) + 0.5;
                double u = (wx - p.x) * p.cos + (wz - p.z) * p.sin;
                double v = (wz - p.z) * p.cos - (wx - p.x) * p.sin;
                chambers.joint(p.hash, u, v, JOINT, JOINT);
                double ju = chambers.jointU, jv = chambers.jointV;
                long joint = chambers.jointHash;
                c.jointX[i] = p.x + ju * p.cos - jv * p.sin;
                c.jointZ[i] = p.z + ju * p.sin + jv * p.cos;
                c.broke[i] = 7 * SeededNoise.unit(SeededNoise.mix(joint + 5));
                // The cone under the shaft stays: the shaft ends on its surface.
                double heap = p.cone - 0.62 * StrictMath.hypot(wx - footX, wz - footZ);
                c.floor[i] = p.foot + (int) Math.floor(Math.max(0, heap));
            }
            return columns.keep(p.hash, x, z, c);
        }

        /** Those of a row's ledges whose sector holds the direction (dx, dz) from the axis. */
        private static int facing(Plan p, int shelves, double dx, double dz) {
            if (shelves == 0) return 0;
            double r = StrictMath.sqrt(dx * dx + dz * dz);
            int facing = 0;
            for (int rest = shelves; rest != 0; rest &= rest - 1) {
                int i = Integer.numberOfTrailingZeros(rest);
                // A little wide, so that the angle itself decides at the ends.
                if (dx * p.ledgeX[i] + dz * p.ledgeZ[i] >= r * (p.ledgeCos[i] - 1e-6) - 1e-6)
                    facing |= 1 << i;
            }
            return facing;
        }

        /**
         * What a cell inside the wall is: open, or part of one of the ledges near. (dx, dz) is from
         * the axis.
         */
        private byte ledge(
                Plan p,
                int near,
                double dx,
                int y,
                double dz,
                double wx,
                double wz,
                double fromWall) {
            if (fromWall > LEDGE_REACH) return AIR;
            double angle = StrictMath.atan2(dz, dx);
            for (int rest = near; rest != 0; rest &= rest - 1) {
                int i = Integer.numberOfTrailingZeros(rest);
                double turn = angle - p.ledgeAngle[i];
                turn -= 2 * StrictMath.PI * Math.floor(turn / (2 * StrictMath.PI) + 0.5);
                double s = turn / p.ledgeSector[i] + 0.5;
                if (s < 0 || s > 1) continue;
                // It steps down as it winds.
                int top = p.ledgeY[i] - (int) Math.min(p.ledgeDrop[i], s * (p.ledgeDrop[i] + 1));
                if (y > top) continue;
                double ends = Math.min(1, 0.35 + 4 * Math.min(s, 1 - s));
                double width = p.ledgeWidth[i] * ends + 1.8 * noise3(broken + i, wx / 7, i, wz / 7);
                // Pieces that fell away leave the ledge interrupted.
                if (noise3(broken - i - 1, wx / 6, i, wz / 6) > 0.5) continue;
                double in = width - fromWall;
                if (in <= 0) continue;
                // A corbel: thick at the wall, one block at the lip.
                if (top - y >= 1 + 4 * Math.min(1, in / width)) continue;
                return y == top && noise3(broken + 97, wx / 3, i, wz / 3) > 0.3 ? RUBBLE : ROCK;
            }
            return AIR;
        }

        /**
         * The shaft of the lattice cell of (x, z) whose shaft or foot hall spans height y, or null,
         * from the hall's lowest floor up to the shaft's top. A shaft keeps further from its cell's sides than anything asks about it.
         */
        Plan spanning(int x, int y, int z) {
            for (int which = 0; which < BOUNDARIES.length; which++) {
                Boundary b = BOUNDARIES[which];
                if (y < b.low || y > b.y + b.aboveHigh) continue;
                Plan p = plan(which, Math.floorDiv(x, CELL), Math.floorDiv(z, CELL));
                if (p.present && y >= p.foot - HALL_DIP && y <= p.top) return p;
            }
            return null;
        }

        Plan plan(int which, int cx, int cz) {
            Plan p = plans.get(which, cx, cz);
            if (p != null) return p;
            long h = SeededNoise.mix(SeededNoise.cell(seed, cx, cz) + BOUNDARIES[which].y);
            return plans.keep(which, cx, cz, build(which, cx, cz, h));
        }

        private Plan build(int which, int cx, int cz, long h) {
            Plan p = new Plan();
            p.cx = cx;
            p.cz = cz;
            p.which = which;
            p.hash = h;
            Boundary b = BOUNDARIES[which];
            CollapseChambers.Draw draw = new CollapseChambers.Draw(h);
            p.x = (cx + draw.between(0.1, 0.9)) * CELL;
            p.z = (cz + draw.between(0.1, 0.9)) * CELL;
            if (draw.next() >= PRESENCE) return p;
            p.present = true;
            p.boundary = b.y;
            p.neck = draw.between(NECK_LOW, NECK_HIGH);
            p.top = b.y + (int) draw.between(b.aboveLow, b.aboveHigh);
            p.foot = b.y - (int) draw.between(b.belowLow, b.belowHigh);
            double angle = CollapseChambers.strike(chambers.strike, p.x, p.z);
            angle += draw.between(-0.2, 0.2);
            p.cos = StrictMath.cos(angle);
            p.sin = StrictMath.sin(angle);
            double lean = draw.between(0.03, 0.12), way = draw.between(0, 2 * StrictMath.PI);
            p.leanX = lean * StrictMath.cos(way);
            p.leanZ = lean * StrictMath.sin(way);

            p.length = draw.between(60, 90);
            p.height = Math.min(draw.between(50, 64), b.y - p.foot - 6);
            // The fallen volume, a third looser, as a cone at its slope, under a clear mouth.
            double volume = 1.33 * StrictMath.PI * p.neck * p.neck * (p.top - p.foot) * 2.18;
            double cone = StrictMath.cbrt(3 * volume * 0.62 * 0.62 / StrictMath.PI);
            p.cone = Math.min(cone, p.height - 16);
            p.chamberTop = p.foot + (int) p.height;
            p.y0 = b.low;
            p.chamber = chamber(p, b, draw);
            p.x0 = p.chamber.x0;
            p.x1 = p.chamber.x1;
            p.z0 = p.chamber.z0;
            p.z1 = p.chamber.z1;
            ledges(p, draw);
            wall(p);
            rows(p);
            return p;
        }

        /** Cuts the wall into beds from the foot up. */
        private static void wall(Plan p) {
            CollapseChambers.Draw draw =
                    new CollapseChambers.Draw(SeededNoise.mix(p.hash ^ 0x42454453L));
            int n = p.top - p.foot, most = n / THIN + 1;
            p.plane = new int[most + 1];
            p.bedHash = new long[most];
            p.bedSize = new double[most];
            p.bedRadius = new double[most];
            p.bedMove = new double[most];
            p.bed = new int[n];
            double shared = 0;
            int y = p.foot;
            for (int j = 0; y < p.top; j++) {
                double u = draw.next();
                // Thin partings between thick beds.
                int next = Math.min(p.top, y + THIN + (int) ((THICK + 1 - THIN) * u * u));
                Arrays.fill(p.bed, y - p.foot, next - p.foot, j);
                p.plane[j] = y;
                p.plane[j + 1] = next;
                p.bedHash[j] = SeededNoise.mix(p.hash + 0x9e3779b97f4a7c15L * (j + 1));
                p.bedSize[j] = draw.between(0.6, 1.4);
                // Beds next to each other weather alike, in part.
                if (j % TOGETHER == 0) shared = draw.between(-1, 1);
                double way = 0.5 * shared + 0.5 * draw.between(-1, 1);
                double radius = flared(p, y + next >> 1);
                p.bedRadius[j] = radius + way * (STEP + STEPS * radius);
                p.bedMove[j] = MOVE + MOVES * radius;
                y = next;
            }
        }

        /** The numbers of each row of a shaft, so that a box looks them up. */
        private void rows(Plan p) {
            int n = p.top - p.foot;
            p.axisX = new double[n];
            p.axisZ = new double[n];
            p.inner = new double[n];
            p.outer = new double[n];
            p.shelves = new int[n];
            for (int i = 0; i < p.ledges; i++) {
                p.ledgeX[i] = StrictMath.cos(p.ledgeAngle[i]);
                p.ledgeZ[i] = StrictMath.sin(p.ledgeAngle[i]);
                p.ledgeCos[i] = StrictMath.cos(p.ledgeSector[i] / 2);
            }
            double step = 0;
            for (int row = 0; row < n; row++) {
                int y = p.foot + row;
                p.axisX[row] = axisX(p, y);
                p.axisZ[row] = axisZ(p, y);
                if (row > 0)
                    step =
                            Math.max(
                                    step,
                                    StrictMath.hypot(
                                            p.axisX[row] - p.axisX[row - 1],
                                            p.axisZ[row] - p.axisZ[row - 1]));
                int bed = p.bed[row];
                double radius = p.bedRadius[bed], move = p.bedMove[bed];
                p.inner[row] = radius - 0.6 * move - 1e-6;
                p.outer[row] = radius + move + SCARRED * p.neck + ROUGH + 1e-6;
                if (y < p.y0) continue;
                for (int i = 0; i < p.ledges; i++)
                    if (y <= p.ledgeY[i] && y >= p.ledgeY[i] - p.ledgeDrop[i] - 6)
                        p.shelves[row] |= 1 << i;
            }
            p.sway = STRETCH * step + 1e-6;
        }

        /** The radius at height y before any joint block's own measure. */
        private static double flared(Plan p, int y) {
            double depth = (p.top - y) / (double) (p.top - p.foot);
            depth = Math.max(0, Math.min(1, depth));
            return p.neck * (1 + FLARE * depth * StrictMath.sqrt(depth));
        }

        /** The hall at the foot, laid out as CollapseChambers lays one. */
        private CollapseChambers.Plan chamber(Plan p, Boundary b, CollapseChambers.Draw draw) {
            CollapseChambers.Plan c = new CollapseChambers.Plan();
            c.present = true;
            c.cx = p.cx;
            c.cz = p.cz;
            c.hash = SeededNoise.mix(p.hash + 11);
            c.x = axisX(p, p.foot);
            c.z = axisZ(p, p.foot);
            c.cos = p.cos;
            c.sin = p.sin;
            c.base = p.foot;
            c.melt = Integer.MIN_VALUE;
            c.floorLimit = b.low;
            c.roofLimit = b.y - 6;
            double length = p.length, width = length * draw.between(0.55, 0.75);
            c.lobes = 3 + (int) (draw.next() * 3.99);
            for (int i = 0; i < c.lobes; i++) {
                double shrink = i == 0 ? 0.8 : draw.between(0.35, 0.62);
                c.lobeA[i] = length * shrink;
                c.lobeB[i] = width * (i == 0 ? 0.85 : shrink);
                c.lobeH[i] = p.height * (i == 0 ? 1 : draw.between(0.4, 0.85));
                if (i == 0) continue;
                double side = (i & 1) == 0 ? 1 : -1;
                c.lobeU[i] = side * draw.between(0.35, 0.65) * length;
                c.lobeV[i] = draw.between(-0.6, 0.6) * width;
            }
            CollapseChambers.Chambers.pile(c, 0, 0, p.cone);
            c.pillars = (int) (draw.next() * 3.4);
            for (int i = 0; i < c.pillars; i++) {
                // Clear of the cone's crown, so that none stands under the mouth.
                c.pillarU[i] = (draw.next() < 0.5 ? -1 : 1) * draw.between(0.45, 0.7) * length;
                c.pillarV[i] = draw.between(-0.5, 0.5) * width;
                c.pillarR[i] = draw.between(2.5, 5.5);
            }
            c.dikes = 2;
            double reach = length * 1.45 + 14, highest = c.base + p.height + 6;
            for (int i = 0; i < c.dikes; i++) {
                c.dikeU[i] = (i == 0 ? 1 : -1) * 0.45 * length;
                c.dikeV[i] = draw.between(-0.2, 0.2) * width;
                c.dikeTurn[i] = draw.between(-0.3, 0.3);
                c.dikeLength[i] = 0.55 * length + draw.between(35, 130);
                c.dikeWidth[i] = draw.between(1.3, 2.6) + 0.012 * length;
                c.dikeHeight[i] = DIKE * draw.between(0.55, 1);
                c.dikeBase[i] = c.base;
                reach = Math.max(reach, 0.45 * length + c.dikeLength[i] + 10);
                highest = Math.max(highest, c.dikeBase[i] + 1.35 * c.dikeHeight[i] + 6);
            }
            c.x0 = (int) Math.floor(c.x - reach);
            c.x1 = (int) Math.ceil(c.x + reach);
            c.z0 = (int) Math.floor(c.z - reach);
            c.z1 = (int) Math.ceil(c.z + reach);
            c.y0 = Math.max(c.floorLimit, c.base - 26);
            c.y1 = Math.min(c.roofLimit, (int) Math.ceil(highest));
            return c;
        }

        /**
         * Ledges from under the arch down part of the way, each turned on from the last and some
         * left out, no two of those side by side. Spacing is counted from the lowest step of one to
         * the highest of the next, so one left out always makes a gap of 24 or more.
         */
        private static void ledges(Plan p, CollapseChambers.Draw draw) {
            int y = p.top - (int) draw.between(22, 30);
            int lowest = p.chamberTop + 8;
            int stop = y - (int) ((y - lowest) * draw.between(0.7, 0.9));
            int[] at = new int[24], drop = new int[24];
            int n = 0;
            while (n < at.length && y >= lowest && (y >= stop || n < 7)) {
                at[n] = y;
                drop[n] = (int) draw.between(1, 5);
                y -= drop[n++] + (int) draw.between(12, 21);
            }
            boolean[] out = new boolean[n];
            int wanted = 2 + (int) (draw.next() * 3);
            for (int tries = 0; tries < 60 && p.left < wanted; tries++) {
                int i = 1 + (int) (draw.next() * (n - 2));
                if (out[i] || out[i - 1] || out[i + 1]) continue;
                out[i] = true;
                p.left++;
            }
            double angle = draw.between(0, 2 * StrictMath.PI);
            double way = draw.next() < 0.5 ? -1 : 1;
            for (int i = 0; i < n; i++) {
                angle += way * draw.between(70, 110) * StrictMath.PI / 180;
                double sector = draw.between(60, 130) * StrictMath.PI / 180;
                double width = draw.between(3, 6);
                if (out[i]) continue;
                int k = p.ledges++;
                p.ledgeY[k] = at[i];
                p.ledgeDrop[k] = drop[i];
                p.ledgeAngle[k] = angle;
                p.ledgeSector[k] = sector;
                p.ledgeWidth[k] = width;
            }
        }
    }

    /** CaveMap's smooth 3D value noise in [-1, 1], which is private there. */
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
}
