package cc.orthrus.riven.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.DoubleBinaryOperator;

/**
 * Drainage networks (riven-hydrology.json drainage, terrain-v91). Each built continent routes its
 * own land to the sea on a grid of cellBlocks, over its intent height plus a gentle routing relief
 * (so flats still gather into valleys), with a priority flood: hollows fill and spill, and every
 * cell drains to the sea or to the network lake or route that receives it. Rain-weighted area
 * accumulates downstream; a channel begins where it passes channelAreaCells, and its width and
 * depth grow with the square root of the area it drains, so headwater streams join into creeks and
 * rivers that widen below every junction. A channel's level is the running minimum of the ground
 * less one block from its head, never below the water it joins. Pure functions of seed,
 * definitions and continent cell, memoized per continent.
 */
final class Drainage {
    /**
     * One channel near a column: its id, distance to the centreline and its section there (radius
     * is the open channel's, or a braided reach's whole bed). {@code wet} for water; else {@code
     * bar} names a bar's material (a braided reach's gravel bar or a point bar inside a bend), or
     * null for a bank. {@code bed} is a wet column's bed material. {@code levee} is the highest
     * water a dry column within LEVEE blocks of a bed may touch.
     */
    static final class Hit {
        long id;
        double distance, radius, level, depth;
        boolean river, wet;
        Hydro.Bed bar, bed;

        /** The highest water beside a wet column that stands above its own, or MIN_VALUE. */
        int spill;

        /** The highest water level of any bed within the levee of a dry column. */
        double levee;

        /** Higher water spilling into this wet column falls as ice (an icefall's curtain). */
        boolean icefall;

        void set(Channel c, double distance, double radius, double level, double depth) {
            id = c.id;
            this.distance = distance;
            this.radius = radius;
            this.level = level;
            this.depth = depth;
            river = c.river;
            wet = false;
            icefall = false;
            bar = bed = null;
            spill = Integer.MIN_VALUE;
        }
    }

    /**
     * One channel from its head to the sea, a receiving lake or the channel it joins. Arrays that
     * are +0.0 along the whole course are not kept (null), and riffle (0 or 1) is kept as bytes:
     * the accessors return the same values, bit for bit, as the full arrays did (heap only).
     */
    private static final class Channel {
        final long id;
        final double[] x, z, level, radius, depth;

        /** Fall per block. */
        final double[] gradient;

        /** Valley width, braiding (0..1) and point-bar side; null where +0.0 throughout. */
        private final double[] valley, braid, bar;

        /**
         * Braid phase (cycles of a braided bed's weave, accumulated along the course), read only
         * where the bed braids, so null when braid is.
         */
        private final double[] weave;

        /** 1 where the water falls between pools, else 0. */
        private final byte[] riffle;

        /**
         * Falls and cascades, STEP values each: the point at the lip's upper water (the next
         * point, at the same place, holds the water below), the upper and lower levels, the
         * cause's ordinal, 1 for an icefall, and the channel's radius at the lip; null for none.
         */
        final double[] steps;

        final boolean river;
        final double minX, minZ, maxX, maxZ, mouthX, mouthZ;

        Channel(
                long id,
                double[] x,
                double[] z,
                double[] level,
                double[] radius,
                double[] depth,
                double[] valley,
                double[] weave,
                double[] gradient,
                double[] braid,
                double[] bar,
                double[] riffle,
                double[] steps,
                boolean river,
                double reach,
                double span,
                double mouthX,
                double mouthZ) {
            this.id = id;
            this.x = x;
            this.z = z;
            this.level = level;
            this.radius = radius;
            this.depth = depth;
            this.gradient = gradient;
            this.valley = zero(valley) ? null : valley;
            this.braid = zero(braid) ? null : braid;
            this.bar = zero(bar) ? null : bar;
            this.weave = this.braid == null ? null : weave;
            this.riffle = new byte[riffle.length];
            for (int i = 0; i < riffle.length; i++) {
                if (riffle[i] != 0 && riffle[i] != 1)
                    throw new IllegalStateException("Riffle must be 0 or 1");
                this.riffle[i] = (byte) riffle[i];
            }
            this.steps = steps;
            this.river = river;
            this.mouthX = mouthX;
            this.mouthZ = mouthZ;
            double a = Double.POSITIVE_INFINITY, b = Double.NEGATIVE_INFINITY;
            double c = Double.POSITIVE_INFINITY, d = Double.NEGATIVE_INFINITY, widest = 0;
            for (int i = 0; i < x.length; i++) {
                a = Math.min(a, x[i]);
                b = Math.max(b, x[i]);
                c = Math.min(c, z[i]);
                d = Math.max(d, z[i]);
                widest = Math.max(widest, radius[i] * (1 + braid[i] * span) + valley[i]);
            }
            double margin = reach + widest;
            minX = a - margin;
            maxX = b + margin;
            minZ = c - margin;
            maxZ = d + margin;
        }

        /** Stored fields are already compact; neither recompute bounds nor expand null arrays. */
        private Channel(RegionalData.Reader in) throws RegionalData.Malformed {
            id = in.longValue();
            x = in.doubles();
            z = in.doubles();
            level = in.doubles();
            radius = in.doubles();
            depth = in.doubles();
            gradient = in.doubles();
            valley = in.doubles();
            braid = in.doubles();
            bar = in.doubles();
            weave = in.doubles();
            riffle = in.bytes();
            steps = in.doubles();
            river = in.bool();
            minX = in.doubleValue();
            minZ = in.doubleValue();
            maxX = in.doubleValue();
            maxZ = in.doubleValue();
            mouthX = in.doubleValue();
            mouthZ = in.doubleValue();
            NetworkCodec.require(x != null && x.length >= 2, "Channel point count");
            int points = x.length;
            for (double[] a : new double[][] {z, level, radius, depth, gradient})
                NetworkCodec.require(a != null && a.length == points, "Channel array length");
            for (double[] a : new double[][] {valley, braid, bar, weave})
                NetworkCodec.require(
                        a == null || a.length == points, "Optional channel array length");
            NetworkCodec.require((braid == null) == (weave == null), "Channel weave presence");
            NetworkCodec.require(
                    riffle != null && riffle.length == points, "Channel riffle length");
            for (byte value : riffle)
                NetworkCodec.require(value == 0 || value == 1, "Channel riffle value");
            NetworkCodec.require(
                    steps == null || steps.length > 0 && steps.length % STEP == 0,
                    "Channel step length");
            for (int k = 0; steps != null && k < steps.length; k += STEP)
                NetworkCodec.require(
                        steps[k] >= 0 && steps[k] + 1 < points && steps[k] == Math.floor(steps[k]),
                        "Channel step point");
        }

        /**
         * The step (its offset in {@link #steps}) whose lip a column on segment i lies about, or
         * -1: segments within three plus one and a half times the lip's radius of the lip's
         * points, which cover its plunge pool and the face about it.
         */
        int stepNear(int i) {
            if (steps == null) return -1;
            for (int k = 0; k < steps.length; k += STEP) {
                int a = (int) steps[k];
                if (Math.abs(i - a) <= 3 + (int) Math.ceil(1.5 * steps[k + 5])) return k;
            }
            return -1;
        }

        /** Whether every value is +0.0 (by its bits, so -0.0 keeps its array). */
        private static boolean zero(double[] values) {
            for (double v : values) if (Double.doubleToRawLongBits(v) != 0) return false;
            return true;
        }

        double valley(int i) {
            return valley == null ? 0 : valley[i];
        }

        double braid(int i) {
            return braid == null ? 0 : braid[i];
        }

        double braid(int i, double t) {
            return braid == null ? 0 : lerp(braid, i, t);
        }

        /** Read only where the bed braids. */
        double weave(int i, double t) {
            return lerp(weave, i, t);
        }

        double bar(int i, double t) {
            return bar == null ? 0 : lerp(bar, i, t);
        }

        double riffle(int i, double t) {
            return riffle[i] + t * (riffle[i + 1] - riffle[i]);
        }

        /** Tools: braid as built, zeros included. */
        double[] braidCopy() {
            return braid == null ? new double[x.length] : braid.clone();
        }

        /** Heap held: the object, its arrays (16-byte headers) and 4-byte references. */
        long bytes() {
            long b = 16 + 8 + 6 * 8 + 8 + 12 * 4 + 6 * array(x.length) + 16 + riffle.length;
            if (steps != null) b += array(steps.length);
            for (double[] a : new double[][] {valley, braid, bar, weave})
                if (a != null) b += array(a.length);
            return b;
        }

        private static long array(int doubles) {
            return 16 + 8L * doubles;
        }

        /** Tools: riffle as built. */
        double[] riffleCopy() {
            double[] r = new double[riffle.length];
            for (int i = 0; i < r.length; i++) r[i] = riffle[i];
            return r;
        }
    }

    /**
     * One continent's channels, with a bin index of every segment's reach (water, bank, valley), a
     * bin index of river segments only (for clearance), and its river mouths.
     */
    private static final class Network {
        static final Network EMPTY =
                new Network(
                        new Channel[0], 0, 0, 1, 1, 1, Bins.NONE, Bins.NONE, new double[0], null);
        final Channel[] channels;
        final double originX, originZ, bin;
        final int bins, binsZ;
        final Bins refs, rivers;

        /** River mouths as (x, z) pairs. */
        final double[] mouths;

        /** The continent's drainage lakes, or null. */
        final Lakes lakes;

        /** Heap this network holds, as counted by {@link Channel#bytes} and {@link Bins#bytes}. */
        final long bytes;

        Network(
                Channel[] channels,
                double originX,
                double originZ,
                double bin,
                int bins,
                int binsZ,
                Bins refs,
                Bins rivers,
                double[] mouths,
                Lakes lakes) {
            this.channels = channels;
            this.lakes = lakes;
            this.originX = originX;
            this.originZ = originZ;
            this.bin = bin;
            this.bins = bins;
            this.binsZ = binsZ;
            this.refs = refs;
            this.rivers = rivers;
            this.mouths = mouths;
            long b =
                    16
                            + 4L * channels.length
                            + 16
                            + 8L * mouths.length
                            + refs.bytes()
                            + rivers.bytes()
                            + (lakes == null ? 0 : lakes.bytes());
            for (Channel c : channels) b += c.bytes();
            bytes = b;
        }

        /** The bin holding a column, or -1 outside the index. */
        int bin(double x, double z) {
            int bx = (int) Math.floor((x - originX) / bin),
                    bz = (int) Math.floor((z - originZ) / bin);
            if (bx < 0 || bz < 0 || bx >= bins || bz >= binsZ) return -1;
            return bz * bins + bx;
        }
    }

    /**
     * A continent's drainage lakes: hollows of its own ground filled to their spill level, on the
     * drainage grid. Each lake cell and the two cells around it name their lake and keep their
     * ground, so a column's ground between cell centres interpolates and the shore is the contour
     * where it meets the lake's level.
     */
    private static final class Lakes {
        final double originX, originZ, cell;
        final int nx, nz;

        /** Per grid cell: its lake's index (a lake cell or its ring), else -1. */
        final int[] lakeOf;

        final float[] ground;

        /** Per lake: water level (the top water block), id, and {minX, minZ, maxX, maxZ} reserved. */
        final int[] level;

        final long[] id;
        final double[] box;

        Lakes(
                double originX,
                double originZ,
                double cell,
                int nx,
                int nz,
                int[] lakeOf,
                float[] ground,
                int[] level,
                long[] id,
                double[] box) {
            this.originX = originX;
            this.originZ = originZ;
            this.cell = cell;
            this.nx = nx;
            this.nz = nz;
            this.lakeOf = lakeOf;
            this.ground = ground;
            this.level = level;
            this.id = id;
            this.box = box;
        }

        long bytes() {
            return 48
                    + 4L * lakeOf.length
                    + 4L * ground.length
                    + 4L * level.length
                    + 8L * id.length
                    + 8L * box.length;
        }
    }

    /**
     * A bin index: each bin's references ({@code channel << 16 | segment}, ascending as they were
     * added) kept as runs of consecutive values, found through a bitmap of occupied bins and its
     * rank. It yields the same references in the same order as one array per bin (heap only).
     */
    private static final class Bins {
        static final Bins NONE = of(java.util.Collections.singletonList(null));

        private final long[] occupied;
        private final int[] before, first;

        /** Run starts and lengths; a bin's runs are {@code first[k]} to {@code first[k + 1]}. */
        final int[] start, count;

        private Bins(long[] occupied, int[] before, int[] first, int[] start, int[] count) {
            this.occupied = occupied;
            this.before = before;
            this.first = first;
            this.start = start;
            this.count = count;
        }

        static Bins of(List<List<Integer>> lists) {
            long[] occupied = new long[(lists.size() + 63) >>> 6];
            int[] before = new int[occupied.length];
            int bins = 0, runs = 0;
            for (int i = 0; i < lists.size(); i++) {
                List<Integer> l = lists.get(i);
                if (l == null) continue;
                occupied[i >>> 6] |= 1L << (i & 63);
                bins++;
                for (int k = 0; k < l.size(); k++)
                    if (k == 0 || l.get(k) != l.get(k - 1) + 1) runs++;
            }
            for (int w = 1; w < occupied.length; w++)
                before[w] = before[w - 1] + Long.bitCount(occupied[w - 1]);
            int[] first = new int[bins + 1], start = new int[runs], count = new int[runs];
            int bin = 0, run = 0;
            for (List<Integer> l : lists) {
                if (l == null) continue;
                first[bin++] = run;
                for (int k = 0; k < l.size(); k++) {
                    if (k == 0 || l.get(k) != l.get(k - 1) + 1) start[run++] = l.get(k);
                    count[run - 1]++;
                }
            }
            first[bin] = run;
            return new Bins(occupied, before, first, start, count);
        }

        /** The index of a bin's runs in {@link #first}, or -1 for an empty bin. */
        int occupied(int bin) {
            long bits = occupied[bin >>> 6], bit = 1L << (bin & 63);
            if ((bits & bit) == 0) return -1;
            return before[bin >>> 6] + Long.bitCount(bits & (bit - 1));
        }

        int firstRun(int k) {
            return first[k];
        }

        int endRun(int k) {
            return first[k + 1];
        }

        long bytes() {
            return 16
                    + 8L * occupied.length
                    + 3 * 16
                    + 4L * (before.length + first.length)
                    + 2 * 16
                    + 4L * (start.length + count.length);
        }
    }

    /** Closed flat graph only: no owner, memo, sampler or receiving-plan references. */
    private static final class NetworkCodec implements RegionalStore.Codec<Network> {
        @Override
        public int version() {
            return 2;
        }

