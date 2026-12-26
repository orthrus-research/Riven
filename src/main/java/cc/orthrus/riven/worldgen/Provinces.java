package cc.orthrus.riven.worldgen;

/**
 * Which kind of country a place of one level lies in. Each level has its own map of provinces, about
 * {@link #SPACING} blocks across with straight, uneven edges, and three kinds that share it by
 * weight. A plan asks once, at its own centre, so a cave is wholly of one kind and never cut by a
 * border.
 */
final class Provinces {
    /** Mean width of a province. */
    static final int SPACING = 750;

    /** Upper Beneath: one long fault with splays, crossing joint sets, shattered rock with pipes. */
    static final int FAULTED = 0, JOINTED = 1, SHATTERED = 2;

    /** Lower Beneath: breakdown halls, slabs slipped along dipping beds, tall stoped chambers. */
    static final int BREAKDOWN = 0, SLABS = 1, STOPED = 2;

    /** Upper Infernal: gas foams, drained lava lakes, melt channels with little beside them. */
    static final int FOAM = 0, LAKES = 1, CONDUITS = 2;

    /** Lowest Infernal: ring collapses, long rifts, slag halls. */
    static final int RINGS = 0, RIFTS = 1, HALLS = 2;

    /** Each level's shares, from the top down. */
    private static final double[][] SHARES = {
        {0.35, 0.30, 0.35}, {0.40, 0.35, 0.25}, {0.35, 0.35, 0.30}, {0.40, 0.30, 0.30}
    };

    private final long seed;

    Provinces(long worldSeed) {
        seed = SeededNoise.mix(worldSeed ^ 0x50524f56494e4345L);
    }

    /** The kind at a column of a layer counted up from the world floor. */
    int at(int layer, double x, double z) {
        int level = 3 - layer / 2;
        long salt = SeededNoise.mix(seed + level);
        int cx = (int) Math.floor(x / SPACING), cz = (int) Math.floor(z / SPACING);
        double best = Double.POSITIVE_INFINITY;
        long hash = 0;
        for (int b = cz - 1; b <= cz + 1; b++)
            for (int a = cx - 1; a <= cx + 1; a++) {
                long h = SeededNoise.cell(salt, a, b);
                double px = (a + 0.1 + 0.8 * SeededNoise.unit(h)) * SPACING - x;
                double pz = (b + 0.1 + 0.8 * SeededNoise.unit(SeededNoise.mix(h))) * SPACING - z;
                double d = px * px + pz * pz;
                if (d >= best) continue;
                best = d;
                hash = h;
            }
        double pick = SeededNoise.unit(SeededNoise.mix(hash + 5));
        for (int k = 0; k < 2; k++) if ((pick -= SHARES[level][k]) < 0) return k;
        return 2;
    }
}
