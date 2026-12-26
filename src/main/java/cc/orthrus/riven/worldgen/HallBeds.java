package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * The beds a hall of {@link CollapseChambers} broke through. Its height is cut into beds of uneven
 * thickness that follow the dip, and every bed has its own joint blocks and its own place for the
 * wall: weak beds are undercut, strong ones stand out as ledges, blocks fell out along the joints,
 * and here and there several beds went together and left a scar. Upright faces are as wide as a
 * joint block and a few beds high at most places; here and there a lava flow cooled in columns.
 *
 * <p>Within a bed a hall is described by sources, its lobes and shafts: each opens a bed as far as
 * it reaches at the bed's height. Pillars close it again, with a waist, a lean and steps of their
 * own.
 */
final class HallBeds {
    /** How far behind the smooth outline every bed is closed. */
    static final double MOST = 26;

    /** The most beds a hall has: one bit each in a column's mask. */
    private static final int BEDS = 64;

    /** Beds that fall together in a scar. */
    private static final int TOGETHER = 3;

    /** Above this height no block stands out over an open bed's floor: the beds step inward. */
    private static final double STANDING = 13;

    /** The most squaring a wall to its joint blocks moves it. */
    private static final double SQUARE = 12;

    /**
     * How the rock of a level breaks: the range of bed thickness, the size of its joint blocks, how
     * far a block moves, how far a bed stands out or is cut back, the chance of a scar at a place,
     * how closely faces keep to the joints, and the chance that a hall cuts a flow cooled in
     * columns.
     */
    private record Rock(
            double thin,
            double thick,
            double wide,
            double deep,
            double moved,
            double ledge,
            double scar,
            double square,
            double columns) {}

    /** From the top level down: thin beds, massive beds, half melted walls, slag and flows. */
    private static final Rock[] ROCKS = {
        new Rock(2, 5, 5, 4, 2.4, 2, 0.08, 1, 0),
        new Rock(4, 13, 11, 8, 6, 5, 0.2, 1, 0),
        new Rock(3, 8, 8, 7, 1.2, 2.5, 0.04, 0.7, 0),
        new Rock(3, 10, 8, 6, 4.5, 4, 0.14, 1, 0.3),
    };

    /** One hall's beds: planes above its base, and per bed what the wall does there. */
    static final class Beds {
        final int count;

        /** The bed of each height above the base, from 0 up to the last plane. */
        final byte[] at;

        private final int[] plane = new int[BEDS + 1];
        private final long[] hash = new long[BEDS];
        private final double[] ledge = new double[BEDS], middle = new double[BEDS];
        private final double[] wide = new double[BEDS], deep = new double[BEDS];

        /** How far inside a source a bed opens, under a low roof and under a high one. */
        private final double[][] low, high;

        private final double[][] pillarU, pillarV, pillarR;
        private final Rock rock;
        private final double moved;

        /** How far behind the smooth outline a bed is always closed, and how far inside it open. */
        private final double hidden, clear;

