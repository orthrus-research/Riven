package cc.orthrus.riven.worldgen;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

/**
 * How varied and how broken the caves are, and pictures of two candidates at the same places.
 *
 * <p>Wall break: along each wall seen in a horizontal slice, how far the wall jumps out of line
 * between three neighbouring rows. A flat or evenly curved wall scores under 1 however it is
 * turned; a wall of fallen blocks scores more. Region spread: blocks of one level at random places
 * are described by a few numbers, and the spread is how far apart two of them are, in units of the
 * first candidate's own spread, so 1.4 reads as two places differing 1.4 times as much.
 */
final class VarietyBench {
    private static final int EDGE = CaveType.EDGE, LEVEL = 288, TILE = 320, TILES = 24;
    private static final int FLOOR = CollapseChambers.WORLD_FLOOR;
    private static final String[] LEVELS = {
        "Upper Beneath", "Lower Beneath", "Upper Infernal", "Lowest Infernal"
    };
    private static final String[] FEATURES = {
        "void", "width", "height", "rubble", "lava", "wall break", "openings"
    };

    /** Cells of a box of ground, one level or less high. */
    private static final class Block {
        final int size, high, x0, y0, z0;
        final byte[] cells;

        Block(CaveCandidate candidate, long seed, int x0, int y0, int z0, int size, int high) {
            this.size = size;
            this.high = high;
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            cells = new byte[size * size * high];
            CaveType.Carver carver = candidate.open(seed);
            byte[] box = new byte[CaveType.CELLS];
            for (int bz = 0; bz < size; bz += EDGE)
                for (int bx = 0; bx < size; bx += EDGE)
                    for (int by = 0; by < high; by += EDGE) {
                        carver.carve(x0 + bx, y0 + by, z0 + bz, box);
                        for (int ly = 0; ly < EDGE; ly++)
                            for (int lz = 0; lz < EDGE; lz++)
                                System.arraycopy(
                                        box,
                                        CaveType.index(0, ly, lz),
                                        cells,
                                        ((by + ly) * size + bz + lz) * size + bx,
                                        EDGE);
                    }
        }

        byte get(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= size || y >= high || z >= size)
                return CaveType.ROCK;
            return cells[(y * size + z) * size + x];
        }

