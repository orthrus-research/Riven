package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.List;

/** Direct terrain composition. All samples are independent of loading order and neighboring worlds. */
public final class TerrainMap {
    public static final int VERSION = 151;
    private final TerrainHeightReference heights;
    private final BaseTerrainMap baseTerrain;
    private final ErosionFilter erosion;
    private final ClimateMap climate;
    private final ProvinceMap provinces;
    private final RegionalTerrainPasses passes;
    private final MountainTerrain mountains;
    private final DrylandTerrain drylands;
    private final ColdTerrain cold;
    private final VolcanicTerrain volcanic;
    final GeneralSurfaceCuts cuts;
    public final CoastSediment sediment;
    public final CoastForms rocky;
    private final RegionalLandmarks landmarks;
    private final SurfaceCarvers carvers;
    private final GeologyMap geology;
    private final FloodMap floods;
    public final CaveMap caves;
    public final OreMap ores;
    public final Terrain types;
    public final Shore shores;
    public final OceanBed oceanBed;
    public final Hydro hydro;
    private final BuildPool pool;
    public final Head groundwater;
    private final ContinentalMap continents;
    private final IntentSampler intentSampler;
    private final MajorFeatureParent majorFeatureParent;

    public final int minimumSurfaceY, maximumSurfaceY;
    private final double cutWaterSkirt = Terrain.cutWaterSkirt();

    /** Built only by {@link GenerationMaps}, which owns every earlier service once per seed. */
    TerrainMap(
            long seed,
            PlateMap plates,
            TerrainHeightReference heights,
            ClimateMap climate,
            ProvinceMap provinces,
            ContinentalMap continents,
            SubstrateMap substrate,
            BaseTerrainMap baseTerrain,
            WorldScale world,
            BuildPool pool) {
        if (climate == null || provinces == null || continents == null || baseTerrain == null)
            throw new NullPointerException();
        this.provinces = provinces;
        this.baseTerrain = baseTerrain;
        this.pool = pool;
        this.heights = heights;
        this.continents = continents;
        this.climate = climate;
        types = new Terrain(seed, heights);
        shores =
                new Shore(
                        seed,
                        heights,
                        world,
                        (x, z, o) -> {
                            o.base.planning(true);
                            try {
                                intentBeforeShore(x, z, o);
                            } finally {
                                o.base.planning(false);
                            }
                        });
        passes = new RegionalTerrainPasses(seed, heights);
        drylands = new DrylandTerrain(seed, heights, substrate);
        landmarks = new RegionalLandmarks(seed, heights, types.sites);
        carvers = new SurfaceCarvers(seed, heights, types.sites, plates, world);
        oceanBed = new OceanBed(seed, heights, continents);
        minimumSurfaceY =
                Math.min(
                        heights.lowestSurface,
                        Math.min(
                                oceanBed.minimumSurfaceY,
                                Math.min(continents.minimumSurfaceY, baseTerrain.minimumSurfaceY)));
        // Province bands and ridged ranges reach the allocation's top.
        maximumSurfaceY = heights.highestSurface;
        erosion = new ErosionFilter(seed, heights);
        groundwater = new Head(seed, heights);
        // Planners read the ground without contour jitter (v147): their plans and reservations
        // stand where the unjittered ground puts them, and columns shape around them.
        intentSampler =
                (x, z, o) -> {
                    o.base.planning(true);
                    try {
                        intent(x, z, o);
                    } finally {
                        o.base.planning(false);
                    }
                };
        hydro =
                new Hydro(
                        seed,
                        heights,
                        intentSampler,
                        groundwater,
                        continents,
                        oceanBed,
                        world,
                        pool);
        majorFeatureParent = this::sampleBeforeMajorFeatures;
        mountains =
                new MountainTerrain(
                        seed, heights, provinces.spines(), intentSampler, hydro, hydro.cellBlocks);
        cold =
                new ColdTerrain(
                        seed,
                        heights,
                        types.sites,
                        majorFeatureParent,
                        hydro,
                        hydro.cellBlocks,
                        world);
        volcanic =
                new VolcanicTerrain(
                        seed,
                        heights,
                        types.sites,
                        majorFeatureParent,
                        hydro,
                        hydro.cellBlocks,
                        plates.cellBlocks(),
                        world);
        cuts =
                new GeneralSurfaceCuts(
                        seed,
                        heights,
                        types.sites,
                        intentSampler,
                        majorFeatureParent,
                        hydro,
                        hydro.cellBlocks,
                        world);
        geology = new GeologyMap(seed, plates, provinces, volcanic);
        hydro.lipRock(geology::column);
        floods = new FloodMap(seed, world, this::sampleGeology);
        caves = new CaveMap(seed, heights, world, this::sample, this::sampleWater);
        ores = new OreMap(seed, heights);
        rocky = new CoastForms(seed, heights, shores, this::sampleBeforeRocky);
        sediment = new CoastSediment(seed, heights, shores, rocky, this::sampleBeforeSediment);
    }

