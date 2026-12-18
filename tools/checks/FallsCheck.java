package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Falls and cascades the drainage plan keeps (drainage.falls), over every continent of a world:
 * channel length, falls per 100 km of channel, the drop histogram (cascades 2-4 blocks, falls
 * 5-30, high falls over 30), the share by cause, icefalls, and the steps on rivers and streams.
 * Lists the steps nearest the origin of each class (and the icefalls), as tour candidates. Fails
 * when a step does not drop at least a block. Arguments, key=value: seed (2485331), scale (4),
 * examples (6), rock=1 (read the lip's rock even where the world does not wire it: measurement
 * only), at=x,z (print the columns about a point), tour=path (write native tour views looking up
 * at the examples nearest the origin).
 */
public final class FallsCheck {
    public static void main(String[] args) {
        java.util.Map<String, String> a = new java.util.HashMap<>();
        for (String arg : args) {
            int e = arg.indexOf('=');
            if (e <= 0) throw new IllegalArgumentException("expected key=value: " + arg);
            a.put(arg.substring(0, e), arg.substring(e + 1));
        }
        long seed = Long.parseLong(a.getOrDefault("seed", "2485331"));
        double scale = Double.parseDouble(a.getOrDefault("scale", "4"));
        int examples = Integer.parseInt(a.getOrDefault("examples", "6"));
        GenerationMaps maps = new GenerationMaps(seed, new WorldScale(scale));
        // Measurement only: read the lip's rock even where the world does not wire it yet.
        if (a.containsKey("rock")) maps.terrain.hydro.lipRock(maps.terrain.geology()::column);
        Drainage drainage = maps.terrain.hydro.drainage;
        double half = 4096 * scale;
        Set<Long> seen = new LinkedHashSet<>();
        List<long[]> continents = new ArrayList<>();
        for (double z = -half; z < half; z += 512)
            for (double x = -half; x < half; x += 512) {
                long[] c = drainage.continents(x, z);
                for (int k = 0; k < c.length; k += 2)
                    if (seen.add(c[k] * 0x9e3779b97f4a7c15L ^ c[k + 1]))
                        continents.add(new long[] {c[k], c[k + 1]});
            }
        double length = 0, riverLength = 0;
        List<double[]> steps = new ArrayList<>();
        for (long[] c : continents) {
            for (double[][] ch : drainage.channels(c[0], c[1])) {
                double l = 0;
                for (int i = 1; i < ch[0].length; i++)
                    l += Math.hypot(ch[0][i] - ch[0][i - 1], ch[1][i] - ch[1][i - 1]);
                length += l;
                if (ch[3][0] > 0) riverLength += l;
            }
            steps.addAll(drainage.steps(c[0], c[1]));
        }
        Falls.Cause[] causes = Falls.Cause.values();
        long[] byClass = new long[3], byCause = new long[causes.length];
        long[][] classCause = new long[3][causes.length];
        long ice = 0, onRivers = 0, bad = 0;
        double highest = 0;
        for (double[] s : steps) {
            double drop = Math.floor(s[2]) - Math.floor(s[3]);
            if (!(drop >= 1)) bad++;
            int k = drop <= 4 ? 0 : drop <= 30 ? 1 : 2;
            byClass[k]++;
            byCause[(int) s[4]]++;
            classCause[k][(int) s[4]]++;
            if (s[5] != 0) ice++;
            if (s[7] != 0) onRivers++;
            highest = Math.max(highest, drop);
        }
        double km = length / 1000;
        System.out.printf(
                Locale.ROOT,
                "seed %d scale %s: %d continents, %.0f km of channel (%.0f km rivers), %d steps,"
                        + " %.1f per 100 km (%d on rivers), %d icefalls, highest %.0f blocks%n",
                seed,
                scale,
                continents.size(),
                km,
                riverLength / 1000,
                steps.size(),
                steps.size() / km * 100,
                onRivers,
                ice,
                highest);
        String[] names = {"cascades 2-4", "falls 5-30", "high 30+"};
        for (int k = 0; k < 3; k++) {
            StringBuilder b = new StringBuilder();
            for (int c = 0; c < causes.length; c++)
                if (classCause[k][c] > 0)
                    b.append(' ').append(causes[c]).append('=').append(classCause[k][c]);
            System.out.printf(
                    Locale.ROOT,
                    "  %-13s %6d  %5.1f per 100 km |%s%n",
                    names[k],
                    byClass[k],
                    byClass[k] / km * 100,
                    b);
        }
        int[] edges = {2, 5, 10, 20, 30, 50, 100, Integer.MAX_VALUE};
        long[] fine = new long[edges.length - 1];
        for (double[] s : steps) {
            double drop = Math.floor(s[2]) - Math.floor(s[3]);
            for (int e = 0; e + 1 < edges.length; e++)
                if (drop >= edges[e] && drop < edges[e + 1]) fine[e]++;
        }
        StringBuilder bands = new StringBuilder("  drops:");
        for (int e = 0; e + 1 < edges.length; e++)
            bands.append(
                    String.format(
                            Locale.ROOT,
                            " %d-%s %d",
                            edges[e],
                            edges[e + 1] == Integer.MAX_VALUE
                                    ? ""
                                    : String.valueOf(edges[e + 1] - 1),
                            fine[e]));
        System.out.println(bands);
        StringBuilder share = new StringBuilder("  by cause:");
        for (int c = 0; c < causes.length; c++)
            share.append(
                    String.format(
                            Locale.ROOT,
                            " %s %.1f%%",
                            causes[c],
                            100.0 * byCause[c] / Math.max(1, steps.size())));
        System.out.println(share);
        // Tour candidates: nearest the origin in each class, and icefalls.
        for (int k = -1; k < 3; k++) {
            final int cls = k;
            List<double[]> pick = new ArrayList<>();
            for (double[] s : steps) {
                double drop = Math.floor(s[2]) - Math.floor(s[3]);
                int c = drop <= 4 ? 0 : drop <= 30 ? 1 : 2;
                if (cls < 0 ? s[5] != 0 : c == cls) pick.add(s);
            }
            pick.sort((p, q) -> Double.compare(Math.hypot(p[0], p[1]), Math.hypot(q[0], q[1])));
            System.out.println(cls < 0 ? "  icefalls:" : "  " + names[cls] + ":");
            for (int i = 0; i < Math.min(examples, pick.size()); i++) {
                double[] s = pick.get(i);
                System.out.printf(
                        Locale.ROOT,
                        "    %d %d  %d -> %d (%d blocks) %s%s width %.0f%n",
                        (long) Math.floor(s[0]),
                        (long) Math.floor(s[1]),
                        (long) Math.floor(s[2]),
                        (long) Math.floor(s[3]),
                        (long) (Math.floor(s[2]) - Math.floor(s[3])),
                        causes[(int) s[4]],
                        s[7] != 0 ? " river" : " stream",
                        2 * s[6]);
            }
        }
        // A map of the columns about one point (args 4 and 5): water surface and ground, a curtain
        // column marked by its top.
        if (a.containsKey("tour")) tour(maps, steps, a.get("tour"));
        if (a.containsKey("at")) {
            String[] at = a.get("at").split(",");
            int px = Integer.parseInt(at[0]), pz = Integer.parseInt(at[1]), r = 12;
            TerrainMap.Sample t = new TerrainMap.Sample();
            for (double[] st : steps)
                if (Math.hypot(st[0] - px, st[1] - pz) < 64)
                    System.out.printf(
                            Locale.ROOT,
                            "  step at %.1f %.1f: %.1f -> %.1f %s radius %.1f downstream %.2f %.2f%n",
                            st[0],
                            st[1],
                            st[2],
                            st[3],
                            causes[(int) st[4]],
                            st[6],
                            st[8],
                            st[9]);
            TerrainMap.Sample probe = new TerrainMap.Sample();
            maps.terrain.sample(px, pz, probe);
            Hydro.Sample w = probe.water;
            System.out.printf(
                    Locale.ROOT,
                    "  at %d %d: ground %d wet %b channel %b head %.2f beyond %.2f bank %.2f levee %.2f lakeHold %.2f%n",
                    px,
                    pz,
                    probe.blockY(),
                    w.wet,
                    w.channel,
                    w.channelHead,
                    w.channelBeyond,
                    w.channelBank,
                    w.channelLevee,
                    w.lakeHold);
            System.out.printf("  columns about %d %d (ground/water, * curtain top):%n", px, pz);
            for (int z = pz - r; z <= pz + r; z++) {
                StringBuilder row = new StringBuilder("   ");
                for (int x = px - r; x <= px + r; x++) {
                    maps.terrain.sample(x, z, t);
                    boolean wet = t.water.wet && t.waterOverSurface();
                    String cell =
                            wet
                                    ? (t.water.spillY > t.waterY() + 1
                                            ? "*" + t.water.spillY
                                            : "~" + t.waterY())
                                    : " " + t.blockY();
                    row.append(String.format("%5s", cell));
                }
                System.out.println(row);
            }
            // The blocks of the curtain columns in the window: ice for an icefall.
            cc.orthrus.riven.worldgen.engine.AssembledColumn c =
                    new cc.orthrus.riven.worldgen.engine.AssembledColumn();
            java.util.Map<String, Integer> curtain = new java.util.TreeMap<>();
            for (int z = pz - r; z <= pz + r; z++)
                for (int x = px - r; x <= px + r; x++) {
                    maps.terrain.sample(x, z, t);
                    if (!(t.water.wet && t.water.spillY > t.waterY() + 1)) continue;
                    maps.columns.assembler().assemble(t, c);
                    StringBuilder runs = new StringBuilder();
                    for (int k = 0; k < c.count(); k++)
                        if (c.top(k) > t.waterY() - 1 && c.bottom(k) <= t.water.spillY)
                            runs.append(c.runBlock(k)).append(' ');
                    curtain.merge(runs.toString().trim(), 1, Integer::sum);
                }
            System.out.println("  curtain columns' runs from the pool up: " + curtain);
        }
        if (bad > 0) throw new AssertionError(bad + " steps drop less than a block");
        System.out.println("FallsCheck passed");
    }

