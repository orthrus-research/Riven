package cc.orthrus.riven.worldgen;

/**
 * A {@link SeededNoise} that remembers the lattice cells it was last asked about, for one carver: the
 * 256 columns of a box lie in a few cells. It answers exactly what the noise would. One thread.
 */
final class NearNoise {
    /** Cells kept along each axis; those next to each other never share a place. */
    private static final int SIDE = 4;

    private final SeededNoise noise;
    private final double[] kept = new double[4 * SIDE * SIDE];
    private final int[] cx = new int[SIDE * SIDE], cz = new int[SIDE * SIDE];
    private final boolean[] held = new boolean[SIDE * SIDE];

    NearNoise(SeededNoise noise) {
        this.noise = noise;
    }

    double sample(double x, double z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        int slot = (iz & SIDE - 1) * SIDE + (ix & SIDE - 1), at = 4 * slot;
        if (!held[slot] || cx[slot] != ix || cz[slot] != iz) {
            for (int k = 0; k < 4; k++) kept[at + k] = noise.corner(ix + (k & 1), iz + (k >> 1));
            cx[slot] = ix;
            cz[slot] = iz;
            held[slot] = true;
        }
        return SeededNoise.between(
                kept[at], kept[at + 1], kept[at + 2], kept[at + 3], x - ix, z - iz);
    }

    /** The least and the greatest value found by {@link #range}. */
    double low, high;

    /**
     * Finds the least and greatest value between two corners. Inside one lattice cell the noise
     * rises or falls steadily along each axis, so its extremes lie at the ends and on the lattice's
     * lines.
     */
    void range(double x0, double x1, double z0, double z1) {
        low = Double.POSITIVE_INFINITY;
        high = Double.NEGATIVE_INFINITY;
        for (double z = z0; ; z = Math.min(z1, Math.floor(z) + 1)) {
            for (double x = x0; ; x = Math.min(x1, Math.floor(x) + 1)) {
                double value = sample(x, z);
                low = Math.min(low, value);
                high = Math.max(high, value);
                if (x >= x1) break;
            }
            if (z >= z1) break;
        }
    }
}