        Beds(CollapseChambers.Plan p, int depth) {
            rock = ROCKS[depth];
            CollapseChambers.Draw draw =
                    new CollapseChambers.Draw(SeededNoise.mix(p.hash ^ 0x42454453L));
            // A small hall breaks into small steps, or its outline would be lost in them.
            double small = p.ringR > 0 ? 0.7 : Math.min(1, 0.25 + p.lobeB[0] / 40);
            double tallest = 0;
            for (int k = 0; k < p.lobes; k++) tallest = Math.max(tallest, p.lobeH[k]);
            tallest = HIGH * tallest + 3;
            for (int k = 0; k < p.shafts; k++)
                tallest = Math.max(tallest, p.shaftTop[k] - p.base + 3);
            int flow = draw.next() < rock.columns ? 1 + (int) (3 * draw.next()) : -1;
            double shared = 0;
            int n = 0;
            while (n < BEDS && plane[n] < tallest) {
                double u = draw.next();
                // Thin partings between thick beds, not one thickness with noise on it.
                double thickness = rock.thin + (rock.thick - rock.thin) * u * u;
                if (n == flow) thickness = draw.between(13, 19);
                plane[n + 1] = plane[n] + (int) Math.round(thickness);
                middle[n] = 0.5 * (plane[n] + plane[n + 1]);
                hash[n] = SeededNoise.mix(p.hash + 0x9e3779b97f4a7c15L * (n + 1));
                // Beds next to each other weather alike: overhangs and hollows several beds high.
                if (n % TOGETHER == 0) shared = draw.between(-1, 1);
                double way = 0.65 * shared + 0.35 * draw.between(-1, 1);
                ledge[n] = small * rock.ledge * (n == 0 ? Math.abs(way) : way);
                double size = draw.between(0.7, 1.3);
                wide[n] = n == flow ? 2.6 : size * rock.wide;
                deep[n] = n == flow ? 2.2 : size * rock.deep;
                n++;
            }
            count = n;
            at = new byte[plane[n]];
            for (int j = 0; j < n; j++) Arrays.fill(at, plane[j], plane[j + 1], (byte) j);
            moved = small * rock.moved;
            double ledges = small * rock.ledge, squared = SQUARE * rock.square;
            hidden = Math.min(MOST, squared + 2.3 * moved + ledges);
            clear = squared + 0.6 * moved + ledges;
            int sources = (p.ringR > 0 ? 1 : p.lobes) + p.shafts;
            low = new double[sources][n];
            high = new double[sources][n];
            for (int k = 0; k < sources - p.shafts; k++)
                for (int j = 0; j < n; j++) {
                    double across = p.ringR > 0 ? p.ringW : p.lobeB[k];
                    low[k][j] = across * inset(middle[j] / (LOW * p.lobeH[k]));
                    high[k][j] = across * inset(middle[j] / (HIGH * p.lobeH[k]));
                }
            for (int k = 0; k < p.shafts; k++) {
                int s = sources - p.shafts + k;
                double top = p.shaftTop[k] - p.base;
                for (int j = 0; j < n; j++)
                    low[s][j] =
                            high[s][j] =
                                    (middle[j] - top) / (middle[j] < top ? 5.5 : 0.4) - p.shaftR[k];
            }
            pillarU = new double[p.pillars][n];
            pillarV = new double[p.pillars][n];
            pillarR = new double[p.pillars][n];
            for (int k = 0; k < p.pillars; k++) pillar(p, k, n, draw);
        }

        /**
         * The share of a source's breadth at which its roof reaches a share of its height; above the
         * roof more than there is, so only a block that fell out opens the bed there.
         */
        private static double inset(double share) {
            return share >= 1 ? 1 + 3 * (share - 1) : 1 - StrictMath.cbrt(1 - share * share);
        }

        /** Whether a height above the base lies in an open bed. */
        boolean open(long open, int height) {
            if (height >= at.length) return false;
            return (open >>> (height < 0 ? 0 : at[height]) & 1) != 0;
        }

        /** The top of the highest open bed, above the base. */
        int top(long open) {
            return plane[BEDS - Long.numberOfLeadingZeros(open)];
        }

        /** Whether every bed between two heights is open. */
        boolean whole(long open, int from, int to) {
            int first = from < 0 ? 0 : at[Math.min(from, at.length - 1)], last = at[to - 1];
            long all = -1L >>> 63 - last & -1L << first;
            return (open & all) == all;
        }

        /** A pillar bed by bed: thinnest at a waist, leaning, stepped, some broken through. */
        private void pillar(CollapseChambers.Plan p, int k, int n, CollapseChambers.Draw draw) {
            double tall = 1;
            for (int l = 0; l < p.lobes; l++)
                if (within(p, l, p.pillarU[k], p.pillarV[k]) > 0) tall = Math.max(tall, p.lobeH[l]);
            // Stout enough for its height.
            double r = Math.max(p.pillarR[k], 1.5 + 0.075 * tall);
            double waist = draw.between(0.3, 0.7) * tall;
            double way = draw.between(-Math.PI, Math.PI), lean = draw.between(0, 0.16);
            double leanU = lean * StrictMath.cos(way), leanV = lean * StrictMath.sin(way);
            boolean broken = draw.next() < 0.45;
            double gap = waist + draw.between(0.08, 0.3) * tall;
            for (int j = 0; j < n; j++) {
                double h = middle[j], off = (h - waist) / tall;
                double jog = 0.28 * r;
                pillarU[k][j] = p.pillarU[k] + leanU * (h - waist) + draw.between(-jog, jog);
                pillarV[k][j] = p.pillarV[k] + leanV * (h - waist) + draw.between(-jog, jog);
                pillarR[k][j] = r * (0.62 + 2.6 * off * off) * draw.between(0.8, 1.2);
                if (broken && h > waist && h < gap) pillarR[k][j] = 0;
            }
        }

