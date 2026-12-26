package cc.orthrus.riven;

import cc.orthrus.riven.worldgen.CavePlans;
import cc.orthrus.riven.worldgen.DeepCaves;
import cc.orthrus.riven.worldgen.NativeColumns;
import cc.orthrus.riven.worldgen.OreMap;
import cc.orthrus.riven.worldgen.RealmMap;
import cc.orthrus.riven.worldgen.RivenBiomeTable;
import cc.orthrus.riven.worldgen.TerrainBlock;
import cc.orthrus.riven.worldgen.TerrainHeightReference;
import cc.orthrus.riven.worldgen.TerrainMap;

import io.github.opencubicchunks.cubicchunks.api.util.Box;
import io.github.opencubicchunks.cubicchunks.api.util.IntRange;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldType;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ClientPreviewOffer;
import io.github.opencubicchunks.cubicchunks.api.worldgen.CubePrimer;
import io.github.opencubicchunks.cubicchunks.api.worldgen.IClientTerrainPreviewOffer;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeClassification;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeGenerator;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubicTerrainPreview;
import io.github.opencubicchunks.cubicchunks.api.worldgen.IRetainedColumnPreparation;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ForkJoinPool;

/** Direct terrain generation. CC owns cube lifetime, lighting and storage. */
final class RivenWorldType extends WorldType implements ICubicWorldType {
    private static final TerrainHeightReference HEIGHTS = TerrainHeightReference.DEFAULT;

    RivenWorldType() {
        super("riven");
    }

    @Override
    public BiomeProvider getBiomeProvider(World world) {
        return RegionalWorlds.biomes(world);
    }

    /** Vanilla clouds and shader packs (Iris's cloudHeight uniform) both read this. */
    @Override
    public float getCloudHeight() {
        return HEIGHTS.cloudBaseY;
    }

    @Override
    public boolean hasCubicGeneratorForWorld(World world) {
        return world.provider.getDimension() == 0;
    }

    @Override
    public IntRange calculateGenerationHeightRange(WorldServer world) {
        return new IntRange(HEIGHTS.worldMinimumY, HEIGHTS.maximumYExclusive);
    }

    @Override
    public ICubeGenerator createCubeGenerator(World world) {
        world.setSeaLevel(HEIGHTS.seaLevel);
        return new Generator((ClimateBiomeProvider) world.getBiomeProvider(), world);
    }

    /** The recorded definitions of a Riven cubic server world, or null. */
    static Mappings.Snapshot snapshot(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.snapshot;
    }

    private static Generator generator(World world) {
        if (!(world instanceof io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer))
            return null;
        ICubeGenerator generator =
                ((io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer) world)
                        .getCubeGenerator();
        return generator instanceof Generator ? (Generator) generator : null;
    }

    /** The terrain preview of a Riven cubic server world, or null. */
    static TerrainPreview preview(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.preview;
    }

    /** The tree sites of a Riven cubic server world, or null. */
    static TreeSites trees(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.trees;
    }

    /** The ground cover of a Riven cubic server world, or null. */
    static GroundCover cover(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.cover;
    }

    /** The first animals of a Riven cubic server world, or null. */
    static FirstAnimals animals(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.animals;
    }

    /** The realms below the crust floor of a Riven cubic server world, or null. */
    static RealmMap realms(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.realms;
    }

    /** The deep caves' shared plans of a Riven cubic server world, or null. */
    static CavePlans cavePlans(World world) {
        Generator generator = generator(world);
        return generator == null ? null : generator.cavePlans;
    }