        @Override
        public void write(RegionalData.Writer out, Network n) {
            out.doubleValue(n.originX);
            out.doubleValue(n.originZ);
            out.doubleValue(n.bin);
            out.integer(n.bins);
            out.integer(n.binsZ);
            out.integer(n.channels.length);
            for (Channel c : n.channels) {
                out.longValue(c.id);
                for (double[] a :
                        new double[][] {
                            c.x,
                            c.z,
                            c.level,
                            c.radius,
                            c.depth,
                            c.gradient,
                            c.valley,
                            c.braid,
                            c.bar,
                            c.weave
                        }) out.doubles(a);
                out.bytes(c.riffle);
                out.doubles(c.steps);
                out.bool(c.river);
                out.doubleValue(c.minX);
                out.doubleValue(c.minZ);
                out.doubleValue(c.maxX);
                out.doubleValue(c.maxZ);
                out.doubleValue(c.mouthX);
                out.doubleValue(c.mouthZ);
            }
            bins(out, n.refs);
            bins(out, n.rivers);
            out.doubles(n.mouths);
            out.bool(n.lakes != null);
            if (n.lakes != null) {
                Lakes l = n.lakes;
                out.doubleValue(l.originX);
                out.doubleValue(l.originZ);
                out.doubleValue(l.cell);
                out.integer(l.nx);
                out.integer(l.nz);
                out.integers(l.lakeOf);
                out.floats(l.ground);
                out.integers(l.level);
                out.longs(l.id);
                out.doubles(l.box);
            }
        }

        @Override
        public Network read(RegionalData.Reader in) throws RegionalData.Malformed {
            double originX = in.doubleValue(), originZ = in.doubleValue(), bin = in.doubleValue();
            int bins = in.integer(), binsZ = in.integer();
            long cells = (long) bins * binsZ;
            require(bins > 0 && binsZ > 0 && cells <= Integer.MAX_VALUE, "Network grid size");
            require(bin > 0 && Double.isFinite(bin), "Network bin width");
            int count = in.integer();
            // Even an empty-array channel occupies 105 bytes in the flat layout.
            require(count >= 0 && count <= in.remaining() / 105, "Network channel count");
            Channel[] channels = new Channel[count];
            for (int c = 0; c < count; c++) channels[c] = new Channel(in);
            Bins refs = bins(in, (int) cells, channels);
            Bins rivers = bins(in, (int) cells, channels);
            double[] mouths = in.doubles();
            require(mouths != null && mouths.length % 2 == 0, "Network mouth pairs");
            Lakes lakes = in.bool() ? lakes(in) : null;
            // The live accounting is recomputed by the same constructor as a fresh build.
            return new Network(
                    channels, originX, originZ, bin, bins, binsZ, refs, rivers, mouths, lakes);
        }

        private static void bins(RegionalData.Writer out, Bins b) {
            out.longs(b.occupied);
            out.integers(b.before);
            out.integers(b.first);
            out.integers(b.start);
            out.integers(b.count);
        }

        private static Bins bins(RegionalData.Reader in, int cells, Channel[] channels)
                throws RegionalData.Malformed {
            long[] occupied = in.longs();
            int[] before = in.integers(), first = in.integers();
            int[] start = in.integers(), count = in.integers();
            int words = (int) ((cells + 63L) >>> 6);
            require(occupied != null && occupied.length == words, "Bin bitmap length");
            require(before != null && before.length == words, "Bin rank length");
            int present = 0;
            for (int w = 0; w < words; w++) {
                require(before[w] == present, "Bin rank");
                present += Long.bitCount(occupied[w]);
            }
            if ((cells & 63) != 0)
                require((occupied[words - 1] >>> (cells & 63)) == 0, "Bin bitmap padding");
            require(first != null && first.length == (long) present + 1, "Bin first length");
            require(
                    start != null && count != null && start.length == count.length,
                    "Bin run lengths");
            require(first[0] == 0 && first[present] == start.length, "Bin run extent");
            for (int b = 1; b < first.length; b++)
                require(first[b] >= first[b - 1] && first[b] <= start.length, "Bin run order");
            for (int r = 0; r < start.length; r++) {
                long firstRef = Integer.toUnsignedLong(start[r]), end = firstRef + count[r];
                require(count[r] > 0, "Bin run range");
                references(firstRef, Math.min(end, 0x1_0000_0000L), channels);
                if (end > 0x1_0000_0000L) references(0, end - 0x1_0000_0000L, channels);
            }
            return new Bins(occupied, before, first, start, count);
        }

        /** A positive int run can cross unsigned zero once; validate each non-wrapping piece. */
        private static void references(long first, long end, Channel[] channels)
                throws RegionalData.Malformed {
            long last = end - 1;
            int firstChannel = (int) (first >>> 16), lastChannel = (int) (last >>> 16);
            require(
                    firstChannel <= lastChannel && lastChannel < channels.length,
                    "Bin channel reference");
            for (int c = firstChannel; c <= lastChannel; c++) {
                require(channels[c] != null, "Missing bin channel");
                int segment = c == lastChannel ? (int) (last & 0xffff) : 0xffff;
                require(segment < channels[c].x.length - 1, "Bin segment reference");
            }
        }

        private static Lakes lakes(RegionalData.Reader in) throws RegionalData.Malformed {
            double originX = in.doubleValue(), originZ = in.doubleValue(), cell = in.doubleValue();
            int nx = in.integer(), nz = in.integer();
            int[] lakeOf = in.integers();
            float[] ground = in.floats();
            int[] level = in.integers();
            long[] id = in.longs();
            double[] box = in.doubles();
            long cells = (long) nx * nz;
            require(nx > 0 && nz > 0 && cells <= Integer.MAX_VALUE, "Lake grid size");
            require(cell > 0 && Double.isFinite(cell), "Lake cell width");
            require(lakeOf != null && lakeOf.length == cells, "Lake grid length");
            require(ground != null && ground.length == cells, "Lake ground length");
            require(
                    level != null && id != null && id.length == level.length,
                    "Lake identity length");
            require(box != null && box.length == 4L * level.length, "Lake box length");
            for (int lake : lakeOf) require(lake >= -1 && lake < level.length, "Lake reference");
            return new Lakes(originX, originZ, cell, nx, nz, lakeOf, ground, level, id, box);
        }

        private static void require(boolean condition, String reason)
                throws RegionalData.Malformed {
            if (!condition) throw new RegionalData.Malformed(reason);
        }

        /**
         * Detached heap estimate: 16-byte headers, 4-byte references and 8-byte alignment. Counts
         * the independent arrays a decode allocates, including every object and lake array. The
         * live memo's existing estimate is deliberately unchanged.
         */
        private static long detachedBytes(Network n) {
            long bytes = 80 + array(n.channels.length, 4) + array(n.mouths.length, 8);
            for (Channel c : n.channels) {
                bytes += 128 + array(c.riffle.length, 1);
                if (c.steps != null) bytes += array(c.steps.length, 8);
                for (double[] a :
                        new double[][] {
                            c.x,
                            c.z,
                            c.level,
                            c.radius,
                            c.depth,
                            c.gradient,
                            c.valley,
                            c.braid,
                            c.bar,
                            c.weave
                        }) if (a != null) bytes += array(a.length, 8);
            }
            for (Bins b : new Bins[] {n.refs, n.rivers})
                bytes +=
                        40
                                + array(b.occupied.length, 8)
                                + array(b.before.length, 4)
                                + array(b.first.length, 4)
                                + array(b.start.length, 4)
                                + array(b.count.length, 4);
            if (n.lakes != null) {
                Lakes l = n.lakes;
                bytes +=
                        72
                                + array(l.lakeOf.length, 4)
                                + array(l.ground.length, 4)
                                + array(l.level.length, 4)
                                + array(l.id.length, 8)
                                + array(l.box.length, 8);
            }
            return bytes;
        }

        private static long array(int length, int width) {
            return (16 + (long) length * width + 7) & ~7L;
        }
    }

    private static final NetworkCodec NETWORK_CODEC = new NetworkCodec();

    /** Dry columns this close to a bed stand at least as high as any water beside them. */
    static final double LEVEE = 1.5;

    /** The coarse scan's cells across a continent's support, at most. */
    private static final double COARSE_CELLS = 96;

    private final long seed;
    private final TerrainHeightReference heights;
    private final IntentSampler intent;

    /** Drainage lakes: the outlet's cut below the spill, and the bank and hold widths. */
    final double lakeOutletCut, lakeBank, lakeHold;

    final int lakeMinCells;
    private final ContinentalMap continents;
    private final ContinentalOutlineMap outline;
    private final DoubleBinaryOperator receiving;
    private final int planBlocks;
    private final Plans plans;
    private final BuildPool pool;
    private final double cellBase, relief, runoffDry, runoffSpan, runoffMin, runoffMax, channelArea;
    private final int maximumCells;
    private final double[] reliefWave, reliefWeight;
    private final double widthHead, widthPerRoot, widthMax, depthHead, depthPerRoot, depthMax;
    private final double riverWidth, bankScale, maxCut, estuaryLength, estuaryFlare;
    final double valleyRatio, valleyCap;
    private final double binBlocks, reach;
    private final int passes;
    private final SeededNoise[] octaves;
    private final SeededNoise wander;
    private final double meanderWaves, minimumWave, amplitude, flatGradient, steepGradient, skew;
    private final double step, wanderBlocks;
    private final double poolDrop, poolWidths, poolMinimum, riffleRun, sandGradient, pointBar;

    /** Graded profiles: the steepest rise upstream of a river's and a stream's water, and the deepest cut below the ground's course that grading may make. */
    private final double riverGrade, streamGrade, incision;

    /** Falls and cascades: where the plan keeps a knickpoint, and what holds it. */
    final Falls falls;

    /** A reflective coast's share of the full estuary flare (a shoaling coast takes all of it). */
    private final double reflectiveFlare;

    /** Bed patches: their wavelength, the patch field's bounds for gravel and clay, the sand patches of a steep bed, and a deep pool's clay core (its depth and share of the bed). */
    private final double patchWave, gravelBelow, clayAbove, steepSandAbove, clayDepth, clayCore;

    private final SeededNoise patches;

    /** The lips' jitter and the plunge pools' ragged rims. */
    private final SeededNoise lipNoise;

    private final double braidStart, braidFull, braidCold, braidDry, braidLow, braidHigh;
    private final double braidWave;
    private final int braidChannels;

    /** A fully braided reach's bed, in open-channel radii beyond the channel's own. */
    private final double braidSpan;

    private final CellMemo<Network> memo;

    /** Each continent's own cells on its network grid, for pruning; pure, so eviction is timing. */
    private final CellMemo<Land> lands;

    /**
     * How far any channel point, mouth or drainage lake cell can lie from the centre of a cell its
     * continent owns, beyond the grid cells themselves: the largest meander offset. Course points
     * lie within their cells, a mouth in the marine cell beside the last own cell, junctions on
     * another course of the same network, and a lake's cells and ring within two cells of land.
     */
    private final double strayBlocks;

    /** Whether queries skip continents whose own land is too far to matter (checks turn it off). */
    private boolean pruning = true;

    /** Heap of networks past which preparation declines (demand still builds them). */
    private final long preparedBytes;

    private final ThreadLocal<ContinentalOutlineMap.CellScratch> query =
            ThreadLocal.withInitial(() -> new ContinentalOutlineMap.CellScratch());

    /** Builds the hydrology plans of owner cells, given as (x, z) pairs, before a scan reads them. */
    interface Plans {
        void prepare(int[] cells, int count);
    }

