package cc.orthrus.riven.worldgen;

/** Stateless smooth value noise; absolute coordinates make sampling order irrelevant. */
public final class SeededNoise {
    private final long seed;

    SeededNoise(long seed) {
        this.seed = seed;
    }

    public static long mix(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    public static long cell(long seed, int x, int z) {
        return mix(seed ^ mix(x * 0x9e3779b97f4a7c15L) ^ mix(z * 0xd1b54a32d192ed03L));
    }

    public static double unit(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }

    double sample(double x, double z) {
        return sample(x, z, null);
    }

    double sample(double x, double z, HeightSample out) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fade(fx), v = fade(fz);
        double a = corner(ix, iz), b = corner(ix + 1, iz);
        double c = corner(ix, iz + 1), d = corner(ix + 1, iz + 1);
        double value = between(a, b, c, d, fx, fz);
        if (out != null)
            out.set(
                    value,
                    lerp(b - a, d - c, v) * derivative(fx),
                    (lerp(c, d, u) - lerp(a, b, u)) * derivative(fz));
        return value;
    }

    /** The value at a lattice node. */
    double corner(int x, int z) {
        return unit(cell(seed, x, z)) * 2 - 1;
    }

    /** The value at (fx, fz) of the way through a lattice cell, from its four nodes'. */
    static double between(double a, double b, double c, double d, double fx, double fz) {
        double u = fade(fx);
        return lerp(lerp(a, b, u), lerp(c, d, u), fade(fz));
    }

    /** Unit gradient directions for {@link #gradient}, evenly spaced around the circle. */
    private static final double[] GX = new double[64], GZ = new double[64];

    static {
        for (int i = 0; i < 64; i++) {
            double a = (i + .5) * Math.PI / 32;
            GX[i] = StrictMath.cos(a);
            GZ[i] = StrictMath.sin(a);
        }
    }

    /**
     * Gradient (Perlin) noise in [-1, 1] with its exact derivatives: zero at every lattice node,
     * shaped by a random unit slope there, so its zero lines curve through the nodes in every
     * direction instead of following the cell edges as value noise's do. Scaled by sqrt(2), the
     * bound of unit-gradient noise in two dimensions.
     */
    void gradient(double x, double z, HeightSample out) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        double u = fade(fx), v = fade(fz);
        int ga = (int) (cell(seed, ix, iz) >>> 58), gb = (int) (cell(seed, ix + 1, iz) >>> 58);
        int gc = (int) (cell(seed, ix, iz + 1) >>> 58);
        int gd = (int) (cell(seed, ix + 1, iz + 1) >>> 58);
        double a = GX[ga] * fx + GZ[ga] * fz;
        double b = GX[gb] * (fx - 1) + GZ[gb] * fz;
        double c = GX[gc] * fx + GZ[gc] * (fz - 1);
        double d = GX[gd] * (fx - 1) + GZ[gd] * (fz - 1);
        double k = a - b - c + d;
        double value = a + u * (b - a) + v * (c - a) + u * v * k;
        double kx = GX[ga] - GX[gb] - GX[gc] + GX[gd], kz = GZ[ga] - GZ[gb] - GZ[gc] + GZ[gd];
        double dx =
                GX[ga]
                        + u * (GX[gb] - GX[ga])
                        + v * (GX[gc] - GX[ga])
                        + u * v * kx
                        + derivative(fx) * (b - a + v * k);
        double dz =
                GZ[ga]
                        + u * (GZ[gb] - GZ[ga])
                        + v * (GZ[gc] - GZ[ga])
                        + u * v * kz
                        + derivative(fz) * (c - a + u * k);
        double s = Math.sqrt(2);
        out.set(Math.max(-1, Math.min(1, value * s)), dx * s, dz * s);
    }

    /**
     * Smooth 3D gradient noise about 0, its lattice one unit apart. Its zero set is a sheet that
     * wanders freely, where value noise's level sets keep to the lattice's axes.
     */
    static double gradient3(long seed, double fx, double fy, double fz) {
        int ix = (int) Math.floor(fx), iy = (int) Math.floor(fy), iz = (int) Math.floor(fz);
        double rx = fx - ix, ry = fy - iy, rz = fz - iz;
        double u = fade(rx), v = fade(ry), w = fade(rz);
        double c00 =
                lerp(
                        slope(seed, ix, iy, iz, rx, ry, rz),
                        slope(seed, ix + 1, iy, iz, rx - 1, ry, rz),
                        u);
        double c10 =
                lerp(
                        slope(seed, ix, iy + 1, iz, rx, ry - 1, rz),
                        slope(seed, ix + 1, iy + 1, iz, rx - 1, ry - 1, rz),
                        u);
        double c01 =
                lerp(
                        slope(seed, ix, iy, iz + 1, rx, ry, rz - 1),
                        slope(seed, ix + 1, iy, iz + 1, rx - 1, ry, rz - 1),
                        u);
        double c11 =
                lerp(
                        slope(seed, ix, iy + 1, iz + 1, rx, ry - 1, rz - 1),
                        slope(seed, ix + 1, iy + 1, iz + 1, rx - 1, ry - 1, rz - 1),
                        u);
        return lerp(lerp(c00, c10, v), lerp(c01, c11, v), w);
    }

    /**
     * A lattice corner's gradient dotted with an offset. Each component is drawn from [-1, 1): a
     * fixed set of directions (Perlin's 12 cube edges) lets both ends of a lattice edge lack a
     * component along it, which zeroes the noise along the whole edge and threads straight rods
     * through every sheet.
     */
    private static double slope(long seed, int x, int y, int z, double dx, double dy, double dz) {
        long h =
                mix(
                        seed
                                ^ mix(x * 0x9e3779b97f4a7c15L)
                                ^ mix(y * 0xc2b2ae3d27d4eb4fL)
                                ^ mix(z * 0xd1b54a32d192ed03L));
        double gx = (h >>> 43) * 0x1.0p-20 - 1,
                gy = (h >>> 22 & 0x1fffff) * 0x1.0p-20 - 1,
                gz = (h >>> 1 & 0x1fffff) * 0x1.0p-20 - 1;
        return gx * dx + gy * dy + gz * dz;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double derivative(double t) {
        return 30 * t * t * (t - 1) * (t - 1);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
