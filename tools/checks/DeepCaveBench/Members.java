package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The generator's own deep caves as candidates: each type alone, or any of them merged as {@link
 * DeepCaves} merges them. With every member it carves exactly what the generator does.
 *
 * <p>Members can be left out, to measure what each one adds; the others still leave room for them.
 * At a shaft it asks the bench for the windows the great shafts ask for, whether or not the shafts
 * are still among the members, so both runs look at the same blocks.
 */
record Members(String name, List<DeepCaves.Member> parts, boolean atShaft)
        implements CaveCandidate {
    private static final Map<Class<?>, String> NAMES =
            Map.of(
                    CollapseChambers.class, "collapse-chambers",
                    FractureNetwork.class, "fracture-network",
                    MeltChannels.class, "melt-channels",
                    PackedCells.class, "packed-cells",
                    CrushedSeams.class, "crushed-seams",
                    GreatShafts.class, "great-shafts",
                    BrecciaPipes.class, "breccia-pipes",
                    RoomCracks.class, "room-cracks");

    /** Every member merged, or all but the named ones. */
    static Members all(boolean atShaft, Set<String> without) {
        List<DeepCaves.Member> kept = new ArrayList<>(DeepCaves.MEMBERS);
        kept.removeIf(m -> without.contains(name(m)));
        if (DeepCaves.MEMBERS.size() - kept.size() != without.size())
            throw new IllegalArgumentException("without= names members: " + NAMES.values());
        String left = without.isEmpty() ? "" : "-without-" + String.join("-", without);
        return new Members("varied" + (atShaft ? "-at-shaft" : "") + left, kept, atShaft);
    }

    /** One type by itself: unlike merged ones it decides its own lava. */
    static CaveCandidate alone(DeepCaves.Member member) {
        String name = name(member);
        return new CaveCandidate() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Carver open(CavePlans plans) {
                return member.type().open(plans);
            }

            @Override
            public Focus focus(long seed) {
                return member.type() instanceof GreatShafts ? ShaftFocus.of(seed) : null;
            }

            @Override
            public List<Hall> halls(long seed, int x0, int z0, int x1, int z1) {
                return hallsOf(member, seed, x0, z0, x1, z1);
            }
        };
    }

    static String name(DeepCaves.Member member) {
        return NAMES.get(member.type().getClass());
    }

    @Override
    public Carver open(CavePlans plans) {
        return DeepCaves.open(plans, parts);
    }

    @Override
    public Focus focus(long seed) {
        return atShaft ? ShaftFocus.of(seed) : null;
    }

    @Override
    public List<Hall> halls(long seed, int x0, int z0, int x1, int z1) {
        return parts.stream().flatMap(m -> hallsOf(m, seed, x0, z0, x1, z1).stream()).toList();
    }

    private static List<CaveCandidate.Hall> hallsOf(
            DeepCaves.Member member, long seed, int x0, int z0, int x1, int z1) {
        List<CaveCandidate.Hall> found = new ArrayList<>();
        if (!(member.type() instanceof CollapseChambers)) return found;
        CollapseChambers.Chambers chambers = new CollapseChambers.Chambers(new CavePlans(seed));
        int cell = CollapseChambers.CELL;
        for (int layer = 0; layer < CollapseChambers.LAYERS; layer++)
            for (int cz = Math.floorDiv(z0, cell); cz <= Math.floorDiv(z1, cell); cz++)
                for (int cx = Math.floorDiv(x0, cell); cx <= Math.floorDiv(x1, cell); cx++)
                    for (CollapseChambers.Plan p : chambers.plans(cx, layer, cz))
                        if (p.present && p.x >= x0 && p.x < x1 && p.z >= z0 && p.z < z1)
                            found.add(new CaveCandidate.Hall(p.x, p.z, layer, p.name));
        return found;
    }
}