    /**
     * Tour views: two each of the cascades, falls and high falls nearest the origin, the nearest
     * icefall of 5 blocks or more, and a distant view of the tallest fall within 4 km: each from
     * downstream over the channel, a distance that grows with the drop, looking up at the lip.
     */
    private static void tour(GenerationMaps maps, List<double[]> steps, String path) {
        List<double[]> sorted = new ArrayList<>(steps);
        sorted.sort((p, q) -> Double.compare(Math.hypot(p[0], p[1]), Math.hypot(q[0], q[1])));
        List<String> views = new ArrayList<>();
        List<double[]> taken = new ArrayList<>();
        int[] want = {2, 2, 2};
        String[] names = {"cascade", "fall", "high"};
        for (double[] s : sorted) {
            double drop = Math.floor(s[2]) - Math.floor(s[3]);
            int c = drop <= 4 ? 0 : drop <= 30 ? 1 : 2;
            if (want[c] == 0 || s[5] != 0 || near(taken, s)) continue;
            want[c]--;
            taken.add(s);
            views.add(view(maps, s, names[c], 1));
        }
        for (double[] s : sorted)
            if (s[5] != 0 && Math.floor(s[2]) - Math.floor(s[3]) >= 5 && !near(taken, s)) {
                taken.add(s);
                views.add(view(maps, s, "icefall", 1));
                break;
            }
        double[] tallest = null;
        for (double[] s : sorted)
            if (Math.hypot(s[0], s[1]) < 4000
                    && (tallest == null || s[2] - s[3] > tallest[2] - tallest[3])) tallest = s;
        if (tallest != null) views.add(view(maps, tallest, "distant", 6));
        try {
            java.nio.file.Files.writeString(
                    java.nio.file.Path.of(path),
                    "["
                            + System.lineSeparator()
                            + "  "
                            + String.join("," + System.lineSeparator() + "  ", views)
                            + System.lineSeparator()
                            + "]"
                            + System.lineSeparator());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        System.out.println("  tour: " + views.size() + " views to " + path);
    }

    /** Whether a step lies within 64 blocks of one already taken (a view of the same place). */
    private static boolean near(List<double[]> taken, double[] s) {
        for (double[] t : taken) if (Math.hypot(t[0] - s[0], t[1] - s[1]) < 64) return true;
        return false;
    }

    private static String view(GenerationMaps maps, double[] s, String kind, double reach) {
        double drop = s[2] - s[3];
        double back = reach * (14 + 1.2 * drop + 2 * s[6]);
        double cx = s[0] + s[8] * back, cz = s[1] + s[9] * back;
        TerrainMap.Sample t = new TerrainMap.Sample();
        maps.terrain.sample(cx, cz, t);
        double ground = Math.max(t.blockY(), t.waterY());
        // Up close, about half way up the curtain; from afar, above its top, looking down on it.
        double y =
                reach > 1
                        ? Math.max(ground + 8, s[2] + .12 * back)
                        : Math.max(ground + 3, s[3] + .55 * drop + 3);
        double lx = s[0] - cx, lz = s[1] - cz, target = s[3] + .5 * drop;
        double yaw = Math.toDegrees(Math.atan2(-lx, lz));
        double pitch = Math.toDegrees(Math.atan2(y - target, Math.hypot(lx, lz)));
        return String.format(
                Locale.ROOT,
                "{\"label\": \"%s_%.0f_blocks_at_%.0f_%.0f\", \"x\": %.1f, \"y\": %.1f, \"z\": %.1f, \"yaw\": %.1f, \"pitch\": %.1f}",
                kind,
                Math.floor(s[2]) - Math.floor(s[3]),
                s[0],
                s[1],
                cx,
                y,
                cz,
                yaw,
                pitch);
    }
}