    /**
     * {@code receiving} gives the water level of a network lake or route at a column, or NaN:
     * streams that reach it end there. It reads the hydrology plan of the column's owner cell,
     * {@code planBlocks} wide, which {@code plans} builds ahead of a scan.
     */
    Drainage(
            long seed,
            JsonObject j,
            TerrainHeightReference heights,
            IntentSampler intent,
            ContinentalMap continents,
            ContinentalOutlineMap outline,
            DoubleBinaryOperator receiving,
            int planBlocks,
            Plans plans,
            BuildPool pool,
            long preparedBytes,
            double bankScale,
            double maxCut,
            double estuaryLength,
            double estuaryFlare) {
        this.seed = SeededNoise.mix(seed ^ 0x445241494e414745L);
        this.heights = heights;
        this.intent = intent;
        this.continents = continents;
        this.outline = outline;
        this.receiving = receiving;
        this.planBlocks = planBlocks;
        this.plans = plans;
        this.pool = pool;
        this.preparedBytes = preparedBytes;
        this.bankScale = bankScale;
        this.maxCut = maxCut;
        this.estuaryLength = estuaryLength;
        this.estuaryFlare = estuaryFlare;
        cellBase = Rules.number(j, "cellBlocks", 8, 256);
        maximumCells = (int) Rules.number(j, "maximumCellsPerSide", 32, 4096);
        JsonObject r = j.getAsJsonObject("routingRelief");
        relief = Rules.number(r, "amplitudeBlocks", 0, 64);
        JsonArray waves = r.getAsJsonArray("wavelengthBlocks"),
                weights = r.getAsJsonArray("weights");
        if (waves.size() != weights.size() || waves.size() == 0)
            throw new IllegalStateException("Range: routingRelief");
        reliefWave = new double[waves.size()];
        reliefWeight = new double[waves.size()];
        octaves = new SeededNoise[waves.size()];
        for (int i = 0; i < waves.size(); i++) {
            reliefWave[i] = waves.get(i).getAsDouble();
            reliefWeight[i] = weights.get(i).getAsDouble();
            if (!(reliefWave[i] >= cellBase) || !(reliefWeight[i] >= 0))
                throw new IllegalStateException("Range: routingRelief");
            octaves[i] = new SeededNoise(SeededNoise.mix(this.seed + i * 0x9e3779b97f4a7c15L));
        }
        JsonObject f = j.getAsJsonObject("runoff");
        runoffDry = Rules.number(f, "dryMoisture", 0, 1);
        runoffSpan = Rules.number(f, "moistureSpan", .01, 2);
        runoffMin = Rules.number(f, "minimum", 0, 4);
        runoffMax = Rules.number(f, "maximum", runoffMin, 8);
        channelArea = Rules.number(j, "channelAreaCells", 1, 10000);
        JsonObject w = j.getAsJsonObject("widthBlocks");
        widthHead = Rules.number(w, "head", 1, 16);
        widthPerRoot = Rules.number(w, "perRootSquareKilometre", 0, 256);
        widthMax = Rules.number(w, "maximum", widthHead, 256);
        JsonObject d = j.getAsJsonObject("depthBlocks");
        depthHead = Rules.number(d, "head", 1, 16);
        depthPerRoot = Rules.number(d, "perRootSquareKilometre", 0, 64);
        depthMax = Rules.number(d, "maximum", depthHead, 64);
        riverWidth = Rules.number(j, "riverWidthBlocks", widthHead, widthMax);
        valleyRatio = Rules.number(j, "valleyInCutDepths", 0, 8);
        valleyCap = Rules.number(j, "streamValleyMaximumBlocks", 0, 512);
        JsonObject lk = j.getAsJsonObject("lakes");
        lakeOutletCut = Rules.number(lk, "outletCutBlocks", 0, 64);
        lakeMinCells = (int) Rules.number(lk, "minimumCells", 1, 4096);
        lakeBank = Rules.number(lk, "bankBlocks", 0, 32);
        lakeHold = Rules.number(lk, "holdBlocks", lakeBank, 64);
        passes = (int) Rules.number(j, "smoothingPasses", 0, 4);
        JsonObject m = j.getAsJsonObject("meanders");
        meanderWaves = Rules.number(m, "wavelengthInWidths", 2, 64);
        minimumWave = Rules.number(m, "minimumWavelengthBlocks", 4, 1024);
        amplitude = Rules.number(m, "amplitudeInWavelengths", 0, 1);
        flatGradient = Rules.number(m, "flatGradient", 0, 1);
        steepGradient = Rules.number(m, "steepGradient", flatGradient + 1e-6, 1);
        skew = Rules.number(m, "skew", 0, .5);
        step = Rules.number(m, "stepBlocks", 1, 16);
        wanderBlocks = Rules.number(m, "wanderBlocks", 16, 4096);
        wander = new SeededNoise(SeededNoise.mix(this.seed ^ 0x4d45414e44455253L));
        JsonObject pools = j.getAsJsonObject("pools");
        poolDrop = Rules.number(pools, "dropBlocks", 1, 16);
        poolWidths = Rules.number(pools, "minimumInWidths", 1, 64);
        poolMinimum = Rules.number(pools, "minimumBlocks", 2, 1024);
        riffleRun = Rules.number(pools, "riffleBlocksPerDrop", 1, 16);
        JsonObject bars = j.getAsJsonObject("bars");
        sandGradient = Rules.number(bars, "sandBelowGradient", 0, 1);
        pointBar = Rules.number(bars, "pointBarStrength", 0, 1);
        JsonObject beds = j.getAsJsonObject("beds");
        patchWave = Rules.number(beds, "patchWavelengthBlocks", 4, 512);
        gravelBelow = Rules.number(beds, "gravelBelow", -1, 1);
        clayAbove = Rules.number(beds, "clayAbove", gravelBelow, 1);
        steepSandAbove = Rules.number(beds, "steepSandAbove", -1, 1);
        clayDepth = Rules.number(beds, "clayCoreFromDepthBlocks", 1, 64);
        clayCore = Rules.number(beds, "clayCoreShareOfBed", 0, 1);
        patches = new SeededNoise(SeededNoise.mix(this.seed ^ 0x4245445041544348L));
        lipNoise = new SeededNoise(SeededNoise.mix(this.seed ^ 0x4c49505348415045L));
        JsonObject graded = j.getAsJsonObject("grade");
        riverGrade = Rules.number(graded, "riverMaximum", 0, 1);
        streamGrade = Rules.number(graded, "streamMaximum", riverGrade, 4);
        incision = Rules.number(graded, "incisionBlocks", 0, 64);
        reflectiveFlare = Rules.number(j, "reflectiveFlareShare", 0, 1);
        falls = new Falls(j.getAsJsonObject("falls"));
        JsonObject braids = j.getAsJsonObject("braids");
        braidStart = Rules.number(braids, "fromWidthBlocks", 1, 256);
        braidFull = Rules.number(braids, "fullWidthBlocks", braidStart + .001, 512);
        braidSpan = Rules.number(braids, "bedInWidths", 0, 16);
        braidCold = Rules.number(braids, "coldBelowCelsius", -50, 50);
        braidDry = Rules.number(braids, "dryBelowMoisture", 0, 1);
        JsonArray grade = braids.getAsJsonArray("gradientRange");
        braidLow = grade.get(0).getAsDouble();
        braidHigh = grade.get(1).getAsDouble();
        if (!(braidHigh > braidLow && braidLow >= 0))
            throw new IllegalStateException("Range: braids");
        braidChannels = (int) Rules.number(braids, "channels", 2, 8);
        braidWave = Rules.number(braids, "wavelengthInBeds", 1, 64);
        binBlocks = Rules.number(j, "binBlocks", 16, 1024);
        memo = new CellMemo<>((int) Rules.number(j, "continentMemo", 4, 4096));
        lands = new CellMemo<>(memo.capacity());
        // The farthest a channel's water, bank or valley reaches beyond its centreline.
        double widest = widthMax * .5 * Math.max(estuaryFlare, 1 + braidSpan);
        reach = widest * (1 + 2 * bankScale) + 2 + Math.max(valleyCap, valleyRatio * maxCut);
        // meander: offset = amplitude * wave * flat * strength * fade * (sin + skew sin 3), where
        // flat, strength and fade are at most 1, and wave = max(minimumWave, meanderWaves * width)
        // * (1 + .3 drift) with |drift| <= 1 and width at most twice the widest bed.
        strayBlocks =
                amplitude
                        * Math.max(minimumWave, meanderWaves * 2 * widest)
                        * 1.3
                        * (1 + Math.abs(skew));
    }

    /**
     * The channel whose bed holds a column (its water, or a braided reach's gravel bar), else the
     * nearest one whose bank or valley reaches it (a point bar inside a bend names its material);
     * null for none. {@code mouth} receives the river-mouth weight (1 at a river's ocean mouth, 0
     * at {@code mouthRadius}).
     */
    Hit nearest(double x, double z, Hit wet, Hit near, double mouthRadius, double[] mouth) {
        ContinentalOutlineMap.CellScratch q = query.get();
        // Candidates come from the support within reach, as before; a network is kept while its
        // channels or a mouth (within a cell of its land) could lie within reach or mouthRadius.
        int cells = candidates(x, z, reach, Math.max(reach, mouthRadius), q);
        prepare(q, cells);
        double wetScore = Double.POSITIVE_INFINITY, nearScore = Double.POSITIVE_INFINITY;
        double levee = Double.NEGATIVE_INFINITY;
        mouth[0] = 0;
        for (int k = 0; k < cells; k++) {
            Network n = network(q.cells[2 * k], q.cells[2 * k + 1]);
            if (mouthRadius > 0)
                for (int m = 0; m < n.mouths.length; m += 2) {
                    double d = Rules.hypot(x - n.mouths[m], z - n.mouths[m + 1]);
                    if (d < mouthRadius)
                        mouth[0] = Math.max(mouth[0], 1 - Rules.smooth(d / mouthRadius));
                }
            int bin = n.bin(x, z), runs = bin < 0 ? -1 : n.refs.occupied(bin);
            if (runs >= 0)
                for (int r = n.refs.firstRun(runs); r < n.refs.endRun(runs); r++)
                    for (int ref = n.refs.start[r], last = ref + n.refs.count[r];
                            ref < last;
                            ref++) {
                        Channel c = n.channels[ref >>> 16];
                        int i = ref & 0xffff;
                        double vx = c.x[i + 1] - c.x[i], vz = c.z[i + 1] - c.z[i];
                        double length2 = vx * vx + vz * vz;
                        if (length2 == 0) continue;
                        double t =
                                Math.max(
                                        0,
                                        Math.min(
                                                1,
                                                ((x - c.x[i]) * vx + (z - c.z[i]) * vz) / length2));
                        double dist = Rules.hypot(x - c.x[i] - t * vx, z - c.z[i] - t * vz);
                        double radius = lerp(c.radius, i, t), braid = c.braid(i, t);
                        double bed = radius * (1 + braid * braidSpan);
                        // Signed distance across the course, along the normal that meanders offset
                        // by.
                        double length = Math.sqrt(length2);
                        double lateral = ((z - c.z[i]) * vx - (x - c.x[i]) * vz) / length;
                        // About a step's lip, its side of the lip and its plunge pool decide.
                        int step = c.stepNear(i);
                        double[] lip = step < 0 ? null : lipScratch.get();
                        if (lip != null) place(c, step, x, z, lip);
                        // Its side of the lip decides a column within 1.5 radii of the lip's axis;
                        // farther out the course's own level does, as anywhere.
                        boolean axis = lip != null && Math.abs(lip[1]) <= 1.5 * c.steps[step + 5];
                        if (lip != null) {
                            if (axis && dist - bed <= LEVEE)
                                levee = Math.max(levee, c.steps[step + (lip[0] < 1 ? 1 : 2)]);
                            else if (dist - bed <= LEVEE) {
                                double up = t * length - 2;
                                levee =
                                        Math.max(
                                                levee,
                                                up >= 0
                                                        ? lerp(c.level, i, up / length)
                                                        : c.level[Math.max(0, i - 1)]);
                            }
                            // Ground beside the plunge pool, on either side of the lip, holds it.
                            if ((lip[2] - 1) * lip[3] <= LEVEE)
                                levee = Math.max(levee, c.steps[step + 2]);
                            if (lip[0] >= 0 && lip[2] < 1) {
                                // In the plunge pool: the water below, deepest under the curtain.
                                if (lip[2] < wetScore) {
                                    wetScore = lip[2];
                                    int foot = (int) c.steps[step] + 1;
                                    double deep =
                                            c.depth[foot]
                                                    + falls.poolDepth(
                                                                    c.steps[step + 1]
                                                                            - c.steps[step + 2])
                                                            * (1 - lip[2] * lip[2]);
                                    wet.set(c, lip[2] * lip[3], lip[3], c.steps[step + 2], deep);
                                    wet.bed = bed(x, z, 0, c.gradient[foot], deep, lip[2]);
                                    wet.wet = true;
                                    curtain(c, step, x, z, lip, wet);
                                }
                                continue;
                            }
                        } else if (dist - bed <= LEVEE) {
                            // Water beside a column may stand a riffle's step higher than at its
                            // nearest
                            // point: take the level two blocks upstream.
                            double up = t * length - 2;
                            levee =
                                    Math.max(
                                            levee,
                                            up >= 0
                                                    ? lerp(c.level, i, up / length)
                                                    : c.level[Math.max(0, i - 1)]);
                        }
                        if (dist <= bed) {
                            double score = dist / bed;
                            if (score >= wetScore) continue;
                            wetScore = score;
                            // A riffle runs shallow over gravel.
                            double riffle = c.riffle(i, t), depth = lerp(c.depth, i, t);
                            wet.set(
                                    c,
                                    dist,
                                    bed,
                                    lerp(c.level, i, t),
                                    depth - (depth - 1) * riffle);
                            wet.bed = bed(x, z, riffle, lerp(c.gradient, i, t), depth, score);
                            if (braid < .05) {
                                wet.wet = true;
                                wet.spill =
                                        spill(
                                                c,
                                                i,
                                                t * length,
                                                vx / length,
                                                vz / length,
                                                lateral,
                                                bed);
                                if (axis) {
                                    wet.level = c.steps[step + (lip[0] < 0 ? 1 : 2)];
                                    curtain(c, step, x, z, lip, wet);
                                }
                                continue;
                            }
                            // A braided reach: a few shallow channels weave across a gravel bed
                            // whose
                            // bars stand at the water's level.
                            double sub = Math.max(1, radius * (1 - .5 * braid));
                            double weave = c.weave(i, t);
                            for (int b = 0; b < braidChannels && !wet.wet; b++) {
                                long h = SeededNoise.mix(c.id + (b + 1) * 0x9e3779b97f4a7c15L);
                                double centre =
                                        (bed - sub)
                                                * StrictMath.sin(
                                                        2
                                                                * Math.PI
                                                                * (weave / (1 + .4 * b)
                                                                        + SeededNoise.unit(h)));
                                wet.wet = Math.abs(lateral - centre) <= sub;
                            }
                            if (wet.wet) {
                                wet.spill =
                                        spill(
                                                c,
                                                i,
                                                t * length,
                                                vx / length,
                                                vz / length,
                                                lateral,
                                                bed);
                                wet.distance = 0;
                                wet.depth = 1;
                                // Braided channels run over gravel, with sand where they slacken.
                                wet.bed = bed(x, z, 0, sandGradient, 1, 1);
                            } else wet.bar = Hydro.Bed.GRAVEL;
                        } else {
                            double beyond = dist - bed;
                            double head = lerp(c.level, i, t), span = bed;
                            if (lip != null) {
                                // The face follows the lip around its pool: ground above it
                                // banks to the water above, ground below to the water below.
                                head = c.steps[step + (lip[0] < 0 ? 1 : 2)];
                                if ((lip[2] - 1) * lip[3] < beyond) {
                                    beyond = (lip[2] - 1) * lip[3];
                                    span = lip[3];
                                }
                            }
                            if (beyond >= nearScore) continue;
                            nearScore = beyond;
                            near.set(c, span + beyond, span, head, lerp(c.depth, i, t));
                            // A point bar on the inside of a bend: sand where the channel runs
                            // gently,
                            // gravel where it runs steeper.
                            double bar = c.bar(i, t);
                            if (Math.abs(bar) >= pointBar
                                    && beyond < 2 * radius
                                    && Math.signum(lateral) == Math.signum(bar))
                                near.bar =
                                        lerp(c.gradient, i, t) < sandGradient
                                                ? Hydro.Bed.SAND
                                                : Hydro.Bed.GRAVEL;
                        }
                    }
        }
        Hit hit = wetScore <= 1 ? wet : nearScore < Double.POSITIVE_INFINITY ? near : null;
        if (hit != null) hit.levee = levee;
        return hit;
    }

    /**
     * A wet column's bed: gravel on a riffle; on a steep bed gravel with sand patches; on a gentle
     * one sand, with gravel and clay patches from a seeded field about patchWavelengthBlocks across
     * and clay in the core of a deep pool, where the slowest water drops the finest sediment.
     */
    Hydro.Bed bed(double x, double z, double riffle, double gradient, double depth, double across) {
        if (riffle > .5) return Hydro.Bed.GRAVEL;
        double patch = patches.sample(x / patchWave, z / patchWave);
        if (gradient >= sandGradient)
            return patch > steepSandAbove ? Hydro.Bed.SAND : Hydro.Bed.GRAVEL;
        if (patch < gravelBelow) return Hydro.Bed.GRAVEL;
        if (patch > clayAbove || depth >= clayDepth && across < clayCore) return Hydro.Bed.CLAY;
        return Hydro.Bed.SAND;
    }