    /**
     * Preparation of one hydrology owner cell ahead of demand (Cubature's regional preparation;
     * docs/DECISIONS.md, "Preparation within bounds"): drainage and the cell's plan first, then
     * the sediment decisions and the coast forms within it, which read them. False when a memo
     * declines for lack of room. Timing only.
     */
    public boolean prepareRegion(int cellX, int cellZ) {
        if (!hydro.prepareRegion(cellX, cellZ)) return false;
        double minX = (double) cellX * hydro.cellBlocks, minZ = (double) cellZ * hydro.cellBlocks;
        double maxX = minX + hydro.cellBlocks, maxZ = minZ + hydro.cellBlocks;
        return sediment.prepareRegion(minX, minZ, maxX, maxZ, pool)
                && rocky.prepareRegion(minX, minZ, maxX, maxZ, pool);
    }

    /** The geology map columns fill their rock from (diagnostics). */
    GeologyMap geology() {
        return geology;
    }

    /** Scratch belongs to one call sequence, never to the map or a shared cache. */
    public static class BaseSample {
        final BaseTerrainMap.Sample base = new BaseTerrainMap.Sample();

        /** The column this sample describes (set by full samples, for block variety noise). */
        public double x, z;

        public BaseTerrainMap.Sample baseTerrain() {
            return base;
        }

        public double baseHeight,
                baseDx,
                baseDz,
                broadDx,
                broadDz,
                minimumY,
                maximumY,
                uplift,
                blend,
                intentDx,
                intentDz;
        public final Terrain.Sample land = new Terrain.Sample();
        public final ContinentalMap.Sample ocean = new ContinentalMap.Sample();
        public final Shore.Sample shore = new Shore.Sample();
        public final ClimateMap.Sample climate = new ClimateMap.Sample();

        /** The column's province; climate above is already its effective climate. */
        public final ProvinceMap.Sample province = new ProvinceMap.Sample();

        public final Hydro.Sample water = new Hydro.Sample();

        /** Logical biome locked at the end of intent; later stages read it, never recompute. */
        public final Biomes.Lock biome = new Biomes.Lock();

        public String firstLandform, secondLandform;

        /** Final authorized emergence; earlier intent/hydrology never infer land from this fact. */
        public boolean emergentSediment;

        public boolean emergentRock;

        /**
         * Marine, wet, or inside a water body's bank weight: raising and cutting forms keep off
         * the column, and no cave entrance opens in it.
         */
        public boolean waterReserved() {
            return ocean.marine || water.wet || water.weight > 0;
        }
    }

    public static final class Sample extends BaseSample {
        /** Where a stage runs relative to {@link TerrainMap#sampleBeforeMajorFeatures}. */
        private enum Phase {
            /** Before the boundary, land columns only. */
            LAND,
            /** Before the boundary, marine columns only. */
            MARINE,
            /** After the boundary, for every column. */
            LATER
        }

