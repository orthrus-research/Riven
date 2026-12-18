package cc.orthrus.riven;

import cc.orthrus.lod.RunMesher;
import cc.orthrus.lod.RunTile;
import cc.orthrus.riven.content.RivenContent;
import cc.orthrus.riven.worldgen.BuildPool;
import cc.orthrus.riven.worldgen.Rules;
import cc.orthrus.riven.worldgen.TerrainHeightReference;
import cc.orthrus.riven.worldgen.WorldScale;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubicTerrainPreview;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.DummyModContainer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LOD size survey: how large distant terrain gets. Drives Riven's real preview sampler with no
 * server and no client, fills run tiles, meshes them with the run mesher and writes one JSON row
 * per tile (Quadrature docs/DISTANT.md describes the tiles, faces and rings).
 *
 * <p>Usage: LodSurvey OUT SEED SCALE THREADS JOB, where JOB is one of
 *
 * <ul>
 *   <li>{@code window:NAME:CX:CZ:HIGH-LOW}: per level, a tile-aligned square around (CX, CZ) of at
 *       least 2,048 blocks and at least 4 x 4 tiles;
 *   <li>{@code ring:NAME:CX:CZ:B}: the rings of tiles around a camera, levels 0 to 7;
 *   <li>{@code scout:NAME:CX:CZ:HALF:STEP}: a coarse raster of top kind and height, to pick windows.
 * </ul>
 *
 * Levels run coarse first, as the game would. Each tile is sampled with its apron (66 x 66), once
 * for the first touch and once more after its level has finished (the repeat).
 */
public final class LodSurvey {
    private static final TerrainHeightReference HEIGHTS = TerrainHeightReference.DEFAULT;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private LodSurvey() {}

    /** Material indices and kinds for block states, shared by every tile of a run. */
    private static final ConcurrentHashMap<IBlockState, Integer> MATERIALS =
            new ConcurrentHashMap<>();

    private static final List<String> MATERIAL_NAMES = new ArrayList<>();

    private static int material(IBlockState state) {
        return MATERIALS.computeIfAbsent(
                state,
                s -> {
                    Material material = s.getMaterial();
                    byte kind =
                            material == Material.AIR
                                    ? RunTile.AIR
                                    : material == Material.WATER
                                            ? RunTile.WATER
                                            : material == Material.LEAVES
                                                    ? RunTile.LEAVES
                                                    : s.isOpaqueCube()
                                                            ? RunTile.OPAQUE
                                                            : s.isFullCube()
                                                                    ? RunTile.LEAVES
                                                                    : RunTile.DETAIL;
                    synchronized (MATERIAL_NAMES) {
                        MATERIAL_NAMES.add(s + " kind=" + kind);
                        return (MATERIAL_NAMES.size() - 1) << 3 | kind;
                    }
                });
    }

    private static final class Filler implements ICubicTerrainPreview.ColumnConsumer {
        final RunTile tile = new RunTile(HEIGHTS.worldMinimumY, HEIGHTS.maximumYExclusive);
        final IdentityHashMap<IBlockState, Integer> seen = new IdentityHashMap<>();
        final RunMesher mesher = new RunMesher();
        final RunMesher.Result exposed = new RunMesher.Result(), plain = new RunMesher.Result();
        int atX, atZ;

        @Override
        public void begin(Biome biome) {
            tile.beginColumn();
        }

        @Override
        public void addRun(int bottom, int top, IBlockState state) {
            Integer code = seen.get(state);
            if (code == null) seen.put(state, code = material(state));
            tile.addRun(bottom, top, code >>> 3, (byte) (code & 7));
        }

        void sample(ICubicTerrainPreview.Sampler sampler, int level, int tileX, int tileZ) {
            int cell = 1 << level, x0 = tileX * RunTile.CELLS * cell, z0 = tileZ * RunTile.CELLS * cell;
            tile.reset(level, x0, z0);
            for (int z = -1; z <= RunTile.CELLS; z++)
                for (int x = -1; x <= RunTile.CELLS; x++) {
                    atX = x0 + x * cell + cell / 2;
                    atZ = z0 + z * cell + cell / 2;
                    sampler.sampleColumn(atX, atZ, cell, this);
                }
            tile.finish();
        }
    }

    private static final ThreadLocal<Filler> FILLERS = ThreadLocal.withInitial(Filler::new);

    private static JsonArray array(long[] values) {
        JsonArray array = new JsonArray();
        for (long value : values) array.add(value);
        return array;
    }

    private static JsonArray array(long[][] values) {
        JsonArray array = new JsonArray();
        for (long[] row : values) array.add(array(row));
        return array;
    }

