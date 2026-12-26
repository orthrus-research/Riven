package cc.orthrus.riven.content;

import cc.orthrus.riven.worldgen.Rules;

import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Falling ceilings of the deep unstable rocks, free of Minecraft types so tools/checks/CeilingCheck
 * can drive it (riven-content.json "unstable.ceiling"; {@link CeilingHandler} feeds it from the
 * game). A player under such stone with its underside open to them, not sneaking, or one mining
 * beside it, gets a warning; staying sets off the joined stone. Only players start a fall, so one
 * collapse never sets off another. The world is read through {@link Site}, which is asked about a
 * block only after it said the block is loaded.
 *
 * @param <W> the world a position lies in
 */
public final class Ceilings<W> {
    /** The definition's numbers. */
    public static final class Numbers {
        final double belowY;
        final int scanTicks, scanAbove, scanRadius, warningTicks, fallWithin, miningReach;
        final int cooldownTicks, fallsPerSecond;
        final int joinRadius, joinMaximum, spread;

        public Numbers(JsonObject behaviour, JsonObject ceiling) {
            belowY = Rules.number(ceiling, "belowY", -100000, 100000);
            scanTicks = (int) Rules.number(ceiling, "scanTicks", 1, 200);
            scanAbove = (int) Rules.number(ceiling, "scanBlocksAboveHead", 1, 32);
            scanRadius = (int) Rules.number(ceiling, "scanRadiusBlocks", 0, 8);
            warningTicks = (int) Rules.number(ceiling, "warningTicks", 1, 1200);
            fallWithin = (int) Rules.number(ceiling, "fallWithinBlocks", 0, 32);
            miningReach = (int) Rules.number(ceiling, "miningWithinBlocks", 0, 8);
            cooldownTicks = (int) Rules.number(ceiling, "playerCooldownTicks", 0, 72000);
            fallsPerSecond = (int) Rules.number(ceiling, "serverFallingBlocksPerSecond", 1, 65536);
            joinRadius = (int) Rules.number(behaviour, "spreadRadiusBlocks", 0, 16);
            joinMaximum = (int) Rules.number(behaviour, "maximumBlocks", 1, 1024);
            spread = (int) Rules.number(behaviour, "spreadTicksPerBlock", 0, 40);
        }
    }

    public record Pos(int x, int y, int z) {
        /** Horizontal distance in rings (Chebyshev). */
        int ring(int ox, int oz) {
            return Math.max(Math.abs(x - ox), Math.abs(z - oz));
        }
    }

    /**
     * A player who can set off a ceiling: neither creative nor spectator nor dead. {@code y} is the
     * feet's height, the three ints the block the head is in.
     */
    public record Player<W>(
            Object id, W world, double y, int headX, int headY, int headZ, boolean sneaking) {}

    public interface Site<W> {
        boolean loaded(W world, Pos pos);

        /** Whether a deep unstable stone is there. */
        boolean unstable(W world, Pos pos);

        /** Whether a falling block could pass through what is there. */
        boolean open(W world, Pos pos);

        /** Whether the stone there is already due to fall by another route. */
        boolean pending(W world, Pos pos);

        /** The creak and dust over a joined piece, nearest ring of the warned stone first. */
        void warn(W world, Pos stone, List<Pos> piece);

        /** The sound of a piece giving way. */
        void collapse(W world, Pos stone);

        /** Starts one stone falling. */
        void fall(W world, Pos pos);
    }

    /** The piece is the one joined when the warning began. */
    private record Warning<W>(W world, Pos stone, List<Pos> piece, long due) {}

    private record Spot<W>(W world, Pos pos) {}

    private record Falling<W>(Spot<W> spot, long due, long order) {}

    private final Numbers numbers;
    private final Site<W> site;
    private final Map<Object, Warning<W>> warnings = new HashMap<>();
    private final Map<Object, Long> fell = new HashMap<>();
    private final PriorityQueue<Falling<W>> queue =
            new PriorityQueue<>(
                    Comparator.<Falling<W>>comparingLong(Falling::due)
                            .thenComparingLong(Falling::order));
    private final Set<Spot<W>> queued = new HashSet<>();
    private final int[] started = new int[20];
    private long now, order;

    public Ceilings(Numbers numbers, Site<W> site) {
        this.numbers = numbers;
        this.site = site;
    }