        boolean open(int x, int y, int z) {
            return CaveType.open(get(x, y, z));
        }
    }

    private VarietyBench() {}

    /**
     * For each candidate and level: the region spread, the first candidate's being 1, and how many of
     * the level's tiles (tiles in all) were told to it.
     */
    record Variety(double[][] spread, int[][] right, int tiles) {}

    static Variety measure(CaveCandidate[] candidates, long[] seeds, File out) throws IOException {
        double[][] spreads = new double[candidates.length][LEVELS.length];
        int[][] rights = new int[candidates.length][LEVELS.length];
        StringBuilder report = new StringBuilder();
        double[][][] all = new double[candidates.length * LEVELS.length][][];
        IntStream.range(0, all.length * seeds.length * TILES)
                .parallel()
                .forEach(
                        i -> {
                            int group = i / (seeds.length * TILES),
                                    tile = i % (seeds.length * TILES);
                            int level = group % LEVELS.length;
                            long seed = seeds[tile / TILES];
                            long h = SeededNoise.cell(seed ^ 0x54494c45L, tile % TILES, 3);
                            int x = ((int) (h & 1023) - 512) * EDGE;
                            int z = ((int) (h >>> 20 & 1023) - 512) * EDGE;
                            Block b =
                                    new Block(
                                            candidates[group / LEVELS.length],
                                            seed,
                                            x,
                                            FLOOR + (3 - level) * LEVEL,
                                            z,
                                            TILE,
                                            LEVEL);
                            double[] f = describe(b);
                            synchronized (all) {
                                if (all[group] == null)
                                    all[group] = new double[seeds.length * TILES][];
                                all[group][tile] = f;
                            }
                        });
        double[][] scale = new double[LEVELS.length][];
        for (int level = 0; level < LEVELS.length; level++) scale[level] = deviation(all[level]);
        double[] pooled = new double[FEATURES.length];
        for (int k = 0; k < pooled.length; k++)
            for (double[] s : scale) pooled[k] += Math.max(s[k], 0.02) / LEVELS.length;
        for (int c = 0; c < candidates.length; c++) {
            say(report, candidates[c].name());
            for (int level = 0; level < LEVELS.length; level++) {
                double[][] t = all[c * LEVELS.length + level];
                double[] mean = mean(t), dev = deviation(t);
                StringBuilder line = new StringBuilder(LEVELS[level]).append(": spread ");
                double base = spread(all[level], scale[level]);
                spreads[c][level] = spread(t, scale[level]) / base;
                line.append(f("%.2f", spreads[c][level])).append("; mean (dev)");
                for (int k = 0; k < FEATURES.length; k++)
                    line.append(f(" %s %.2f (%.2f)", FEATURES[k], mean[k], dev[k]));
                say(report, line.toString());
            }
            // A tile belongs to the level whose other tiles it is nearest to on average.
            int right = 0, total = 0;
            int[][] taken = new int[LEVELS.length][LEVELS.length];
            for (int level = 0; level < LEVELS.length; level++)
                for (double[] tile : all[c * LEVELS.length + level]) {
                    int best = -1;
                    double least = 1e18;
                    for (int other = 0; other < LEVELS.length; other++) {
                        double d = distance(tile, mean(all[c * LEVELS.length + other]), pooled);
                        if (d < least) {
                            least = d;
                            best = other;
                        }
                    }
                    total++;
                    taken[level][best]++;
                    if (best == level) right++;
                }
            for (int level = 0; level < LEVELS.length; level++)
                rights[c][level] = taken[level][level];
            say(
                    report,
                    f(
                            "tiles told to their own level by these numbers: %d of %d %s",
                            right, total, Arrays.deepToString(taken)));
        }
        Files.writeString(out.toPath().resolve("variety.txt"), report);
        return new Variety(spreads, rights, seeds.length * TILES);
    }

    /** Time a cube, both candidates turn about over the same ground, so a busy machine hits both. */
    static double[][] paired(CaveCandidate[] c, long seed) {
        double[][] cost = new double[LEVELS.length][];
        int patches = 60;
        byte[] box = new byte[CaveType.CELLS];
        CaveType.Carver[] carvers = {c[0].open(seed), c[1].open(seed)};
        for (int level = 0; level < LEVELS.length; level++) {
            double[] ratios = new double[patches], total = new double[2];
            for (int i = -12; i < patches; i++) {
                long h = SeededNoise.cell(seed ^ 0x434f5354L, i, level);
                int x0 = ((int) (h & 1023) - 512) * EDGE,
                        z0 = ((int) (h >>> 20 & 1023) - 512) * EDGE;
                double[] took = new double[2];
                for (int turn = 0; turn < 2; turn++) {
                    int k = i + turn & 1;
                    long start = System.nanoTime();
                    for (int z = 0; z < 128; z += EDGE)
                        for (int x = 0; x < 128; x += EDGE)
                            for (int y = 0; y < LEVEL; y += EDGE)
                                carvers[k].carve(
                                        x0 + x, FLOOR + (3 - level) * LEVEL + y, z0 + z, box);
                    took[k] = (System.nanoTime() - start) / 1e3 / (64 * LEVEL / EDGE);
                }
                if (i < 0) continue;
                ratios[i] = took[1] / took[0];
                for (int k = 0; k < 2; k++) total[k] += took[k] / patches;
            }
            cost[level] = total;
            Arrays.sort(ratios);
            System.out.println(
                    f(
                            "%s: %.1f -> %.1f us a cube, ratio of means %.2f, median patch %.2f",
                            LEVELS[level],
                            total[0],
                            total[1],
                            total[1] / total[0],
                            ratios[patches / 2]));
        }
        return cost;
    }

    /** Void, widths and heights of openings (all logs), what fills them, and how walls break. */
    private static double[] describe(Block b) {
        long open = 0, lava = 0, rubble = 0, runs = 0, rows = 0, tall = 0, walls = 0;
        double broken = 0;
        int n = b.size;
        for (int y = 0; y < b.high; y++)
            for (int z = 0; z < n; z++)
                for (int x = 0; x < n; x++) {
                    byte c = b.get(x, y, z);
                    if (c == CaveType.RUBBLE) rubble++;
                    if (!CaveType.open(c)) continue;
                    open++;
                    if (c == CaveType.LAVA) lava++;
                    if (!b.open(x - 1, y, z)) rows++;
                    if (!b.open(x, y, z - 1)) runs++;
                    if (!b.open(x, y - 1, z)) tall++;
                    if ((y & 3) != 0) continue;
                    for (int side = 0; side < 4; side++) {
                        double j = jump(b, x, y, z, side);
                        if (j < 0) continue;
                        broken += j;
                        walls++;
                    }
                }
        double o = Math.max(1, open);
        double width = Math.min(o / Math.max(1, rows), o / Math.max(1, runs));
        return new double[] {
            StrictMath.log(100 * o / b.cells.length + 0.02),
            StrictMath.log(width + 1),
            StrictMath.log(o / Math.max(1, tall) + 1),
            Math.min(1, rubble / o),
            lava / o,
            walls == 0 ? 0 : broken / walls,
            StrictMath.log(1 + 1e5 * tall / b.cells.length)
        };
    }

    /**
     * How far a wall face leaves the line of its two neighbours, up to 6; -1 where there is no wall
     * on that side or it does not carry on. Only faces met at under 45 degrees count.
     */
    private static double jump(Block b, int x, int y, int z, int side) {
        int nx = side == 0 ? 1 : side == 1 ? -1 : 0, nz = side == 2 ? 1 : side == 3 ? -1 : 0;
        if (b.open(x + nx, y, z + nz)) return -1;
        int one = follow(b, x + nz, y, z + nx, nx, nz), two = follow(b, x - nz, y, z - nx, nx, nz);
        if (one == 99 || two == 99) return -1;
        return Math.min(6, Math.abs(one + two));
    }

    /** Where the wall stands in the next row, relative to this one, or 99 beyond 6 blocks. */
    private static int follow(Block b, int x, int y, int z, int nx, int nz) {
        if (b.open(x, y, z)) {
            for (int d = 0; d <= 6; d++)
                if (!b.open(x + nx * (d + 1), y, z + nz * (d + 1))) return d;
        } else for (int d = 1; d <= 6; d++) if (b.open(x - nx * d, y, z - nz * d)) return -d;
        return 99;
    }

    private static double[] mean(double[][] t) {
        double[] m = new double[t[0].length];
        for (double[] f : t) for (int k = 0; k < m.length; k++) m[k] += f[k] / t.length;
        return m;
    }

    private static double[] deviation(double[][] t) {
        double[] m = mean(t), d = new double[m.length];
        for (double[] f : t)
            for (int k = 0; k < m.length; k++) d[k] += (f[k] - m[k]) * (f[k] - m[k]) / t.length;
        for (int k = 0; k < m.length; k++) d[k] = Math.sqrt(d[k]);
        return d;
    }

    private static double distance(double[] a, double[] b, double[] scale) {
        double sum = 0;
        for (int k = 0; k < a.length; k++) {
            double d = (a[k] - b[k]) / Math.max(scale[k], 0.02);
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    private static double spread(double[][] t, double[] scale) {
        double sum = 0;
        int pairs = 0;
        for (int i = 0; i < t.length; i++)
            for (int j = 0; j < i; j++, pairs++) sum += distance(t[i], t[j], scale);
        return sum / pairs;
    }

    // ---- pictures -----------------------------------------------------------------------------

    private static final int[] ROCKS = {0x8f9aa8, 0x7f9a6b, 0x9a5a4a, 0x6a5a66};
    private static final int WIDE = 640;

    /** One image a level: first | second, relief of a layer from above, a cut, and a view inside. */
    static void pictures(CaveCandidate[] c, long seed, int x0, int z0, int[] levels, File out) {
        IntStream.of(levels)
                .parallel()
                .forEach(
                        level -> {
                            Block[] b = new Block[2];
                            IntStream.range(0, 2)
                                    .parallel()
                                    .forEach(
                                            i ->
                                                    b[i] =
                                                            new Block(
                                                                    c[i],
                                                                    seed,
                                                                    x0,
                                                                    FLOOR + (3 - level) * LEVEL,
                                                                    z0,
                                                                    WIDE,
                                                                    LEVEL));
                            BufferedImage plan = sheet(WIDE, WIDE), cut = sheet(WIDE, LEVEL);
                            BufferedImage eye = sheet(WIDE, 400);
                            for (int i = 0; i < 2; i++) {
                                int at = i * (WIDE + 8);
                                relief(b[i], level, plan, at);
                                section(b[i], level, cut, at);
                                view(b[i], level, eye, at);
                            }
                            String where =
                                    LEVELS[level] + ", seed " + seed + ", X " + x0 + " Z " + z0;
                            String name = LEVELS[level].toLowerCase(Locale.ROOT).replace(' ', '-');
                            try {
                                write(
                                        plan,
                                        c,
                                        where + ", " + WIDE + " blocks, roof lifted off",
                                        new File(out, name + "-plan-" + seed + ".png"));
                                write(
                                        cut,
                                        c,
                                        where + ", busiest cut",
                                        new File(out, name + "-cut-" + seed + ".png"));
                                write(
                                        eye,
                                        c,
                                        where + ", standing in the widest walkable spot, headlamp",
                                        new File(out, name + "-view-" + seed + ".png"));
                            } catch (IOException e) {
                                throw new java.io.UncheckedIOException(e);
                            }
                        });
    }

    /** Each level's lower layer over 2,304 blocks, a third of a pixel to a block. */
    static void maps(CaveCandidate[] c, long seed, int x0, int z0, int[] levels, File out)
            throws IOException {
        int tile = 192, tiles = 12, small = tile / 3, wide = tiles * small;
        for (int level : levels) {
            BufferedImage map = sheet(wide, wide);
            IntStream.range(0, 2 * tiles * tiles)
                    .parallel()
                    .forEach(
                            i -> {
                                int a = i % tiles,
                                        b = i / tiles % tiles,
                                        side = i / (tiles * tiles);
                                Block block =
                                        new Block(
                                                c[side],
                                                seed,
                                                x0 + a * tile,
                                                FLOOR + (3 - level) * LEVEL,
                                                z0 + b * tile,
                                                tile,
                                                144);
                                BufferedImage full = sheet(tile, tile);
                                relief(block, level, full, 0);
                                for (int z = 0; z < small; z++)
                                    for (int x = 0; x < small; x++) {
                                        int[] sum = new int[3];
                                        for (int k = 0; k < 9; k++) {
                                            int rgb =
                                                    full.getRGB(3 * x + k % 3, 24 + 3 * z + k / 3);
                                            for (int q = 0; q < 3; q++)
                                                sum[q] += rgb >> 8 * q & 255;
                                        }
                                        map.setRGB(
                                                side * (wide + 8) + a * small + x,
                                                24 + b * small + z,
                                                sum[2] / 9 << 16 | sum[1] / 9 << 8 | sum[0] / 9);
                                    }
                            });
            write(
                    map,
                    c,
                    LEVELS[level] + ", seed " + seed + ", " + tile * tiles + " blocks across",
                    new File(
                            out,
                            LEVELS[level].toLowerCase(Locale.ROOT).replace(' ', '-')
                                    + "-map-"
                                    + seed
                                    + ".png"));
        }
    }

    private static BufferedImage sheet(int wide, int high) {
        return new BufferedImage(2 * wide + 8, high + 24, BufferedImage.TYPE_INT_RGB);
    }

    private static void write(BufferedImage image, CaveCandidate[] c, String title, File to)
            throws IOException {
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        g.drawString(c[0].name(), 6, 17);
        g.drawString(c[1].name() + "   " + title, image.getWidth() / 2 + 10, 17);
        g.dispose();
        ImageIO.write(image, "png", to);
    }

    private static int tint(int level, byte cell) {
        return switch (cell) {
            case CaveType.LAVA -> 0xff7a1a;
            case CaveType.RUBBLE -> 0xb59a6a;
            case CaveType.UNSTABLE -> 0xd04040;
            case CaveType.LINING -> 0xd8d0f0;
            case CaveType.BEAM -> 0xf2fbf4;
            default -> ROCKS[level];
        };
    }

    private static int lit(int rgb, double f) {
        f = Math.max(0, Math.min(1.25, f));
        int r = (int) Math.min(255, (rgb >> 16 & 255) * f);
        int g = (int) Math.min(255, (rgb >> 8 & 255) * f);
        return r << 16 | g << 8 | (int) Math.min(255, (rgb & 255) * f);
    }

    /** The level's lower layer, its roof lifted off: each column's highest floor, lit from one side. */
    private static void relief(Block b, int level, BufferedImage to, int at) {
        int n = b.size;
        int[] floor = new int[n * n];
        Arrays.fill(floor, -1);
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++)
                for (int y = 143, inside = 0; y >= 0; y--) {
                    boolean open = b.open(x, y, z);
                    if (open && b.get(x, y, z) == CaveType.LAVA || !open && inside > 0) {
                        floor[z * n + x] = y;
                        break;
                    }
                    if (open) inside++;
                }
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++) {
                int f = floor[z * n + x], rgb = 0x14141a;
                if (f >= 0) {
                    int west = x > 0 ? floor[z * n + x - 1] : -1,
                            north = z > 0 ? floor[(z - 1) * n + x] : -1;
                    double slope = (west < 0 ? -3 : f - west) + (north < 0 ? -3 : f - north);
                    byte cell = b.get(x, f, z);
                    double light =
                            0.72 + 0.07 * Math.max(-6, Math.min(6, slope)) + 0.002 * (f - 60);
                    rgb = lit(tint(level, cell), cell == CaveType.LAVA ? 1 : light);
                }
                to.setRGB(at + x, 24 + z, rgb);
            }
    }

    private static void section(Block b, int level, BufferedImage to, int at) {
        int n = b.size, best = 0;
        long most = -1;
        for (int z = 0; z < n; z += 4) {
            long open = 0;
            for (int y = 0; y < b.high; y += 2)
                for (int x = 0; x < n; x++) if (b.open(x, y, z)) open++;
            if (open > most) {
                most = open;
                best = z;
            }
        }
        for (int y = 0; y < b.high; y++)
            for (int x = 0; x < n; x++) {
                byte c = b.get(x, y, best);
                int rgb;
                if (c == CaveType.LAVA) rgb = 0xff7a1a;
                else if (CaveType.open(c)) {
                    int deep = 1;
                    while (deep < 24 && b.open(x, y, best + deep)) deep++;
                    rgb = lit(0xc8d4e8, 1 - 0.034 * deep);
                } else rgb = lit(tint(level, c), c == CaveType.ROCK ? 0.34 : 0.9);
                to.setRGB(at + x, 24 + b.high - 1 - y, rgb);
            }
    }

    /** What a player with a lamp sees from the walkable spot with the longest views. */
    private static void view(Block b, int level, BufferedImage to, int at) {
        int n = b.size, sx = 0, sy = 0, sz = 0;
        double turn = 0, most = -1;
        for (int y = 2; y < b.high - 4; y += 2)
            for (int z = 24; z < n - 24; z += 5)
                for (int x = 24; x < n - 24; x += 5) {
                    if (b.get(x, y, z) != CaveType.AIR
                            || b.open(x, y - 1, z)
                            || !b.open(x, y + 1, z)) continue;
                    double sum = 0, far = -1, way = 0;
                    for (int k = 0; k < 16; k++) {
                        double a = k * Math.PI / 8;
                        double d =
                                cast(
                                        b,
                                        x + .5,
                                        y + 1.6,
                                        z + .5,
                                        Math.cos(a),
                                        0.05,
                                        Math.sin(a),
                                        90,
                                        null);
                        sum += Math.min(d, 60);
                        if (d > far) {
                            far = d;
                            way = a;
                        }
                    }
                    // The far end in view, not right behind a wall.
                    double score = Math.min(far, 70) + sum / 16;
                    if (score > most) {
                        most = score;
                        sx = x;
                        sy = y;
                        sz = z;
                        turn = way;
                    }
                }
        double cos = Math.cos(turn), sin = Math.sin(turn);
        for (int py = 0; py < 400; py++)
            for (int px = 0; px < WIDE; px++) {
                double u = (px - WIDE / 2.0) / 290, v = (200 - py) / 290.0 + 0.08;
                double dx = cos - u * sin,
                        dz = sin + u * cos,
                        len = Math.sqrt(dx * dx + dz * dz + v * v);
                int[] hit = new int[4];
                double d =
                        cast(b, sx + .5, sy + 1.6, sz + .5, dx / len, v / len, dz / len, 140, hit);
                int rgb = 0x08080c;
                if (d < 140) {
                    byte cell = b.get(hit[0], hit[1], hit[2]);
                    double face = hit[3] == 1 ? 1.1 : hit[3] == 0 ? 0.85 : 0.68;
                    double grain =
                            0.93
                                    + 0.14
                                            * SeededNoise.unit(
                                                    SeededNoise.cell(hit[1], hit[0], hit[2]));
                    double lamp = 1.15 / (1 + d * d / 1500) + 0.09;
                    rgb =
                            cell == CaveType.LAVA
                                    ? 0xff7a1a
                                    : lit(tint(level, cell), face * grain * lamp);
                }
                to.setRGB(at + px, 24 + py, rgb);
            }
    }

    /** Steps from cell to cell to the first solid or lava one; its place and the face's axis. */
    private static double cast(
            Block b,
            double x,
            double y,
            double z,
            double dx,
            double dy,
            double dz,
            double limit,
            int[] hit) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        int sx = dx < 0 ? -1 : 1, sy = dy < 0 ? -1 : 1, sz = dz < 0 ? -1 : 1;
        double ex = Math.abs(1 / dx), ey = Math.abs(1 / dy), ez = Math.abs(1 / dz);
        double tx = (dx < 0 ? x - ix : ix + 1 - x) * ex, ty = (dy < 0 ? y - iy : iy + 1 - y) * ey;
        double tz = (dz < 0 ? z - iz : iz + 1 - z) * ez, t = 0;
        while (t < limit) {
            int axis = tx < ty ? tx < tz ? 0 : 2 : ty < tz ? 1 : 2;
            if (axis == 0) {
                t = tx;
                tx += ex;
                ix += sx;
            } else if (axis == 1) {
                t = ty;
                ty += ey;
                iy += sy;
            } else {
                t = tz;
                tz += ez;
                iz += sz;
            }
            byte c = b.get(ix, iy, iz);
            if (c == CaveType.AIR) continue;
            if (hit != null) {
                hit[0] = ix;
                hit[1] = iy;
                hit[2] = iz;
                hit[3] = axis;
            }
            return t;
        }
        return limit;
    }

    private static void say(StringBuilder report, String line) {
        report.append(line).append('\n');
        System.out.println(line);
    }

    private static String f(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }
}