    /**
     * The highest water among a wet column's four neighbours inside the same bed that stands above
     * its own (MIN_VALUE for none): where the course steps down, the higher water would pour over
     * the step. Each neighbour reads the course's level at its own place along it.
     */
    private static int spill(
            Channel c, int i, double along, double ux, double uz, double lateral, double bed) {
        int own = (int) Math.floor(levelAlong(c, i, along)), best = Integer.MIN_VALUE;
        for (int k = 0; k < 4; k++) {
            int ox = k == 0 ? 1 : k == 1 ? -1 : 0, oz = k == 2 ? 1 : k == 3 ? -1 : 0;
            if (Math.abs(lateral + oz * ux - ox * uz) > bed) continue;
            int level = (int) Math.floor(levelAlong(c, i, along + ox * ux + oz * uz));
            if (level > own) best = Math.max(best, level);
        }
        return best;
    }

    /** A course's level {@code along} blocks past its point i, walking into neighbouring segments. */
    private static double levelAlong(Channel c, int i, double along) {
        int last = c.x.length - 2;
        double length = Rules.hypot(c.x[i + 1] - c.x[i], c.z[i + 1] - c.z[i]);
        while (along < 0 && i > 0) {
            i--;
            length = Rules.hypot(c.x[i + 1] - c.x[i], c.z[i + 1] - c.z[i]);
            along += length;
        }
        while (along > length && i < last) {
            along -= length;
            i++;
            length = Rules.hypot(c.x[i + 1] - c.x[i], c.z[i + 1] - c.z[i]);
        }
        return lerp(c.level, i, length > 0 ? Math.max(0, Math.min(1, along / length)) : 0);
    }

    private static double lerp(double[] a, int i, double t) {
        return a[i] + t * (a[i + 1] - a[i]);
    }

    /** The values from {@code start} while below {@code end}, each the last plus {@code step}. */
    private static double[] steps(double start, double end, double step) {
        int n = 0;
        for (double v = start; v < end; v += step) n++;
        double[] out = new double[n];
        int i = 0;
        for (double v = start; v < end; v += step) out[i++] = v;
        return out;
    }

    /**
     * Distance outside every river's bed, bank and reserved valley (streams reserve nothing),
     * capped at {@code clearance}.
     */
    double clearance(double x, double z, double clearance) {
        ContinentalOutlineMap.CellScratch q = query.get();
        int cells = candidates(x, z, clearance + reach, q);
        prepare(q, cells);
        for (int k = 0; k < cells; k++) {
            Network n = network(q.cells[2 * k], q.cells[2 * k + 1]);
            if (n.lakes != null) clearance = lakeClearance(n.lakes, x, z, clearance);
            if (n.channels.length == 0) continue;
            // River segments are binned by their support; scan only the bins within reach.
            int ax = (int) Math.floor((x - clearance - n.originX) / n.bin);
            int bx = (int) Math.floor((x + clearance - n.originX) / n.bin);
            int az = (int) Math.floor((z - clearance - n.originZ) / n.bin);
            int bz = (int) Math.floor((z + clearance - n.originZ) / n.bin);
            for (int zz = Math.max(0, az); zz <= Math.min(n.binsZ - 1, bz); zz++)
                for (int xx = Math.max(0, ax); xx <= Math.min(n.bins - 1, bx); xx++)
                    for (int runs = n.rivers.occupied(zz * n.bins + xx),
                                    r = runs < 0 ? 0 : n.rivers.firstRun(runs),
                                    end = runs < 0 ? 0 : n.rivers.endRun(runs);
                            r < end;
                            r++)
                        for (int ref = n.rivers.start[r], last = ref + n.rivers.count[r];
                                ref < last;
                                ref++) {
                            Channel c = n.channels[ref >>> 16];
                            int i = ref & 0xffff;
                            double support =
                                    Math.max(
                                                            c.radius[i]
                                                                    * (1 + c.braid(i) * braidSpan),
                                                            c.radius[i + 1]
                                                                    * (1
                                                                            + c.braid(i + 1)
                                                                                    * braidSpan))
                                                    * (1 + bankScale)
                                            + 2
                                            + Math.max(c.valley(i), c.valley(i + 1));
                            double vx = c.x[i + 1] - c.x[i], vz = c.z[i + 1] - c.z[i];
                            double length2 = vx * vx + vz * vz;
                            double t =
                                    length2 == 0
                                            ? 0
                                            : Math.max(
                                                    0,
                                                    Math.min(
                                                            1,
                                                            ((x - c.x[i]) * vx + (z - c.z[i]) * vz)
                                                                    / length2));
                            clearance =
                                    Math.min(
                                            clearance,
                                            Rules.hypot(x - c.x[i] - t * vx, z - c.z[i] - t * vz)
                                                    - support);
                        }
        }
        return clearance;
    }

    /** Tools: the continents whose support reaches a column, as cell pairs (x, z). */
    long[] continents(double x, double z) {
        ContinentalOutlineMap.CellScratch q = query.get();
        int n = outline.continentCells(x, z, 0, q);
        return Arrays.copyOf(q.cells, 2 * n);
    }

    /**
     * Tools: one continent's falls and cascades, each as {x, z, upper level, lower level, cause
     * ordinal, 1 for an icefall, radius at the lip, 1 on a river, downstream x and z (unit)}.
     */
    List<double[]> steps(long gx, long gz) {
        List<double[]> out = new ArrayList<>();
        for (Channel c : network(gx, gz).channels)
            for (int k = 0; c.steps != null && k < c.steps.length; k += STEP) {
                int i = (int) c.steps[k];
                int a = Math.max(0, i - 2), b = Math.min(c.x.length - 1, i + 3);
                double dx = c.x[b] - c.x[a],
                        dz = c.z[b] - c.z[a],
                        d = Math.max(1e-9, Rules.hypot(dx, dz));
                out.add(
                        new double[] {
                            c.x[i],
                            c.z[i],
                            c.steps[k + 1],
                            c.steps[k + 2],
                            c.steps[k + 3],
                            c.steps[k + 4],
                            c.steps[k + 5],
                            c.river ? 1 : 0,
                            dx / d,
                            dz / d
                        });
            }
        return out;
    }

    /**
     * Tools: one continent's channels, each as {x, z, level, radius, gradient, braid, riffle}
     * arrays (copies), with the river flag as the sign of the first radius (negative for streams).
     */
    List<double[][]> channels(long gx, long gz) {
        List<double[][]> out = new ArrayList<>();
        for (Channel c : network(gx, gz).channels) {
            double[] radius = c.radius.clone();
            if (!c.river) radius[0] = -radius[0];
            out.add(
                    new double[][] {
                        c.x.clone(),
                        c.z.clone(),
                        c.level.clone(),
                        radius,
                        c.gradient.clone(),
                        c.braidCopy(),
                        c.riffleCopy()
                    });
        }
        return out;
    }

    private volatile RegionalStore regionalStore;

    /** Initialization-only: binds the kept climate draw before its context is published. */
    void useStore(RegionalStore store) {
        if (store == null || regionalStore != null)
            throw new IllegalStateException("Drainage store must be bound once");
        regionalStore = store;
    }

    private Network network(long gx, long gz) {
        int ix = (int) gx, iz = (int) gz;
        return memo.get(
                ix,
                iz,
                () -> {
                    RegionalStore store = regionalStore;
                    if (store != null) {
                        Network loaded = store.get("drainage", ix, iz, NETWORK_CODEC);
                        if (loaded != null) return loaded;
                    }
                    Network built = build(gx, gz);
                    if (store != null) store.put("drainage", ix, iz, built, NETWORK_CODEC);
                    return built;
                });
    }

    /**
     * A continent's own and marine cells on its network grid, decided by the same continental
     * samples at the same points as {@link #build} (which takes full samples only at own cells),
     * with an 8 x 8-cell summary of own cells for distance queries.
     */
    private static final class Land {
        static final Land NONE = new Land(1, 0, 0, 0, 0, new long[0], new long[0], new long[0]);
        private static final int BLOCK = 8;
        final double cell;
        final int x0, z0, nx, nz;
        private final long[] own, marine, blocks;

        Land(
                double cell,
                int x0,
                int z0,
                int nx,
                int nz,
                long[] own,
                long[] marine,
                long[] blocks) {
            this.cell = cell;
            this.x0 = x0;
            this.z0 = z0;
            this.nx = nx;
            this.nz = nz;
            this.own = own;
            this.marine = marine;
            this.blocks = blocks;
        }

        boolean owns(int k) {
            return (own[k >>> 6] & 1L << k) != 0;
        }

        boolean marine(int k) {
            return (marine[k >>> 6] & 1L << k) != 0;
        }

        private boolean owns(int i, int j) {
            return owns(j * nx + i);
        }

        private boolean blockOwns(int bi, int bj) {
            int k = bj * ((nx + BLOCK - 1) / BLOCK) + bi;
            return (blocks[k >>> 6] & 1L << k) != 0;
        }

        /** Whether an own cell's centre lies within {@code radius} of (x, z). */
        boolean within(double x, double z, double radius) {
            if (nx == 0) return false;
            int i0 = Math.max(0, (int) Math.floor((x - radius) / cell) - x0);
            int i1 = Math.min(nx - 1, (int) Math.floor((x + radius) / cell) - x0);
            int j0 = Math.max(0, (int) Math.floor((z - radius) / cell) - z0);
            int j1 = Math.min(nz - 1, (int) Math.floor((z + radius) / cell) - z0);
            double r2 = radius * radius;
            for (int bj = j0 / BLOCK; bj <= j1 / BLOCK; bj++)
                for (int bi = i0 / BLOCK; bi <= i1 / BLOCK; bi++) {
                    if (!blockOwns(bi, bj)) continue;
                    for (int j = Math.max(j0, bj * BLOCK);
                            j <= Math.min(j1, bj * BLOCK + BLOCK - 1);
                            j++)
                        for (int i = Math.max(i0, bi * BLOCK);
                                i <= Math.min(i1, bi * BLOCK + BLOCK - 1);
                                i++) {
                            if (!owns(i, j)) continue;
                            double dx = (x0 + i + .5) * cell - x, dz = (z0 + j + .5) * cell - z;
                            if (dx * dx + dz * dz <= r2) return true;
                        }
                }
            return false;
        }
    }

    private Land land(long gx, long gz) {
        return lands.get((int) gx, (int) gz, () -> buildLand(gx, gz));
    }

    private Land buildLand(long gx, long gz) {
        Grid g = grid(gx, gz);
        if (g == null) return Land.NONE;
        int nx = g.nx, nz = g.nz, bx = (nx + Land.BLOCK - 1) / Land.BLOCK;
        int by = (nz + Land.BLOCK - 1) / Land.BLOCK;
        long[] own = new long[(nx * nz + 63) >>> 6], blocks = new long[(bx * by + 63) >>> 6];
        long[] marine = new long[own.length];
        boolean[][] rows = new boolean[nz][], seas = new boolean[nz][];
        pool.forEach(
                nz,
                j -> {
                    ContinentalMap.Ownership c = new ContinentalMap.Ownership();
                    boolean[] row = new boolean[nx], sea = new boolean[nx];
                    for (int i = 0; i < nx; i++) {
                        continents.ownership((g.x0 + i + .5) * g.cell, (g.z0 + j + .5) * g.cell, c);
                        sea[i] = c.marine;
                        row[i] = !c.marine && c.owner == g.owner;
                    }
                    rows[j] = row;
                    seas[j] = sea;
                });
        for (int j = 0; j < nz; j++)
            for (int i = 0; i < nx; i++) {
                int k = j * nx + i;
                if (seas[j][i]) marine[k >>> 6] |= 1L << k;
                if (rows[j][i]) {
                    int b = (j / Land.BLOCK) * bx + i / Land.BLOCK;
                    own[k >>> 6] |= 1L << k;
                    blocks[b >>> 6] |= 1L << b;
                }
            }
        return new Land(g.cell, g.x0, g.z0, nx, nz, own, marine, blocks);
    }

    /** Tools: whether queries skip continents whose land cannot reach them (on by default). */
    void pruning(boolean on) {
        pruning = on;
    }

    /**
     * The query's continent cells: the support query within {@code margin}, keeping only
     * continents with an own cell centre within margin plus the stray bound plus three cells (the
     * cell itself and a mouth's or a lake ring's neighbour). A skipped network holds nothing
     * within margin, so the query's result is unchanged, and its continent's hydrology is never
     * built for this column.
     */
    private int candidates(double x, double z, double margin, ContinentalOutlineMap.CellScratch q) {
        return candidates(x, z, margin, margin, q);
    }

    /** As above, keeping networks whose land lies within {@code reachable} of the column. */
    private int candidates(
            double x,
            double z,
            double margin,
            double reachable,
            ContinentalOutlineMap.CellScratch q) {
        int cells = outline.continentCells(x, z, margin, q);
        if (!pruning || cells == 0) return cells;
        int missing = 0;
        for (int k = 0; k < cells; k++)
            if (!lands.holds((int) q.cells[2 * k], (int) q.cells[2 * k + 1])) missing++;
        if (missing > 1) {
            long[] pairs = Arrays.copyOf(q.cells, 2 * cells);
            pool.forEach(cells, k -> land(pairs[2 * k], pairs[2 * k + 1]));
        }
        int kept = 0;
        for (int k = 0; k < cells; k++) {
            long cx = q.cells[2 * k], cz = q.cells[2 * k + 1];
            Land l = land(cx, cz);
            if (!l.within(x, z, reachable + strayBlocks + 3 * l.cell)) continue;
            q.cells[2 * kept] = cx;
            q.cells[2 * kept + 1] = cz;
            kept++;
        }
        return kept;
    }

    /**
     * Builds the networks of a query's continent cells together when more than one is missing,
     * so a column waits for the slowest build instead of their sum (timing only).
     */
    private void prepare(ContinentalOutlineMap.CellScratch q, int cells) {
        int missing = 0;
        for (int k = 0; k < cells; k++)
            if (!memo.holds((int) q.cells[2 * k], (int) q.cells[2 * k + 1])) missing++;
        if (missing < 2) return;
        long[] pairs = Arrays.copyOf(q.cells, 2 * cells);
        pool.forEach(cells, k -> network(pairs[2 * k], pairs[2 * k + 1]));
    }

    /** The hydrology owner cells of a grid's own cells, as (x, z) pairs. */
    private int[] planCells(boolean[] own, int nx, int x0, int z0, double cell) {
        Set<Long> cells = new LinkedHashSet<>();
        long last = Long.MIN_VALUE;
        for (int k = 0; k < own.length; k++) {
            if (!own[k]) continue;
            int cx = planCell((x0 + k % nx + .5) * cell), cz = planCell((z0 + k / nx + .5) * cell);
            long key = ((long) cx << 32) ^ (cz & 0xffffffffL);
            // A row's own cells mostly share one owner cell; skip the set for repeats.
            if (key != last) cells.add(key);
            last = key;
        }
        int[] out = new int[2 * cells.size()];
        int k = 0;
        for (long c : cells) {
            out[k++] = (int) (c >> 32);
            out[k++] = (int) c;
        }
        return out;
    }

