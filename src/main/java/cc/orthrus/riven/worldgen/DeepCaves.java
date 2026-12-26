package cc.orthrus.riven.worldgen;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * The caves of the two deep realms: seven types at once, and the cracks into crystal rooms. Each one
 * carves the box as it would alone, and the cells are merged: open beats every solid, then
 * unstable, rubble, beam or lining, and rock. In the Infernal Deep lava is decided last, from the
 * layer's one lava height alone: every open cell below it is lava and every other open cell is air,
 * so no lava can stand beside dry air. A type that keeps a feature dry below that height on its own
 * is flooded here.
 *
 * <p>Then {@link UnstableStone} says which of the rock left standing is unstable.
 */
public final class DeepCaves {
    /** Merge rank of each cell value: rock, rubble, unstable, lining, beam, the three open ones. */
    private static final byte[] RANK = {0, 2, 3, 1, 1, 4, 4, 4};

    /** The cells of a box no cave reaches. */
    private static final byte[] UNTOUCHED = new byte[CaveType.CELLS];

    private static final int FLOOR = CollapseChambers.WORLD_FLOOR, TOP = CollapseChambers.TOP;
    private static final int LAYER = CollapseChambers.LAYER;

    /** A type and the heights outside which it leaves every cell rock: low up to high. */
    record Member(CaveType type, int low, int high) {
        boolean meets(int y) {
            return y < high && y + CaveType.EDGE > low;
        }
    }

    /** The caves that lie where they do on their own. */
    static final List<Member> CAVES =
            List.of(
                    new Member(new CollapseChambers(), FLOOR, TOP),
                    new Member(new FractureNetwork(), FLOOR + 4 * LAYER, TOP),
                    new Member(new MeltChannels(), FLOOR + 2 * LAYER, FLOOR + 4 * LAYER),
                    new Member(new PackedCells(), FLOOR + 2 * LAYER, TOP),
                    new Member(new CrushedSeams(), FLOOR, FLOOR + 6 * LAYER),
                    new Member(new GreatShafts(), FLOOR + 3 * LAYER, FLOOR + 6 * LAYER),
                    new Member(new BrecciaPipes(), FLOOR + 6 * LAYER, TOP));

    /** Every type: the caves, and the cracks that lead from them into crystal rooms. */
    static final List<Member> MEMBERS =
            Stream.concat(
                            CAVES.stream(),
                            Stream.of(new Member(new RoomCracks(), FLOOR + 6 * LAYER, TOP)))
                    .toList();

    private final UnstableStone stone;

    /** The unstable cells of the cube last carved, as {@link UnstableStone#mark} sets them. */
    private final short[] unstable = new short[CaveType.EDGE * CaveType.EDGE];

    private byte[] cells = UNTOUCHED;

    /**
     * The caves of one world, for one thread: it holds scratch space, and shares the plans. realms
     * must be the same world's.
     */
    public DeepCaves(CavePlans plans, RealmMap realms) {
        stone = new UnstableStone(plans, open(plans, MEMBERS), realms, UnstableStone.SETTINGS);
    }

    /**
     * Carves the cube at these cube coordinates. Returns whether any cell of it is open, unstable
     * or a crystal beam; {@link #air}, {@link #lava}, {@link #unstable} and {@link #beam} then tell
     * each cell until the next call.
     */
    public boolean carve(int cubeX, int cubeY, int cubeZ) {
        cells = stone.cube(cubeX, cubeY, cubeZ);
        if (stone.mark(cubeX, cubeY, cubeZ, unstable)) return true;
        for (byte cell : cells) if (CaveType.open(cell) || cell == CaveType.BEAM) return true;
        return false;
    }

    /** Whether the cell (lx, ly, lz) of the cube last carved, each 0-15, is open and dry. */
    public boolean air(int lx, int ly, int lz) {
        return cells[CaveType.index(lx, ly, lz)] == CaveType.AIR;
    }

    /** Whether the cell (lx, ly, lz) of the cube last carved, each 0-15, holds lava. */
    public boolean lava(int lx, int ly, int lz) {
        return cells[CaveType.index(lx, ly, lz)] == CaveType.LAVA;
    }

    /** Whether the cell (lx, ly, lz) of the cube last carved, each 0-15, is a crystal beam. */
    public boolean beam(int lx, int ly, int lz) {
        return cells[CaveType.index(lx, ly, lz)] == CaveType.BEAM;
    }

    /** Whether the rock of the cell (lx, ly, lz) of the cube last carved, each 0-15, is unstable. */
    public boolean unstable(int lx, int ly, int lz) {
        return (unstable[ly << 4 | lz] >> lx & 1) != 0;
    }

    /** A carver of the given types merged. */
    static CaveType.Carver open(CavePlans plans, List<Member> members) {
        CaveType.Carver[] carvers = new CaveType.Carver[members.size()];
        for (int i = 0; i < carvers.length; i++) carvers[i] = members.get(i).type().open(plans);
        byte[] one = new byte[CaveType.CELLS];
        return (x, y, z, out) -> {
            Arrays.fill(out, CaveType.ROCK);
            boolean any = false;
            for (int i = 0; i < carvers.length; i++) {
                if (!members.get(i).meets(y)) continue;
                carvers[i].carve(x, y, z, one);
                if (Arrays.equals(one, UNTOUCHED)) continue;
                any = true;
                for (int c = 0; c < one.length; c++)
                    if (one[c] != CaveType.ROCK && RANK[one[c]] > RANK[out[c]]) out[c] = one[c];
            }
            if (!any) return;
            for (int ly = 0; ly < CaveType.EDGE; ly++) {
                int lava = lavaBelow(y + ly);
                if (lava == Integer.MIN_VALUE) continue;
                byte fill = y + ly < lava ? CaveType.LAVA : CaveType.AIR;
                for (int c = ly << 8; c < (ly + 1) << 8; c++)
                    if (CaveType.open(out[c])) out[c] = fill;
            }
        };
    }

    /** The lava height of the layer that holds y, or MIN_VALUE where a layer has no lava. */
    static int lavaBelow(int y) {
        int layer = Math.floorDiv(y - FLOOR, LAYER);
        if (layer < 0 || layer >= CollapseChambers.LAYERS) return Integer.MIN_VALUE;
        int melt = CollapseChambers.meltAbove(layer);
        return melt > 0 ? FLOOR + layer * LAYER + melt : Integer.MIN_VALUE;
    }
}
