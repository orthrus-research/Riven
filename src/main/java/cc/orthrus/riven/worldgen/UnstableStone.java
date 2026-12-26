package cc.orthrus.riven.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which rock of the deep caves is unstable (riven-realms.json unstable): thin floors over a drop,
 * and patches of ceiling over a room. The caves keep their shape; only the stone of a cell changes.
 * Every unstable cell touches open space, so none is buried.
 *
 * <p>A cell's answer reads the cells round it and nothing else, from cubes carved for the purpose
 * where they are not remembered, so it does not depend on the order cubes are made in. All cells of
 * a thin floor in one column take the same answer.
 */
final class UnstableStone {
    static final int LEVELS = 4, LEVEL = 2 * CollapseChambers.LAYER;
    private static final int FLOOR = CollapseChambers.WORLD_FLOOR, TOP = CollapseChambers.TOP;
    private static final int EDGE = CaveType.EDGE;

    /** The cells of a cube no cave reaches, one array for all of them. */
    private static final byte[] UNTOUCHED = new byte[CaveType.CELLS];

    /** A standing player's eyes above the ground, and how far within a block's sides a look is. */
    private static final double EYES = 1.62, LEAN = 0.05;

    /** The shapes a level's patches take. */
    enum Form {
        /** Rounded patches with ragged sides. */
        BLOTS,
        /** Winding bands that swell and break off. */
        VEINS,
        /** Small patches in loose groups. */
        SPOTS;

        double at(long seed, double x, double y, double z) {
            return switch (this) {
                case BLOTS ->
                        SeededNoise.gradient3(seed, x, y, z)
                                + 0.45 * SeededNoise.gradient3(~seed, 2.4 * x, 2.4 * y, 2.4 * z);
                case VEINS ->
                        0.5 * SeededNoise.gradient3(~seed, 0.4 * x, 0.4 * y, 0.4 * z)
                                - Math.abs(SeededNoise.gradient3(seed, x, y, z));
                case SPOTS ->
                        SeededNoise.gradient3(seed, 1.8 * x, 1.8 * y, 1.8 * z)
                                + 0.8 * SeededNoise.gradient3(~seed, 0.4 * x, 0.4 * y, 0.4 * z);
            };
        }
    }

    /** A pattern that holds in a given share of space. */
    static final class Pattern {
        /** Places read to find the value that so large a share of space exceeds. */
        private static final int SAMPLES = 1 << 14;

        final double share, scale;
        final Form form;
        private final double threshold;

        Pattern(double share, Form form, double scale) {
            this.share = share;
            this.form = form;
            this.scale = scale;
            double[] values = new double[SAMPLES];
            for (int i = 0; i < SAMPLES; i++)
                values[i] =
                        form.at(
                                SeededNoise.mix(i),
                                SeededNoise.unit(SeededNoise.mix(3L * i + 1)),
                                SeededNoise.unit(SeededNoise.mix(3L * i + 2)),
                                SeededNoise.unit(SeededNoise.mix(3L * i + 3)));
            Arrays.sort(values);
            int above = (int) Math.round(share * SAMPLES);
            threshold = above == 0 ? Double.POSITIVE_INFINITY : values[SAMPLES - above];
        }

        static Pattern of(Section json, double most) {
            String name = json.text("form");
            for (Form form : Form.values())
                if (form.name().toLowerCase(Locale.ROOT).equals(name))
                    return new Pattern(
                            json.number("share", 0, most),
                            form,
                            json.number("scaleBlocks", 4, 256));
            throw json.wrong("form", "one of " + Arrays.toString(Form.values()), name);
        }

        /** Whether the pattern holds at a block. It is turned, so no side follows the axes. */
        boolean holds(long seed, int x, int y, int z) {
            double x1 = 0.8 * x - 0.6 * z, z1 = 0.6 * x + 0.8 * z;
            double y1 = 0.96 * y - 0.28 * z1, z2 = 0.28 * y + 0.96 * z1;
            return form.at(seed, x1 / scale, y1 / scale, z2 / scale) >= threshold;
        }
    }

    /** The levels' ids, from the highest down. */
    private static final List<String> IDS =
            List.of("upper_beneath", "lower_beneath", "upper_infernal", "lowest_infernal");

    /** One level's numbers. */
    record Level(Pattern floor, Pattern ceiling, Pattern lethal, Pattern severe) {}