    private int planCell(double v) {
        return (int) Math.floor(v / planBlocks);
    }

    /**
     * Preparation ahead of demand: builds the networks of the continents within {@code margin} of
     * a column. Declines (false) once the memo holds half its capacity or networks of {@code
     * preparedBytes}, so preparation never evicts what demand needs (timing only).
     */
    boolean prepareAround(double x, double z, double margin) {
        RegionalStore store = regionalStore;
        if (store != null) {
            bakeAround(x, z, margin, store);
            return true;
        }
        long[] held = new long[2];
        memo.forEachHeld(
                n -> {
                    held[0]++;
                    held[1] += n.bytes;
                });
        if (held[0] > memo.capacity() / 2 || held[1] > preparedBytes) return false;
        ContinentalOutlineMap.CellScratch q = query.get();
        int cells = candidates(x, z, margin, q);
        long[] pairs = Arrays.copyOf(q.cells, 2 * cells);
        pool.forEach(cells, k -> network(pairs[2 * k], pairs[2 * k + 1]));
        return true;
    }

    /** Whether preparation bakes networks to the regional store instead of the memory memo. */
    boolean bakes() {
        return regionalStore != null;
    }

    /**
     * Preparation with a regional store: builds each candidate network neither held in memory nor
     * stored, and writes it to the store without keeping it in the memo, so preparation never
     * displaces what demand holds and its reach is bounded by disk instead of heap. Demand loads a
     * baked network from the store. A network demand builds at the same moment is built twice,
     * which changes only time.
     */
    private void bakeAround(double x, double z, double margin, RegionalStore store) {
        ContinentalOutlineMap.CellScratch q = query.get();
        // Queries within margin ask at most their own reach beyond it.
        int cells = candidates(x, z, margin + reach, q);
        long[] pairs = Arrays.copyOf(q.cells, 2 * cells);
        pool.forEach(
                cells,
                k -> {
                    long gx = pairs[2 * k], gz = pairs[2 * k + 1];
                    int ix = (int) gx, iz = (int) gz;
                    if (memo.holds(ix, iz) || store.contains("drainage", ix, iz, NETWORK_CODEC))
                        return;
                    store.put("drainage", ix, iz, build(gx, gz), NETWORK_CODEC);
                });
    }

    /** Routing relief at a column: gentle multi-scale relief that gathers flats into valleys. */
    private double relief(double x, double z) {
        double v = 0;
        for (int i = 0; i < octaves.length; i++)
            v += reliefWeight[i] * octaves[i].sample(x / reliefWave[i], z / reliefWave[i]);
        return relief * v;
    }

    /**
     * A grid cell's channel point, x ({@code axis} 0) or z: a seeded spot within the middle 70% of
     * the cell, so channels stop following the grid's eight directions.
     */
    private double point(int i, int j, int axis, double cell) {
        long h = SeededNoise.mix(SeededNoise.cell(seed, i, j) + axis * 0x9e3779b97f4a7c15L);
        return ((axis == 0 ? i : j) + .15 + .7 * SeededNoise.unit(h)) * cell;
    }

    /** Rain-weighted area a cell contributes, from its moisture. */
    private double runoff(double moisture) {
        return Math.max(runoffMin, Math.min(runoffMax, (moisture - runoffDry) / runoffSpan));
    }

    /**
     * A continent's network grid: owner, its land box (refined by the coarse scan), cell size,
     * stream head and the cells' index box.
     */
    private record Grid(
            long owner, double[] box, double cell, double head, int x0, int z0, int nx, int nz) {}

    /** The grid a continent's network is built on, or null when the continent holds no land. */
    private Grid grid(long gx, long gz) {
        ContinentalOutlineMap.CellScratch q = new ContinentalOutlineMap.CellScratch();
        double[] box = new double[4];
        long owner = outline.continentBounds(gx, gz, q, box);
        // The support is a loose bound: a coarse scan finds the continent's own land, and the fine
        // grid covers that with two coarse cells to spare.
        // In larger worlds (a larger layout) the scan coarsens with the support.
        double coarse = Math.max(4 * cellBase, (box[2] - box[0]) / COARSE_CELLS);
        // The scan's points, accumulated as they always were; only the continental map decides
        // land and owner, so the scan reads nothing else. Rows run in parallel: each point is a
        // pure function, and the land box is their minimum and maximum, in any order.
        double[] xs = steps((Math.floor(box[0] / coarse) + .5) * coarse, box[2], coarse);
        double[] zs = steps((Math.floor(box[1] / coarse) + .5) * coarse, box[3], coarse);
        double[][] rows = new double[zs.length][];
        pool.forEach(
                zs.length,
                r -> {
                    ContinentalMap.Ownership c = new ContinentalMap.Ownership();
                    double x0 = Double.POSITIVE_INFINITY, x1 = Double.NEGATIVE_INFINITY;
                    for (double px : xs) {
                        continents.ownership(px, zs[r], c);
                        if (c.marine || c.owner != owner) continue;
                        x0 = Math.min(x0, px);
                        x1 = Math.max(x1, px);
                    }
                    rows[r] = x0 <= x1 ? new double[] {x0, x1} : null;
                });
        double lx0 = Double.POSITIVE_INFINITY, lz0 = Double.POSITIVE_INFINITY;
        double lx1 = Double.NEGATIVE_INFINITY, lz1 = Double.NEGATIVE_INFINITY;
        for (int r = 0; r < zs.length; r++) {
            if (rows[r] == null) continue;
            lx0 = Math.min(lx0, rows[r][0]);
            lx1 = Math.max(lx1, rows[r][1]);
            lz0 = Math.min(lz0, zs[r]);
            lz1 = Math.max(lz1, zs[r]);
        }
        if (lx0 > lx1) return null;
        box[0] = Math.max(box[0], lx0 - 2 * coarse);
        box[1] = Math.max(box[1], lz0 - 2 * coarse);
        box[2] = Math.min(box[2], lx1 + 2 * coarse);
        box[3] = Math.min(box[3], lz1 + 2 * coarse);
        // The fine grid spans at most maximumCellsPerSide cells; a coarser grid keeps the head
        // area the same in blocks, so streams are as dense in every world size.
        double cell = Math.max(cellBase, Math.max(box[2] - box[0], box[3] - box[1]) / maximumCells);
        double head = Math.max(1, channelArea * (cellBase / cell) * (cellBase / cell));
        int x0 = (int) Math.floor(box[0] / cell), z0 = (int) Math.floor(box[1] / cell);
        int nx = (int) Math.floor(box[2] / cell) - x0 + 1,
                nz = (int) Math.floor(box[3] / cell) - z0 + 1;
        return new Grid(owner, box, cell, head, x0, z0, nx, nz);
    }