        // Declared before the results that register into them.
        private final List<StageResult> landStages = new ArrayList<>(),
                marineStages = new ArrayList<>(),
                laterStages = new ArrayList<>();

        public final ErosionFilter.Result erosion = stage(Phase.LAND, new ErosionFilter.Result());
        public final RegionalTerrainPasses.Result passes =
                stage(Phase.LAND, new RegionalTerrainPasses.Result());
        public final RegionalLandmarks.Result landmarks =
                stage(Phase.LATER, new RegionalLandmarks.Result());
        public double height, originalHeight, groundwaterHead, rockyParentHeight;

        public int blockY() {
            return (int) Math.floor(height);
        }

        public int waterY() {
            return water.waterY;
        }

        /** Whether water stands above the column's surface block. */
        public boolean waterOverSurface() {
            return waterY() > blockY();
        }

        public final SurfaceCarvers.Result carvers =
                stage(Phase.LATER, new SurfaceCarvers.Result());
        public final OceanBed.Result oceanFloor = stage(Phase.MARINE, new OceanBed.Result());
        public final MountainTerrain.Result mountains =
                stage(Phase.LATER, new MountainTerrain.Result());
        public final DrylandTerrain.Result drylands =
                stage(Phase.LATER, new DrylandTerrain.Result());
        public final ColdTerrain.Result cold = stage(Phase.LATER, new ColdTerrain.Result());
        public final VolcanicTerrain.Result volcanic =
                stage(Phase.LATER, new VolcanicTerrain.Result());
        public final GeneralSurfaceCuts.Result cuts =
                stage(Phase.LATER, new GeneralSurfaceCuts.Result());
        public final CoastSediment.Result sediment = stage(Phase.LATER, new CoastSediment.Result());
        public final CoastForms.Result rocky = stage(Phase.LATER, new CoastForms.Result());
        public final GeologyMap.Column geology = new GeologyMap.Column();

        /** The column's flood cell: its water level, band floor and the seals holding it. */
        final FloodMap.Column flood = new FloodMap.Column();

        /** Entrances from every sample; native chunk columns add the 3D caves. */
        public final CaveMap.Voids caves = new CaveMap.Voids();

        private <T extends StageResult> T stage(Phase phase, T result) {
            (phase == Phase.LAND ? landStages : phase == Phase.MARINE ? marineStages : laterStages)
                    .add(result);
            return result;
        }

        /**
         * Clears every result this column's prefix did not compute: the later stages, and the
         * other kind of column's own prefix stages. A reused sample then exposes nothing from an
         * earlier coordinate.
         */
        void clearSkippedStages(double surface) {
            clear(ocean.marine ? landStages : marineStages, surface);
            clear(laterStages, surface);
        }

        private static void clear(List<StageResult> stages, double surface) {
            for (int i = 0; i < stages.size(); i++) stages.get(i).clear(surface);
        }

        /** How many phases list this result; SampleHistoryCheck requires exactly one. */
        int registrations(StageResult result) {
            return count(landStages, result)
                    + count(marineStages, result)
                    + count(laterStages, result);
        }

        private static int count(List<StageResult> stages, StageResult result) {
            int count = 0;
            for (StageResult registered : stages) if (registered == result) count++;
            return count;
        }
    }

    public void sample(double x, double z, Sample out) {
        sample(x, z, ErosionFilter.OCTAVES, out);
    }

    public void sample(double x, double z, int octaves, Sample out) {
        out.x = x;
        out.z = z;
        // Native coast certificates use the canonical parent, even when an alternate preview asks
        // for fewer octaves.
        int parentOctaves =
                octaves != ErosionFilter.OCTAVES
                                && (sediment.hasGeometry(x, z) || rocky.hasGeometry(x, z))
                        ? ErosionFilter.OCTAVES
                        : octaves;
        sampleBeforeSediment(x, z, parentOctaves, out);
        sediment.apply(x, z, out);
        seal(out);
        // The rock beneath reads only smooth earlier facts, never the shaped surface.
        geology.column(x, z, out, out.geology);
        floods.column(x, z, out.flood);
        caves.entrances(x, z, out);
    }

