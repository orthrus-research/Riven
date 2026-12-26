package cc.orthrus.riven.worldgen;

import com.google.gson.JsonObject;

/**
 * Falls and cascades (drainage.falls): where the drainage plan keeps a knickpoint instead of
 * grading it away. A fall is never placed: a channel holds its water at a lip and drops in one step
 * only where the ground falls at least dropBlocks beyond the channel's grade within one grid reach
 * and something holds the lip up. The lip test asks, in a fixed order, a fault with throw, a hard
 * bed over softer rock (caprock), a scarp or plateau edge, a hanging tributary over a cold trough
 * wall, a cliffed coast, a lake's hard rim and strong rock; the first that holds is the fall's
 * cause. Rock facts come from the geology column at the lip's Y, so rock that
 * later stands as a cliff in the ground (the plan grades the ground it is given) feeds the same
 * test. A steep mountain stream's pool-riffle units falling cascadeDropBlocks or more, and less
 * than a fall's drop, step instead of riffling: cascades (cause MOUNTAIN); a mountain's larger
 * drops answer the lip test like any other. Below every step a plunge pool, deeper and wider than the bed, takes
 * the curtain; where the water at the lip is colder than icefallBelowCelsius the curtain is ice.
 */
final class Falls {
    /** Why a step holds, in the order the lip test asks. */
    enum Cause {
        FAULT,
        CAPROCK,
        SCARP,
        TROUGH,
        COAST,
        LAKE,
        ROCK,
        MOUNTAIN
    }

    /** The rock at a column: fills its geology column from a sample of its intent. */
    interface Rock {
        void column(double x, double z, TerrainMap.Sample s, GeologyMap.Column out);
    }

    /** A step's least drop beyond the grade, and a cascade's (mountain streams). */
    final double drop, cascade;

    /** Samples along a reach to find its steepest stretch, where the lip stands. */
    final int lipSamples;

    /**
     * A knickpoint is concentrated: the steepest stretch carries at least this share of the
     * ground's fall over the reach (an even slope gives one stretch's share).
     */
    final double knickpoint;

    /** Strong rock at the lip; a caprock's least strength and its lead over the rock below. */
    private final double rockStrength, capStrength, capContrast;

    /** A lake outlet's rim: its least strength. */
    private final double rimStrength;

    /** A fault within faultBlocks of the lip whose throw is at least faultShare of the drop. */
    private final double faultBlocks, faultShare;

    /** Landform weights at the lip (or its foot) that hold a step. */
    private final double scarpWeight, plateauWeight, mountainWeight;

    /** A hanging tributary over a trough wall: the lip colder than this. */
    private final double troughCelsius;

    /**
     * A cliffed coast: a step within coastBlocks of a sea mouth, on a coast shoaling below
     * coastShoalingBelow, on a channel at most coastMaximumWidthBlocks wide (a large river cuts its
     * knickpoint back from the sea).
     */
    private final double coastBlocks, coastShoaling, coastWidth;

    /** Icefalls: the lip colder than this. */
    final double iceCelsius;

    /** Plunge pool: depth head + perDrop x drop (at most maximum). */
    private final double poolHead, poolPerDrop, poolMax;

    /**
     * Plunge pool plan: radius 1 + widenInRadii channel radii across, elongation times that
     * along the reach, its rim ragged by raggedness of the radius; braids keep lengthInRadii
     * radii (at least minimumLengthBlocks) clear about a step.
     */
    final double poolWiden, poolElongation, poolRagged, poolLengthInRadii, poolMinimumLength;

    /**
     * The lip in plan: a horseshoe recessed horseshoeInRadii channel radii upstream at the
     * channel's centre, its face swinging downstream beyond the bed (at most faceSwingInRadii
     * radii), jittered by jitterBlocks over jitterWavelengthBlocks.
     */
    final double horseshoe, faceSwing, lipJitter, lipWave;

    /** The rock source, set once at world construction before any build; null reads no rock. */
    private volatile Rock rock;