    private static JsonObject tile(ICubicTerrainPreview preview, int level, int tileX, int tileZ) {
        Filler filler = FILLERS.get();
        long cpu = THREADS.getCurrentThreadCpuTime(), wall = System.nanoTime();
        try {
            filler.sample(preview.createTerrainPreviewSampler(), level, tileX, tileZ);
        } catch (RuntimeException failure) {
            // The generator threw on a column: record where, and leave the tile out.
            JsonObject failed = new JsonObject();
            failed.addProperty("level", level);
            failed.addProperty("tx", tileX);
            failed.addProperty("tz", tileZ);
            failed.addProperty("error", failure.toString());
            failed.addProperty("atX", filler.atX);
            failed.addProperty("atZ", filler.atZ);
            StackTraceElement[] trace = failure.getStackTrace();
            failed.addProperty("where", trace.length > 0 ? trace[0].toString() : "");
            failed.addProperty("sampleCpuNanos", THREADS.getCurrentThreadCpuTime() - cpu);
            System.out.println("FAILED tile " + failed);
            return failed;
        }
        cpu = THREADS.getCurrentThreadCpuTime() - cpu;
        wall = System.nanoTime() - wall;
        RunTile tile = filler.tile;
        long mesh = System.nanoTime();
        filler.mesher.mesh(tile, true, filler.exposed);
        mesh = System.nanoTime() - mesh;
        RunMesher.Result on = filler.exposed, off = filler.plain;
        JsonObject row = new JsonObject();
        row.addProperty("level", level);
        row.addProperty("tx", tileX);
        row.addProperty("tz", tileZ);
        row.addProperty("x0", tile.originX);
        row.addProperty("z0", tile.originZ);
        row.addProperty("runs", tile.interiorRuns());
        row.addProperty("runsWithApron", tile.runs());
        row.addProperty("maxRuns", tile.maximumInteriorRuns());
        row.addProperty("detailColumns", tile.detailColumns);
        // Per-column run counts, for the p95, and the kind and height of each column's top.
        int[] histogram = new int[33];
        long tops = 0;
        int minimumTop = Integer.MAX_VALUE, maximumTop = Integer.MIN_VALUE;
        int ground = 0, leaves = 0, water = 0;
        for (int z = 0; z < RunTile.CELLS; z++)
            for (int x = 0; x < RunTile.CELLS; x++) {
                int c = RunTile.column(x, z), first = tile.start[c], end = tile.start[c + 1];
                histogram[Math.min(32, end - first)]++;
                for (int r = end - 1; r >= first; r--) {
                    byte kind = tile.kind[r];
                    if (kind == RunTile.AIR || kind == RunTile.DETAIL) continue;
                    if (kind == RunTile.WATER) water++;
                    else if (kind == RunTile.LEAVES) leaves++;
                    else ground++;
                    tops += tile.top[r];
                    minimumTop = Math.min(minimumTop, tile.top[r]);
                    maximumTop = Math.max(maximumTop, tile.top[r]);
                    break;
                }
            }
        JsonArray counts = new JsonArray();
        for (int count : histogram) counts.add(count);
        row.add("runHistogram", counts);
        row.addProperty("topGround", ground);
        row.addProperty("topLeaves", leaves);
        row.addProperty("topWater", water);
        row.addProperty("meanTop", tops / 4096.0);
        row.addProperty("minTop", minimumTop);
        row.addProperty("maxTop", maximumTop);
        row.add("faces", array(on.faces));
        row.add("topsUnmerged", array(on.topsUnmerged));
        row.addProperty("sidesUnsplit", on.sidesUnsplit);
        row.add("leavesLiteral", array(on.leavesLiteral));
        row.addProperty("closedExtra", on.closedExtra);
        row.addProperty("neededRuns", on.neededRuns);
        row.addProperty("closedExtraSplit", on.closedExtraSplit);
        row.addProperty("openIntervals", on.openIntervals);
        row.addProperty("hiddenIntervals", on.hiddenIntervals);
        row.addProperty("minFaceY", on.minimumFaceY);
        row.addProperty("maxFaceY", on.maximumFaceY);
        long records = 0;
        for (int count : on.recordCount) records += count;
        row.addProperty("records", records);
        filler.mesher.mesh(tile, false, off);
        row.add("facesNoExposure", array(off.faces));
        row.add("topsUnmergedNoExposure", array(off.topsUnmerged));
        row.addProperty("closedExtraNoExposure", off.closedExtra);
        row.addProperty("sampleCpuNanos", cpu);
        row.addProperty("sampleWallNanos", wall);
        row.addProperty("meshNanos", mesh);
        return row;
    }