    /** The definition's numbers, refused where they are out of range. */
    static final class Settings {
        final long seed;
        final Set<TerrainBlock> rocks = new HashSet<>();
        final int thickness, headroom, drop, deepest, lethal, severe;
        final int room, rock, rim, window, sight;
        final Pattern lava;

        /** From the highest level down. */
        final Level[] levels = new Level[LEVELS];

        Settings(JsonObject definition) {
            Section json = new Section("unstable", definition);
            seed = json.seed("seed");
            JsonArray names = json.list("rocks");
            if (names.isEmpty()) throw json.wrong("rocks", "at least one rock", names);
            Set<String> hosts = hosts();
            for (int i = 0; i < names.size(); i++) {
                String name = json.text("rocks." + i, names.get(i));
                if (!hosts.contains(name))
                    throw json.wrong("rocks." + i, "a rock with an unstable version", name);
                rocks.add(TerrainBlock.of(name));
            }
            Section floor = json.section("floor");
            // A third block would be buried.
            thickness = floor.whole("maximumThickness", 1, 2);
            // A patch that climbs is read past the cubes above if the headroom exceeds the window
            // (lava.windowBlocks), so the two ranges meet at 3.
            headroom = floor.whole("headroomBlocks", 2, 3);
            drop = floor.whole("minimumDropBlocks", 1, 16);
            deepest = floor.whole("maximumDropBlocks", drop, 128);
            lethal = floor.whole("lethalFallBlocks", 4, deepest);
            severe = floor.whole("severeFallBlocks", lethal, deepest);
            double keep = floor.number("keepBlocks", 4, 256);
            Section ceiling = json.section("ceiling");
            room = ceiling.whole("minimumRoomBlocks", 4, 16);
            rock = ceiling.whole("minimumRockBlocks", thickness + 1, 16);
            rim = ceiling.whole("rimBlocks", 1, 8);
            Section lava = json.section("lava");
            this.lava = new Pattern(lava.number("share", 0, 1), Form.BLOTS, keep);
            window = lava.whole("windowBlocks", 3, 4);
            sight = lava.whole("depthBlocks", 1, deepest);
            JsonArray list = json.list("levels");
            if (list.size() != LEVELS)
                throw json.wrong("levels", "a list of " + LEVELS, "of " + list.size());
            for (int i = 0; i < LEVELS; i++) {
                Section level = json.section("levels", i, list);
                String id = level.text("id");
                // Also refuses an id used twice.
                if (!id.equals(IDS.get(i))) throw level.wrong("id", IDS.get(i), id);
                levels[i] =
                        new Level(
                                Pattern.of(level.section("floor"), 1),
                                Pattern.of(level.section("ceiling"), 0.5),
                                new Pattern(level.number("keepLethal", 0, 1), Form.BLOTS, keep),
                                new Pattern(level.number("keepSevere", 0, 1), Form.BLOTS, keep));
            }
        }

        /** The catalogue ids of the rocks that have an unstable version (riven-content.json). */
        private static Set<String> hosts() {
            JsonObject content = Rules.load("riven-content.json", 1).json;
            JsonObject hosts = content.getAsJsonObject("unstable").getAsJsonObject("hosts");
            Set<String> terrain = new HashSet<>();
            for (String host : hosts.keySet())
                terrain.add(hosts.getAsJsonObject(host).get("terrain").getAsString());
            return terrain;
        }
    }

    static final Settings SETTINGS = new Settings(RealmMap.RULES.json.getAsJsonObject("unstable"));

    private final Settings settings;
    private final CaveType.Carver carver;
    private final SharedPlans<byte[]> cubes;
    private final RealmMap realms;
    private final GreatShafts.Shafts shafts;
    private final long[] floorSeed = new long[LEVELS], ceilingSeed = new long[LEVELS];
    private final long lethalSeed, severeSeed, lavaSeed;

    /** How many cubes below its own a cube may read: the deepest drop's. */
    private final int below;

    /** The cubes round the one asked for, from the lowest row up, filled as they are read. */
    private final byte[][] near;

    /** The most blocks between two ends of a patch over lava. */
    private final int widest;

    private final byte[] scratch = new byte[CaveType.CELLS];
    private final double[] tops = new double[RealmMap.realms().size()];
    private int cubeX, cubeY, cubeZ;

