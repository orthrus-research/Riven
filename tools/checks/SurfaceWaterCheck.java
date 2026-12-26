package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Surface water holds, in assembled columns: a wet column beside a dry one whose top solid block
 * lies below the water's top would spill when the world updates it. Scans the 8 km world on a 16-block grid for surface
 * water, builds 33 x 33 column windows around up to 1500 of those points, and counts spills by the
 * dry column's state: beside a drainage channel's bank or valley, a network lake's or route's
 * bank, or neither. Requires fewer than one spill per 10,000 wet columns (a few remain where
 * network rivers meet unbanked ground or a drainage valley). No water may spill into a cave
 * entrance (the dry column's ground would hold the water, but a cave opening cuts it): an entrance
 * never opens beside surface water. Falls and cascades are accepted: a curtain column's falling
 * water (and the flowing top above it) stands over its plunge pool's still water, so a curtain's
 * column is wet; a curtain over dry ground, or over anything but water, fails. Reports curtains by
 * height and how deep the water they land in is. args: [seed...]
 */
public final class SurfaceWaterCheck {
    private static final int HALF = 4096, SCAN = 16, WINDOWS = 1500, FALLS = 400, R = 16;
    private static final double TOLERANCE = 1e-4;

    public static void main(String[] args) {
        long[] seeds = args.length == 0 ? new long[] {8675309L, 101L} : new long[args.length];
        for (int i = 0; i < args.length; i++) seeds[i] = Long.parseLong(args[i]);
        for (long seed : seeds) {
            GenerationMaps maps = new GenerationMaps(seed);
            TerrainMap.Sample s = new TerrainMap.Sample();
            List<int[]> points = new ArrayList<>();
            for (int z = -HALF; z < HALF; z += SCAN)
                for (int x = -HALF; x < HALF; x += SCAN) {
                    maps.terrain.sample(x, z, s);
                    if (s.water.wet && !s.ocean.marine && s.water.waterY > s.blockY())
                        points.add(new int[] {x, z});
                }
            List<int[]> chosen = new ArrayList<>();
            int stride = Math.max(1, points.size() / WINDOWS);
            for (int i = 0; i < points.size(); i += stride) chosen.add(points.get(i));
            // Every fall and cascade in the scanned square, up to FALLS of them, gets a window too.
            java.util.Set<Long> seen = new java.util.HashSet<>();
            List<int[]> lips = new ArrayList<>();
            Drainage drainage = maps.terrain.hydro.drainage;
            for (int z = -HALF; z < HALF; z += 512)
                for (int x = -HALF; x < HALF; x += 512) {
                    long[] c = drainage.continents(x, z);
                    for (int k = 0; k < c.length; k += 2)
                        if (seen.add(c[k] * 0x9e3779b97f4a7c15L ^ c[k + 1]))
                            for (double[] step : drainage.steps(c[k], c[k + 1]))
                                if (Math.abs(step[0]) < HALF - R && Math.abs(step[1]) < HALF - R)
                                    lips.add(
                                            new int[] {
                                                (int) Math.floor(step[0]), (int) Math.floor(step[1])
                                            });
                }
            int lipStride = Math.max(1, lips.size() / FALLS);
            for (int i = 0; i < lips.size(); i += lipStride) chosen.add(lips.get(i));
            // 0 wet columns, 1 beside a channel, 2 beside a network bank, 3 beside neither, 4
            // into a cave entrance.
            // 6 curtain columns, 7 curtains over dry ground, 8 curtains of 5+ blocks landing in
            // under two blocks of water, 9 curtains of 5+ blocks.
            // 10 curtains whose flowing top no still water beside it feeds.
            AtomicLongArray count = new AtomicLongArray(11);
            List<String> examples = new ArrayList<>();
            chosen.parallelStream().forEach(p -> window(maps, p[0], p[1], count, examples));
            long spills = count.get(1) + count.get(2) + count.get(3);
            System.out.printf(
                    "seed %d: %d windows, %d wet columns; spills beside a channel %d, a network bank %d, neither %d; into a cave entrance %d; open steps to lower water %d%n",
                    seed,
                    chosen.size(),
                    count.get(0),
                    count.get(1),
                    count.get(2),
                    count.get(3),
                    count.get(4),
                    count.get(5));
            System.out.printf(
                    "  curtains %d (%d of 5+ blocks, %d of those landing in under 2 blocks of water); over dry ground %d; unfed %d%n",
                    count.get(6), count.get(9), count.get(8), count.get(7), count.get(10));
            examples.forEach(e -> System.out.println("  " + e));
            if (count.get(7) > 0)
                throw new AssertionError("A fall's curtain stands over dry ground on seed " + seed);
            if (spills > TOLERANCE * count.get(0))
                throw new AssertionError("Surface water spills on seed " + seed);
            if (count.get(4) > 0)
                throw new AssertionError(
                        "Surface water spills into a cave entrance on seed " + seed);
        }
        System.out.println("SurfaceWaterCheck passed");
    }

    /**
     * A curtain: falling water (or the flowing top that pours it) over a column's surface. Its
     * lowest run must stand on still water, the plunge pool it lands in.
     */
    private static void curtain(
            cc.orthrus.riven.worldgen.engine.AssembledColumn c,
            int x,
            int z,
            boolean counted,
            AtomicLongArray count,
            List<String> examples) {
        if (!counted) return;
        int lowest = -1, top = Integer.MIN_VALUE;
        for (int r = c.count() - 1; r >= 0; r--) {
            TerrainBlock b = c.runBlock(r);
            if (b == TerrainBlock.WATER_FALL || b == TerrainBlock.WATER_SPILL) {
                lowest = r;
                top = Math.max(top, c.top(r));
            } else if (lowest >= 0) break;
        }
        if (lowest < 0) return;
        count.incrementAndGet(6);
        int height = top - c.bottom(lowest);
        boolean landsInWater = lowest > 0 && c.runBlock(lowest - 1) == TerrainBlock.WATER;
        int depth = landsInWater ? c.top(lowest - 1) - c.bottom(lowest - 1) : 0;
        if (!landsInWater) {
            count.incrementAndGet(7);
            synchronized (examples) {
                if (examples.size() < 8)
                    examples.add(
                            String.format(
                                    "curtain at %d %d over %s, %d blocks tall",
                                    x, z, lowest > 0 ? c.runBlock(lowest - 1) : "nothing", height));
            }
        }
        if (height >= 5) {
            count.incrementAndGet(9);
            if (depth < 2) count.incrementAndGet(8);
        }
    }

    private static void window(
            GenerationMaps maps, int x0, int z0, AtomicLongArray count, List<String> examples) {
        int n = 2 * R + 1;
        TerrainMap.Sample t = new TerrainMap.Sample();
        cc.orthrus.riven.worldgen.engine.AssembledColumn c =
                new cc.orthrus.riven.worldgen.engine.AssembledColumn();
        int[] top = new int[n * n], water = new int[n * n], state = new int[n * n];
        int[] ground = new int[n * n], still = new int[n * n];
        boolean[] wet = new boolean[n * n], holds = new boolean[n * n], marine = new boolean[n * n];
        for (int j = 0; j < n; j++)
            for (int i = 0; i < n; i++) {
                int k = j * n + i;
                maps.terrain.sample(x0 - R + i, z0 - R + j, t);
                maps.columns.assembler().assemble(t, c);
                // The column's top solid block and the top of the water over it, as its blocks
                // hold them.
                top[k] = c.bottomY() - 1;
                water[k] = still[k] = Integer.MIN_VALUE;
                for (int r = c.count() - 1; r >= 0; r--) {
                    cc.orthrus.riven.worldgen.engine.Role role = c.runRole(r);
                    if (role == cc.orthrus.riven.worldgen.engine.Role.FLUID
                            && water[k] == Integer.MIN_VALUE) water[k] = c.top(r) - 1;
                    if (c.runBlock(r) == TerrainBlock.WATER && still[k] == Integer.MIN_VALUE)
                        still[k] = c.top(r) - 1;
                    if (!role.open() && role != cc.orthrus.riven.worldgen.engine.Role.DECOR) {
                        top[k] = c.top(r) - 1;
                        break;
                    }
                }
                ground[k] = c.horizon(cc.orthrus.riven.worldgen.engine.Horizons.GROUND);
                curtain(
                        c,
                        x0 - R + i,
                        z0 - R + j,
                        i > 0 && j > 0 && i < n - 1 && j < n - 1,
                        count,
                        examples);
                marine[k] = t.ocean.marine;
                holds[k] = water[k] > top[k];
                wet[k] = t.water.wet && holds[k];
                state[k] = t.water.channel ? 1 : t.water.weight > 0 ? 2 : 3;
            }
        // Interior columns, so every one has its four neighbours (overlapping windows may count a
        // column twice).
        for (int j = 1; j < n - 1; j++)
            for (int i = 1; i < n - 1; i++) {
                int k = j * n + i;
                if (!wet[k] || marine[k]) continue;
                count.incrementAndGet(0);
                for (int m : new int[] {k - 1, k + 1, k - n, k + n})
                    // Lower water beside its still water leaves that block's side open: the step a
                    // world update would pour over (flowing water over water never spreads).
                    if (holds[m] && !marine[m] && water[m] < still[k] && top[m] < still[k]) {
                        count.incrementAndGet(5);
                        break;
                    }
                // Flowing or falling water over water never spreads sideways, so a step's or a
                // fall's curtain holds only its still water: that is what a dry neighbour must
                // hold.
                int held = still[k] != Integer.MIN_VALUE ? still[k] : water[k];
                // A curtain's flowing top needs still water at its height beside it to feed it.
                if (water[k] > held) {
                    boolean fed = false;
                    for (int m : new int[] {k - 1, k + 1, k - n, k + n})
                        fed |= still[m] != Integer.MIN_VALUE && still[m] >= water[k];
                    if (!fed) count.incrementAndGet(10);
                }
                for (int m : new int[] {k - 1, k + 1, k - n, k + n}) {
                    // A neighbour is dry when its blocks hold no water over its ground.
                    if (holds[m] || marine[m] || top[m] >= held) continue;
                    boolean entrance = ground[m] >= held;
                    count.incrementAndGet(entrance ? 4 : state[m]);
                    synchronized (examples) {
                        if (examples.size() < 8)
                            examples.add(
                                    String.format(
                                            "spill at %d %d: water top %d, dry neighbour %d %d top %d%s",
                                            x0 - R + i,
                                            z0 - R + j,
                                            held,
                                            x0 - R + m % n,
                                            z0 - R + m / n,
                                            top[m],
                                            entrance ? " (cave entrance)" : ""));
                    }
                    break;
                }
            }
    }
}
