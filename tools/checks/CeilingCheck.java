package cc.orthrus.riven.content;

import cc.orthrus.riven.worldgen.Rules;

import com.google.gson.JsonObject;

import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Falling ceilings (riven-content.json "unstable.ceiling") against a world of sets: who sets one
 * off, how much falls and how fast, with the packaged numbers; then the logic's own time for one
 * and for 50 players (block reads here cost a set lookup, not a game's).
 */
public final class CeilingCheck {
    private static final Object WORLD = "world";

    private static Ceilings.Numbers numbers;
    private static JsonObject behaviour, ceiling;
    private static final List<String> FAULTS = new ArrayList<>();

    /** A world whose stones are a set, with everything at x >= edge unloaded. */
    private static final class Fake implements Ceilings.Site<Object> {
        final Set<Ceilings.Pos> stones = new HashSet<>();
        final List<Ceilings.Pos> fallen = new ArrayList<>();
        final List<Long> fallTicks = new ArrayList<>();
        final Set<Ceilings.Pos> solid = new HashSet<>(), pending = new HashSet<>();
        Ceilings.Pos warned;
        int edge = Integer.MAX_VALUE, warnings, collapses, reads, unloadedReads;
        long tick;

        @Override
        public boolean loaded(Object world, Ceilings.Pos p) {
            return p.x() < edge;
        }

        @Override
        public boolean unstable(Object world, Ceilings.Pos p) {
            reads++;
            if (p.x() >= edge) unloadedReads++;
            return stones.contains(p);
        }

        @Override
        public boolean open(Object world, Ceilings.Pos p) {
            reads++;
            if (p.x() >= edge) unloadedReads++;
            return !stones.contains(p) && !solid.contains(p);
        }

        @Override
        public boolean pending(Object world, Ceilings.Pos p) {
            return pending.contains(p);
        }

        @Override
        public void warn(Object world, Ceilings.Pos stone, List<Ceilings.Pos> piece) {
            warnings++;
            warned = stone;
        }

        @Override
        public void collapse(Object world, Ceilings.Pos stone) {
            collapses++;
        }

        @Override
        public void fall(Object world, Ceilings.Pos p) {
            if (!stones.remove(p)) throw new AssertionError("Fell twice: " + p);
            fallen.add(p);
            fallTicks.add(tick);
        }

        /** A flat ceiling, its underside {@code y}. */
        void slab(int x0, int x1, int y, int z0, int z1) {
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) stones.add(new Ceilings.Pos(x, y, z));
        }

        /** Rock that is not unstable. */
        void rock(int x0, int x1, int y, int z0, int z1) {
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) solid.add(new Ceilings.Pos(x, y, z));
        }
    }

    private static final class Run {
        final Fake world = new Fake();
        final Ceilings<Object> ceilings = new Ceilings<>(numbers, world);

        void tick(List<Ceilings.Player<Object>> players, int ticks) {
            for (int i = 0; i < ticks; i++) {
                world.tick++;
                ceilings.tick(players);
            }
        }

        /** Ticks until the next warning; false if none came within {@code limit}. */
        boolean untilWarned(List<Ceilings.Player<Object>> players, int limit) {
            int before = world.warnings;
            for (int i = 0; i < limit && world.warnings == before; i++) tick(players, 1);
            return world.warnings > before;
        }
    }

    private CeilingCheck() {}

    /** A player standing at (x, z) with the head in y -601. */
    private static Ceilings.Player<Object> at(Object id, int x, int z, boolean sneaking) {
        return new Ceilings.Player<>(id, WORLD, -602, x, -601, z, sneaking);
    }

    private static List<Ceilings.Player<Object>> only(Ceilings.Player<Object> player) {
        return List.of(player);
    }

    private static void check(String what, boolean holds) {
        if (!holds) FAULTS.add(what);
    }

    public static void main(String[] args) {
        // Not RivenContent.RULES: that class registers blocks and needs the game.
        JsonObject unstable = Rules.load("riven-content.json", 1).json.getAsJsonObject("unstable");
        behaviour = unstable.getAsJsonObject("behaviour");
        ceiling = unstable.getAsJsonObject("ceiling");
        numbers = new Ceilings.Numbers(behaviour, ceiling);
        warnsAndFalls();
        sneaking();
        walkingAway();
        mining();
        caps();
        notJoined();
        buried();
        minedOut();
        decoration();
        scheduled();
        twoPlayers();
        forgetting();
        unloaded();
        cooldown();
        serverBudget();
        refused();
        for (String fault : FAULTS) System.out.println("FAILED " + fault);
        if (!FAULTS.isEmpty()) System.exit(1);
        System.out.println("Ceilings hold their rules");
        time(1);
        time(50);
        System.exit(0);
    }

    private static void warnsAndFalls() {
        Run run = new Run();
        run.world.slab(0, 0, -596, 0, 0);
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        check("a player under a stone is warned", run.untilWarned(p, 10));
        run.tick(p, 39);
        check("nothing falls before 40 ticks", run.world.fallen.isEmpty());
        run.tick(p, 1);
        check("the stone falls at 40 ticks", run.world.fallen.size() == 1);

        run = new Run();
        run.world.slab(0, 0, -594, 0, 0);
        check("7 blocks over the head is out of sight", !run.untilWarned(p, 40));
        run.world.slab(2, 2, -599, 0, 0);
        check("2 blocks to the side is out of sight", !run.untilWarned(p, 40));

        run = new Run();
        run.world.slab(0, 0, -508, 0, 0);
        check(
                "no ceiling at Y-512",
                !run.untilWarned(
                        only(new Ceilings.Player<>("a", WORLD, -512, 0, -511, 0, false)), 40));
    }

    private static void sneaking() {
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        check("sneaking under a stone is safe", !run.untilWarned(only(at("a", 0, 0, true)), 100));
        run.untilWarned(only(at("a", 0, 0, false)), 10);
        run.tick(only(at("a", 0, 0, true)), 40);
        check("sneaking after the warning does not stop it", run.world.fallen.size() == 1);
    }

    private static void walkingAway() {
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.untilWarned(only(at("a", 0, 0, false)), 10);
        run.tick(only(at("a", 4, 0, false)), 60);
        check("4 blocks away in time, nothing falls", run.world.fallen.isEmpty());
        run.untilWarned(only(at("a", 0, 0, false)), 10);
        run.tick(only(at("a", 3, 3, false)), 40);
        check("3 blocks away, it falls", run.world.fallen.size() == 1);

        run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.untilWarned(only(at("a", 0, 0, false)), 10);
        run.tick(List.of(), 60);
        check("a player no longer listed sets nothing off", run.world.fallen.isEmpty());
    }

    private static void mining() {
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        Ceilings.Player<Object> sneaker = at("a", 2, 0, true);
        run.ceilings.mined(sneaker, new Ceilings.Pos(4, -598, 0));
        check("mining 4 from the stone is quiet", run.world.warnings == 0);
        run.ceilings.mined(sneaker, new Ceilings.Pos(3, -601, 0));
        check("mining within 3 warns a sneaking player", run.world.warnings == 1);
        run.tick(only(sneaker), 40);
        check("and the stone falls", run.world.fallen.size() == 1);

        run = new Run();
        run.world.slab(0, 0, -603, 0, 0);
        run.ceilings.mined(sneaker, new Ceilings.Pos(1, -603, 0));
        check("a floor is no ceiling", run.world.warnings == 0);
        run.world.slab(0, 0, -598, 0, 0);
        run.ceilings.mined(sneaker, new Ceilings.Pos(0, -598, 0));
        check("the mined stone itself does not warn", run.world.warnings == 0);
    }

    private static void caps() {
        Run run = new Run();
        for (int y = -598; y <= -590; y++) run.world.slab(-8, 8, y, -8, 8);
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        run.untilWarned(p, 10);
        run.tick(p, 40);
        // The piece is chosen; let its outer rings come due without a second collapse.
        run.tick(List.of(), 20);
        check("a collapse takes 64 blocks", run.world.fallen.size() == 64);
        check("and starts once", run.world.collapses == 1);
        for (Ceilings.Pos f : run.world.fallen)
            check(
                    "nothing beyond reach 3: " + f,
                    Math.abs(f.x()) <= 3 && Math.abs(f.z()) <= 3 && f.y() <= -595);
    }

    private static void notJoined() {
        Run run = new Run();
        run.world.slab(0, 1, -598, 0, 0);
        run.world.slab(3, 4, -598, 0, 0);
        run.world.slab(0, 1, -600, 2, 2);
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        run.untilWarned(p, 10);
        run.tick(p, 40);
        run.tick(List.of(), 400);
        check("only the joined piece falls", run.world.fallen.size() == 2);
        check("stones not joined to it stay", run.world.stones.size() == 4);
        check("and with no player listed draw no warning", run.world.warnings == 1);
    }

    private static void buried() {
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.world.rock(0, 0, -599, 0, 0);
        check("a buried stone is quiet", !run.untilWarned(p, 40));
        run.world.slab(1, 1, -600, 0, 0);
        run.world.rock(1, 1, -601, 0, 0);
        check("as is one resting on a wall beside the head", !run.untilWarned(p, 40));

        run = new Run();
        run.world.rock(-3, 3, -599, -3, 3);
        run.world.slab(-3, 3, -598, -3, 3);
        check("a floor above a solid roof is quiet", !run.untilWarned(p, 40));
        run.ceilings.mined(p.get(0), new Ceilings.Pos(3, -601, 0));
        check("and stays quiet when mined under", run.world.warnings == 0);

        run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.world.rock(0, 0, -599, 0, 0);
        Ceilings.Player<Object> sneaker = at("a", 0, 0, true);
        run.ceilings.mined(sneaker, new Ceilings.Pos(0, -599, 0));
        check("a stone the mining itself exposes warns", run.world.warnings == 1);
        run.world.solid.clear();
        run.tick(only(sneaker), 40);
        check("and falls", run.world.fallen.size() == 1);

        run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.world.slab(0, 0, -597, 0, 0);
        run.untilWarned(p, 10);
        run.tick(p, 45);
        check("the joined layer above falls too", run.world.fallen.size() == 2);
    }

    private static void minedOut() {
        Run run = new Run();
        run.world.slab(-2, 2, -598, -2, 2);
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        run.untilWarned(p, 10);
        run.world.stones.remove(run.world.warned);
        run.tick(p, 40);
        run.tick(List.of(), 20);
        check("mining the warned stone does not save the rest", run.world.fallen.size() == 24);

        run = new Run();
        run.world.slab(-3, 3, -598, 0, 0);
        run.untilWarned(p, 10);
        check("the line is warned at its middle", run.world.warned.x() == 0);
        run.world.stones.remove(run.world.warned);
        run.tick(p, 40);
        run.tick(List.of(), 20);
        check("both halves of a split line fall", run.world.fallen.size() == 6);
    }

    /** What the handler counts as open on the walk up to a ceiling. */
    private static void decoration() {
        Bootstrap.register();
        for (var block :
                List.of(Blocks.AIR, Blocks.TORCH, Blocks.VINE, Blocks.TALLGRASS, Blocks.WATER))
            check(
                    "a stone over " + block.getRegistryName() + " is open",
                    CeilingHandler.WorldSite.open(block.getDefaultState()));
        for (var block : List.of(Blocks.STONE, Blocks.GLASS, Blocks.OAK_FENCE, Blocks.STONE_SLAB))
            check(
                    "a stone on " + block.getRegistryName() + " is held",
                    !CeilingHandler.WorldSite.open(block.getDefaultState()));
    }

    private static void scheduled() {
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.world.pending.add(new Ceilings.Pos(0, -598, 0));
        run.untilWarned(p, 10);
        run.tick(p, 45);
        check("a scheduled stone is skipped", run.world.fallen.isEmpty());
        check("and not queued", run.ceilings.waiting() == 0);

        // Scheduled after queueing: the second ring, ahead of the third in the queue.
        JsonObject slow = ceiling.deepCopy();
        slow.addProperty("serverFallingBlocksPerSecond", 4);
        Fake world = new Fake();
        Ceilings<Object> ceilings = new Ceilings<>(new Ceilings.Numbers(behaviour, slow), world);
        world.slab(-3, 3, -598, -3, 3);
        while (world.warnings == 0) {
            world.tick++;
            ceilings.tick(p);
        }
        for (int i = 0; i < 40; i++) {
            world.tick++;
            ceilings.tick(p);
        }
        for (int x = -1; x <= 1; x++)
            for (int z = -1; z <= 1; z++)
                if (x != 0 || z != 0) world.pending.add(new Ceilings.Pos(x, -598, z));
        for (int i = 0; i < 19; i++) {
            world.tick++;
            ceilings.tick(List.of());
        }
        check("a skipped stone costs no budget: " + world.fallen, world.fallen.size() == 4);
    }

    private static void twoPlayers() {
        Run run = new Run();
        run.world.slab(-1, 1, -598, -1, 1);
        List<Ceilings.Player<Object>> both = List.of(at("a", 0, 0, false), at("b", 1, 0, false));
        run.untilWarned(both, 10);
        run.tick(both, 80);
        check("two players under one ceiling drop it once", run.world.fallen.size() == 9);
        check("with one collapse", run.world.collapses == 1);
    }

    private static void forgetting() {
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        Run run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.untilWarned(p, 10);
        run.tick(only(new Ceilings.Player<>("a", "other", -602, 0, -601, 0, true)), 45);
        check("a player in another world when due sets nothing off", run.world.fallen.isEmpty());

        run = new Run();
        run.world.slab(0, 0, -598, 0, 0);
        run.untilWarned(p, 10);
        run.ceilings.clear();
        run.tick(only(at("a", 0, 0, true)), 60);
        check("clear drops the warnings", run.world.fallen.isEmpty());

        run = new Run();
        run.world.slab(-3, 3, -598, -3, 3);
        run.untilWarned(p, 10);
        run.tick(p, 40);
        check("stones wait for their ring", run.ceilings.waiting() > 0);
        run.ceilings.clear();
        int fallen = run.world.fallen.size();
        run.tick(List.of(), 20);
        check("clear drops the waiting stones", run.world.fallen.size() == fallen);
    }

    private static void unloaded() {
        Run run = new Run();
        run.world.edge = 1;
        run.world.slab(1, 1, -598, 0, 0);
        List<Ceilings.Player<Object>> p = only(at("a", 0, 0, false));
        check("an unloaded stone is not seen", !run.untilWarned(p, 40));
        run.ceilings.mined(p.get(0), new Ceilings.Pos(1, -600, 0));
        run.world.slab(-2, 2, -597, 0, 0);
        run.untilWarned(p, 10);
        run.tick(p, 45);
        check("a piece stops at unloaded ground", run.world.fallen.size() == 3);
        check("unloaded ground is never read", run.world.unloadedReads == 0);

        run = new Run();
        run.world.slab(-3, 3, -598, -3, 3);
        run.untilWarned(p, 10);
        run.tick(p, 40);
        run.world.edge = -10;
        run.tick(List.of(), 20);
        check("stones unloaded while waiting stay", run.ceilings.waiting() == 0);
        check("unread as well", run.world.unloadedReads == 0 && !run.world.stones.isEmpty());
    }

    private static void cooldown() {
        Run run = new Run();
        for (int x = 0; x < 20; x++) run.world.slab(x * 10, x * 10, -598, 0, 0);
        for (int i = 0; i < 600; i++) {
            // Straight under the next stone still standing.
            int x = run.world.stones.stream().mapToInt(Ceilings.Pos::x).min().orElse(0);
            run.tick(only(at("a", x, 0, false)), 1);
        }
        check("a player keeps setting them off", run.world.fallTicks.size() >= 4);
        for (int i = 1; i < run.world.fallTicks.size(); i++)
            check(
                    "one collapse in 5 seconds: " + run.world.fallTicks,
                    run.world.fallTicks.get(i) - run.world.fallTicks.get(i - 1) >= 100);
    }

    private static void serverBudget() {
        Run run = new Run();
        List<Ceilings.Player<Object>> players = new ArrayList<>();
        for (int n = 0; n < 12; n++) {
            run.world.slab(n * 20 - 3, n * 20 + 3, -598, -3, 3);
            run.world.slab(n * 20 - 3, n * 20 + 3, -597, -3, 3);
            players.add(at("p" + n, n * 20, 0, false));
        }
        run.tick(players, 200);
        List<Long> ticks = run.world.fallTicks;
        check("every waiting stone falls in the end: " + ticks.size(), ticks.size() == 12 * 64);
        for (int i = 256; i < ticks.size(); i++)
            check("256 falls a second", ticks.get(i) - ticks.get(i - 256) >= 20);
    }

    private static void refused() {
        for (String key : ceiling.keySet()) {
            if (key.startsWith("_")) continue;
            JsonObject bad = ceiling.deepCopy();
            bad.addProperty(key, 1e9);
            refuses(behaviour, bad, key);
        }
        for (String key : List.of("spreadRadiusBlocks", "maximumBlocks", "spreadTicksPerBlock")) {
            JsonObject bad = behaviour.deepCopy();
            bad.addProperty(key, 1e9);
            refuses(bad, ceiling, key);
        }
    }

    private static void refuses(JsonObject behaviour, JsonObject ceiling, String key) {
        try {
            new Ceilings.Numbers(behaviour, ceiling);
            FAULTS.add("out of range is refused: " + key);
        } catch (IllegalStateException expected) {
            // the definition is refused
        }
    }

    /** The scan where it reads all 62 blocks and finds nothing. */
    private static void time(int count) {
        Run run = new Run();
        List<Ceilings.Player<Object>> players = new ArrayList<>();
        for (int n = 0; n < count; n++) players.add(at("p" + n, n * 16, 0, false));
        for (int round = 0; round < 3; round++) {
            int scans = 200_000;
            long from = System.nanoTime();
            for (int i = 0; i < scans; i++)
                if (run.ceilings.scan(players.get(i % count)) != null) throw new AssertionError();
            double each = (System.nanoTime() - from) / 1e3 / scans;
            if (round == 2)
                System.out.printf(
                        "timing ceiling scan, %d players: %.3f us a player, %.1f us for all%n",
                        count, each, each * count);
        }
    }
}