        private static double within(CollapseChambers.Plan p, int k, double u, double v) {
            double a = (u - p.lobeU[k]) / p.lobeA[k], b = (v - p.lobeV[k]) / p.lobeB[k];
            return 1 - a * a - b * b;
        }
    }

    /**
     * Where a column lies along and across strike once the outline wanders, and how both change along
     * x and z. The wander is held at the corners of a lattice and even between them, so that the
     * slope is exact and a joint block's face stays whole.
     */
    static final class Way {
        private static final int STEP = 16;

        private final SeededNoise noise;
        private final double[] corner = new double[8];
        private int atX = Integer.MIN_VALUE, atZ;
        double u, v, ux, uz, vx, vz;

        Way(SeededNoise noise) {
            this.noise = noise;
        }

        void find(CollapseChambers.Plan p, int x, int z, double alongStrike, double across) {
            int cx = Math.floorDiv(x, STEP), cz = Math.floorDiv(z, STEP);
            if (cx != atX || cz != atZ) {
                atX = cx;
                atZ = cz;
                for (int k = 0; k < 8; k++) {
                    double sx = (cx + (k & 1)) * STEP / 37.0,
                            sz = (cz + (k >> 1 & 1)) * STEP / 37.0;
                    corner[k] = 10 * noise.sample(sx + (k < 4 ? 0 : 91), sz);
                }
            }
            double fx = (x - cx * STEP + 0.5) / STEP, fz = (z - cz * STEP + 0.5) / STEP;
            u = alongStrike + even(0, fx, fz);
            ux = p.cos + slope(corner[1] - corner[0], corner[3] - corner[2], fz);
            uz = p.sin + slope(corner[2] - corner[0], corner[3] - corner[1], fx);
            v = across + even(4, fx, fz);
            vx = -p.sin + slope(corner[5] - corner[4], corner[7] - corner[6], fz);
            vz = p.cos + slope(corner[6] - corner[4], corner[7] - corner[5], fx);
        }

        private double even(int k, double fx, double fz) {
            double near = corner[k] + (corner[k + 1] - corner[k]) * fx;
            return near + (corner[k + 2] + (corner[k + 3] - corner[k + 2]) * fx - near) * fz;
        }

        private static double slope(double near, double far, double f) {
            return (near + (far - near) * f) / STEP;
        }
    }

    /** How far roofs sag and rise about a lobe's height, as shares of it. */
    private static final double LOW = 0.84, HIGH = 1.16;

    private final Jagged joints = new Jagged();

    /** The sources at the column last asked about: blocks inside each, and the way further in. */
    private final double[] in = new double[9], inU = new double[9], inV = new double[9];

    private int sources;