    /** For one thread: it holds scratch space, and shares the plans. carver is the merged caves'. */
    UnstableStone(CavePlans plans, CaveType.Carver carver, RealmMap realms, Settings settings) {
        this.settings = settings;
        this.carver = carver;
        this.realms = realms;
        cubes = plans.cubes;
        shafts = new GreatShafts.Shafts(plans);
        long seed = plans.seed ^ settings.seed;
        for (int i = 0; i < LEVELS; i++) {
            floorSeed[i] = SeededNoise.mix(seed + 2 * i);
            ceilingSeed[i] = SeededNoise.mix(seed + 2 * i + 1);
        }
        lethalSeed = SeededNoise.mix(seed + 2 * LEVELS);
        severeSeed = SeededNoise.mix(seed + 2 * LEVELS + 1);
        lavaSeed = SeededNoise.mix(seed + 2 * LEVELS + 2);
        // A look round a block at the far side of a patch stays within the next cube.
        widest = EDGE - 2 - settings.window;
        below = Math.ceilDiv(settings.deepest + settings.thickness + widest + 2, EDGE);
        near = new byte[9 * (below + 2)][];
    }

    /** The level that holds y, counted from the highest down. */
    static int level(int y) {
        return LEVELS - 1 - Math.floorDiv(y - FLOOR, LEVEL);
    }

    /** The cells of the cube at these cube coordinates, never to be written to. */
    byte[] cube(int x, int y, int z) {
        byte[] cells = cubes.get(y, x, z);
        if (cells != null) return cells;
        carver.carve(x * EDGE, y * EDGE, z * EDGE, scratch);
        cells = Arrays.equals(scratch, UNTOUCHED) ? UNTOUCHED : scratch.clone();
        return cubes.keep(y, x, z, cells);
    }

