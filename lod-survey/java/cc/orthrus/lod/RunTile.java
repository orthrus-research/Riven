package cc.orthrus.lod;

import java.util.Arrays;

/**
 * One distant-terrain tile: 64 x 64 columns of vertical runs plus a one-cell apron (66 x 66), for
 * cells {@code 1 << level} blocks wide. Y stays at one block. No Minecraft dependency: a run is a
 * top Y, a material index and a kind.
 *
 * <p>Runs of a column are contiguous from {@link #floorY} to {@link #ceilingY}; a run's bottom is
 * the previous run's top. Neighbouring runs of one material are merged as they are added. Columns
 * are filled in index order, {@code (z + 1) * SIDE + (x + 1)} for x and z in -1..64.
 */
public final class RunTile {
    public static final int CELLS = 64, SIDE = CELLS + 2, COLUMNS = SIDE * SIDE;

    /** Kinds: what the mesher needs to know about a material. */
    public static final byte AIR = 0, OPAQUE = 1, LEAVES = 2, WATER = 3, DETAIL = 4;

    public final int floorY, ceilingY;
    public int level, originX, originZ;

    /** Per column: index of its first run; {@code start[COLUMNS]} is the run count. */
    public final int[] start = new int[COLUMNS + 1];

    public int[] top = new int[COLUMNS * 8];
    public int[] material = new int[COLUMNS * 8];
    public byte[] kind = new byte[COLUMNS * 8];

    /** Columns whose runs include a DETAIL run (a plant, a snow layer: tint, not geometry). */
    public int detailColumns;

    private int column = -1, runs, cursorY;

    public RunTile(int floorY, int ceilingY) {
        this.floorY = floorY;
        this.ceilingY = ceilingY;
    }

    public void reset(int level, int originX, int originZ) {
        this.level = level;
        this.originX = originX;
        this.originZ = originZ;
        column = -1;
        runs = 0;
        detailColumns = 0;
    }

    public void beginColumn() {
        if (column >= 0 && cursorY != ceilingY)
            throw new IllegalStateException("Column " + column + " ends at " + cursorY);
        column++;
        start[column] = runs;
        cursorY = floorY;
    }

    public void addRun(int bottom, int topExclusive, int materialIndex, byte runKind) {
        if (bottom != cursorY || topExclusive <= bottom || topExclusive > ceilingY)
            throw new IllegalStateException(
                    "Run " + bottom + ".." + topExclusive + " after " + cursorY);
        cursorY = topExclusive;
        if (runs > start[column] && material[runs - 1] == materialIndex) {
            top[runs - 1] = topExclusive;
            return;
        }
        if (runs == top.length) {
            top = Arrays.copyOf(top, runs * 2);
            material = Arrays.copyOf(material, runs * 2);
            kind = Arrays.copyOf(kind, runs * 2);
        }
        if (runKind == DETAIL && !columnHasDetail()) detailColumns++;
        top[runs] = topExclusive;
        material[runs] = materialIndex;
        kind[runs] = runKind;
        runs++;
    }

    private boolean columnHasDetail() {
        for (int i = start[column]; i < runs; i++) if (kind[i] == DETAIL) return true;
        return false;
    }

    public void finish() {
        if (column != COLUMNS - 1 || cursorY != ceilingY)
            throw new IllegalStateException("Tile incomplete at column " + column);
        start[COLUMNS] = runs;
    }

    public int runs() {
        return start[COLUMNS];
    }

    public int bottom(int column, int run) {
        return run == start[column] ? floorY : top[run - 1];
    }

    public static int column(int x, int z) {
        return (z + 1) * SIDE + x + 1;
    }

    /** Runs in the 64 x 64 interior, the apron left out. */
    public int interiorRuns() {
        int total = 0;
        for (int z = 0; z < CELLS; z++) {
            int first = column(0, z), last = column(CELLS - 1, z);
            total += start[last + 1] - start[first];
        }
        return total;
    }

    public int maximumInteriorRuns() {
        int most = 0;
        for (int z = 0; z < CELLS; z++)
            for (int x = 0; x < CELLS; x++) {
                int c = column(x, z);
                most = Math.max(most, start[c + 1] - start[c]);
            }
        return most;
    }
}