    /**
     * A column's sample up to the water over its finished surface (as {@link #sample} at full
     * octaves, before the rock beneath): what a cave entrance asks of its neighbours.
     */
    private void sampleWater(double x, double z, Sample out) {
        out.x = x;
        out.z = z;
        sampleBeforeSediment(x, z, ErosionFilter.OCTAVES, out);
        sediment.apply(x, z, out);
        seal(out);
    }

    /** A flood cell centre's sample: up to its geology column, without flood cells or caves. */
    private void sampleGeology(double x, double z, Sample out) {
        out.x = x;
        out.z = z;
        sampleBeforeSediment(x, z, ErosionFilter.OCTAVES, out);
        sediment.apply(x, z, out);
        seal(out);
        geology.column(x, z, out, out.geology);
    }

    /** Frozen complete parent. No sediment plan or final biome query is reachable from this stage. */
    public void sampleBeforeSediment(double x, double z, Sample out) {
        sampleBeforeSediment(x, z, ErosionFilter.OCTAVES, out);
    }

    private void sampleBeforeSediment(double x, double z, int octaves, Sample out) {
        sampleBeforeRocky(x, z, octaves, out);
        rocky.apply(x, z, out);
        seal(out);
    }

    /** Frozen complete shore parent. Rocky planning cannot query its own layer or later sediment. */
    public void sampleBeforeRocky(double x, double z, Sample out) {
        sampleBeforeRocky(x, z, ErosionFilter.OCTAVES, out);
    }

    private void sampleBeforeRocky(double x, double z, int octaves, Sample out) {
        sampleBeforeMajorFeatures(x, z, octaves, out);
        if (out.ocean.marine) return;
        // Major features keep the coast by composition: inside a coast's band each raise is softly
        // capped by the band's envelope instead of excluding coastal columns.
        double parent = out.height;
        volcanic.apply(x, z, out, parent, out.volcanic);
        out.volcanic.height = shores.majorEnvelope(parent, out.volcanic.height, out.shore);
        out.volcanic.delta = out.volcanic.height - parent;
        parent = out.volcanic.height;
        cold.apply(x, z, out, parent, out.cold);
        out.cold.height = shores.majorEnvelope(parent, out.cold.height, out.shore);
        out.cold.delta = out.cold.height - parent;
        parent = out.cold.height;
        mountains.apply(x, z, out, parent, out.mountains);
        out.mountains.height = shores.majorEnvelope(parent, out.mountains.height, out.shore);
        out.mountains.delta = out.mountains.height - parent;
        landmarks.apply(
                x,
                z,
                intentSampler,
                out,
                out.mountains.height,
                out.minimumY,
                out.maximumY,
                out.landmarks);
        out.height = out.landmarks.height;
        carvers.apply(x, z, intentSampler, out, out.carvers);
        cuts.apply(x, z, out, out.carvers.height, out.cuts);
        // Carvers and cuts know nothing of water: ease their lowering to nothing toward it, or a
        // river's bank (held up so it cannot spill) stands as a fin beside a cut.
        double cut = out.cuts.height;
        if (cut < out.landmarks.height)
            cut =
                    out.landmarks.height
                            + (cut - out.landmarks.height)
                                    * Rules.smooth(
                                            hydro.surfaceClearance(x, z, cutWaterSkirt)
                                                    / cutWaterSkirt);
        drylands.apply(x, z, out, hydro, cut, out.drylands);
        out.rockyParentHeight = out.drylands.height;
        out.height = out.shore.shape(out.drylands.height);
        out.height = hydro.constrain(out.height, out.water);
        seal(out);
    }

