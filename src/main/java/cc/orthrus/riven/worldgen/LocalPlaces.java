package cc.orthrus.riven.worldgen;

/**
 * Which local place of the deep caves a block lies in, read from the plans the generator shares. It
 * changes no block. Plans are read with scratch state of its own, so one thread uses one instance.
 */
public final class LocalPlaces {
    /** What a block's air can take from its place. */
    public enum Place {
        NONE("none"),
        SHAFT("shaft"),
        GAS_POCKET("gas pocket");

        private final String text;

        Place(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** A great shaft or its foot hall: the shaft's top, and how far the block is from its axis. */
    record Shaft(int top, double distance) {}

    private final PackedCells.Cells pockets;
    private final GreatShafts.Shafts shafts;

    public LocalPlaces(CavePlans plans) {
        pockets = new PackedCells.Cells(plans);
        shafts = new GreatShafts.Shafts(plans);
    }

    /** As {@link PackedCells.Cells#gas}. */
    boolean gasPocket(int x, int y, int z, int above, double dip) {
        return pockets.gas(x, y, z, above, dip);
    }

    /** The shaft of the block's lattice cell whose height holds the block, or null. */
    Shaft shaft(int x, int y, int z) {
        GreatShafts.Plan p = shafts.spanning(x, y, z);
        if (p == null) return null;
        int axis = Math.max(p.foot, Math.min(p.top - 1, y));
        double distance =
                StrictMath.hypot(
                        x + 0.5 - p.axisX[axis - p.foot], z + 0.5 - p.axisZ[axis - p.foot]);
        return new Shaft(p.top, distance);
    }
}
