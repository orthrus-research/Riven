package cc.orthrus.riven;

import cc.orthrus.riven.content.BlockUnstableStone;
import cc.orthrus.riven.content.RivenContent;
import cc.orthrus.riven.worldgen.GeologyMap;
import cc.orthrus.riven.worldgen.NativeColumns;
import cc.orthrus.riven.worldgen.TerrainBlock;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;

/**
 * Minecraft states for unstable stone: each host rock's own (riven-content.json unstable), for the
 * crust's unstable floors ({@link NativeColumns.Column#unstable}) and for the deep caves. In the
 * crust it replaces only its host rock (a bed colour or weathered face counts as its unit's rock);
 * any other block in an unstable floor stays.
 */
final class UnstableBlocks {
    private static volatile IBlockState[] table;

    private UnstableBlocks() {}

    /** The state at a column block: its unstable stone where the floor is unstable, else rock. */
    static IBlockState at(
            NativeColumns.Column column, int index, int y, TerrainBlock block, IBlockState rock) {
        if (!column.unstable(index, y)) return rock;
        IBlockState unstable = table()[GeologyMap.host(block).index()];
        return unstable != null ? unstable : rock;
    }

    /** The unstable version of a rock that has one: the deep caves ask for no other. */
    static IBlockState of(TerrainBlock rock) {
        IBlockState unstable = table()[rock.index()];
        if (unstable == null) throw new IllegalStateException("No unstable version of " + rock);
        return unstable;
    }

    private static IBlockState[] table() {
        IBlockState[] t = table;
        return t != null ? t : build();
    }

    private static synchronized IBlockState[] build() {
        if (table != null) return table;
        IBlockState[] result = new IBlockState[TerrainBlock.values().length];
        for (Block b : RivenContent.blocks())
            if (b instanceof BlockUnstableStone)
                result[((BlockUnstableStone) b).terrain.index()] = b.getDefaultState();
        table = result;
        return result;
    }
}
