package cc.orthrus.riven;

import cc.orthrus.riven.content.BlockUnstableStone;
import cc.orthrus.riven.worldgen.CavePlans;
import cc.orthrus.riven.worldgen.DeepCaves;
import cc.orthrus.riven.worldgen.LiveCubes;
import cc.orthrus.riven.worldgen.RealmMap;
import cc.orthrus.riven.worldgen.TerrainHeightReference;
import cc.orthrus.riven.worldgen.WorldScale;

import io.github.opencubicchunks.cubicchunks.api.worldgen.CubePrimer;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeClassification;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeGenerator;

import net.minecraft.block.BlockFalling;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.LongAdder;

/**
 * The live generator's deep cubes hold the cells DeepCaveBench measures: air where it has air, lava
 * where it has lava, selenite exactly where it has crystal beams, unstable stone exactly where
 * DeepCaves marks it and rock that cannot fall elsewhere; and every cube reports DETAILED. Usage: DeepCaveCubesCheck <new or empty fixture folder> [seed ...].
 */
public final class DeepCaveCubesCheck {
    /** Side of each window in blocks. */
    private static final int SIZE = 160;

    private DeepCaveCubesCheck() {}

    public static void main(String[] args) throws Exception {
        CubePrimerBootstrapCheck.bootstrap();
        Path parent = Path.of(args[0]).toAbsolutePath();
        List<Long> seeds = new ArrayList<>();
        for (int i = 1; i < args.length; i++) seeds.add(Long.parseLong(args[i]));
        if (seeds.isEmpty()) seeds = List.of(8675309L, 2485331L, 101L);
        List<String> faults = new ArrayList<>();
        int beamsAlone = 0;
        for (long seed : seeds) {
            Path fixture = Files.createDirectories(parent.resolve("seed-" + seed));
            CubePrimerBootstrapCheck.snapshot(fixture);
            try (ForkJoinPool workers = new ForkJoinPool(4)) {
                ClimateBiomeProvider biomes =
                        new ClimateBiomeProvider(seed, new WorldScale(1), workers, null);
                World world = CubePrimerFixture.create(fixture, seed, biomes);
                ICubeGenerator generator = new RivenWorldType().createCubeGenerator(world);
                RealmMap realms = new RealmMap(seed, TerrainHeightReference.DEFAULT);
                CavePlans plans = new CavePlans(seed);
                ThreadLocal<DeepCaves> caves =
                        ThreadLocal.withInitial(() -> new DeepCaves(plans, realms));
                LongAdder unstable = new LongAdder();
                faults.addAll(
                        LiveCubes.compare(
                                seed,
                                SIZE,
                                (x, y, z) -> cube(generator, caves.get(), unstable, x, y, z)));
                beamsAlone +=
                        LiveCubes.beams(
                                seed,
                                (x, y, z) -> cube(generator, caves.get(), unstable, x, y, z),
                                faults);
                System.out.println("seed " + seed + ": " + unstable + " unstable stones");
                if (unstable.sum() == 0) faults.add("seed " + seed + ": no unstable stone");
            }
        }
        // A cube that holds beams and nothing else another pass would carve is rare.
        if (beamsAlone == 0) faults.add("no cube with beams and no open cell was found");
        for (String fault : faults) System.out.println("FAILED " + fault);
        if (!faults.isEmpty()) System.exit(1);
        System.out.println("Live deep cubes equal the bench's cells");
        System.exit(0);
    }

    private static byte[] cube(
            ICubeGenerator generator, DeepCaves caves, LongAdder unstable, int x, int y, int z) {
        if (((ICubeClassification) generator).cubeClass(x, y, z)
                != ICubeClassification.CubeClass.DETAILED)
            throw new AssertionError("A deep cube is not DETAILED: " + x + ", " + y + ", " + z);
        CubePrimer primer = generator.generateCube(x, y, z, new CubePrimer());
        boolean any = caves.carve(x, y, z);
        byte[] cells = new byte[4096];
        for (int i = 0; i < cells.length; i++) {
            IBlockState state = primer.getBlockState(i & 15, i >> 8, i >> 4 & 15);
            if (state.getBlock() == Blocks.AIR) cells[i] = LiveCubes.AIR;
            else if (state == Blocks.LAVA.getDefaultState()) cells[i] = LiveCubes.LAVA;
            else if (state.getBlock().getRegistryName().toString().equals("riven:selenite"))
                cells[i] = LiveCubes.BEAM;
            else if (any && caves.unstable(i & 15, i >> 8, i >> 4 & 15)) {
                if (!(state.getBlock() instanceof BlockUnstableStone))
                    throw new AssertionError("A deep cube holds " + state + " for unstable stone");
                cells[i] = LiveCubes.SOLID;
                unstable.increment();
            } else if (state.getMaterial().isLiquid() || state.getBlock() instanceof BlockFalling)
                throw new AssertionError("A deep cube holds " + state);
            else cells[i] = LiveCubes.SOLID;
        }
        return cells;
    }
}