    /** Acyclic parent stage for admission. No major features, carvers or dryland fields. */
    public void sampleBeforeMajorFeatures(double x, double z, Sample out) {
        sampleBeforeMajorFeatures(x, z, ErosionFilter.OCTAVES, out);
    }

    private void sampleBeforeMajorFeatures(double x, double z, int octaves, Sample out) {
        habitat(x, z, out);
        out.groundwaterHead = groundwater.at(x, z, out);
        if (out.ocean.marine) {
            oceanBed.apply(x, z, out.ocean, out.water.wet, out.oceanFloor);
            out.originalHeight = out.oceanFloor.height;
            // At sea only a river's wet channel applies: a bank keeps land above the river's
            // water, and raising the sea floor to it left sand levees running out to sea.
            out.height =
                    out.water.wet
                            ? hydro.constrain(out.originalHeight, out.water)
                            : out.originalHeight;
            out.rockyParentHeight = out.height;
            out.clearSkippedStages(out.height);
            seal(out);
            return;
        }
        // Filter in nominal coordinates as the horizontal footprint shrinks.
        double scale = TerrainScale.HORIZONTAL;
        erosion.apply(
                x / scale,
                z / scale,
                // Gullies steer by the unjittered ground (v147), so they keep their courses.
                out.base.steerDx() * scale,
                out.base.steerDz() * scale,
                out.base.noise(),
                Math.min(out.baseHeight - out.minimumY, out.maximumY - out.baseHeight),
                erosionSlopeLimit(out.base.spine()) * scale,
                octaves,
                out.erosion);
        out.originalHeight = out.baseHeight + out.erosion.displacement;
        double fine =
                out.base.fineContribution()
                        + out.erosion.displacement
                        - out.erosion.coarseDisplacement;
        passes.apply(
                x,
                z,
                out.climate,
                out.land,
                out.originalHeight,
                fine,
                // The unjittered slope (v147): it turns as slowly as the ground, so bench risers
                // sized from it do not narrow and widen with the contour jitter.
                Rules.hypot(out.base.steerDx(), out.base.steerDz()),
                // Micro-relief (v148) stays off a bank: the bank's blend keeps only its weight's
                // complement of the ground, and the water's edge stays as it was.
                (1 - out.water.weight)
                        * (out.water.channel
                                ? Rules.smooth(out.water.channelBeyond / MICRO_VALLEY)
                                : 1),
                out.minimumY,
                out.maximumY,
                out.passes);
        // A plateau's cap stays calm: the passes fade on it, as the mountains do (v129).
        double keep = 1 - out.land.plateau;
        if (keep < 1) {
            out.passes.height =
                    out.originalHeight + (out.passes.height - out.originalHeight) * keep;
            out.passes.appliedDisplacement *= keep;
        }
        out.height = out.passes.height;
        out.rockyParentHeight = out.height;
        out.clearSkippedStages(out.height);
    }

    /**
     * The steepest, in blocks per block, that ground and its erosion gullies may stand together
     * before the gullies are shallowed (traversal, terrain-v146): steps of two blocks begin near
     * 1.5. Ranges keep their full gullies, fading in with the spine weight.
     */
    static final double EROSION_SLOPE_LIMIT = 1.0;

    /**
     * How far from a drainage channel's bank micro-relief (v148) eases in, in blocks: a valley's
     * side is a ramp near a block per block, which any added relief would step.
     */
    static final double MICRO_VALLEY = 48;

    private static double erosionSlopeLimit(double spine) {
        double keep = Rules.smooth((spine - 0.25) / 0.5);
        return keep >= 1 ? Double.POSITIVE_INFINITY : EROSION_SLOPE_LIMIT / (1 - keep);
    }

    private void seal(Sample out) {
        if (out.water.aquiferMin <= out.water.aquiferMax) {
            out.water.aquiferMax =
                    Math.min(out.water.aquiferMax, out.blockY() - out.water.aquiferRoof);
            if (out.water.aquiferMax < out.water.aquiferMin) {
                out.water.aquiferMin = Integer.MAX_VALUE;
                out.water.aquiferMax = Integer.MIN_VALUE;
                out.water.aquiferLevel = Integer.MIN_VALUE;
                out.water.aquiferId = 0;
            }
        }
    }