    private Network build(long gx, long gz) {
        Grid g = grid(gx, gz);
        if (g == null) return Network.EMPTY;
        // The same grid and the same continental samples decide own and marine cells; full intent
        // samples are taken only where the network reads more than those two facts.
        Land mask = land(gx, gz);
        long owner = g.owner;
        double[] box = g.box;
        double cell = g.cell, head = g.head;
        int x0 = g.x0, z0 = g.z0, nx = g.nx, nz = g.nz;
        int total = nx * nz;
        // Grid: each cell's own land, ground (intent height), routing height, rain and receivers.
        boolean[] own = new boolean[total], marine = new boolean[total], sink = new boolean[total];
        double[] ground = new double[total], route = new double[total], rain = new double[total];
        double[] warmth = new double[total], moisture = new double[total];
        double[] mountain = new double[total], filled = new double[total];
        double water = heights.waterTopY;
        // Rows run in parallel: every cell is a pure function of its coordinates, written to its
        // own index.
        pool.forEach(
                nz,
                j -> {
                    TerrainMap.BaseSample s = new TerrainMap.BaseSample();
                    for (int i = 0; i < nx; i++) {
                        int k = j * nx + i;
                        marine[k] = mask.marine(k);
                        if (!mask.owns(k)) continue;
                        double px = (x0 + i + .5) * cell, pz = (z0 + j + .5) * cell;
                        intent.sample(px, pz, s);
                        own[k] = true;
                        ground[k] = s.shore.height;
                        route[k] = ground[k] + relief(px, pz);
                        rain[k] = runoff(s.climate.moisture);
                        warmth[k] = s.climate.celsius;
                        moisture[k] = s.climate.moisture;
                        mountain[k] = s.land.mountain;
                    }
                });
        boolean any = false;
        for (boolean o : own) any |= o;
        if (!any) return Network.EMPTY;
        // Receiving water reads the hydrology plan of each own cell. Exactly those plans are built
        // first, together, so no row parks on another row's plan build.
        int[] owners = planCells(own, nx, x0, z0, cell);
        plans.prepare(owners, owners.length / 2);
        pool.forEach(
                nz,
                j -> {
                    for (int i = 0; i < nx; i++) {
                        int k = j * nx + i;
                        if (!own[k]) continue;
                        double level =
                                receiving.applyAsDouble((x0 + i + .5) * cell, (z0 + j + .5) * cell);
                        if (!Double.isNaN(level)) {
                            sink[k] = true;
                            filled[k] = level;
                        }
                    }
                });
        // Priority flood from the sea and receiving water: every own cell drains to the cell it
        // was reached from. Ties break by index, so the routing never depends on order.
        int[] down = new int[total], order = new int[total];
        Arrays.fill(down, -1);
        boolean[] seen = new boolean[total];
        PriorityQueue<long[]> queue =
                new PriorityQueue<>(
                        (a, b) ->
                                a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        for (int k = 0; k < total; k++) {
            if (sink[k]) {
                seen[k] = true;
                queue.add(new long[] {Math.round(filled[k] * 1024), k});
            } else if (marine[k] && touches(own, k, nx, nz)) {
                seen[k] = true;
                filled[k] = water;
                queue.add(new long[] {Math.round(water * 1024), k});
            }
        }
        int routed = 0;
        while (!queue.isEmpty()) {
            int k = (int) queue.poll()[1];
            if (own[k] && !sink[k]) order[routed++] = k;
            int i = k % nx, j = k / nx;
            for (int dj = -1; dj <= 1; dj++)
                for (int di = -1; di <= 1; di++) {
                    int ii = i + di, jj = j + dj;
                    if ((di | dj) == 0 || ii < 0 || jj < 0 || ii >= nx || jj >= nz) continue;
                    int m = jj * nx + ii;
                    if (seen[m] || !own[m]) continue;
                    seen[m] = true;
                    filled[m] = Math.max(route[m], filled[k] + 1 / 1024.0);
                    down[m] = k;
                    queue.add(new long[] {Math.round(filled[m] * 1024), m});
                }
        }
        // Lakes: the hollows of the ground itself, filled to their spill level. A channel crossing
        // a lake runs at its level, so its outlet leaves at the spill instead of cutting to the
        // hollow's floor.
        Lakes lakes = lakes(own, sink, ground, nx, nz, x0, z0, cell, water, owner);
        if (lakes != null)
            for (int k = 0; k < total; k++) {
                int l = lakes.lakeOf[k];
                if (l >= 0 && ground[k] < lakes.level[l]) ground[k] = lakes.level[l] + 1;
            }
        // Rain-weighted area accumulates downstream, upstream cells first.
        double[] area = new double[total];
        for (int c = routed - 1; c >= 0; c--) {
            int k = order[c];
            area[k] += rain[k];
            int d = down[k];
            if (d >= 0 && own[d] && !sink[d]) area[d] += area[k];
        }
        boolean[] channel = new boolean[total], fed = new boolean[total];
        int[] main = new int[total];
        Arrays.fill(main, -1);
        for (int c = 0; c < routed; c++) {
            int k = order[c];
            channel[k] = area[k] >= head;
        }
        // Each channel cell continues the upstream channel that brings it the most water.
        for (int c = 0; c < routed; c++) {
            int k = order[c], d = down[k];
            if (!channel[k] || d < 0 || !channel[d]) continue;
            fed[d] = true;
            int m = main[d];
            if (m < 0 || area[k] > area[m] || (area[k] == area[m] && k < m)) main[d] = k;
        }
        // Trace each head downstream along its main line; a line ends at the sea, at receiving
        // water, or where it joins a larger channel.
        List<int[]> lines = new ArrayList<>();
        for (int c = routed - 1; c >= 0; c--) {
            int k = order[c];
            if (!channel[k] || fed[k]) continue;
            int[] line = new int[16];
            int n = 0;
            int at = k;
            while (true) {
                if (n + 2 > line.length) line = Arrays.copyOf(line, 2 * line.length);
                line[n++] = at;
                int d = down[at];
                if (d < 0) break;
                if (!channel[d] || main[d] != at) {
                    line[n++] = d;
                    break;
                }
                at = d;
            }
            if (n >= 2) lines.add(Arrays.copyOf(line, n));
        }
        // Larger channels first, so a tributary's junction already has its level.
        lines.sort(
                (a, b) -> {
                    double ea = area[a[Math.max(0, a.length - 2)]],
                            eb = area[b[Math.max(0, b.length - 2)]];
                    return ea != eb ? Double.compare(eb, ea) : Integer.compare(a[0], b[0]);
                });
        double km2 = cell * cell / 1e6, root0 = Math.sqrt(head * km2);
        int[] lineOf = new int[total], indexOf = new int[total];
        Arrays.fill(lineOf, -1);
        List<Channel> channels = new ArrayList<>();
        Falls.Reach lipReach = new Falls.Reach();
        Lip lip = new Lip();
        double[][] smoothX = new double[lines.size()][], smoothZ = new double[lines.size()][];
        double[][] smoothLevel = new double[lines.size()][], rawLevel = new double[lines.size()][];
        double[][] rawRadius = new double[lines.size()][];
        for (int li = 0; li < lines.size(); li++) {
            int[] line = lines.get(li);
            int n = line.length, interior = n - 1, end = line[n - 1];
            double[] px = new double[n], pz = new double[n], lv = new double[n];
            double[] rad = new double[n], dep = new double[n], gr = new double[n];
            double[] cel = new double[n], mst = new double[n], mtn = new double[n];
            for (int p = 0; p < n; p++) {
                px[p] = point(x0 + line[p] % nx, z0 + line[p] / nx, 0, cell);
                pz[p] = point(x0 + line[p] % nx, z0 + line[p] / nx, 1, cell);
            }
            // Level: the running minimum of the ground less one block, held at the water it
            // joins.
            double run = Double.POSITIVE_INFINITY;
            for (int p = 0; p < interior; p++) {
                run = Math.max(water, Math.min(run, ground[line[p]] - 1));
                lv[p] = run;
                gr[p] = ground[line[p]];
                cel[p] = warmth[line[p]];
                mst[p] = moisture[line[p]];
                mtn[p] = mountain[line[p]];
                double root = Math.sqrt(area[line[p]] * km2) - root0;
                rad[p] = .5 * Math.min(widthMax, widthHead + widthPerRoot * Math.max(0, root));
                dep[p] = Math.min(depthMax, depthHead + depthPerRoot * Math.max(0, root));
            }
            double endLevel = water;
            int joins = -1;
            if (sink[end]) endLevel = filled[end];
            else if (own[end] && lineOf[end] >= 0) {
                joins = lineOf[end];
                endLevel = rawLevel[joins][indexOf[end]];
            }
            for (int p = 0; p < interior; p++) lv[p] = Math.max(lv[p], endLevel);
            lv[interior] = endLevel;
            // Graded toward the water it joins: upstream the level rises no faster than the
            // channel's grade (gentle for a river, steeper for a stream), cutting at most
            // incisionBlocks below the ground's course, so a fall over a coastal berm or into a
            // valley spreads upstream as a cut instead of dropping within one cell. Where the
            // course falls at least a fall's drop beyond the grade within one reach and the lip
            // test finds what holds it (falls), the water holds at the lip instead and drops
            // there in one step.
            int falling = 0;
            int[] fallReach = new int[4], fallCause = new int[4];
            double[] fallAt = new double[4];
            double toSea = marine[end] ? 0 : Double.POSITIVE_INFINITY;
            for (int p = interior - 1; p >= 0; p--) {
                double d = Rules.hypot(px[p + 1] - px[p], pz[p + 1] - pz[p]);
                double grade = 2 * rad[p] >= riverWidth ? riverGrade : streamGrade;
                if (lv[p] - lv[p + 1] - grade * d >= falls.drop) {
                    lipReach.hanging = joins >= 0 && p == interior - 1;
                    lipReach.outlet = lakes != null && lakes.lakeOf[line[p]] >= 0;
                    lipReach.toSea = toSea;
                    lipReach.width = 2 * rad[p];
                    // A hanging tributary's lip stands far enough above the junction that its
                    // pool and face clear the main channel's bed.
                    lipReach.keep =
                            lipReach.hanging
                                    ? rawRadius[joins][indexOf[end]]
                                            + 2
                                                    * falls.poolElongation
                                                    * (1 + falls.poolWiden)
                                                    * rad[p]
                                            + 4
                                    : 0;
                    Falls.Cause cause =
                            lip(
                                    px[p], pz[p], px[p + 1], pz[p + 1], lv[p], lv[p + 1], lipReach,
                                    lip);
                    if (cause != null) {
                        if (falling == fallReach.length) {
                            fallReach = Arrays.copyOf(fallReach, 2 * falling);
                            fallCause = Arrays.copyOf(fallCause, 2 * falling);
                            fallAt = Arrays.copyOf(fallAt, 2 * falling);
                        }
                        fallReach[falling] = p;
                        fallCause[falling] = cause.ordinal();
                        fallAt[falling++] = lip.at;
                        lv[p] = lip.upper;
                        toSea += d;
                        continue;
                    }
                }
                lv[p] = Math.max(Math.min(lv[p], lv[p + 1] + grade * d), lv[p] - incision);
                toSea += d;
            }
            rawLevel[li] = lv.clone();
            rawRadius[li] = rad;
            gr[interior] = gr[interior - 1];
            cel[interior] = cel[interior - 1];
            mst[interior] = mst[interior - 1];
            mtn[interior] = mtn[interior - 1];
            rad[interior] = rad[interior - 1];
            dep[interior] = dep[interior - 1];
            // A main line claims its interior cells, so its tributaries can find their junction.
            for (int p = 0; p < interior; p++)
                if (lineOf[line[p]] < 0) {
                    lineOf[line[p]] = li;
                    indexOf[line[p]] = p;
                }
            double mouthX = marine[end] ? px[interior] : Double.NaN,
                    mouthZ = marine[end] ? pz[interior] : Double.NaN;
            // A shoaling coast drowns a river's mouth into a funnel estuary.
            double flare = 1;
            if (marine[end] && 2 * rad[interior - 1] >= riverWidth && estuaryLength > 0) {
                TerrainMap.BaseSample s = new TerrainMap.BaseSample();
                intent.sample(px[interior], pz[interior], s);
                flare =
                        1
                                + (estuaryFlare - 1)
                                        * Math.max(reflectiveFlare, Rules.smooth(s.ocean.shoaling));
                double toMouth = 0;
                for (int p = interior; p >= 0; p--) {
                    if (p < interior) toMouth += Rules.hypot(px[p + 1] - px[p], pz[p + 1] - pz[p]);
                    if (toMouth >= estuaryLength || flare <= 1) break;
                    rad[p] *= 1 + (flare - 1) * Rules.smooth(1 - toMouth / estuaryLength);
                }
            }
            long id = SeededNoise.mix(seed ^ owner ^ (li * 0x9e3779b97f4a7c15L));
            // Falls ride through smoothing and meanders as a count: the level is carried without
            // its falls (a residual that stays graded), each lip as a point half way between two
            // counts, and every fall's drop is added back above its lip.
            // falls run from the mouth up (the grading's order); reversed, they run downstream.
            reverse(fallReach, falling);
            reverse(fallCause, falling);
            reverse(fallAt, falling);
            double[] drops = new double[falling + 1];
            for (int k = falling - 1; k >= 0; k--)
                drops[k] = drops[k + 1] + lv[fallReach[k]] - lv[fallReach[k] + 1];
            double[][] smooth =
                    meander(
                            chaikin(
                                    lips(
                                            new double[][] {
                                                px, pz, lv, rad, dep, gr, cel, mst, mtn
                                            },
                                            falling,
                                            fallReach,
                                            fallAt,
                                            drops),
                                    passes),
                            id,
                            marine[end]);
            double[] cx = smooth[0], cz = smooth[1], residual = smooth[2], count = smooth[9];
            double[] along = smooth[10], radius = smooth[3];
            int m = cx.length;
            double[] below = new double[m], cl = new double[m];
            for (int p = 0; p < m; p++) {
                below[p] = drops[Math.min(falling, (int) Math.floor(count[p] + .5))];
                cl[p] = residual[p] + below[p];
            }
            // A tributary ends on its main channel's centreline, at that channel's level.
            if (joins >= 0) snap(cx, cz, cl, smoothX[joins], smoothZ[joins], smoothLevel[joins]);
            for (int p = 0; p < m; p++) residual[p] = cl[p] - below[p];
            List<double[]> steps = new ArrayList<>();
            double[] riffle = pools(residual, along, radius, smooth[8], steps);
            for (int p = 0; p < m; p++) cl[p] = residual[p] + below[p];
            // Each lip as {point, fraction, cause}; a cascade sharing a lip's reach gives way.
            for (int p = 0; p + 1 < m; p++) {
                int before = (int) Math.floor(count[p] + .5);
                int after = (int) Math.floor(count[p + 1] + .5);
                if (after <= before || before >= falling) continue;
                double t = (before + .5 - count[p]) / Math.max(1e-9, count[p + 1] - count[p]);
                steps.add(new double[] {p, Math.max(0, Math.min(1, t)), fallCause[before]});
            }
            steps.sort(
                    (a, b) ->
                            a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[2], b[2]));
            for (int k = steps.size() - 1; k > 0; k--)
                if (steps.get(k)[0] == steps.get(k - 1)[0]) steps.remove(k);
            smoothX[li] = cx;
            smoothZ[li] = cz;
            smoothLevel[li] = cl;
            boolean river = false;
            for (int p = 0; p < m; p++) {
                radius[p] = Math.max(.75, radius[p]);
                river |= 2 * radius[p] >= riverWidth;
            }
            // Each step as two points at its lip, the water above it and the water below it, so
            // the face under the lip stands vertical; a plunge pool lies below.
            double[][] course =
                    insertSteps(
                            new double[][] {
                                cx,
                                cz,
                                cl,
                                radius,
                                smooth[4],
                                smooth[5],
                                smooth[6],
                                smooth[7],
                                along,
                                smooth[11],
                                smooth[12],
                                riffle
                            },
                            steps);
            cx = course[0];
            cz = course[1];
            cl = course[2];
            radius = course[3];
            along = course[8];
            riffle = course[11];
            double[] depth = course[4], gradient = course[9];
            double[] marks = plunge(course, steps);
            int points = cx.length;
            double[] valley = new double[points], braid = new double[points];
            for (int p = 0; p < points; p++) {
                if (river)
                    valley[p] = valleyRatio * Math.min(maxCut, Math.max(0, course[5][p] - cl[p]));
                braid[p] = braid(2 * radius[p], gradient[p], course[6][p], course[7][p]);
            }
            // No braids about a step: the water drops in one curtain.
            for (int k = 0; marks != null && k < marks.length; k += STEP) {
                double lipAlong = along[(int) marks[k]];
                double around = falls.poolMinimumLength + falls.poolLengthInRadii * marks[k + 5];
                for (int p = 0; p < points; p++)
                    if (Math.abs(along[p] - lipAlong) <= around) braid[p] = 0;
            }
            // An estuary's funnel is never braided: braids fade out as it flares.
            if (flare > 1)
                for (int p = points - 1; p >= 0; p--) {
                    double toMouth = along[points - 1] - along[p];
                    if (toMouth >= estuaryLength) break;
                    braid[p] *=
                            1
                                    - (flare - 1)
                                            / (estuaryFlare - 1)
                                            * Rules.smooth(2 - 2 * toMouth / estuaryLength);
                }
            // The weave's phase accumulates, so its wavelength can follow the bed.
            double[] weave = new double[points];
            for (int p = 1; p < points; p++)
                weave[p] =
                        weave[p - 1]
                                + (along[p] - along[p - 1])
                                        / (braidWave * radius[p] * (1 + braid[p] * braidSpan));
            channels.add(
                    new Channel(
                            id,
                            cx,
                            cz,
                            cl,
                            radius,
                            depth,
                            valley,
                            weave,
                            gradient,
                            braid,
                            course[10],
                            riffle,
                            marks,
                            river,
                            reach,
                            braidSpan,
                            mouthX,
                            mouthZ));
        }
        return index(channels.toArray(new Channel[0]), box, lakes);
    }

    /** Moves a line's last point onto the nearest point of a main centreline, at its level. */
    private static void snap(
            double[] x, double[] z, double[] level, double[] mx, double[] mz, double[] ml) {
        int last = x.length - 1;
        double best = Double.POSITIVE_INFINITY, bx = x[last], bz = z[last], bl = level[last];
        for (int i = 0; i < mx.length - 1; i++) {
            double vx = mx[i + 1] - mx[i], vz = mz[i + 1] - mz[i], length2 = vx * vx + vz * vz;
            double t =
                    length2 == 0
                            ? 0
                            : Math.max(
                                    0,
                                    Math.min(
                                            1,
                                            ((x[last] - mx[i]) * vx + (z[last] - mz[i]) * vz)
                                                    / length2));
            double px = mx[i] + t * vx,
                    pz = mz[i] + t * vz,
                    d = Rules.hypot(x[last] - px, z[last] - pz);
            if (d < best) {
                best = d;
                bx = px;
                bz = pz;
                bl = ml[i] + t * (ml[i + 1] - ml[i]);
            }
        }
        x[last] = bx;
        z[last] = bz;
        for (int i = 0; i < last; i++) level[i] = Math.max(level[i], bl);
        level[last] = bl;
    }

    /**
     * Lays meanders along a smoothed channel ({x, z, level, radius, depth, ground, celsius,
     * moisture}): resamples it every stepBlocks and moves each point sideways by a wave whose
     * length is wavelengthInWidths channel widths (at least minimumWavelengthBlocks, drifting 30%
     * along the course) and whose amplitude is amplitudeInWavelengths of it on flat ground, easing
     * to none where the channel falls faster than steepGradient, with a third harmonic (skew) so
     * bends lean downstream. The wave fades in from the head and out to the end over one
     * wavelength (over the estuary at a sea mouth), so a channel still meets its main channel or
     * the sea where it did. Appends the distance along the course, the fall per block over 64
     * blocks, and each point's point-bar side and strength (positive on the side the meander's
     * normal points to, where the bend's inside lies).
     */
    private double[][] meander(double[][] a, long id, boolean sea) {
        double[] x = a[0], z = a[1];
        int n = x.length;
        double[] s = new double[n];
        for (int i = 1; i < n; i++) s[i] = s[i - 1] + Rules.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        double total = s[n - 1];
        int m = total > 0 ? (int) Math.ceil(total / step) + 1 : 2;
        double[][] b = new double[a.length + 3][m];
        // Resample every attribute at even distances along the course.
        for (int k = 0, i = 0; k < m; k++) {
            double at = Math.min(total, k * total / (m - 1));
            while (i < n - 2 && s[i + 1] < at) i++;
            double t = s[i + 1] > s[i] ? (at - s[i]) / (s[i + 1] - s[i]) : 0;
            for (int c = 0; c < a.length; c++) b[c][k] = a[c][i] + t * (a[c][i + 1] - a[c][i]);
        }
        double[] along = b[a.length], gradient = b[a.length + 1], bar = b[a.length + 2];
        double seg = total / (m - 1);
        int span = seg > 0 ? Math.max(1, (int) Math.round(32 / seg)) : 1;
        for (int k = 0; k < m; k++) {
            along[k] = k * seg;
            int lo = Math.max(0, k - span), hi = Math.min(m - 1, k + span);
            gradient[k] = hi > lo && seg > 0 ? (b[2][lo] - b[2][hi]) / ((hi - lo) * seg) : 0;
        }
        if (total < 2 * minimumWave || amplitude <= 0) return b;
        double[] bx = b[0].clone(), bz = b[1].clone();
        double phase = 2 * Math.PI * SeededNoise.unit(SeededNoise.mix(id));
        double fadeEnd = sea ? Math.max(estuaryLength, 1) : 0;
        for (int k = 0; k < m; k++) {
            double width = 2 * b[3][k];
            double drift = wander.sample(along[k] / wanderBlocks, (id & 0xffff) * 1.37);
            double wave = Math.max(minimumWave, meanderWaves * width) * (1 + .3 * drift);
            if (k > 0) phase += 2 * Math.PI * seg / wave;
            // Flat reaches wind, steep ones run straight.
            double flat =
                    1 - Rules.smooth((gradient[k] - flatGradient) / (steepGradient - flatGradient));
            double strength =
                    .6 + .4 * wander.sample(along[k] / wanderBlocks + 17.3, (id & 0xffff) * .71);
            double fade =
                    Rules.smooth(along[k] / wave)
                            * Rules.smooth((total - along[k]) / Math.max(wave, fadeEnd));
            double wave1 = StrictMath.sin(phase);
            double offset =
                    amplitude
                            * wave
                            * flat
                            * strength
                            * fade
                            * (wave1 + skew * StrictMath.sin(3 * phase));
            // The bend bulges toward the offset; its point bar lies on the inside.
            bar[k] = -Math.signum(offset) * Math.abs(wave1) * flat * fade;
            // The normal from the unmeandered course around this point.
            int p = Math.max(0, k - 1), q = Math.min(m - 1, k + 1);
            double tx = bx[q] - bx[p], tz = bz[q] - bz[p], length = Rules.hypot(tx, tz);
            if (length == 0) continue;
            b[0][k] = bx[k] - tz / length * offset;
            b[1][k] = bz[k] + tx / length * offset;
        }
        return b;
    }

