package cc.orthrus.riven.content;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.SoundEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.List;

/** Connects {@link Ceilings} to the server: its players, their mining and the world's blocks. */
@Mod.EventBusSubscriber(modid = "riven")
public final class CeilingHandler {
    private static final Ceilings<World> CEILINGS = new Ceilings<>(numbers(), new WorldSite());

    private CeilingHandler() {}

    private static Ceilings.Numbers numbers() {
        com.google.gson.JsonObject unstable = RivenContent.RULES.json.getAsJsonObject("unstable");
        return new Ceilings.Numbers(
                unstable.getAsJsonObject("behaviour"), unstable.getAsJsonObject("ceiling"));
    }

    /** Forgets the stopped server's warnings and waiting stones. */
    public static void clear() {
        CEILINGS.clear();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (event.phase != TickEvent.Phase.END || server == null) return;
        List<Ceilings.Player<World>> players = new ArrayList<>();
        for (EntityPlayerMP p : server.getPlayerList().getPlayers())
            if (triggers(p)) players.add(view(p));
        CEILINGS.tick(players);
    }

    // Lowest: a break another mod cancels mines nothing.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void mined(BlockEvent.BreakEvent event) {
        EntityPlayer p = event.getPlayer();
        if (event.getWorld().isRemote || p instanceof FakePlayer || !triggers(p)) return;
        BlockPos pos = event.getPos();
        CEILINGS.mined(view(p), new Ceilings.Pos(pos.getX(), pos.getY(), pos.getZ()));
    }

    private static boolean triggers(EntityPlayer p) {
        return !p.isCreative() && !p.isSpectator() && p.isEntityAlive();
    }

    private static Ceilings.Player<World> view(EntityPlayer p) {
        return new Ceilings.Player<>(
                p.getUniqueID(),
                p.world,
                p.posY,
                MathHelper.floor(p.posX),
                MathHelper.floor(p.posY + p.getEyeHeight()),
                MathHelper.floor(p.posZ),
                p.isSneaking());
    }

    static final class WorldSite implements Ceilings.Site<World> {
        private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

        @Override
        public boolean loaded(World world, Ceilings.Pos p) {
            return world.isBlockLoaded(at.setPos(p.x(), p.y(), p.z()));
        }

        @Override
        public boolean unstable(World world, Ceilings.Pos p) {
            Block block = world.getBlockState(at.setPos(p.x(), p.y(), p.z())).getBlock();
            return block instanceof BlockUnstableStone && ((BlockUnstableStone) block).ceiling;
        }

        @Override
        public boolean open(World world, Ceilings.Pos p) {
            return open(world.getBlockState(at.setPos(p.x(), p.y(), p.z())));
        }

        /**
         * Whether the walk up to a ceiling passes through {@code state}: all that does not block
         * movement, so that a torch, vine or plant under a stone does not count as holding it.
         */
        static boolean open(IBlockState state) {
            return !state.getMaterial().blocksMovement();
        }

        @Override
        public boolean pending(World world, Ceilings.Pos p) {
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            return world.isUpdateScheduled(pos, world.getBlockState(pos).getBlock());
        }

        @Override
        public void warn(World world, Ceilings.Pos stone, List<Ceilings.Pos> piece) {
            world.playSound(
                    null,
                    new BlockPos(stone.x(), stone.y(), stone.z()),
                    SoundEvents.BLOCK_WOOD_BREAK,
                    SoundCategory.BLOCKS,
                    1.0F,
                    0.5F);
            if (!(world instanceof WorldServer)) return;
            for (Ceilings.Pos p : piece) {
                BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
                BlockPos below = pos.down();
                // Dust only under the faces that are open.
                if (!world.isBlockLoaded(below) || !world.isAirBlock(below)) continue;
                IBlockState state = world.getBlockState(pos);
                ((WorldServer) world)
                        .spawnParticle(
                                EnumParticleTypes.FALLING_DUST,
                                p.x() + 0.5,
                                p.y() - 0.05,
                                p.z() + 0.5,
                                4,
                                0.3,
                                0.0,
                                0.3,
                                0.0,
                                Block.getStateId(state));
            }
        }

        @Override
        public void collapse(World world, Ceilings.Pos stone) {
            world.playSound(
                    null,
                    new BlockPos(stone.x(), stone.y(), stone.z()),
                    SoundEvents.BLOCK_GRAVEL_BREAK,
                    SoundCategory.BLOCKS,
                    1.0F,
                    0.5F);
        }

        @Override
        public void fall(World world, Ceilings.Pos p) {
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            IBlockState state = world.getBlockState(pos);
            state.getBlock().updateTick(world, pos, state, world.rand);
        }
    }
}