    Falls(JsonObject j) {
        drop = Rules.number(j, "dropBlocks", 2, 256);
        cascade = Rules.number(j, "cascadeDropBlocks", 1, drop);
        lipSamples = (int) Rules.number(j, "lipSamples", 1, 64);
        knickpoint = Rules.number(j, "knickpointShare", 0, 1);
        JsonObject r = j.getAsJsonObject("rock");
        rockStrength = Rules.number(r, "strength", 0, 1);
        capStrength = Rules.number(r, "caprockStrength", 0, 1);
        capContrast = Rules.number(r, "caprockContrast", 0, 1);
        rimStrength = Rules.number(r, "lakeRimStrength", 0, 1);
        faultBlocks = Rules.number(r, "faultBlocks", 0, 512);
        faultShare = Rules.number(r, "faultThrowShare", 0, 4);
        JsonObject f = j.getAsJsonObject("landform");
        scarpWeight = Rules.number(f, "scarp", 0, 1);
        plateauWeight = Rules.number(f, "plateauEdge", 0, 1);
        mountainWeight = Rules.number(f, "mountain", 0, 1);
        troughCelsius = Rules.number(f, "troughBelowCelsius", -60, 60);
        coastBlocks = Rules.number(f, "coastBlocks", 0, 4096);
        coastShoaling = Rules.number(f, "coastShoalingBelow", 0, 1);
        coastWidth = Rules.number(f, "coastMaximumWidthBlocks", 0, 256);
        iceCelsius = Rules.number(j, "icefallBelowCelsius", -60, 60);
        JsonObject p = j.getAsJsonObject("pool");
        poolHead = Rules.number(p, "depthBlocks", 0, 32);
        poolPerDrop = Rules.number(p, "depthPerDrop", 0, 1);
        poolMax = Rules.number(p, "maximumDepthBlocks", poolHead, 64);
        poolWiden = Rules.number(p, "widenInRadii", 0, 8);
        poolElongation = Rules.number(p, "elongation", 1, 4);
        poolRagged = Rules.number(p, "raggedness", 0, .5);
        poolLengthInRadii = Rules.number(p, "lengthInRadii", 0, 32);
        poolMinimumLength = Rules.number(p, "minimumLengthBlocks", 1, 128);
        JsonObject l = j.getAsJsonObject("lip");
        horseshoe = Rules.number(l, "horseshoeInRadii", 0, 2);
        faceSwing = Rules.number(l, "faceSwingInRadii", 0, 8);
        lipJitter = Rules.number(l, "jitterBlocks", 0, 8);
        lipWave = Rules.number(l, "jitterWavelengthBlocks", 1, 64);
    }

    void rock(Rock rock) {
        this.rock = rock;
    }

    /** Whether a pool-riffle unit falling this far on ground this mountainous steps instead. */
    boolean cascades(double drop, double mountain) {
        return drop >= cascade && drop < this.drop && mountain >= mountainWeight;
    }

    /** The plunge pool's extra depth below a step of this drop. */
    double poolDepth(double drop) {
        return Math.min(poolMax, poolHead + poolPerDrop * drop);
    }

    /** The lip's offset along the reach (negative upstream) at {@code lat} blocks across it. */
    double curve(double lat, double radius, double jitter) {
        double u = lat / Math.max(1, radius);
        double base = Math.min(faceSwing * radius, horseshoe * radius * (u * u - 1));
        return base + lipJitter * jitter;
    }

    /** Facts about the reach a lip stands on, from the plan. */
    static final class Reach {
        /** The tributary meets its main channel at the reach's foot. */
        boolean hanging;

        /** The reach leaves a drainage lake. */
        boolean outlet;

        /** Distance along the course to a sea mouth (infinite for none). */
        double toSea;

        /** The channel's width at the lip. */
        double width;

        /** Blocks the lip must keep from the reach's end (a hanging tributary's junction). */
        double keep;

        /** Scratch for the lip's rock. */
        final GeologyMap.Column column = new GeologyMap.Column();
    }

    /**
     * What holds a step from {@code upper} down to {@code lower} at a lip, or null for nothing:
     * {@code lip} and {@code foot} are intent samples at the lip and the foot of the steepest
     * stretch (the lip a full sample, so the geology column can read it).
     */
    Cause hold(
            double x,
            double z,
            TerrainMap.Sample lip,
            TerrainMap.BaseSample foot,
            double upper,
            double lower,
            Reach reach) {
        double drop = upper - lower;
        Rock source = rock;
        if (source != null) {
            GeologyMap.Column g = reach.column;
            source.column(x, z, lip, g);
            if (g.faultDistance <= faultBlocks && Math.abs(g.faultThrow) >= faultShare * drop)
                return Cause.FAULT;
            double top = g.formation((long) Math.floor(upper - 1)).strength;
            double face = g.formation((long) Math.floor(lower + .5 * drop)).strength;
            if (top >= capStrength && top - face >= capContrast) return Cause.CAPROCK;
            Cause form = landform(lip, foot, reach);
            if (form != null) return form;
            if (reach.outlet && top >= rimStrength) return Cause.LAKE;
            return top >= rockStrength ? Cause.ROCK : null;
        }
        return landform(lip, foot, reach);
    }

    private Cause landform(TerrainMap.BaseSample lip, TerrainMap.BaseSample foot, Reach reach) {
        if (Math.max(lip.land.scarp, foot.land.scarp) >= scarpWeight
                || lip.land.plateau - foot.land.plateau >= plateauWeight) return Cause.SCARP;
        if (reach.hanging && lip.climate.celsius < troughCelsius) return Cause.TROUGH;
        if (reach.toSea <= coastBlocks
                && reach.width <= coastWidth
                && lip.ocean.shoaling < coastShoaling) return Cause.COAST;
        return null;
    }
}