    static final class Generator
            implements ICubeGenerator,
                    ICubicTerrainPreview,
                    IClientTerrainPreviewOffer,
                    IRetainedColumnPreparation,
                    ICubeClassification {
        private final ClimateBiomeProvider biomes;
        private final World world;

        Generator(ClimateBiomeProvider biomes, World world) {
            this.biomes = biomes;
            this.world = world;
            // The world's recorded definitions: resolved once, at creation, then loaded for life.
            snapshot = Mappings.load(world);
            trees = new TreeSites(world.getSeed(), biomes, HEIGHTS, snapshot);
            cover = new GroundCover(world.getSeed(), biomes, trees);
            preview =
                    new TerrainPreview(
                            world.getSeed(),
                            biomes.context.scale,
                            snapshot,
                            biomes,
                            trees,
                            cover,
                            false);
            groundKindsSupported = groundKindsSupported();
            surfaceBandSupported = trees.surfaceBandSupported() && groundPreservingBodies();
            animals = new FirstAnimals(world.getSeed(), biomes);
            realms = new RealmMap(world.getSeed(), HEIGHTS);
            cavePlans = new CavePlans(world.getSeed());
            List<Biome> realmBiomes = new ArrayList<>();
            for (RealmMap.Realm realm : RealmMap.realms())
                realmBiomes.add(RivenBiomes.of(RivenBiomeTable.byId(realm.biome)));
            this.realmBiomes = realmBiomes.toArray(new Biome[0]);
            List<Biome> depthBiomes = new ArrayList<>();
            for (RealmMap.Depth depth : RealmMap.depths())
                depthBiomes.add(RivenBiomes.of(RivenBiomeTable.byId(depth.biome)));
            this.depthBiomes = depthBiomes.toArray(new Biome[0]);
        }

        /** The realms below the crust floor, and the biome each reports. */
        private final RealmMap realms;

        private final Biome[] realmBiomes;

        /** What this world's deep caves remember, for all generation threads and this world only. */
        private final CavePlans cavePlans;

        /**
         * The deep realms' caves, one set of scratch space for each cube being made at once: a cube
         * takes the set last put back, or a new one, so there are never more than generation threads.
         */
        private final ConcurrentLinkedDeque<DeepCaves> caves = new ConcurrentLinkedDeque<>();

        /** The crust's depth biomes, by RealmMap.Depth index. */
        private final Biome[] depthBiomes;

        /** The world's resolved definitions (data/riven/definitions.json). */
        private final Mappings.Snapshot snapshot;

        /** Riven's tree sites. */
        private final TreeSites trees;

        /** Riven's ground cover. */
        private final GroundCover cover;

        /** The terrain preview: the one sampler, on this generator's maps. */
        private final TerrainPreview preview;

        TerrainPreview preview() {
            return preview;
        }

        /** Riven's population: each chunk column's first animals. */
        private final FirstAnimals animals;

        private final boolean surfaceBandSupported;
        private final boolean[] groundKindsSupported;

        private static boolean[] groundKindsSupported() {
            TerrainBlock[] kinds = TerrainBlock.values();
            boolean[] supported = new boolean[kinds.length];
            for (TerrainBlock kind : kinds) {
                if (kind == TerrainBlock.AIR || kind.water() || kind == TerrainBlock.LAVA) continue;
                Material material = TerrainColumn.state(kind).getMaterial();
                supported[kind.index()] = material != Material.AIR && !material.isLiquid();
            }
            return supported;
        }

        private static boolean groundPreservingBodies() {
            for (String id : OreMap.BLOCK) {
                if (id == null) continue;
                try {
                    Block block = Block.REGISTRY.getObject(new ResourceLocation(id));
                    Material material = block.getDefaultState().getMaterial();
                    if (material == Material.AIR || material.isLiquid()) return false;
                } catch (IllegalArgumentException unsupported) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public CubeClass cubeClass(int cubeX, int cubeY, int cubeZ) {
            long bottom = (long) cubeY * 16, top = bottom + 15;
            TerrainMap terrain = biomes.maps.terrain;
            // These are precisely the original generator's unconditional all-air branches.
            if (outsideColumn(cubeX, cubeZ)
                    || bottom >= HEIGHTS.maximumYExclusive
                    || bottom > terrain.maximumSurfaceY) return CubeClass.EMPTY;
            // Realm generation and depth biomes are deliberately not inferred from air runs.
            if (top < HEIGHTS.minimumY) return CubeClass.DETAILED;
            NativeColumns.Column column = biomes.maps.columns.cachedColumn(cubeX, cubeZ);
            if (column == null) return CubeClass.UNKNOWN;
            if (top < column.minimumGround()) return CubeClass.DETAILED;
            long upper = cachedUpper(cubeX, cubeZ, column);
            if (upper == Long.MAX_VALUE) return CubeClass.UNKNOWN;
            return bottom >= upper ? CubeClass.EMPTY : CubeClass.DETAILED;
        }

        /**
         * Population spawns an animal only from the cube holding its feet, on the column's raw
         * surface, which every EMPTY cube lies above. An EMPTY cube over an EMPTY cube holds no
         * such feet, so population creates nothing there. Population that places blocks would
         * have to narrow this.
         */
        @Override
        public boolean regenerable(int cubeX, int cubeY, int cubeZ) {
            return cubeY != Integer.MIN_VALUE
                    && cubeClass(cubeX, cubeY, cubeZ) == CubeClass.EMPTY
                    && cubeClass(cubeX, cubeY - 1, cubeZ) == CubeClass.EMPTY;
        }

        @Override
        public SurfaceBand surfaceBand(int columnX, int columnZ) {
            if (outsideColumn(columnX, columnZ) || !surfaceBandSupported) return null;
            NativeColumns.Column column = biomes.maps.columns.cachedColumn(columnX, columnZ);
            if (column == null) return null;
            for (TerrainBlock kind : column.groundKinds())
                if (!groundKindsSupported[kind.index()]) return null;
            long upper = cachedUpper(columnX, columnZ, column);
            if (upper == Long.MAX_VALUE) return null;
            long lower =
                    Math.min(
                            (long) column.minimumGround() - cover.maximumDepth(),
                            column.minimumRawBlockY());
            long minimum = Math.max(Math.floorDiv(lower, 16), Math.floorDiv(HEIGHTS.minimumY, 16));
            long maximum =
                    Math.min(
                            Math.floorDiv(upper - 1, 16),
                            Math.min(
                                    Math.floorDiv(biomes.maps.terrain.maximumSurfaceY, 16),
                                    Math.floorDiv((long) HEIGHTS.maximumYExclusive - 1, 16)));
            return minimum > maximum
                    ? null
                    : new SurfaceBand(Math.toIntExact(minimum), Math.toIntExact(maximum));
        }

        private static boolean outsideColumn(int columnX, int columnZ) {
            long west = (long) columnX * 16, north = (long) columnZ * 16;
            return !ClimateBiomeProvider.inWorld(west, north)
                    || !ClimateBiomeProvider.inWorld(west + 15, north + 15);
        }

        /** Exclusive occupied upper bound, or MAX_VALUE when required immutable data is absent. */
        private long cachedUpper(int columnX, int columnZ, NativeColumns.Column column) {
            long boulderRise =
                    (long) biomes.maps.boulders.maximumSlope() + biomes.maps.boulders.maximumRise();
            long upper =
                    Math.max(
                            (long) column.maximumTop() + cover.maximumHeight(),
                            column.maximumRawTop() + boulderRise);
            if (trees.maximumTop() == 0) return upper;
            // Reach includes the trunk width. Every possible trunk column fits this neighbourhood.
            if (trees.reach() >= 16) return Long.MAX_VALUE;
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    NativeColumns.Column neighbour =
                            dx == 0 && dz == 0
                                    ? column
                                    : biomes.maps.columns.cachedColumn(columnX + dx, columnZ + dz);
                    if (neighbour == null) return Long.MAX_VALUE;
                    // A boulder under a trunk may be centred farther away. Its slope rule bounds
                    // the centre from this local raw ground, so no farther column is needed.
                    upper =
                            Math.max(
                                    upper,
                                    neighbour.maximumRawTop() + boulderRise + trees.maximumTop());
                }
            return upper;
        }

        @Override
        public Sampler createTerrainPreviewSampler() {
            return preview.createTerrainPreviewSampler();
        }

        /** What a client needs to build this world's preview itself (TerrainPreview.fromServer). */
        @Override
        public ClientPreviewOffer clientPreviewOffer() {
            return new ClientPreviewOffer(
                    TerrainPreview.FACTORY,
                    preview.identity,
                    world.getSeed(),
                    world.getWorldInfo().getGeneratorOptions(),
                    snapshot.bytes());
        }

        /** Cubes are pure functions of seed, definitions and coordinates; every map is thread-safe. */
        @Override
        public boolean supportsConcurrentCubeGeneration() {
            return true;
        }

        /** Warms the shared native column for a Cubature generation worker. */
        @Override
        public void prepareColumn(int columnX, int columnZ) {
            long west = (long) columnX * 16, north = (long) columnZ * 16;
            if (ClimateBiomeProvider.inWorld(west, north)
                    && ClimateBiomeProvider.inWorld(west + 15, north + 15))
                biomes.maps.columns.column(columnX, columnZ);
        }

        /** Holds the prepared native column independently of memo eviction until arrival ends. */
        @Override
        public ColumnLease prepareRetainedColumn(int columnX, int columnZ) {
            long west = (long) columnX * 16, north = (long) columnZ * 16;
            if (!ClimateBiomeProvider.inWorld(west, north)
                    || !ClimateBiomeProvider.inWorld(west + 15, north + 15)) return () -> {};
            NativeColumns.Reservation reservation = biomes.maps.columns.retain(columnX, columnZ);
            try {
                return reservation::close;
            } catch (RuntimeException | Error failure) {
                try {
                    reservation.close();
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        /**
         * Runs Riven's in-build parallelism on the world's Cubature build pool, or on the calling
         * thread once the world withdraws it (null).
         */
        @Override
        public void useBuildPool(ForkJoinPool pool) {
            biomes.maps.pool.use(pool);
        }

        /** Cubature prepares Riven's regions by hydrology owner cell. */
        @Override
        public int preparationRegionBlocks() {
            return biomes.maps.terrain.hydro.cellBlocks;
        }

        /**
         * Builds a region's drainage, hydrology plan and sediment and rock decisions ahead of
         * demand; a region outside the world needs nothing.
         */
        @Override
        public boolean prepareRegion(int regionX, int regionZ) {
            long size = preparationRegionBlocks(), x = regionX * size, z = regionZ * size;
            if (!ClimateBiomeProvider.inWorld(x, z)
                    && !ClimateBiomeProvider.inWorld(x + size - 1, z + size - 1)) return true;
            return biomes.maps.terrain.prepareRegion(regionX, regionZ);
        }

        @SuppressWarnings("deprecation") // ICubeGenerator requires this deprecated entry point.
        @Override
        public CubePrimer generateCube(int x, int y, int z) {
            return generateCube(x, y, z, new CubePrimer());
        }

        @Override
        public CubePrimer generateCube(int cubeX, int cubeY, int cubeZ, CubePrimer primer) {
            long bottom = (long) cubeY * 16, top = bottom + 15;
            long west = (long) cubeX * 16, north = (long) cubeZ * 16;
            TerrainMap terrain = biomes.maps.terrain;
            if (!ClimateBiomeProvider.inWorld(west, north)
                    || !ClimateBiomeProvider.inWorld(west + 15, north + 15)
                    || bottom >= HEIGHTS.maximumYExclusive
                    || bottom > terrain.maximumSurfaceY)
                return fill(primer, Blocks.AIR.getDefaultState());
            if (top < HEIGHTS.minimumY) return realmCube(primer, cubeX, cubeY, cubeZ);
            int minimumSoilY =
                    terrain.minimumSurfaceY - biomes.maps.columns.assembler().materialDepth() + 1;
            boolean aquifer =
                    top < minimumSoilY && terrain.hydro.aquiferIntersects(cubeX, cubeY, cubeZ);
            if (top < minimumSoilY && !aquifer) {
                // Below the lowest soil only rock varies: read the column's runs (its geology and
                // bedrock) without the biome and surface-routine lookups the surface needs.
                NativeColumns.Column deep = biomes.maps.columns.column(cubeX, cubeZ);
                TerrainBlock[] rock = new TerrainBlock[16];
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        int index = (z << 4) | x;
                        deep.cube(index, (int) bottom, rock);
                        for (int y = 0; y < 16; y++)
                            primer.setBlockState(
                                    x,
                                    y,
                                    z,
                                    rock(
                                            deep,
                                            index,
                                            (int) west + x,
                                            (int) bottom + y,
                                            (int) north + z,
                                            rock[y],
                                            TerrainColumn.state(rock[y])));
                    }
                return depthBiomes(primer, deep, cubeX, cubeY, cubeZ);
            }
            // Every cube of a chunk column reuses one assembled column (AssembledColumnCheck proves
            // the stored runs equal the engine's).
            NativeColumns.Column column = biomes.maps.columns.column(cubeX, cubeZ);
            TerrainBlock[] line = new TerrainBlock[16];
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    int index = (z << 4) | x;
                    column.cube(index, (int) bottom, line);
                    for (int y = 0; y < 16; y++)
                        primer.setBlockState(
                                x,
                                y,
                                z,
                                rock(
                                        column,
                                        index,
                                        (int) west + x,
                                        (int) bottom + y,
                                        (int) north + z,
                                        line[y],
                                        TerrainColumn.state(line[y])));
                }
            // Boulders and trees are part of the cube: each cube writes their blocks inside itself,
            // boulders first, so trees (whose sites see boulders as ground) grow around them.
            TerrainColumn.placeBoulders(biomes.maps.boulders, primer, cubeX, cubeY, cubeZ);
            trees.place(primer, cubeX, cubeY, cubeZ);
            // Ground cover last, into the air boulders and trees leave on each column's surface.
            TerrainBlock[] at = new TerrainBlock[16];
            cover.place(
                    primer,
                    cubeX,
                    cubeY,
                    cubeZ,
                    column,
                    (index, x, y, z) -> {
                        column.cube(index, Math.floorDiv(y, 16) * 16, at);
                        TerrainBlock block = at[Math.floorMod(y, 16)];
                        return rock(column, index, x, y, z, block, TerrainColumn.state(block));
                    });
            return depthBiomes(primer, column, cubeX, cubeY, cubeZ);
        }

        /**
         * A column block's state: its ore where the rock holds one, else its unstable stone where
         * the floor is unstable, else {@code state}.
         */
        private static IBlockState rock(
                NativeColumns.Column column,
                int index,
                int x,
                int y,
                int z,
                TerrainBlock block,
                IBlockState state) {
            IBlockState ore = OreBlocks.at(column, index, x, y, z, block, state);
            return ore != state ? ore : UnstableBlocks.at(column, index, y, block, state);
        }

        /**
         * A cube wholly below the ground of all its columns reports a biome per 4x4x4 cell
         * (riven-realms.json crust): the cell centre column's depth biome, or that column's own
         * biome within the surface band. A cube that holds any ground keeps the column biomes, so
         * the surface, open entrances and every lookup at the precipitation height are unchanged.
         */
        private CubePrimer depthBiomes(
                CubePrimer primer, NativeColumns.Column column, int cubeX, int cubeY, int cubeZ) {
            int bottom = cubeY * 16;
            if (bottom + 15 >= column.minimumGround()) return primer;
            for (int bz = 0; bz < 4; bz++)
                for (int bx = 0; bx < 4; bx++) {
                    Biome own = null;
                    for (int by = 0; by < 4; by++) {
                        int code = column.depth(bz * 4 + bx, bottom + by * 4 + 2);
                        if (code == 0 && own == null)
                            own =
                                    biomes.biome(
                                            column,
                                            ((bz * 4 + 2) << 4) | (bx * 4 + 2),
                                            cubeX * 16 + bx * 4 + 2,
                                            cubeZ * 16 + bz * 4 + 2);
                        primer.setBiome(bx, by, bz, code == 0 ? own : depthBiomes[code - 1]);
                    }
                }
            return primer;
        }

        /**
         * A cube below the crust floor: realm rock, with the crust's floor rock mixed in just under
         * the floor and the deep caves cut out, and each 4x4x4 cell reporting its realm's biome. The
         * crust floor lies on a cube boundary, so a realm cube never holds crust blocks.
         */
        private CubePrimer realmCube(CubePrimer primer, int cubeX, int cubeY, int cubeZ) {
            int bottom = cubeY * 16;
            if (bottom + 15 < HEIGHTS.worldMinimumY)
                return fill(primer, Blocks.AIR.getDefaultState());
            // Only cubes within the first transition band need the crust's own floor rock.
            NativeColumns.Column crust =
                    bottom + 16 > HEIGHTS.minimumY - realms.band()
                            ? biomes.maps.columns.column(cubeX, cubeZ)
                            : null;
            TerrainBlock[] floor = new TerrainBlock[16];
            double[] tops = new double[RealmMap.realms().size()];
            for (int lz = 0; lz < 16; lz++)
                for (int lx = 0; lx < 16; lx++) {
                    int x = cubeX * 16 + lx, z = cubeZ * 16 + lz;
                    TerrainBlock crustBlock = TerrainBlock.STONE;
                    if (crust != null) {
                        crust.cube((lz << 4) | lx, HEIGHTS.minimumY, floor);
                        crustBlock = floor[0];
                    }
                    realms.tops(x, z, tops);
                    for (int ly = 0; ly < 16; ly++)
                        primer.setBlockState(
                                lx,
                                ly,
                                lz,
                                TerrainColumn.state(
                                        realms.block(x, bottom + ly, z, tops, crustBlock)));
                }
            carve(primer, cubeX, cubeY, cubeZ, tops);
            for (int bz = 0; bz < 4; bz++)
                for (int bx = 0; bx < 4; bx++) {
                    realms.tops(cubeX * 16 + bx * 4 + 2, cubeZ * 16 + bz * 4 + 2, tops);
                    for (int by = 0; by < 4; by++) {
                        int realm = RealmMap.realm(bottom + by * 4 + 2, tops);
                        primer.setBiome(bx, by, bz, realmBiomes[Math.max(0, realm)]);
                    }
                }
            return primer;
        }

        /**
         * Cuts the deep caves out of a realm cube and sets their beams and unstable stone; the one place
         * the generator asks for them. tops is scratch space.
         */
        private void carve(CubePrimer primer, int cubeX, int cubeY, int cubeZ, double[] tops) {
            DeepCaves carver = caves.pollFirst();
            if (carver == null) carver = new DeepCaves(cavePlans, realms);
            if (carver.carve(cubeX, cubeY, cubeZ)) {
                IBlockState air = TerrainColumn.state(TerrainBlock.AIR);
                IBlockState lava = TerrainColumn.state(TerrainBlock.LAVA);
                IBlockState selenite = TerrainColumn.state(TerrainBlock.SELENITE);
                for (int ly = 0; ly < 16; ly++)
                    for (int lz = 0; lz < 16; lz++)
                        for (int lx = 0; lx < 16; lx++)
                            if (carver.air(lx, ly, lz)) primer.setBlockState(lx, ly, lz, air);
                            else if (carver.lava(lx, ly, lz))
                                primer.setBlockState(lx, ly, lz, lava);
                            else if (carver.beam(lx, ly, lz))
                                primer.setBlockState(lx, ly, lz, selenite);
                            else if (carver.unstable(lx, ly, lz)) {
                                int x = cubeX * 16 + lx, y = cubeY * 16 + ly, z = cubeZ * 16 + lz;
                                realms.tops(x, z, tops);
                                // Never the crust's own block, which unstable stone leaves alone.
                                TerrainBlock rock = realms.block(x, y, z, tops, null);
                                primer.setBlockState(lx, ly, lz, UnstableBlocks.of(rock));
                            }
            }
            caves.addFirst(carver);
        }

        private static CubePrimer fill(CubePrimer primer, IBlockState state) {
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    for (int y = 0; y < 16; y++) primer.setBlockState(x, y, z, state);
            return primer;
        }

        @Override
        public void generateColumn(Chunk column) {
            byte[] ids = column.getBiomeArray();
            if (!ClimateBiomeProvider.inWorld((long) column.x * 16, (long) column.z * 16)) {
                Arrays.fill(ids, (byte) Biome.getIdForBiome(Biomes.PLAINS));
                return;
            }
            // The same resolved column as the cubes; its habitat equals surfaceHabitat's.
            NativeColumns.Column resolved = biomes.maps.columns.column(column.x, column.z);
            for (int i = 0; i < 256; i++)
                ids[i] =
                        (byte)
                                Biome.getIdForBiome(
                                        biomes.biome(
                                                resolved,
                                                i,
                                                column.x * 16 + (i & 15),
                                                column.z * 16 + (i >> 4)));
        }

        /**
         * Population (riven-population.json): a chunk column's first animals, each spawned by the
         * cube holding its feet. It writes no block and reads only the cube and the cubes above and
         * below it, so it does not depend on the order cubes populate in.
         */
        @Override
        public void populate(ICube cube) {
            animals.populate(world, cube);
        }

        /** Population writes into its own cube alone. */
        @Override
        public Box getFullPopulationRequirements(ICube cube) {
            return NO_REQUIREMENT;
        }

        /** An animal's ground may lie in the cube below and its head in the cube above. */
        @Override
        public Box getPopulationPregenerationRequirements(ICube cube) {
            return new Box(0, -1, 0, 0, 1, 0);
        }

        @Override
        public void recreateStructures(ICube cube) {}

        @Override
        public void recreateStructures(Chunk column) {}

        @Override
        public List<Biome.SpawnListEntry> getPossibleCreatures(
                EnumCreatureType type, BlockPos pos) {
            // Creatures follow the biome the position reports.
            return world.getBiome(pos).getSpawnableList(type);
        }

        @Override
        public BlockPos getClosestStructure(String name, BlockPos pos, boolean unexplored) {
            return null;
        }
    }
}