    /** Scratch for a column's place about a lip: past the lip, across, pool distance, pool radius. */
    private final ThreadLocal<double[]> lipScratch = ThreadLocal.withInitial(() -> new double[4]);

    /**
     * A column's place about step k's lip, into out: {blocks past the lip's curve (negative above
     * it), blocks across the reach below, distance in the plunge pool (below 1 inside, its rim
     * ragged), the pool's radius across}. The lip is a horseshoe across the reach below the step,
     * recessed upstream at the channel's centre and jittered, its face swinging downstream beyond
     * the bed; the pool is an ellipse elongated along the reach, tangent to the lip at its centre.
     * Every term is a pure function of the step and the column.
     */
    private void place(Channel c, int k, double px, double pz, double[] out) {
        double[] steps = c.steps;
        int a = (int) steps[k];
        double dx = c.x[a + 2] - c.x[a + 1], dz = c.z[a + 2] - c.z[a + 1];
        double d = Rules.hypot(dx, dz);
        if (d == 0) {
            dx = 1;
            dz = 0;
        } else {
            dx /= d;
            dz /= d;
        }
        double s = (px - c.x[a]) * dx + (pz - c.z[a]) * dz;
        double lat = (pz - c.z[a]) * dx - (px - c.x[a]) * dz;
        double r = steps[k + 5];
        double salt = (SeededNoise.mix(c.id + 31L * k) & 0xffff) * .0137;
        out[0] = s - falls.curve(lat, r, lipNoise.sample(lat / falls.lipWave, salt));
        out[1] = lat;
        double across = r * (1 + falls.poolWiden), along = across * falls.poolElongation;
        double u = (s - falls.curve(0, r, 0) - along) / along, v = lat / across;
        double q = Math.sqrt(u * u + v * v), angle = StrictMath.atan2(v, u);
        double rim =
                1
                        + falls.poolRagged
                                * lipNoise.sample(
                                        1.5 * StrictMath.cos(angle) + salt,
                                        1.5 * StrictMath.sin(angle) - salt);
        out[2] = q / rim;
        out[3] = across;
    }

    /**
     * A wet column below a lip is the curtain where a neighbour across the lip lies in the bed
     * above: the upper water spills in (as ice for an icefall). No other column about a lip spills:
     * the flowing water over a curtain's falling water never spreads sideways.
     */
    private void curtain(Channel c, int k, double x, double z, double[] lip, Hit wet) {
        wet.spill = Integer.MIN_VALUE;
        wet.icefall = false;
        if (lip[0] < 0 || lip[0] > 2) return;
        double[] n = new double[4];
        double r = c.steps[k + 5];
        for (int m = 0; m < 4; m++) {
            int ox = m == 0 ? 1 : m == 1 ? -1 : 0, oz = m == 2 ? 1 : m == 3 ? -1 : 0;
            place(c, k, x + ox, z + oz, n);
            if (n[0] < 0 && Math.abs(n[1]) <= r) {
                wet.spill = (int) Math.floor(c.steps[k + 1]);
                wet.icefall = c.steps[k + 4] != 0;
                return;
            }
        }
    }

    /** Values a step keeps per step in a channel: lip point, upper, lower, cause, frozen, radius. */
    static final int STEP = 6;

    /** Scratch for the lip test: the samples at the lip and its foot, and the lip's fraction. */
    private static final class Lip {
        final TerrainMap.Sample lip = new TerrainMap.Sample(), foot = new TerrainMap.Sample();

        /** The lip's fraction along its reach, and the level the water above it may hold. */
        double at, upper;
    }

    /**
     * The lip on a reach from (ax, az) to (bx, bz) whose water would fall from upper to lower: the
     * intent ground sampled lipSamples times along it puts the lip at the top of its steepest
     * stretch (into {@code out.at}, the fraction along), and the lip test says what holds it, or
     * null for nothing. A reach whose steepest stretch carries less than knickpointShare of its
     * fall is an even slope, not a knickpoint, and holds nothing.
     */
    private Falls.Cause lip(
            double ax,
            double az,
            double bx,
            double bz,
            double upper,
            double lower,
            Falls.Reach reach,
            Lip out) {
        int n = falls.lipSamples;
        double steepest = Double.NEGATIVE_INFINITY, previous = 0, first = 0;
        double[] lowest = new double[n + 1];
        int at = 0;
        // The last sample a lip may stand at, keeping reach.keep blocks before the reach's end.
        int last =
                (int)
                        Math.floor(
                                n
                                        * (1
                                                - reach.keep
                                                        / Math.max(
                                                                1e-9,
                                                                Rules.hypot(bx - ax, bz - az))));
        if (last < 0) return null;
        for (int i = 0; i <= n; i++) {
            double u = i / (double) n;
            intent.sample(ax + u * (bx - ax), az + u * (bz - az), out.lip);
            double g = out.lip.shore.height;
            lowest[i] = i == 0 ? g : Math.min(lowest[i - 1], g);
            if (i == 0) first = g;
            if (i > 0 && i - 1 <= last && previous - g > steepest) {
                steepest = previous - g;
                at = i - 1;
            }
            previous = g;
        }
        // The water above the lip stands on its ground: no higher than a block below the lowest
        // ground from the reach's start to the lip, so a reach never runs perched on a bank.
        out.upper = Math.min(upper, lowest[at] - 1);
        if (out.upper - lower < falls.drop) return null;
        // An even slope is a steep reach, graded as one; a knickpoint concentrates the fall.
        if (!(steepest > 0) || steepest < falls.knickpoint * (first - previous)) return null;
        double u0 = at / (double) n, u1 = (at + 1) / (double) n;
        double x = ax + u0 * (bx - ax), z = az + u0 * (bz - az);
        intent.sample(ax + u1 * (bx - ax), az + u1 * (bz - az), out.foot);
        intent.sample(x, z, out.lip);
        out.at = u0;
        return falls.hold(x, z, out.lip, out.foot, out.upper, lower, reach);
    }