    private static JsonObject repeat(
            ICubicTerrainPreview preview, JsonObject row, int level, int tileX, int tileZ) {
        if (row.has("error")) return row;
        Filler filler = FILLERS.get();
        long cpu = THREADS.getCurrentThreadCpuTime(), wall = System.nanoTime();
        filler.sample(preview.createTerrainPreviewSampler(), level, tileX, tileZ);
        row.addProperty("repeatCpuNanos", THREADS.getCurrentThreadCpuTime() - cpu);
        row.addProperty("repeatWallNanos", System.nanoTime() - wall);
        // The mesher again, now that the JIT has seen it: the first tiles' times include warm-up.
        long mesh = System.nanoTime();
        filler.mesher.mesh(filler.tile, true, filler.exposed);
        row.addProperty("repeatMeshNanos", System.nanoTime() - mesh);
        return row;
    }

    private static void bootstrap() {
        ModMetadata metadata = new ModMetadata();
        metadata.modId = "riven";
        metadata.name = "Riven";
        metadata.version = "0.0.1";
        Bootstrap.register();
        Loader.instance().setupTestHarness(new DummyModContainer(metadata));
        RivenContent.registerBlocks(
                new RegistryEvent.Register<>(
                        new ResourceLocation("minecraft", "blocks"), ForgeRegistries.BLOCKS));
        RivenBiomes.register(
                new RegistryEvent.Register<>(
                        new ResourceLocation("minecraft", "biomes"), ForgeRegistries.BIOMES));
    }

