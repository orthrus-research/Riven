package cc.orthrus.riven.worldgen;

/**
 * What the deep caves of one world remember: the plans of every type and the columns drawn from
 * them, and the cubes last carved, shared by all the threads that carve. A world makes its own, so
 * no other world, seed or later loading of the same world ever sees them. Every number of plans is
 * fixed; full, they hold about 47 MB.
 */
public final class CavePlans {
    /** Makes one store of plans. */
    interface Stores {
        <T> SharedPlans<T> of(int capacity);
    }

    final long seed;

    /** The plans of a cell of a layer: a player's surroundings need a few hundred of each. */
    final SharedPlans<CollapseChambers.Plan[]> chambers;

    final SharedPlans<FractureNetwork.Plan[]> fractures;
    final SharedPlans<MeltChannels.Plan> channels, channelNodes;
    final SharedPlans<PackedCells.Plan> packed;
    final SharedPlans<CrushedSeams.Zone> seams;
    final SharedPlans<GreatShafts.Plan> shafts;
    final SharedPlans<BrecciaPipes.Pipe> pipes;
    final SharedPlans<RoomCracks.Crack> cracks;

    /** What a plan does to the 256 columns of a box, the same for every box of the stack. */
    final SharedPlans<CollapseChambers.Chambers.Columns> chamberColumns, footColumns;

    final SharedPlans<GreatShafts.Columns> shaftColumns;

    /** The cells of whole cubes, by cube Y, X and Z: a cube's own stone asks for those round it. */
    final SharedPlans<byte[]> cubes;

    public CavePlans(long seed) {
        this(
                seed,
                new Stores() {
                    @Override
                    public <T> SharedPlans<T> of(int capacity) {
                        return new SharedPlans<>(capacity);
                    }
                });
    }

    CavePlans(long seed, Stores stores) {
        this.seed = seed;
        chambers = stores.of(1024);
        fractures = stores.of(1024);
        channels = stores.of(512);
        channelNodes = stores.of(512);
        packed = stores.of(1024);
        seams = stores.of(1024);
        shafts = stores.of(256);
        pipes = stores.of(256);
        cracks = stores.of(128);
        chamberColumns = stores.of(2048);
        footColumns = stores.of(256);
        shaftColumns = stores.of(256);
        cubes = stores.of(4096);
    }
}