    /** Forgets everything; stones still waiting stay where they are. */
    public void clear() {
        warnings.clear();
        fell.clear();
        queue.clear();
        queued.clear();
    }

    /** Falling blocks still waiting for their tick or for the server's budget. */
    public int waiting() {
        return queue.size();
    }

    /** One server tick, with every player who can set off a ceiling. */
    public void tick(Collection<Player<W>> players) {
        now++;
        Set<Object> present = new HashSet<>();
        for (Player<W> player : players) {
            present.add(player.id);
            Warning<W> warning = warnings.get(player.id);
            if (warning != null && now >= warning.due) {
                warnings.remove(player.id);
                if (stillUnder(player, warning)) collapse(player, warning);
            } else if (warning == null
                    && Math.floorMod(now + player.id.hashCode(), numbers.scanTicks) == 0
                    && !player.sneaking
                    && ready(player)) {
                Pos stone = scan(player);
                if (stone != null) warn(player, stone);
            }
        }
        warnings.keySet().retainAll(present);
        release();
    }

    /** A player broke the block at {@code mined}; sneaking does not help here. */
    public void mined(Player<W> player, Pos mined) {
        if (warnings.containsKey(player.id) || !ready(player)) return;
        int reach = numbers.miningReach;
        Pos best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (int y = mined.y - reach; y <= mined.y + reach; y++) {
            // A ceiling: above the head, and low enough that the player still counts as under it.
            if (y <= player.headY || y > player.headY + numbers.scanAbove) continue;
            for (int x = mined.x - reach; x <= mined.x + reach; x++)
                for (int z = mined.z - reach; z <= mined.z + reach; z++) {
                    Pos p = new Pos(x, y, z);
                    int distance =
                            Math.abs(x - mined.x) + Math.abs(y - mined.y) + Math.abs(z - mined.z);
                    if (distance >= bestDistance
                            || p.equals(mined)
                            || p.ring(player.headX, player.headZ) > numbers.fallWithin
                            || !unstable(player.world, p)
                            || !exposed(player, p, mined)) continue;
                    best = p;
                    bestDistance = distance;
                }
        }
        if (best != null) warn(player, best);
    }