    /** Finds a column's place among a hall's sources; the answer is how far inside the hall it is. */
    double place(CollapseChambers.Plan p, double u, double v) {
        sources = 0;
        double edge;
        if (p.ringR > 0) {
            edge = in[0] = CollapseChambers.Chambers.within(p, u, v);
            double r = Math.max(1, StrictMath.hypot(u, v));
            double du = u - p.sunkU, dv = v - p.sunkV, q = Math.max(1, StrictMath.hypot(du, dv));
            boolean outer = p.ringR - r < q - p.sunkR;
            inU[0] = outer ? -u / r : du / q;
            inV[0] = outer ? -v / r : dv / q;
            sources = 1;
        } else {
            edge = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < p.lobes; k++) {
                double a = (u - p.lobeU[k]) / p.lobeA[k], b = (v - p.lobeV[k]) / p.lobeB[k];
                double r = Math.max(1e-3, StrictMath.sqrt(a * a + b * b));
                in[k] = (1 - r) * p.lobeB[k];
                inU[k] = -a / r * p.lobeB[k] / p.lobeA[k];
                inV[k] = -b / r;
                edge = Math.max(edge, in[k]);
            }
            sources = p.lobes;
        }
        for (int k = 0; k < p.shafts; k++) {
            double du = u - p.shaftU[k], dv = v - p.shaftV[k];
            double r = Math.max(1e-3, StrictMath.hypot(du, dv));
            in[sources] = -r;
            inU[sources] = -du / r;
            inV[sources++] = -dv / r;
        }
        return edge;
    }

    /**
     * The beds open at the column last placed, a bit each. The roof's height lies between its low
     * and its high shape by {@code rise}, 0 to 1; the wall closes in by {@code lean} a block of
     * height; {@code sway}, -1 to 1, is how much the beds stand out from each other here. All three
     * hold for a whole joint block, or its face would break into slivers.
     */
    long open(
            CollapseChambers.Plan p,
            Beds b,
            double u,
            double v,
            double x,
            double z,
            Way way,
            double rise,
            double lean,
            double sway) {
        long open = 0;
        for (int j = 0; j < b.count; j++) {
            double s = Double.NEGATIVE_INFINITY;
            int from = 0;
            for (int k = 0; k < sources; k++) {
                double low = b.low[k][j];
                double t = in[k] - low - rise * (b.high[k][j] - low);
                // Shafts stand upright whatever the hall's walls do.
                if (k < sources - p.shafts) t -= lean * b.middle[j];
                if (t <= s) continue;
                s = t;
                from = k;
            }
            if (s <= -b.hidden || p.pillars > 0 && pillar(p, b, j, u, v, x, z, way)) continue;
            if (s > b.clear) {
                open |= 1L << j;
                continue;
            }
            joints.block(b.hash[j], x, z, b.wide[j], b.deep[j]);
            double dx = joints.u - x, dz = joints.v - z;
            double square =
                    inU[from] * (dx * way.ux + dz * way.uz)
                            + inV[from] * (dx * way.vx + dz * way.vz);
            s += b.rock.square * Math.max(-SQUARE, Math.min(SQUARE, square));
            s += b.moved * Jagged.moved(joints.hash) + b.ledge[j] * (0.6 + 0.4 * sway);
            // A block that would stand out over nothing, and beside nothing, fell too.
            if (s <= 0
                    && s > b.moved * Jagged.moved(joints.hash)
                    && j > 0
                    && (open >>> j - 1 & 1) != 0) s = 1;
            if (s <= 0 && s > -1.3 * b.moved) {
                // Several beds fell out together.
                long scar = b.hash[j / TOGETHER * TOGETHER] + 7;
                joints.block(scar, x, z, 1.6 * b.rock.wide, 1.6 * b.rock.deep);
                if (SeededNoise.unit(joints.hash) < b.rock.scar) s += 1.3 * b.moved;
            }
            if (s <= 0) continue;
            // High on a wall a block with nothing under it to rest on is gone, so the beds step
            // inward from there. It also keeps slivers from hanging free.
            if (j > 0 && b.plane[j] > STANDING && (open >>> j - 1 & 1) == 0) continue;
            open |= 1L << j;
        }
        return open;
    }

    /** Whether a pillar still fills a bed here: whole joint blocks stand or have fallen. */
    private boolean pillar(
            CollapseChambers.Plan p,
            Beds b,
            int j,
            double u,
            double v,
            double x,
            double z,
            Way way) {
        for (int k = 0; k < p.pillars; k++) {
            double du = u - b.pillarU[k][j], dv = v - b.pillarV[k][j], r = b.pillarR[k][j];
            double wide = Math.max(3, 0.7 * r), far = 1.2 * r + wide;
            if (r == 0 || du * du + dv * dv >= far * far) continue;
            joints.block(b.hash[j] + 5, x, z, wide, 0.8 * wide);
            double dx = joints.u - x, dz = joints.v - z;
            du += dx * way.ux + dz * way.uz;
            dv += dx * way.vx + dz * way.vz;
            r *= 1 - 0.2 * Jagged.moved(joints.hash);
            if (du * du + dv * dv < r * r) return true;
        }
        return false;
    }
}