    /**
     * Sets a bit of out for each unstable cell of the cube at these cube coordinates, 16 cells of a
     * row along x to each number, by y and then z. Returns whether there is any.
     */
    boolean mark(int x, int y, int z, short[] out) {
        Arrays.fill(out, (short) 0);
        Arrays.fill(near, null);
        cubeX = x;
        cubeY = y;
        cubeZ = z;
        int bottom = y * EDGE;
        if (bottom < FLOOR || bottom >= TOP) return false;
        // Rock with no opening in its own cube can only be the ceiling of the cube below.
        int rows = cube(x, y, z) == UNTOUCHED ? 1 : EDGE;
        boolean any = false;
        for (int ly = 0; ly < rows; ly++)
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++)
                    if (unstable(x * EDGE + lx, bottom + ly, z * EDGE + lz)) {
                        out[ly << 4 | lz] |= (short) (1 << lx);
                        any = true;
                    }
        return any;
    }

    /** The cell at a block near the cube asked for. Nothing opens outside the deep caves. */
    private byte cell(int x, int y, int z) {
        if (y < FLOOR || y >= TOP) return CaveType.ROCK;
        int cx = x >> 4, cy = y >> 4, cz = z >> 4;
        int slot = ((cy - cubeY + below) * 3 + cz - cubeZ + 1) * 3 + cx - cubeX + 1;
        byte[] cells = near[slot];
        if (cells == null) cells = near[slot] = cube(cx, cy, cz);
        return cells[CaveType.index(x & 15, y & 15, z & 15)];
    }

    private boolean open(int x, int y, int z) {
        return CaveType.open(cell(x, y, z));
    }

    private boolean unstable(int x, int y, int z) {
        if (open(x, y, z)) return false;
        int up = 0, down = 0;
        while (up < settings.thickness && !open(x, y + up + 1, z)) up++;
        if (up < settings.thickness) {
            while (down < settings.thickness && !open(x, y - down - 1, z)) down++;
            return up + down < settings.thickness && floor(x, y + up, z, up + down + 1);
        }
        return ceiling(x, y, z);
    }

    /** Whether the thin floor whose highest block is (x, y, z), so many blocks thick, is weak. */
    private boolean floor(int x, int y, int z, int thick) {
        return gives(x, y, z, thick)
                && (cell(x, land(x, y - thick, z), z) != CaveType.LAVA || warned(x, y, z));
    }

    /** {@link #floor} without the look from beside it that a floor over lava needs as well. */
    private boolean gives(int x, int y, int z, int thick) {
        if (thick > settings.thickness || !stands(x, y, z)) return false;
        int at = level(y);
        Level level = settings.levels[at];
        // The caves mark some of their crusts as weak themselves.
        boolean marked = false;
        for (int i = 0; i < thick; i++) marked |= cell(x, y - i, z) == CaveType.UNSTABLE;
        if (!marked && !level.floor.holds(floorSeed[at], x, y, z)) return false;
        int foot = land(x, y - thick, z);
        if (y - thick - foot > settings.deepest) return false;
        if (cell(x, foot, z) == CaveType.LAVA) {
            if (at != LEVELS - 1
                    || y - foot > settings.sight
                    || !settings.lava.holds(lavaSeed, x, y, z)
                    || !lavaInSight(x, y, z)) return false;
        } else {
            if (y - thick - foot < settings.drop) return false;
            int fall = y - foot;
            if (fall >= settings.severe) {
                if (!level.severe.holds(severeSeed, x, y, z)) return false;
            } else if (fall >= settings.lethal && !level.lethal.holds(lethalSeed, x, y, z))
                return false;
        }
        for (int i = 0; i < thick; i++) if (!host(x, y - i, z)) return false;
        return !atShaft(x, y, z);
    }

    /** Whether there is room to stand on a block. */
    private boolean stands(int x, int y, int z) {
        for (int i = 1; i <= settings.headroom; i++)
            if (cell(x, y + i, z) != CaveType.AIR) return false;
        return !open(x, y, z);
    }

    /** The first cell from y down that is not air, at most one below the deepest drop. */
    private int land(int x, int y, int z) {
        int foot = y;
        while (y - foot <= settings.deepest && cell(x, foot, z) == CaveType.AIR) foot--;
        return foot;
    }

    /**
     * Whether a player beside the floor at (x, y, z) sees the lava under it: a hole down to lava
     * lies within the window, with nothing standing between.
     */
    private boolean lavaInSight(int x, int y, int z) {
        for (int dz = -settings.window; dz <= settings.window; dz++)
            for (int dx = -settings.window; dx <= settings.window; dx++) {
                if (dx == 0 && dz == 0 || hole(x + dx, y, z + dz) > y) continue;
                int steps = Math.max(Math.abs(dx), Math.abs(dz));
                boolean clear = true;
                for (int i = 1; clear && i < steps; i++)
                    clear =
                            open(
                                    x + Math.floorDiv(2 * dx * i + steps, 2 * steps),
                                    y + 1,
                                    z + Math.floorDiv(2 * dz * i + steps, 2 * steps));
                if (clear) return true;
            }
        return false;
    }

    /** The height of the lava a column is open to from just above y, or one above y. */
    private int hole(int x, int y, int z) {
        int foot = y + 1;
        while (cell(x, foot, z) == CaveType.AIR) if (y - --foot > settings.sight) return y + 1;
        return cell(x, foot, z) == CaveType.LAVA ? foot : y + 1;
    }

    /**
     * Whether a player sees lava in such a hole before stepping on the patch of weak floor over
     * lava that (x, y, z) belongs to: from a block beside the patch, up to one higher or lower, that
     * has room to stand and holds. The patch is taken as it lies without this rule, so every block
     * of it gets the same answer. One too wide to look at whole stays firm.
     */
    private boolean warned(int x, int y, int z) {
        List<int[]> patch = new ArrayList<>();
        patch.add(new int[] {x, y, z});
        int[] low = {x, y, z}, high = {x, y, z};
        List<int[]> beside = new ArrayList<>();
        for (int i = 0; i < patch.size(); i++) {
            int[] at = patch.get(i);
            for (int side = 0; side < 4; side++) {
                int sx = at[0] + (side - 1) % 2, sz = at[2] + (side - 2) % 2;
                for (int sy = at[1] + 1; sy >= at[1] - 1; sy--) {
                    if (!stands(sx, sy, sz)) continue;
                    int thick = thickness(sx, sy, sz);
                    if (!gives(sx, sy, sz, thick)) {
                        beside.add(new int[] {sx, sy, sz});
                    } else if (cell(sx, land(sx, sy - thick, sz), sz) == CaveType.LAVA) {
                        int[] next = {sx, sy, sz};
                        if (patch.stream().anyMatch(other -> Arrays.equals(other, next))) continue;
                        for (int k = 0; k < 3; k++) {
                            low[k] = Math.min(low[k], next[k]);
                            high[k] = Math.max(high[k], next[k]);
                            if (high[k] - low[k] > widest) return false;
                        }
                        patch.add(next);
                    }
                }
            }
        }
        for (int[] block : patch)
            for (int dz = -settings.window; dz <= settings.window; dz++)
                for (int dx = -settings.window; dx <= settings.window; dx++) {
                    int foot = hole(block[0] + dx, block[1], block[2] + dz);
                    if (foot > block[1]) continue;
                    for (int[] from : beside)
                        if (sees(from, block[0] + dx, foot, block[2] + dz)) return true;
                }
        return false;
    }

    /** How thick the floor whose highest block is (x, y, z) is, at most one more than a weak one. */
    private int thickness(int x, int y, int z) {
        int thick = 1;
        while (thick <= settings.thickness && !open(x, y - thick, z)) thick++;
        return thick;
    }

    /** Whether the top of the block (x, y, z) shows to a player who stands on another. */
    private boolean sees(int[] from, int x, int y, int z) {
        for (int eye = 0; eye < 5; eye++)
            for (int spot = 0; spot < 5; spot++)
                if (clear(
                        from[0] + spotX(eye),
                        from[1] + 1 + EYES,
                        from[2] + spotZ(eye),
                        x + spotX(spot),
                        y + 1,
                        z + spotZ(spot))) return true;
        return false;
    }

    /** The middle of a block's top and four places just within its corners. */
    private static double spotX(int spot) {
        return spot == 0 ? 0.5 : (spot & 1) == 0 ? LEAN : 1 - LEAN;
    }

    private static double spotZ(int spot) {
        return spot == 0 ? 0.5 : spot < 3 ? LEAN : 1 - LEAN;
    }

    /** Whether only open cells lie between a point and one on top of a block below it. */
    private boolean clear(double fromX, double fromY, double fromZ, double toX, int y, double toZ) {
        double wayX = toX - fromX, wayY = y - fromY, wayZ = toZ - fromZ;
        int cx = (int) Math.floor(fromX), cy = (int) Math.floor(fromY);
        int cz = (int) Math.floor(fromZ);
        int x = (int) Math.floor(toX), z = (int) Math.floor(toZ);
        while (cx != x || cy != y || cz != z) {
            if (!open(cx, cy, cz)) return false;
            // How far along the way the next cell of each axis begins.
            double nextX = next(cx, fromX, wayX), nextZ = next(cz, fromZ, wayZ);
            double nextY = (cy - fromY) / wayY;
            if (nextY <= nextX && nextY <= nextZ) cy--;
            else if (nextX <= nextZ) cx += wayX > 0 ? 1 : -1;
            else cz += wayZ > 0 ? 1 : -1;
        }
        return open(x, y, z);
    }

    private static double next(int cell, double from, double way) {
        if (way == 0) return Double.POSITIVE_INFINITY;
        return ((way > 0 ? cell + 1 : cell) - from) / way;
    }

    /** Whether the ceiling block (x, y, z), if it is one, lies in a weak patch. */
    private boolean ceiling(int x, int y, int z) {
        if (cell(x, y - 1, z) != CaveType.AIR) return false;
        int at = level(y);
        if (!settings.levels[at].ceiling.holds(ceilingSeed[at], x, y, z)) return false;
        byte own = cell(x, y, z);
        if (own == CaveType.LINING || own == CaveType.BEAM || own == CaveType.UNSTABLE)
            return false;
        for (int i = 2; i <= settings.room; i++)
            if (cell(x, y - i, z) != CaveType.AIR) return false;
        // What lies above the deep caves is not known here, so rock is not taken for granted there.
        if (y + settings.rock > TOP) return false;
        for (int i = 1; i < settings.rock; i++) if (open(x, y + i, z)) return false;
        // Rock along the walls stays, which is the way round.
        for (int dz = -settings.rim; dz <= settings.rim; dz++)
            for (int dx = -settings.rim; dx <= settings.rim; dx++)
                if (cell(x + dx, y - 2, z + dz) != CaveType.AIR
                        || cell(x + dx, y - 3, z + dz) != CaveType.AIR) return false;
        return host(x, y, z) && !atShaft(x, y, z);
    }

    /**
     * Whether the realm's rock at a block has an unstable version. The crust's own rock, mixed in
     * just below its floor, counts as none.
     */
    private boolean host(int x, int y, int z) {
        byte own = cell(x, y, z);
        if (own == CaveType.LINING || own == CaveType.BEAM) return false;
        realms.tops(x, z, tops);
        TerrainBlock rock = realms.block(x, y, z, tops, null);
        return rock != null && settings.rocks.contains(rock);
    }

    /** Whether a block belongs to a great shaft's surroundings, or could drop a player into it. */
    private boolean atShaft(int x, int y, int z) {
        return shafts.near(x, y, z, settings.deepest);
    }
}