    /**
     * The lowest exposed deep unstable stone over the head, the nearest to it at that height: in
     * each column, the first block that is not open, if it is such a stone.
     */
    public Pos scan(Player<W> player) {
        int radius = numbers.scanRadius;
        Pos best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++)
            for (int dz = -radius; dz <= radius; dz++) {
                int x = player.headX + dx, z = player.headZ + dz;
                int distance = Math.abs(dx) + Math.abs(dz);
                int top = best == null ? player.headY + numbers.scanAbove : best.y;
                for (int y = columnStart(player, x, z); y <= top; y++) {
                    Pos p = new Pos(x, y, z);
                    if (open(player.world, p)) continue;
                    if (y > player.headY
                            && (best == null || y < best.y || distance < bestDistance)
                            && unstable(player.world, p)) {
                        best = p;
                        bestDistance = distance;
                    }
                    break;
                }
            }
        return best;
    }

    /**
     * Where a column is first looked at. Beside the head it is the head's height, so that a stone
     * resting on a wall there is not taken for an open one.
     */
    private int columnStart(Player<W> player, int x, int z) {
        return x == player.headX && z == player.headZ ? player.headY + 1 : player.headY;
    }

    /** Whether all under {@code stone} is open, the block being mined counting as open. */
    private boolean exposed(Player<W> player, Pos stone, Pos mined) {
        for (int y = columnStart(player, stone.x, stone.z); y < stone.y; y++) {
            Pos p = new Pos(stone.x, y, stone.z);
            if (!p.equals(mined) && !open(player.world, p)) return false;
        }
        return true;
    }

    /**
     * The stones joined to {@code origin}, itself included: breadth first over faces, within {@code
     * radius} of it on every axis, at most {@code maximum}. Nearest ring first and, in a ring,
     * bottom first.
     */
    static List<Pos> join(Pos origin, int radius, int maximum, Predicate<Pos> joins) {
        return join(List.of(origin), origin, radius, maximum, joins);
    }

    /**
     * {@link #join(Pos, int, int, Predicate)} from all of {@code seeds} at once, reach and rings
     * about {@code origin}.
     */
    private static List<Pos> join(
            List<Pos> seeds, Pos origin, int radius, int maximum, Predicate<Pos> joins) {
        List<Pos> found = new ArrayList<>();
        Set<Pos> seen = new HashSet<>();
        ArrayDeque<Pos> next = new ArrayDeque<>();
        for (Pos seed : seeds) if (seen.add(seed)) next.add(seed);
        while (!next.isEmpty() && found.size() < maximum) {
            Pos p = next.poll();
            found.add(p);
            for (Pos n :
                    new Pos[] {
                        new Pos(p.x, p.y + 1, p.z),
                        new Pos(p.x, p.y - 1, p.z),
                        new Pos(p.x, p.y, p.z - 1),
                        new Pos(p.x, p.y, p.z + 1),
                        new Pos(p.x - 1, p.y, p.z),
                        new Pos(p.x + 1, p.y, p.z)
                    }) {
                if (n.ring(origin.x, origin.z) > radius
                        || Math.abs(n.y - origin.y) > radius
                        || !seen.add(n)
                        || !joins.test(n)) continue;
                next.add(n);
            }
        }
        found.sort(
                Comparator.comparingInt((Pos p) -> p.ring(origin.x, origin.z))
                        .thenComparingInt(Pos::y));
        return found;
    }

    private boolean unstable(W world, Pos pos) {
        return site.loaded(world, pos) && site.unstable(world, pos);
    }

    private boolean open(W world, Pos pos) {
        return site.loaded(world, pos) && site.open(world, pos);
    }

    /** Whether a warning begun now would come due after the player's cooldown. */
    private boolean ready(Player<W> player) {
        if (!(player.y < numbers.belowY)) return false;
        Long last = fell.get(player.id);
        return last == null || now + numbers.warningTicks >= last + numbers.cooldownTicks;
    }

    private boolean stillUnder(Player<W> player, Warning<W> warning) {
        Pos stone = warning.stone;
        return player.world == warning.world
                && player.y < numbers.belowY
                && stone.ring(player.headX, player.headZ) <= numbers.fallWithin
                && stone.y >= player.headY
                && stone.y - player.headY <= numbers.scanAbove;
    }

    private List<Pos> piece(W world, List<Pos> seeds, Pos stone) {
        return join(seeds, stone, numbers.joinRadius, numbers.joinMaximum, p -> unstable(world, p));
    }

    private void warn(Player<W> player, Pos stone) {
        if (queued.contains(new Spot<>(player.world, stone))) return;
        List<Pos> piece = piece(player.world, List.of(stone), stone);
        warnings.put(
                player.id, new Warning<>(player.world, stone, piece, now + numbers.warningTicks));
        site.warn(player.world, stone, piece);
    }

    /**
     * Joins again from all that is left of the warned piece, so mining stones out of it, even ones
     * that split it, does not stop the rest.
     */
    private void collapse(Player<W> player, Warning<W> warning) {
        W world = warning.world;
        Pos origin = warning.stone;
        List<Pos> left = new ArrayList<>();
        for (Pos p : warning.piece) if (unstable(world, p)) left.add(p);
        if (left.isEmpty()) return;
        boolean any = false;
        for (Pos p : piece(world, left, origin)) {
            Spot<W> spot = new Spot<>(world, p);
            if (site.pending(world, p) || !queued.add(spot)) continue;
            queue.add(
                    new Falling<>(
                            spot, now + numbers.spread * p.ring(origin.x, origin.z), order++));
            any = true;
        }
        if (!any) return;
        fell.put(player.id, now);
        site.collapse(world, origin);
    }

    /** Starts the due stones, no more than the budget in any 20 ticks; the rest wait in order. */
    private void release() {
        int slot = (int) (now % started.length);
        started[slot] = 0;
        int used = 0;
        for (int count : started) used += count;
        while (!queue.isEmpty() && queue.peek().due <= now && used < numbers.fallsPerSecond) {
            Spot<W> spot = queue.poll().spot;
            queued.remove(spot);
            if (!unstable(spot.world, spot.pos) || site.pending(spot.world, spot.pos)) continue;
            site.fall(spot.world, spot.pos);
            started[slot]++;
            used++;
        }
    }
}
