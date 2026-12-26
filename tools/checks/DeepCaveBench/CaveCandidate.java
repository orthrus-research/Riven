package cc.orthrus.riven.worldgen;

import java.util.List;

/** A cave type, or several merged, as DeepCaveBench measures it. */
interface CaveCandidate extends CaveType {
    /** The name on the command line and on the images. */
    String name();

    /**
     * Where a candidate whose features are too rare for the bench's usual windows asks it to look:
     * the window is centred on (x, z), and images of the heights from low to high are added. The
     * note goes into the report. A candidate that does not override this gets the usual windows.
     */
    default Focus focus(long seed) {
        return null;
    }

    record Focus(int x, int z, int low, int high, String note) {}

    /**
     * The halls whose centres lie in x0 to x1 and z0 to z1, the upper ends left out, for the
     * measures of placement and forms; nothing is carved. A candidate without halls has none.
     */
    default List<Hall> halls(long seed, int x0, int z0, int x1, int z1) {
        return List.of();
    }

    /** A hall's centre, its layer of 144 counted up from the world floor, and its form's name. */
    record Hall(double x, double z, int layer, String form) {}
}