    private static void reverse(int[] a, int n) {
        for (int i = 0, j = n - 1; i < j; i++, j--) {
            int t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
    }

    private static void reverse(double[] a, int n) {
        for (int i = 0, j = n - 1; i < j; i++, j--) {
            double t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
    }

    /**
     * A course's points ({x, z, level, ...}) with each fall's lip added as a point on its reach,
     * the level replaced by the residual (the level less the drops of the falls still below), and
     * a count appended: the falls passed (k + 0.5 at fall k's lip). Falls run downstream; drops[k]
     * is the sum of fall k's and every later fall's drop.
     */
    private static double[][] lips(
            double[][] a, int falling, int[] reach, double[] at, double[] drops) {
        int n = a[0].length, m = n + falling;
        double[][] out = new double[a.length + 1][m];
        for (int p = 0, k = 0, q = 0; p < n; p++) {
            for (int c = 0; c < a.length; c++) out[c][q] = a[c][p];
            out[2][q] = a[2][p] - drops[k];
            out[a.length][q++] = k;
            if (k < falling && reach[k] == p) {
                double t = at[k];
                for (int c = 0; c < a.length; c++)
                    out[c][q] = a[c][p] + t * (a[c][p + 1] - a[c][p]);
                // The residual is level across the reach: the fall takes all of its drop.
                out[2][q] = a[2][p + 1] - drops[k + 1];
                out[a.length][q++] = k + .5;
                k++;
            }
        }
        return out;
    }

    /**
     * Inserts each step ({point, fraction, cause}, ascending, one per reach) as two points at its
     * lip: the first at the water above it, the second at the water below, so a column on either
     * side reads its own level and the face between stands vertical. a[2] is the level and the
     * last array the riffle marks (none on a step).
     */
    private static double[][] insertSteps(double[][] a, List<double[]> steps) {
        if (steps.isEmpty()) return a;
        int n = a[0].length, m = n + 2 * steps.size();
        double[][] out = new double[a.length][m];
        int q = 0, s = 0;
        for (int p = 0; p < n; p++) {
            for (int c = 0; c < a.length; c++) out[c][q] = a[c][p];
            q++;
            if (s < steps.size() && (int) steps.get(s)[0] == p) {
                double t = steps.get(s)[1];
                for (int twice = 0; twice < 2; twice++, q++) {
                    for (int c = 0; c < a.length; c++)
                        out[c][q] = a[c][p] + t * (a[c][p + 1] - a[c][p]);
                    out[2][q] = twice == 0 ? a[2][p] : a[2][p + 1];
                    out[a.length - 1][q] = 0;
                }
                s++;
            }
        }
        return out;
    }

    /**
     * The steps as STEP values each ({@link Channel#steps}), or null for none; the water above a
     * step runs still to its lip (no riffle within two widths) and none riffles in its plunge
     * pool's reach (lengthInRadii radii, at least minimumLengthBlocks). The pool itself, the lip's
     * curve and the face about it are laid per column about the lip ({@link #place}). course is
     * {x, z, level, radius, depth, ground, celsius, moisture, along, gradient, bar, riffle}.
     */
    private double[] plunge(double[][] course, List<double[]> steps) {
        if (steps.isEmpty()) return null;
        double[] level = course[2], radius = course[3], along = course[8];
        double[] riffle = course[11];
        double[] marks = new double[STEP * steps.size()];
        int points = level.length;
        for (int s = 0; s < steps.size(); s++) {
            int upper = (int) steps.get(s)[0] + 1 + 2 * s, lower = upper + 1;
            double width = radius[upper];
            marks[STEP * s] = upper;
            marks[STEP * s + 1] = level[upper];
            marks[STEP * s + 2] = level[lower];
            marks[STEP * s + 3] = steps.get(s)[2];
            marks[STEP * s + 4] = course[6][upper] < falls.iceCelsius ? 1 : 0;
            marks[STEP * s + 5] = width;
            for (int p = upper; p >= 0 && along[upper] - along[p] <= 2 * width; p--) riffle[p] = 0;
            double length = Math.max(falls.poolMinimumLength, falls.poolLengthInRadii * width);
            for (int p = lower; p < points && along[p] - along[lower] <= length; p++) riffle[p] = 0;
        }
        return marks;
    }

    /**
     * Pools and riffles: a channel's water holds flat in pools and falls in short riffles, instead
     * of a block at a time all along its course. Each pool-riffle unit runs at least
     * minimumInWidths channel widths (and minimumBlocks), then until the course has fallen
     * dropBlocks; its riffle at the foot takes the fall over riffleBlocksPerDrop blocks per block
     * (at most half the unit). A pool holds the level of its riffle's top, so the water never
     * stands above the course's own level, and the last point keeps the junction's level. On a
     * mountain stream (falls) a unit falling a cascade's drop steps instead: its pool
     * holds to the unit's foot and the water drops there in one cascade, added to {@code steps}
     * as {point, fraction, cause}. Returns the riffle marks (1 on a riffle).
     */
    private double[] pools(
            double[] level,
            double[] along,
            double[] radius,
            double[] mountain,
            List<double[]> steps) {
        int n = level.length;
        double[] l = level.clone(), riffle = new double[n];
        int[] top = new int[n + 1], foot = new int[n + 1];
        int units = 0;
        for (int start = 0; start < n - 1; ) {
            double spacing = Math.max(poolMinimum, poolWidths * 2 * radius[start]);
            int end = start + 1;
            while (end < n - 1
                    && (along[end] - along[start] < spacing || l[start] - l[end] < poolDrop)) end++;
            double run =
                    Math.min((l[start] - l[end]) * riffleRun, .5 * (along[end] - along[start]));
            int r = end;
            while (r > start + 1 && along[end] - along[r - 1] <= run) r--;
            top[units] = r;
            foot[units++] = end;
            start = end;
        }
        for (int u = 0, start = 0; u < units; u++) {
            int r = top[u], end = foot[u];
            double pool = l[r], next = u + 1 < units ? l[top[u + 1]] : l[n - 1];
            if (end > start + 1
                    && falls.cascades(Math.floor(pool) - Math.floor(next), mountain[r])) {
                for (int k = start; k < end; k++) level[k] = pool;
                steps.add(new double[] {end - 1, .5, Falls.Cause.MOUNTAIN.ordinal()});
                start = end;
                continue;
            }
            for (int k = start; k < r; k++) level[k] = pool;
            for (int k = r; k < end; k++) {
                double t = (along[k] - along[r]) / Math.max(1e-9, along[end] - along[r]);
                level[k] = Math.min(l[k], pool + (next - pool) * t);
                riffle[k] = pool - next >= 1 ? 1 : 0;
            }
            start = end;
        }
        level[n - 1] = l[n - 1];
        return riffle;
    }

    /**
     * How braided a channel runs (0 to 1): wide (fromWidthBlocks to fullWidthBlocks), laden with
     * sediment (frozen or arid ground) and falling between the gradient range's bounds.
     */
    private double braid(double width, double gradient, double celsius, double moisture) {
        double wide = Rules.smooth((width - braidStart) / (braidFull - braidStart));
        if (wide <= 0) return 0;
        double laden =
                Math.max(
                        Rules.smooth((braidCold - celsius) / 4),
                        Rules.smooth((braidDry - moisture) / .08));
        double slope =
                Rules.smooth((gradient - braidLow) / braidLow)
                        * (1 - Rules.smooth((gradient - braidHigh) / braidHigh));
        return wide * laden * slope;
    }

    /** Chaikin corner cutting over parallel attribute arrays, keeping both ends. */
    private static double[][] chaikin(double[][] a, int passes) {
        for (int pass = 0; pass < passes; pass++) {
            int n = a[0].length;
            if (n < 3) return a;
            double[][] b = new double[a.length][2 * (n - 1)];
            for (int k = 0; k < a.length; k++) {
                b[k][0] = a[k][0];
                int o = 1;
                for (int i = 0; i < n - 1; i++) {
                    if (i > 0) b[k][o++] = .75 * a[k][i] + .25 * a[k][i + 1];
                    if (i < n - 2) b[k][o++] = .25 * a[k][i] + .75 * a[k][i + 1];
                }
                b[k][o++] = a[k][n - 1];
                b[k] = Arrays.copyOf(b[k], o);
            }
            a = b;
        }
        return a;
    }

    /**
     * The lakes of a continent's grid: a priority flood of its own ground from every outlet (cells
     * beside the sea, receiving water, another continent's land or the grid's edge) fills each
     * hollow to its spill level. Its outlet cuts the rim by lakeOutletCut, so the lake stands that
     * far below the spill and only the hollow's deeper part stays wet: a shallow basin drains
     * through its gorge. A lake needs lakeMinCells cells below its level, above the sea. Null for
     * none.
     */
    private Lakes lakes(
            boolean[] own,
            boolean[] sink,
            double[] ground,
            int nx,
            int nz,
            int x0,
            int z0,
            double cell,
            double water,
            long owner) {
        int total = nx * nz;
        double[] fill = new double[total];
        boolean[] seen = new boolean[total];
        PriorityQueue<long[]> queue =
                new PriorityQueue<>(
                        (a, b) ->
                                a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        for (int k = 0; k < total; k++) {
            if (!own[k]) continue;
            boolean outlet = sink[k];
            int i = k % nx, j = k / nx;
            for (int dj = -1; dj <= 1 && !outlet; dj++)
                for (int di = -1; di <= 1 && !outlet; di++) {
                    int ii = i + di, jj = j + dj;
                    outlet = ii < 0 || jj < 0 || ii >= nx || jj >= nz || !own[jj * nx + ii];
                }
            if (!outlet) continue;
            seen[k] = true;
            fill[k] = ground[k];
            queue.add(new long[] {Math.round(fill[k] * 1024), k});
        }
        while (!queue.isEmpty()) {
            int k = (int) queue.poll()[1], i = k % nx, j = k / nx;
            for (int dj = -1; dj <= 1; dj++)
                for (int di = -1; di <= 1; di++) {
                    int ii = i + di, jj = j + dj;
                    if ((di | dj) == 0 || ii < 0 || jj < 0 || ii >= nx || jj >= nz) continue;
                    int m = jj * nx + ii;
                    if (seen[m] || !own[m]) continue;
                    seen[m] = true;
                    fill[m] = Math.max(ground[m], fill[k]);
                    queue.add(new long[] {Math.round(fill[m] * 1024), m});
                }
        }
        // Hollows: connected cells standing below their fill; each accepted one is a lake.
        int[] lakeOf = new int[total], comp = new int[total], members = new int[total];
        Arrays.fill(lakeOf, -1);
        Arrays.fill(comp, -1);
        List<Integer> levels = new ArrayList<>();
        List<double[]> boxes = new ArrayList<>();
        for (int k = 0; k < total; k++) {
            if (!own[k] || sink[k] || comp[k] >= 0 || !(fill[k] > ground[k] + .5)) continue;
            int top = 0;
            members[top++] = k;
            comp[k] = k;
            double spill = Double.POSITIVE_INFINITY;
            boolean drained = false;
            for (int at = 0; at < top; at++) {
                int c = members[at], i = c % nx, j = c / nx;
                spill = Math.min(spill, fill[c]);
                for (int dj = -1; dj <= 1; dj++)
                    for (int di = -1; di <= 1; di++) {
                        int ii = i + di, jj = j + dj;
                        if ((di | dj) == 0 || ii < 0 || jj < 0 || ii >= nx || jj >= nz) continue;
                        int m = jj * nx + ii;
                        if (!own[m] || comp[m] >= 0 || !(fill[m] > ground[m] + .5)) continue;
                        if (sink[m]) drained = true;
                        comp[m] = k;
                        members[top++] = m;
                    }
            }
            int level = (int) Math.floor(spill - lakeOutletCut), wet = 0;
            for (int at = 0; at < top; at++) if (ground[members[at]] < level) wet++;
            if (wet < lakeMinCells || drained || level <= water + 1) continue;
            int index = levels.size();
            double minX = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int at = 0; at < top; at++) {
                int c = members[at];
                if (!(ground[c] < level)) continue;
                lakeOf[c] = index;
                minX = Math.min(minX, (x0 + c % nx) * cell);
                maxX = Math.max(maxX, (x0 + c % nx + 1) * cell);
                minZ = Math.min(minZ, (z0 + c / nx) * cell);
                maxZ = Math.max(maxZ, (z0 + c / nx + 1) * cell);
            }
            if (minX > maxX) continue;
            levels.add(level);
            boxes.add(
                    new double[] {
                        minX - 2 * cell, minZ - 2 * cell, maxX + 2 * cell, maxZ + 2 * cell
                    });
        }
        if (levels.isEmpty()) return null;
        // Each lake's ring: the two cells around it read the lake's ground too (the first lake
        // in grid order keeps a shared cell).
        int[] ring = lakeOf.clone();
        for (int k = 0; k < total; k++) {
            if (lakeOf[k] < 0) continue;
            int i = k % nx, j = k / nx;
            for (int dj = -2; dj <= 2; dj++)
                for (int di = -2; di <= 2; di++) {
                    int ii = i + di, jj = j + dj;
                    if (ii < 0 || jj < 0 || ii >= nx || jj >= nz) continue;
                    int m = jj * nx + ii;
                    if (own[m] && ring[m] < 0) ring[m] = lakeOf[k];
                }
        }
        float[] g = new float[total];
        for (int k = 0; k < total; k++) if (ring[k] >= 0) g[k] = (float) ground[k];
        int[] level = new int[levels.size()];
        long[] id = new long[levels.size()];
        double[] box = new double[4 * levels.size()];
        for (int l = 0; l < level.length; l++) {
            level[l] = levels.get(l);
            id[l] = SeededNoise.mix(seed ^ owner ^ 0x4c414b45L ^ (l + 1) * 0x9e3779b97f4a7c15L);
            System.arraycopy(boxes.get(l), 0, box, 4 * l, 4);
        }
        return new Lakes(x0 * cell, z0 * cell, cell, nx, nz, ring, g, level, id, box);
    }

    /**
     * The drainage lake at a column: its id (0 for none) and {level, ground} in out, the ground
     * interpolated between the lake's cells (cells of no lake read as dry, lakeHold above it). The
     * column is wet where that ground lies below the level.
     */
    long lake(double x, double z, double[] out) {
        ContinentalOutlineMap.CellScratch q = query.get();
        int cells = candidates(x, z, reach, q);
        prepare(q, cells);
        long found = 0;
        double best = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < cells; k++) {
            Lakes l = network(q.cells[2 * k], q.cells[2 * k + 1]).lakes;
            if (l == null) continue;
            double u = (x - l.originX) / l.cell - .5, v = (z - l.originZ) / l.cell - .5;
            int i = (int) Math.floor(u), j = (int) Math.floor(v);
            double fu = u - i, fv = v - j;
            int lake = -1;
            double strongest = -1;
            for (int c = 0; c < 4; c++) {
                int ii = i + (c & 1), jj = j + (c >> 1);
                if (ii < 0 || jj < 0 || ii >= l.nx || jj >= l.nz) continue;
                int at = l.lakeOf[jj * l.nx + ii];
                double w = ((c & 1) == 0 ? 1 - fu : fu) * ((c >> 1) == 0 ? 1 - fv : fv);
                if (at >= 0 && w > strongest) {
                    strongest = w;
                    lake = at;
                }
            }
            if (lake < 0) continue;
            int level = l.level[lake];
            double g = 0;
            for (int c = 0; c < 4; c++) {
                int ii = i + (c & 1), jj = j + (c >> 1);
                double w = ((c & 1) == 0 ? 1 - fu : fu) * ((c >> 1) == 0 ? 1 - fv : fv);
                boolean mine =
                        ii >= 0
                                && jj >= 0
                                && ii < l.nx
                                && jj < l.nz
                                && l.lakeOf[jj * l.nx + ii] == lake;
                g += w * (mine ? l.ground[jj * l.nx + ii] : level + lakeHold);
            }
            if (level - g > best) {
                best = level - g;
                found = l.id[lake];
                out[0] = level;
                out[1] = g;
            }
        }
        return found;
    }

    /**
     * The distance from a column to the nearest wet cell of any lake, less half a cell's
     * diagonal (a conservative bound on the distance to its water), within the lakes' boxes; the
     * box only rejects columns far from every lake.
     */
    private static double lakeClearance(Lakes l, double x, double z, double clearance) {
        boolean near = false;
        for (int k = 0; k < l.level.length && !near; k++) {
            double[] b = l.box;
            near =
                    x >= b[4 * k] - clearance
                            && x <= b[4 * k + 2] + clearance
                            && z >= b[4 * k + 1] - clearance
                            && z <= b[4 * k + 3] + clearance;
        }
        if (!near) return clearance;
        int reach = (int) Math.ceil(clearance / l.cell) + 1;
        int ci = (int) Math.floor((x - l.originX) / l.cell),
                cj = (int) Math.floor((z - l.originZ) / l.cell);
        double half = l.cell * Math.sqrt(.5);
        for (int j = Math.max(0, cj - reach); j <= Math.min(l.nz - 1, cj + reach); j++)
            for (int i = Math.max(0, ci - reach); i <= Math.min(l.nx - 1, ci + reach); i++) {
                int k = j * l.nx + i, lake = l.lakeOf[k];
                if (lake < 0 || !(l.ground[k] < l.level[lake])) continue;
                double d =
                        Rules.hypot(
                                        x - l.originX - (i + .5) * l.cell,
                                        z - l.originZ - (j + .5) * l.cell)
                                - half;
                clearance = Math.min(clearance, Math.max(0, d));
            }
        return clearance;
    }

    private static boolean touches(boolean[] own, int k, int nx, int nz) {
        int i = k % nx, j = k / nx;
        for (int dj = -1; dj <= 1; dj++)
            for (int di = -1; di <= 1; di++) {
                int ii = i + di, jj = j + dj;
                if (ii >= 0 && jj >= 0 && ii < nx && jj < nz && own[jj * nx + ii]) return true;
            }
        return false;
    }

    /** Bins every segment by the reach of its water, bank and valley. */
    private Network index(Channel[] channels, double[] box, Lakes lakes) {
        double originX = box[0] - reach, originZ = box[1] - reach;
        int bins = (int) Math.ceil((box[2] - box[0] + 2 * reach) / binBlocks) + 1;
        int binsZ = (int) Math.ceil((box[3] - box[1] + 2 * reach) / binBlocks) + 1;
        List<List<Integer>> lists = new ArrayList<>(bins * binsZ);
        for (int i = 0; i < bins * binsZ; i++) lists.add(null);
        for (int c = 0; c < channels.length; c++) {
            Channel ch = channels[c];
            for (int i = 0; i < ch.x.length - 1; i++) {
                double r =
                        Math.max(
                                                ch.radius[i] * (1 + ch.braid(i) * braidSpan),
                                                ch.radius[i + 1]
                                                        * (1 + ch.braid(i + 1) * braidSpan))
                                        * (1 + 2 * bankScale)
                                + 2
                                + Math.max(valleyCap, Math.max(ch.valley(i), ch.valley(i + 1)));
                int ax =
                        (int)
                                Math.floor(
                                        (Math.min(ch.x[i], ch.x[i + 1]) - r - originX) / binBlocks);
                int bx =
                        (int)
                                Math.floor(
                                        (Math.max(ch.x[i], ch.x[i + 1]) + r - originX) / binBlocks);
                int az =
                        (int)
                                Math.floor(
                                        (Math.min(ch.z[i], ch.z[i + 1]) - r - originZ) / binBlocks);
                int bz =
                        (int)
                                Math.floor(
                                        (Math.max(ch.z[i], ch.z[i + 1]) + r - originZ) / binBlocks);
                for (int zz = Math.max(0, az); zz <= Math.min(binsZ - 1, bz); zz++)
                    for (int xx = Math.max(0, ax); xx <= Math.min(bins - 1, bx); xx++) {
                        List<Integer> l = lists.get(zz * bins + xx);
                        if (l == null) lists.set(zz * bins + xx, l = new ArrayList<>());
                        l.add(c << 16 | i);
                    }
            }
        }
        // Rivers alone, binned by their reserved support, for clearance; and their mouths.
        List<List<Integer>> riverLists = new ArrayList<>(bins * binsZ);
        for (int i = 0; i < bins * binsZ; i++) riverLists.add(null);
        List<Double> mouths = new ArrayList<>();
        for (int c = 0; c < channels.length; c++) {
            Channel ch = channels[c];
            if (!ch.river) continue;
            if (!Double.isNaN(ch.mouthX)) {
                mouths.add(ch.mouthX);
                mouths.add(ch.mouthZ);
            }
            for (int i = 0; i < ch.x.length - 1; i++) {
                double r =
                        Math.max(
                                                ch.radius[i] * (1 + ch.braid(i) * braidSpan),
                                                ch.radius[i + 1]
                                                        * (1 + ch.braid(i + 1) * braidSpan))
                                        * (1 + bankScale)
                                + 2
                                + Math.max(ch.valley(i), ch.valley(i + 1));
                int ax =
                        (int)
                                Math.floor(
                                        (Math.min(ch.x[i], ch.x[i + 1]) - r - originX) / binBlocks);
                int bx =
                        (int)
                                Math.floor(
                                        (Math.max(ch.x[i], ch.x[i + 1]) + r - originX) / binBlocks);
                int az =
                        (int)
                                Math.floor(
                                        (Math.min(ch.z[i], ch.z[i + 1]) - r - originZ) / binBlocks);
                int bz =
                        (int)
                                Math.floor(
                                        (Math.max(ch.z[i], ch.z[i + 1]) + r - originZ) / binBlocks);
                for (int zz = Math.max(0, az); zz <= Math.min(binsZ - 1, bz); zz++)
                    for (int xx = Math.max(0, ax); xx <= Math.min(bins - 1, bx); xx++) {
                        List<Integer> l = riverLists.get(zz * bins + xx);
                        if (l == null) riverLists.set(zz * bins + xx, l = new ArrayList<>());
                        l.add(c << 16 | i);
                    }
            }
        }
        double[] mouthArray = new double[mouths.size()];
        for (int i = 0; i < mouthArray.length; i++) mouthArray[i] = mouths.get(i);
        return new Network(
                channels,
                originX,
                originZ,
                binBlocks,
                bins,
                binsZ,
                Bins.of(lists),
                Bins.of(riverLists),
                mouthArray,
                lakes);
    }
}