    /** Water habitat reads a finite plan after intent; planners themselves use intent only. */
    public void habitat(double x, double z, BaseSample out) {
        intent(x, z, out);
        hydro.sample(x, z, out.water);
        if (out.ocean.marine && out.ocean.supplied && !out.water.wet)
            out.water.waterY = heights.waterTopY;
    }

    /** Final biome callers include authorized coastal emergence; planners continue to use habitat/intent. */
    public void surfaceHabitat(double x, double z, Sample out) {
        habitat(x, z, out);
        if (sediment.hasGeometry(x, z) || rocky.hasGeometry(x, z)) sample(x, z, out);
    }

    /** Classification entry point for selectors and biome queries. Never executes shaping. */
    public void intent(double x, double z, BaseSample out) {
        intentBeforeShore(x, z, out);
        shores.classify(x, z, out, out.shore);
        Biomes.lock(out);
    }

    /**
     * Intent up to the land's classification, before the shore: what a coast segment's site reads
     * to choose its type, so the coast never asks itself.
     */
    void intentBeforeShore(double x, double z, BaseSample out) {
        out.emergentSediment = out.emergentRock = false;
        out.water.clear();
        continents.sample(x, z, out.ocean);
        climate.sample(x, z, out.climate);
        // Provinces offset climate once, here: every later reader sees effective climate.
        provinces.sample(x, z, out.ocean.marine, out.province);
        out.province.apply(out.climate);
        if (out.ocean.marine) {
            if (out.ocean.supplied) out.water.waterY = heights.waterTopY;
            out.baseHeight = out.ocean.bedHeight;
            out.minimumY = minimumSurfaceY;
            out.maximumY = heights.waterTopY;
            out.baseDx =
                    out.baseDz =
                            out.broadDx =
                                    out.broadDz =
                                            out.intentDx =
                                                    out.intentDz = out.uplift = out.blend = 0;
            baseTerrain.clear(out.base);
            out.firstLandform = out.ocean.deepOcean ? "deep_ocean" : "continental_shelf";
            out.secondLandform = out.firstLandform;
        } else {
            sampleInland(x, z, out);
            // High ground is colder: the lapse rate reads the smooth height before landforms.
            ClimateMap.lapse(out.climate, out.base.coarseHeight() - heights.seaLevel);
        }
        types.classify(x, z, out, out.land);
    }

    /** Copies observations from the earlier inland provider; this stage owns marine composition. */
    private void sampleInland(double x, double z, BaseSample out) {
        baseTerrain.sample(x, z, out.base);
        BaseTerrainMap.Sample value = out.base;
        out.baseHeight = value.height();
        out.baseDx = value.dx();
        out.baseDz = value.dz();
        out.broadDx = value.broadDx();
        out.broadDz = value.broadDz();
        out.minimumY = value.minimumY();
        out.maximumY = value.maximumY();
        out.firstLandform = value.firstLandform();
        out.secondLandform = value.secondLandform();
        out.blend = value.blend();
        out.uplift = value.uplift();
        out.intentDx = value.intentDx();
        out.intentDz = value.intentDz();
    }

    /**
     * A column's finished surface without the rock beneath it: {@link #sample} up to the water over
     * its final ground, after every land, shore, hydrology and coast stage and the coast's
     * deposits, so {@code out.height}, {@code out.blockY()} and {@code out.waterY()} are exactly
     * the full sample's. What a column's neighbours ask of it (GroundForm).
     */
    public void sampleSurface(double x, double z, Sample out) {
        sampleWater(x, z, out);
    }

    public int surfaceY(int x, int z) {
        Sample out = new Sample();
        sample(x, z, out);
        return out.blockY();
    }
}
