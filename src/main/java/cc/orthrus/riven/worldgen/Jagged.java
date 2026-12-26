package cc.orthrus.riven.worldgen;

/**
 * Walls that broke along joints. Rock is cut into uneven blocks laid like masonry, and a wall moves
 * by whole blocks: most stay where the shape put them, some fell out, a few still stand proud. A
 * shape asks how far the wall moved at a point near it and adds that to its signed distance. The
 * answer depends on the seed and the point alone; what was worked out for the block before is kept
 * only because the next point mostly lies in the same one. One thread.
 */
final class Jagged {
    /** The block last looked up: its centre and hash. */
    double u, v;

    long hash;

    /** What the last block was looked up with: its wall, sizes, pair of courses, course and pair. */
    private long wall;

    private double wideWas = Double.NaN, tallWas = Double.NaN;
    private int pairWas, twoWas;
    private boolean overWas, rightWas;

    /** What followed from them: the pair's hash and split, the course's hash and shift, the cut. */
    private long pairHash, courseHash, twoHash;

    private double split, shift, cut;

    /** Where a height or a place along is surely in the same pair, short of its ends by EDGE. */
    private static final double EDGE = 1e-6;

    private double pairLow, pairHigh, twoLow, twoHigh;

    /** Looks up the block of a wall that holds (a, b), blocks being about wide x tall. */
    void block(long seed, double a, double b, double wide, double tall) {
        // Courses in pairs of unequal height, each shifted along by its own hash.
        boolean other = seed != wall || wide != wideWas || tall != tallWas;
        int pair = pairWas;
        // Well inside the last pair no division is needed to tell that it is the same.
        if (other || !(b > pairLow && b < pairHigh)) pair = (int) Math.floor(b / (2 * tall));
        if (other || pair != pairWas) {
            other = true;
            pairLow = pair * 2 * tall + EDGE;
            pairHigh = (pair + 1) * 2 * tall - EDGE;
            wall = seed;
            wideWas = wide;
            tallWas = tall;
            pairWas = pair;
            pairHash = SeededNoise.mix(seed ^ pair * 0x9e3779b97f4a7c15L);
            split = (pair + 0.3 + 0.4 * SeededNoise.unit(pairHash)) * 2 * tall;
        }
        boolean over = b >= split;
        double low = over ? split : pair * 2 * tall, high = over ? (pair + 1) * 2 * tall : split;
        if (other || over != overWas) {
            other = true;
            overWas = over;
            courseHash = SeededNoise.mix(pairHash + (over ? 1 : 2));
            shift = 2 * wide * SeededNoise.unit(courseHash);
        }
        double along = a + shift;
        int two = twoWas;
        if (other || !(along > twoLow && along < twoHigh))
            two = (int) Math.floor(along / (2 * wide));
        if (other || two != twoWas) {
            other = true;
            twoLow = two * 2 * wide + EDGE;
            twoHigh = (two + 1) * 2 * wide - EDGE;
            twoWas = two;
            twoHash = SeededNoise.mix(courseHash ^ two * 0xc2b2ae3d27d4eb4fL);
            cut = (two + 0.3 + 0.4 * SeededNoise.unit(twoHash)) * 2 * wide;
        }
        boolean right = along >= cut;
        double from = right ? cut : two * 2 * wide, to = right ? (two + 1) * 2 * wide : cut;
        if (other || right != rightWas) {
            rightWas = right;
            hash = SeededNoise.mix(twoHash + (right ? 3 : 4));
        }
        u = (from + to) / 2 - shift;
        v = (low + high) / 2;
    }

    /** How far a block's hash moved the wall, as a share of the most: above 0 it fell out. */
    static double moved(long hash) {
        double r = SeededNoise.unit(hash);
        if (r < 0.18) return -0.6;
        if (r < 0.5) return 0;
        return r < 0.85 ? 0.45 : 1;
    }

    /** The move of the block of a solid body that holds a point, blocks about wide x tall x wide. */
    double body(long seed, double a, double y, double c, double wide, double tall) {
        int slab = (int) Math.floor(c / wide);
        block(seed + 31L * slab, a, y, wide, tall);
        return moved(hash);
    }
}
