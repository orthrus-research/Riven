package cc.orthrus.lod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * The run mesher of distant terrain (Quadrature docs/DISTANT.md, Faces), as a counter that also
 * writes the 8-byte face records.
 *
 * <p>Rules, for the 64 x 64 interior of a {@link RunTile} (the apron only supplies neighbours):
 *
 * <ul>
 *   <li>Open space is a maximal Y interval of a column with no opaque run (air, detail, water,
 *       leaves). With the exposure rule on, an open interval counts only if it can be reached from
 *       the tile's open top or its sides (every apron interval), through open intervals of
 *       neighbouring columns that overlap in Y. Unreached intervals are treated as solid.
 *   <li>Opaque runs: a top (bottom) face where the run above (below) is open; against each of the
 *       four neighbours one side face per open interval of the neighbour that overlaps the run.
 *       Side faces are therefore split by this column's material; {@link Result#sidesUnsplit}
 *       counts them with material ignored.
 *   <li>Leaves (non-opaque solids): the same, but no face against opaque runs or other leaves.
 *       {@link Result#leavesLiteral} counts leaf faces when leaves do not cull leaves.
 *   <li>Water: its own layer of top faces where the run above is not water or opaque. The bed under
 *       it is meshed as opaque, because water is open.
 *   <li>Detail runs (plants, snow layers) are open and make no face.
 *   <li>Top faces of one category, material, Y and sky light merge greedily into rectangles.
 *   <li>Closed tiles: on the perimeter, each outward side also covers the part of every opaque
 *       span the neighbour hides. {@link Result#closedExtra} counts one face per hidden piece of a
 *       span (the skirt needs no material split); {@link Result#closedExtraSplit} splits by run.
 * </ul>
 *
 * Record (64 bits, low to high): x 6, z 6, y 12 (from the floor), extent 12 (side: height - 1;
 * top and bottom: width - 1 in 6, depth - 1 in 6), direction 3, material 13, sky light 4,
 * occlusion 8 (left zero here).
 */
public final class RunMesher {
    public static final int TOP = 0, BOTTOM = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;
    public static final int OPAQUE = 0, LEAVES = 1, WATER = 2;
    private static final int[] STEP = {0, 0, -RunTile.SIDE, RunTile.SIDE, -1, 1};

    public static final class Result {
        /** Faces by category and direction: tops merged, exposure as asked, tile not closed. */
        public final long[][] faces = new long[3][6];

        /** Top faces by category before merging. */
        public final long[] topsUnmerged = new long[3];

        /** Opaque side faces with material ignored: one per open interval and solid span. */
        public long sidesUnsplit;

        /** Leaf faces by direction when leaves do not cull other leaves (tops unmerged). */
        public final long[] leavesLiteral = new long[6];

        public long closedExtra, closedExtraSplit;

        /**
         * Runs the faces can need: a column's runs with those lying wholly below the lowest
         * reached open space of the column and its four neighbours counted as one.
         */
        public long neededRuns;
        public long openIntervals, hiddenIntervals;
        public int minimumFaceY = Integer.MAX_VALUE, maximumFaceY = Integer.MIN_VALUE;

        /** Records by direction group; counts are in {@link #recordCount}. */
        public long[][] records = new long[6][256];

        public final int[] recordCount = new int[6];

        public long total() {
            long sum = 0;
            for (long[] row : faces) for (long value : row) sum += value;
            return sum;
        }

        void clear() {
            for (long[] row : faces) Arrays.fill(row, 0);
            Arrays.fill(topsUnmerged, 0);
            Arrays.fill(leavesLiteral, 0);
            Arrays.fill(recordCount, 0);
            sidesUnsplit = closedExtra = closedExtraSplit = openIntervals = hiddenIntervals = 0;
            neededRuns = 0;
            minimumFaceY = Integer.MAX_VALUE;
            maximumFaceY = Integer.MIN_VALUE;
        }

        void record(int direction, long value) {
            int n = recordCount[direction];
            if (n == records[direction].length)
                records[direction] = Arrays.copyOf(records[direction], n * 2);
            records[direction][n] = value;
            recordCount[direction] = n + 1;
        }
    }

    // Open intervals of the tile's columns.
    private final int[] intervalStart = new int[RunTile.COLUMNS + 1];
    private int[] low = new int[RunTile.COLUMNS * 2], high = new int[RunTile.COLUMNS * 2];
    private int[] intervalColumn = new int[RunTile.COLUMNS * 2];
    private boolean[] reached = new boolean[RunTile.COLUMNS * 2];
    private int[] runInterval = new int[RunTile.COLUMNS * 8];
    private int[] stack = new int[RunTile.COLUMNS * 2];

    private final Map<Long, long[]> tops = new HashMap<>();
    private final ArrayList<long[]> spare = new ArrayList<>();
    private RunTile tile;
    private Result result;

    public void mesh(RunTile tile, boolean exposure, Result result) {
        this.tile = tile;
        this.result = result;
        result.clear();
        intervals();
        reach(exposure);
        for (long[] mask : tops.values()) spare.add(mask);
        tops.clear();
        for (int z = 0; z < RunTile.CELLS; z++)
            for (int x = 0; x < RunTile.CELLS; x++) column(x, z);
        merge();
    }

    private void intervals() {
        int runs = tile.runs();
        if (runInterval.length < runs) runInterval = new int[runs * 2];
        int count = 0;
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            intervalStart[c] = count;
            int open = -1;
            for (int i = tile.start[c]; i < tile.start[c + 1]; i++) {
                if (tile.kind[i] == RunTile.OPAQUE) {
                    runInterval[i] = -1;
                    open = -1;
                    continue;
                }
                if (open < 0) {
                    if (count == low.length) grow();
                    open = count++;
                    low[open] = tile.bottom(c, i);
                    intervalColumn[open] = c;
                }
                high[open] = tile.top[i];
                runInterval[i] = open;
            }
        }
        intervalStart[RunTile.COLUMNS] = count;
        result.openIntervals = count;
    }

    private void grow() {
        int size = low.length * 2;
        low = Arrays.copyOf(low, size);
        high = Arrays.copyOf(high, size);
        intervalColumn = Arrays.copyOf(intervalColumn, size);
        reached = Arrays.copyOf(reached, size);
        stack = Arrays.copyOf(stack, size);
    }

    private void reach(boolean exposure) {
        int count = intervalStart[RunTile.COLUMNS];
        if (!exposure) {
            Arrays.fill(reached, 0, count, true);
            return;
        }
        Arrays.fill(reached, 0, count, false);
        int depth = 0;
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            int x = c % RunTile.SIDE, z = c / RunTile.SIDE;
            boolean apron = x == 0 || z == 0 || x == RunTile.SIDE - 1 || z == RunTile.SIDE - 1;
            for (int j = intervalStart[c]; j < intervalStart[c + 1]; j++)
                if (apron || high[j] == tile.ceilingY) {
                    reached[j] = true;
                    stack[depth++] = j;
                }
        }
        while (depth > 0) {
            int j = stack[--depth], c = intervalColumn[j];
            int x = c % RunTile.SIDE, z = c / RunTile.SIDE;
            for (int d = NORTH; d <= EAST; d++) {
                if ((d == WEST && x == 0)
                        || (d == EAST && x == RunTile.SIDE - 1)
                        || (d == NORTH && z == 0)
                        || (d == SOUTH && z == RunTile.SIDE - 1)) continue;
                int n = c + STEP[d];
                for (int m = intervalStart[n]; m < intervalStart[n + 1]; m++)
                    if (!reached[m] && low[m] < high[j] && low[j] < high[m]) {
                        reached[m] = true;
                        stack[depth++] = m;
                    }
            }
        }
        for (int j = 0; j < count; j++) if (!reached[j]) result.hiddenIntervals++;
    }

    private boolean open(int run) {
        int interval = runInterval[run];
        return interval >= 0 && reached[interval];
    }

    private void column(int x, int z) {
        int c = RunTile.column(x, z), first = tile.start[c], end = tile.start[c + 1];
        for (int r = first; r < end; r++) {
            byte kind = tile.kind[r];
            if (kind == RunTile.AIR || kind == RunTile.DETAIL) continue;
            int bottom = tile.bottom(c, r), top = tile.top[r], material = tile.material[r];
            boolean above = r + 1 < end, below = r > first;
            if (kind == RunTile.OPAQUE) {
                if (above && open(r + 1)) top(OPAQUE, x, z, top, material, skyLight(r + 1, end));
                if (below && open(r - 1)) bottom(OPAQUE, x, z, bottom, material);
                for (int d = NORTH; d <= EAST; d++) opaqueSides(x, z, c + STEP[d], d, r, c);
            } else if (kind == RunTile.LEAVES) {
                if (!open(r)) continue;
                if (above && tile.kind[r + 1] != RunTile.OPAQUE) {
                    result.leavesLiteral[TOP]++;
                    if (tile.kind[r + 1] != RunTile.LEAVES)
                        top(LEAVES, x, z, top, material, skyLight(r + 1, end));
                }
                if (below && tile.kind[r - 1] != RunTile.OPAQUE) {
                    result.leavesLiteral[BOTTOM]++;
                    if (tile.kind[r - 1] != RunTile.LEAVES) bottom(LEAVES, x, z, bottom, material);
                }
                for (int d = NORTH; d <= EAST; d++)
                    leafSides(x, z, c + STEP[d], d, bottom, top, material);
            } else if (kind == RunTile.WATER) {
                if (open(r) && above && tile.kind[r + 1] != RunTile.OPAQUE)
                    top(WATER, x, z, top, material, skyLight(r + 1, end));
            }
        }
        int lowestOpen = lowestOpen(c);
        for (int d = NORTH; d <= EAST; d++) lowestOpen = Math.min(lowestOpen, lowestOpen(c + STEP[d]));
        int buried = 0;
        for (int r = first; r < end && tile.top[r] <= lowestOpen; r++) buried++;
        result.neededRuns += end - first - buried + (buried > 0 ? 1 : 0);
        // Material ignored: opaque spans against the neighbours' open intervals; and the skirt.
        int spanBottom = 0;
        boolean inSpan = false;
        for (int r = first; r <= end; r++) {
            boolean opaque = r < end && tile.kind[r] == RunTile.OPAQUE;
            if (opaque && !inSpan) {
                inSpan = true;
                spanBottom = tile.bottom(c, r);
            } else if (!opaque && inSpan) {
                inSpan = false;
                int spanTop = tile.top[r - 1];
                for (int d = NORTH; d <= EAST; d++) {
                    int n = c + STEP[d];
                    for (int m = intervalStart[n]; m < intervalStart[n + 1]; m++)
                        if (reached[m] && low[m] < spanTop && spanBottom < high[m])
                            result.sidesUnsplit++;
                    if (outward(x, z, d)) result.closedExtra += hidden(n, spanBottom, spanTop);
                }
            }
        }
        for (int d = NORTH; d <= EAST; d++)
            if (outward(x, z, d))
                for (int r = first; r < end; r++)
                    if (tile.kind[r] == RunTile.OPAQUE)
                        result.closedExtraSplit +=
                                hidden(c + STEP[d], tile.bottom(c, r), tile.top[r]);
    }

    private int lowestOpen(int column) {
        for (int m = intervalStart[column]; m < intervalStart[column + 1]; m++)
            if (reached[m]) return low[m];
        return tile.ceilingY;
    }

    private static boolean outward(int x, int z, int direction) {
        return (direction == WEST && x == 0)
                || (direction == EAST && x == RunTile.CELLS - 1)
                || (direction == NORTH && z == 0)
                || (direction == SOUTH && z == RunTile.CELLS - 1);
    }

    /** Pieces of [bottom, top) that no reached open interval of the neighbour covers. */
    private int hidden(int neighbour, int bottom, int top) {
        int pieces = 0, cursor = bottom;
        for (int m = intervalStart[neighbour]; m < intervalStart[neighbour + 1]; m++) {
            if (!reached[m] || high[m] <= cursor || low[m] >= top) continue;
            if (low[m] > cursor) pieces++;
            cursor = high[m];
        }
        return cursor < top ? pieces + 1 : pieces;
    }

    private void opaqueSides(int x, int z, int neighbour, int direction, int run, int column) {
        int bottom = tile.bottom(column, run), top = tile.top[run];
        for (int m = intervalStart[neighbour]; m < intervalStart[neighbour + 1]; m++) {
            if (!reached[m] || low[m] >= top || bottom >= high[m]) continue;
            int from = Math.max(bottom, low[m]), to = Math.min(top, high[m]);
            side(OPAQUE, direction, x, z, from, to, tile.material[run]);
        }
    }

    private void leafSides(
            int x, int z, int neighbour, int direction, int bottom, int top, int material) {
        for (int m = intervalStart[neighbour]; m < intervalStart[neighbour + 1]; m++)
            if (reached[m] && low[m] < top && bottom < high[m]) result.leavesLiteral[direction]++;
        int from = Integer.MIN_VALUE;
        for (int i = tile.start[neighbour]; i < tile.start[neighbour + 1]; i++) {
            int runBottom = tile.bottom(neighbour, i), runTop = tile.top[i];
            if (runTop <= bottom) continue;
            if (runBottom >= top) break;
            byte kind = tile.kind[i];
            boolean shows = kind != RunTile.OPAQUE && kind != RunTile.LEAVES && open(i);
            if (shows && from == Integer.MIN_VALUE) from = Math.max(runBottom, bottom);
            if (!shows && from != Integer.MIN_VALUE) {
                side(LEAVES, direction, x, z, from, runBottom, material);
                from = Integer.MIN_VALUE;
            }
            if (shows && runTop >= top) {
                side(LEAVES, direction, x, z, from, top, material);
                from = Integer.MIN_VALUE;
            }
        }
    }

    /** Sky light on a face under the runs from {@code run} up: leaves take 1 a block, water 3. */
    private int skyLight(int run, int end) {
        int light = 15;
        for (int i = run; i < end && light > 0; i++) {
            byte kind = tile.kind[i];
            if (kind == RunTile.OPAQUE) return 0;
            int height = tile.top[i] - tile.top[i - 1];
            if (kind == RunTile.LEAVES) light -= height;
            else if (kind == RunTile.WATER) light -= 3 * height;
        }
        return Math.max(0, light);
    }

    private void span(int y) {
        result.minimumFaceY = Math.min(result.minimumFaceY, y);
        result.maximumFaceY = Math.max(result.maximumFaceY, y);
    }

    private static long pack(
            int x, int z, int y, int extent, int direction, int material, int light) {
        return (long) x
                | (long) z << 6
                | (long) (y & 0xFFF) << 12
                | (long) (extent & 0xFFF) << 24
                | (long) direction << 36
                | (long) (material & 0x1FFF) << 39
                | (long) light << 52;
    }

    private void side(int category, int direction, int x, int z, int from, int to, int material) {
        result.faces[category][direction]++;
        span(from);
        span(to);
        result.record(direction, pack(x, z, from - tile.floorY, to - from - 1, direction, material, 15));
    }

    private void bottom(int category, int x, int z, int y, int material) {
        result.faces[category][BOTTOM]++;
        span(y);
        result.record(BOTTOM, pack(x, z, y - tile.floorY, 0, BOTTOM, material, 0));
    }

    private void top(int category, int x, int z, int y, int material, int light) {
        result.topsUnmerged[category]++;
        span(y);
        long key =
                (long) category << 60
                        | (long) material << 20
                        | (long) (y - tile.floorY) << 4
                        | light;
        long[] mask = tops.get(key);
        if (mask == null) {
            mask = spare.isEmpty() ? new long[RunTile.CELLS] : spare.remove(spare.size() - 1);
            Arrays.fill(mask, 0);
            tops.put(key, mask);
        }
        mask[z] |= 1L << x;
    }

    private void merge() {
        for (Map.Entry<Long, long[]> entry : tops.entrySet()) {
            long key = entry.getKey();
            int category = (int) (key >>> 60), material = (int) (key >>> 20 & 0x1FFF);
            int y = (int) (key >>> 4 & 0xFFFF), light = (int) (key & 15);
            long[] mask = entry.getValue();
            for (int z = 0; z < RunTile.CELLS; z++)
                while (mask[z] != 0) {
                    int x = Long.numberOfTrailingZeros(mask[z]);
                    int width = Long.numberOfTrailingZeros(~(mask[z] >>> x));
                    long bits = (width == 64 ? -1L : (1L << width) - 1) << x;
                    int depth = 1;
                    while (z + depth < RunTile.CELLS && (mask[z + depth] & bits) == bits) depth++;
                    for (int i = 0; i < depth; i++) mask[z + i] &= ~bits;
                    result.faces[category][TOP]++;
                    result.record(
                            TOP, pack(x, z, y, (width - 1) | (depth - 1) << 6, TOP, material, light));
                }
        }
    }
}