    /** The packaged definitions as a world records them, as CubePrimerBootstrapCheck writes it. */
    private static void snapshot(Path fixture) throws Exception {
        JsonObject defaults = Rules.load("riven-mappings.json", 1).json;
        JsonObject snapshot = new JsonObject();
        snapshot.addProperty("schema", 1);
        JsonArray layers = new JsonArray();
        layers.add(defaults.get("layer"));
        snapshot.add("layers", layers);
        snapshot.add("roles", defaults.get("roles"));
        snapshot.add("biomes", defaults.has("biomes") ? defaults.get("biomes") : new JsonObject());
        Path file = fixture.resolve("data/riven/definitions.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, snapshot.toString(), StandardCharsets.UTF_8);
    }

    private record Tile(int level, int x, int z) {}

    private static List<Tile> window(int centreX, int centreZ, int high, int low) {
        List<Tile> tiles = new ArrayList<>();
        for (int level = high; level >= low; level--) {
            int side = RunTile.CELLS << level, n = Math.max(4, 2048 / side);
            int x0 = Math.floorDiv(centreX, side) - n / 2, z0 = Math.floorDiv(centreZ, side) - n / 2;
            for (int z = 0; z < n; z++)
                for (int x = 0; x < n; x++) tiles.add(new Tile(level, x0 + x, z0 + z));
        }
        return tiles;
    }

    /**
     * Ring k is the square of level-k tiles within B << k blocks of the camera,
     * snapped to even tile coordinates, less the part the finer ring covers.
     */
    private static List<Tile> ring(int cameraX, int cameraZ, int reach) {
        List<Tile> tiles = new ArrayList<>();
        int n = 2 * reach / RunTile.CELLS;
        if (n % 4 != 0) throw new IllegalArgumentException("B must be a multiple of 128");
        int[] minX = new int[8], minZ = new int[8];
        for (int level = 0; level < 8; level++) {
            int side = RunTile.CELLS << level;
            minX[level] = 2 * Math.round(cameraX / (2f * side)) - n / 2;
            minZ[level] = 2 * Math.round(cameraZ / (2f * side)) - n / 2;
        }
        for (int level = 7; level >= 0; level--)
            for (int z = 0; z < n; z++)
                for (int x = 0; x < n; x++) {
                    int tx = minX[level] + x, tz = minZ[level] + z;
                    if (level > 0) {
                        // The finer ring's square, in this level's tiles (its corner is even).
                        int holeX = minX[level - 1] / 2, holeZ = minZ[level - 1] / 2;
                        if (tx >= holeX && tx < holeX + n / 2 && tz >= holeZ && tz < holeZ + n / 2)
                            continue;
                    }
                    tiles.add(new Tile(level, tx, tz));
                }
        return tiles;
    }

    private static void scout(
            ICubicTerrainPreview preview,
            JsonObject output,
            int centreX,
            int centreZ,
            int half,
            int step,
            ExecutorService pool)
            throws Exception {
        int n = 2 * half / step;
        int[] top = new int[n * n];
        byte[] kind = new byte[n * n];
        List<Future<?>> work = new ArrayList<>();
        for (int row = 0; row < n; row++) {
            int z = row;
            work.add(
                    pool.submit(
                            () -> {
                                ICubicTerrainPreview.Sampler sampler =
                                        preview.createTerrainPreviewSampler();
                                for (int x = 0; x < n; x++) {
                                    int[] found = {Integer.MIN_VALUE, 0};
                                    sampler.sampleColumn(
                                            centreX - half + x * step + step / 2,
                                            centreZ - half + z * step + step / 2,
                                            64,
                                            new ICubicTerrainPreview.ColumnConsumer() {
                                                @Override
                                                public void begin(Biome biome) {}

                                                @Override
                                                public void addRun(int b, int t, IBlockState s) {
                                                    int k = material(s) & 7;
                                                    if (k == RunTile.AIR || k == RunTile.DETAIL)
                                                        return;
                                                    found[0] = t;
                                                    found[1] = k;
                                                }
                                            });
                                    top[z * n + x] = found[0];
                                    kind[z * n + x] = (byte) found[1];
                                }
                                return null;
                            }));
        }
        for (Future<?> future : work) future.get();
        JsonArray tops = new JsonArray(), kinds = new JsonArray();
        for (int i = 0; i < n * n; i++) {
            tops.add(top[i]);
            kinds.add(kind[i]);
        }
        output.addProperty("cells", n);
        output.addProperty("step", step);
        output.addProperty("minX", centreX - half);
        output.addProperty("minZ", centreZ - half);
        output.add("top", tops);
        output.add("kind", kinds);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 5)
            throw new IllegalArgumentException("LodSurvey OUT SEED SCALE THREADS JOB");
        Path out = Path.of(args[0]).toAbsolutePath().normalize();
        long seed = Long.parseLong(args[1]);
        double scale = Double.parseDouble(args[2]);
        int threads = Integer.parseInt(args[3]);
        String[] job = args[4].split(":");
        String name = job[1];
        Files.createDirectories(out);
        Path target = out.resolve(name + ".json");
        if (Files.exists(target)) throw new IllegalStateException(target + " exists");
        long started = System.nanoTime();
        bootstrap();
        Path fixture = out.resolve("fixture-" + name);
        snapshot(fixture);
        JsonObject output = new JsonObject();
        output.addProperty("schema", 1);
        output.addProperty("job", args[4]);
        output.addProperty("seed", seed);
        output.addProperty("layoutScale", scale);
        output.addProperty("threads", threads);
        output.addProperty("java", Runtime.version().toString());
        output.addProperty("floorY", HEIGHTS.worldMinimumY);
        output.addProperty("ceilingY", HEIGHTS.maximumYExclusive);
        output.addProperty("seaLevel", HEIGHTS.seaLevel);
        ForkJoinPool builders = BuildPool.bounded(4, "LOD survey build");
        cc.orthrus.riven.worldgen.RegionalStore store = null;
        AtomicInteger made = new AtomicInteger();
        ExecutorService pool =
                Executors.newFixedThreadPool(
                        threads,
                        task -> {
                            Thread thread = new Thread(task, "LOD survey #" + made.incrementAndGet());
                            thread.setDaemon(true);
                            return thread;
                        });
        try {
            // -Dlod.store=DIR binds Riven's regional store there (written on first use, read after).
            String storeRoot = System.getProperty("lod.store");
            WorldScale worldScale = new WorldScale(scale);
            if (storeRoot != null)
                store =
                        new cc.orthrus.riven.worldgen.RegionalStore(
                                Path.of(storeRoot).toAbsolutePath(),
                                cc.orthrus.riven.worldgen.RegionalIdentity.capture(seed, worldScale));
            long mapsStart = System.nanoTime();
            ClimateBiomeProvider biomes =
                    new ClimateBiomeProvider(seed, worldScale, builders, store);
            output.addProperty("mapsSeconds", (System.nanoTime() - mapsStart) / 1e9);
            World world = CubePrimerFixture.create(fixture, seed, biomes);
            ICubicTerrainPreview preview =
                    (ICubicTerrainPreview) new RivenWorldType().createCubeGenerator(world);
            output.addProperty("setupSeconds", (System.nanoTime() - started) / 1e9);
            if (job[0].equals("scout")) {
                scout(
                        preview,
                        output,
                        Integer.parseInt(job[2]),
                        Integer.parseInt(job[3]),
                        Integer.parseInt(job[4]),
                        Integer.parseInt(job[5]),
                        pool);
            } else {
                int x = Integer.parseInt(job[2]), z = Integer.parseInt(job[3]);
                List<Tile> tiles;
                if (job[0].equals("window")) {
                    String[] levels = job[4].split("-");
                    tiles = window(x, z, Integer.parseInt(levels[0]), Integer.parseInt(levels[1]));
                } else if (job[0].equals("ring")) {
                    tiles = ring(x, z, Integer.parseInt(job[4]));
                    // An optional sixth field clips the rings to a world square about the origin.
                    if (job.length > 5) {
                        int half = Integer.parseInt(job[5]);
                        tiles.removeIf(
                                t -> {
                                    long side = (long) RunTile.CELLS << t.level;
                                    return t.x * side >= half
                                            || (t.x + 1) * side <= -half
                                            || t.z * side >= half
                                            || (t.z + 1) * side <= -half;
                                });
                    }
                }
                else throw new IllegalArgumentException("Unknown job " + job[0]);
                // -Dlod.maxLevel=N leaves out the levels above N.
                int highest = Integer.getInteger("lod.maxLevel", 7);
                tiles.removeIf(t -> t.level > highest);
                JsonArray rows = new JsonArray(), levels = new JsonArray();
                long jobStart = System.nanoTime();
                java.util.concurrent.atomic.AtomicLong firstTile =
                        new java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE);
                long firstPass = 0;
                for (int level = 7; level >= 0; level--) {
                    List<Tile> mine = new ArrayList<>();
                    for (Tile tile : tiles) if (tile.level == level) mine.add(tile);
                    if (mine.isEmpty()) continue;
                    long wall = System.nanoTime();
                    List<Future<JsonObject>> first = new ArrayList<>();
                    for (Tile t : mine)
                        first.add(
                                pool.submit(
                                        () -> {
                                            JsonObject row = tile(preview, t.level, t.x, t.z);
                                            long now = System.nanoTime() - jobStart;
                                            firstTile.accumulateAndGet(now, Math::min);
                                            return row;
                                        }));
                    List<JsonObject> done = new ArrayList<>();
                    for (Future<JsonObject> future : first) done.add(future.get());
                    long firstWall = System.nanoTime() - wall;
                    firstPass += firstWall;
                    wall = System.nanoTime();
                    List<Future<JsonObject>> second = new ArrayList<>();
                    boolean again = !"false".equals(System.getProperty("lod.repeat"));
                    for (int i = 0; i < mine.size(); i++) {
                        Tile t = mine.get(i);
                        JsonObject row = done.get(i);
                        second.add(
                                again
                                        ? pool.submit(() -> repeat(preview, row, t.level, t.x, t.z))
                                        : java.util.concurrent.CompletableFuture.completedFuture(row));
                    }
                    for (Future<JsonObject> future : second) rows.add(future.get());
                    JsonObject summary = new JsonObject();
                    summary.addProperty("level", level);
                    summary.addProperty("tiles", mine.size());
                    summary.addProperty("firstWallSeconds", firstWall / 1e9);
                    summary.addProperty("repeatWallSeconds", (System.nanoTime() - wall) / 1e9);
                    levels.add(summary);
                    System.out.printf(
                            "level %d: %d tiles, first %.1f s, repeat %.1f s%n",
                            level, mine.size(), firstWall / 1e9, (System.nanoTime() - wall) / 1e9);
                }
                output.add("levels", levels);
                output.addProperty("firstTileSeconds", firstTile.get() / 1e9);
                output.addProperty("firstPassSeconds", firstPass / 1e9);
                output.add("tiles", rows);
            }
        } finally {
            pool.shutdownNow();
            builders.shutdownNow();
            if (store != null) {
                output.addProperty("store", store.statistics().toString());
                store.close();
            }
        }
        JsonArray materials = new JsonArray();
        synchronized (MATERIAL_NAMES) {
            for (String material : MATERIAL_NAMES) materials.add(material);
        }
        output.add("materials", materials);
        output.addProperty("seconds", (System.nanoTime() - started) / 1e9);
        long peak = 0;
        for (java.lang.management.MemoryPoolMXBean bean : ManagementFactory.getMemoryPoolMXBeans())
            if (bean.getType() == java.lang.management.MemoryType.HEAP)
                peak += bean.getPeakUsage().getUsed();
        output.addProperty("heapPeakBytes", peak);
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(300);
        }
        output.addProperty(
                "heapRetainedBytes",
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        Files.writeString(target, output.toString(), StandardCharsets.UTF_8);
        System.out.println("wrote " + target);
        // Minecraft's bootstrap leaves non-daemon threads behind.
        System.exit(0);
    }
}
