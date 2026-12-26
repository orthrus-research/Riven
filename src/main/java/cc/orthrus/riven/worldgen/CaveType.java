package cc.orthrus.riven.worldgen;

/**
 * One type of cave of the deep realms. Its cells are a pure function of the seed, the packaged
 * definitions and block coordinates: they never depend on which boxes were asked for before, on the
 * box they were asked for in, or on the thread. Caches are allowed when they are bounded and
 * dropping an entry cannot change a cell.
 */
interface CaveType {
    /** Box edge in blocks, a cube's. */
    int EDGE = 16;

    int CELLS = EDGE * EDGE * EDGE;

    /** Solid cells: the realm's own rock, untouched. */
    byte ROCK = 0;

    /** Solid: the same rock, fallen. Told apart by the measures only, never another block. */
    byte RUBBLE = 1;

    /** Solid: a thin floor that gives way under a walking player. */
    byte UNSTABLE = 2;

    /** Solid: a mineral lining on a wall (crystals). Still the realm's rock in the world. */
    byte LINING = 3;

    /** Solid: a crystal beam, placed as selenite. */
    byte BEAM = 4;

    /** Open cells. */
    byte AIR = 5;

    byte WATER = 6;
    byte LAVA = 7;

    /**
     * A carver over the plans of one world. It holds scratch space, so each thread opens its own; the
     * plans they share.
     */
    Carver open(CavePlans plans);

    /** A carver with plans of its own. */
    default Carver open(long seed) {
        return open(new CavePlans(seed));
    }

    interface Carver {
        /**
         * Fills out, indexed by {@link #index}, with the cells of the box of 16 blocks a side whose
         * lowest corner is (x, y, z). The corner may be any block, not only a cube's. out
         * holds old data on entry.
         */
        void carve(int x, int y, int z, byte[] out);
    }

    /** Position of the cell (lx, ly, lz) of a box, each 0-15. */
    static int index(int lx, int ly, int lz) {
        return ly << 8 | lz << 4 | lx;
    }

    static boolean open(byte cell) {
        return cell >= AIR;
    }
}
