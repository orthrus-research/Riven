package cc.orthrus.riven.worldgen;

import java.util.Arrays;

/**
 * Breccia pipes of the Upper Beneath: upright chimneys where fluid under pressure burst the rock.
 * No two have the same outline: each is drawn out along one axis, lobed, leaning and bowed, and
 * its walls are broken block by block. Rubble jammed on its way down chokes it every few blocks,
 * burst slots run out from its walls, and more rubble fills its foot. Most stand in
 * shattered provinces, where the cracks are thickest; no other type is ever looked up.
 */
final class BrecciaPipes implements CaveType {
    private static final int CELL = 144, LAYER = CollapseChambers.LAYER;
    private static final int LOWEST = CollapseChambers.WORLD_FLOOR + 6 * LAYER + 6;
    private static final int HIGHEST = CollapseChambers.TOP - 6;

    /** Chance of a pipe in a cell of middling openness, in shattered rock and elsewhere. */
    private static final double SHATTERED = 0.8, ELSEWHERE = 0.12;

    /** Radius range and the most the wall moves: by its large blocks, and by small ones on them. */
    private static final double SMALL = 4.2, LARGE = 11.5, BLOCK = 2.3, CHIP = 1.2;

    private static final double MOVE = BLOCK + CHIP;

    /** The most a jammed block's top and bottom lean, for each block off its middle. */
    private static final double TIP = 0.55;

    /** The size of the stones its top and bottom are broken into. */
    private static final double STONE = 1.9;

    /** The most a pipe is drawn out along its axis, and the depth of its two sets of lobes. */
    private static final double STRETCH = 0.55, THREE = 0.22, TWO = 0.15;

    /** How far the outline reaches past the radius at most. */
    private static final double WIDEST = (1 + STRETCH) * (1 + THREE + TWO);

    private static final double LEAN = 0.18, BOW = 3;

    /**
     * Jams of rubble lie over each other with GAP to SPREAD open rows between them, never fewer, and
     * leave some blocks free on one side, WAY of them where the pipe is wide enough: so a way leads
     * round each and none seals a pipe.
     */
    private static final int GAP = 2, SPREAD = 6;

    private static final double WAY = 3;

    /** A jam that leaves no drop deeper than this is taken at once; a fall of 23 kills. */
    private static final int DROP = 15;

    /** How much deeper than past a jam a drop may be under it, where few ledges are to fall from. */
    private static final int UNDER = 5;

    /** The sides tried for a jam, and those tried while the best still leaves a drop near deadly. */
    private static final int TRIES = 24;

    private static final int MORE = 120;

    /** The longest a burst slot runs past the wall, and how far into it the jams reach. */
    private static final double SLOT = 57, MOUTH = 5;

    /** Stands for a jammed block of rock while the pipes of a box are carved. */
    private static final byte JAMMED = 64;

    /** The most a slot curves aside, for each block of its length, and the most it kinks. */
    private static final double CURVE = 0.45, KINK = 4;

    /**
     * A burst slot: its heading, the height of its middle at the wall, its size, and how its path
     * leaves the straight line: shifted off the centre, curving away, and kinked to and fro.
     */
    record Slot(
            double x,
            double z,
            double y,
            double rise,
            double length,
            double wide,
            double high,
            double shift,
            double curve,
            double kink,
            double period) {}

    /**
     * One pipe. (ax, az) is the axis it is drawn out along by stretch, three and two the depths of
     * its lobes; (dx, dz) its lean for each block up and (bx, bz) the bow of its middle. fill
     * is the depth of the rubble at its foot in radii, slope its tilt. at holds the jam of each row
     * over the foot, or -1.
     */
    record Pipe(
            boolean present,
            double x,
            double z,
            double r,
            double ax,
            double az,
            double stretch,
            double three,
            double two,
            double dx,
            double dz,
            double bx,
            double bz,
            int foot,
            int top,
            double fill,
            double slope,
            Slot[] slots,
            Jam[] jams,
            byte[] at,
            long hash) {
        /** The axis at a height. */
        double axisX(int y) {
            return x + (y - (foot + top) / 2.0) * dx + StrictMath.sin(StrictMath.PI * up(y)) * bx;
        }

        double axisZ(int y) {
            return z + (y - (foot + top) / 2.0) * dz + StrictMath.sin(StrictMath.PI * up(y)) * bz;
        }

        private double up(int y) {
            return (double) (y - foot) / (top - foot);
        }

        /** The mean radius at a height: a bell at the foot, narrower toward the top. */
        double radius(int y) {
            return r * (1.1 - 0.5 * up(y) + 0.6 * Math.max(0, 1 - (y - foot) / (1.8 * r)));
        }

        /** The outline's distance in the direction (dx, dz) of length d: drawn out, then lobed. */
        double rim(double radius, double dx, double dz, double d) {
            double u = (dx * ax + dz * az) / d, v = (dz * ax - dx * az) / d;
            double oval =
                    1 / StrictMath.sqrt(u * u / (stretch * stretch) + v * v * stretch * stretch);
            return radius * oval * (1 + three * (4 * u * u * u - 3 * u) + two * 2 * u * v);
        }
    }

    /**
     * Rubble jammed across a pipe from one side, as far as edge from the axis. It is made of whole
     * blocks, wide on average, that share core rows from low up; each reaches down and up from
     * there unevenly, by its own measure, lean and broken stones, and follows the tilt. (x, z) is
     * the axis at its height.
     */
    record Jam(
            double wx,
            double wz,
            double x,
            double z,
            double edge,
            double radius,
            double wide,
            int low,
            int core,
            int down,
            int up,
            double tilt,
            long hash) {
        int bottom() {
            return low - down - (tilt == 0 ? 0 : 1);
        }

        int top() {
            return low + core + up + (tilt == 0 ? 0 : 1);
        }

        /** The highest its underside gets. */
        int roof() {
            return low + (tilt == 0 ? 0 : 1);
        }

        private double along(double atX, double atZ) {
            return (atX - x) * wx + (atZ - z) * wz;
        }

        /** Whether one of its blocks, then the one last looked up, holds a column. */
        boolean holds(Jagged jagged, double atX, double atZ) {
            // A block's centre is never further off than its own size.
            if (along(atX, atZ) <= edge - 0.9 * wide) return false;
            jagged.block(hash, atX, atZ, wide, 0.8 * wide);
            return along(jagged.u, jagged.v) > edge;
        }
    }

    @Override
    public Carver open(CavePlans shared) {
        long worldSeed = shared.seed;
        long seed = SeededNoise.mix(worldSeed ^ 0x425245434349414cL);
        SeededNoise openness = CollapseChambers.opennessField(worldSeed);
        Provinces provinces = new Provinces(worldSeed);
        Jagged jagged = new Jagged();
        SharedPlans<Pipe> pipes = shared.pipes;
        Fill fill = new Fill();
        return (x, y, z, out) -> {
            Arrays.fill(out, ROCK);
            if (y >= HIGHEST || y + EDGE <= LOWEST) return;
            int cx = Math.floorDiv(x + EDGE / 2, CELL), cz = Math.floorDiv(z + EDGE / 2, CELL);
            for (int b = cz - 1; b <= cz + 1; b++)
                for (int a = cx - 1; a <= cx + 1; a++) {
                    Pipe p = pipes.get(0, a, b);
                    if (p == null)
                        p = pipes.keep(0, a, b, plan(seed, openness, provinces, jagged, a, b));
                    if (p.present && y < p.top && y + EDGE > p.foot)
                        carve(p, jagged, fill, x, y, z, out);
                }
            for (int i = 0; i < out.length; i++) if (out[i] == JAMMED) out[i] = ROCK;
        };
    }

    /**
     * A pipe's centre lies in its own cell. It reaches from there, sideways, at most: the outline,
     * 1.7 x 11.5 x {@link #WIDEST} = 41.6, and a moved block 3.5; or a slot, at most 41.6 + 57 = 98.6
     * along its heading and 0.8 x 11.5 + 0.45 x 57 + 4 + 4.8 = 43.7 aside, 107.9 in all; and on
     * either the lean, 0.18 x 211 / 2 = 19, and the bow 3. That is 130, inside the cell of 144 less half
     * a box, so the 3 x 3 cells round a box hold every pipe that meets it.
     */
    private static Pipe plan(
            long seed, SeededNoise field, Provinces provinces, Jagged jagged, int cx, int cz) {
        long h = SeededNoise.cell(seed, cx, cz);
        CollapseChambers.Draw d = new CollapseChambers.Draw(h);
        double x = (cx + d.next()) * CELL, z = (cz + d.next()) * CELL;
        double chance = provinces.at(6, x, z) == Provinces.SHATTERED ? SHATTERED : ELSEWHERE;
        boolean present = d.next() < chance * CollapseChambers.openness(field, x, z);
        double r = Math.min(LARGE, SMALL * StrictMath.pow(1 - d.next(), -0.5));
        // Wide pipes are tall ones.
        int height = (int) (d.between(70, 130) + 7 * r);
        int foot = LOWEST + (int) (d.next() * (HIGHEST - LOWEST - height));
        double axis = d.between(0, 2 * StrictMath.PI), stretch = 1 + d.between(0, STRETCH);
        double three = d.between(-THREE, THREE), two = d.between(-TWO, TWO);
        double turn = d.between(0, 2 * StrictMath.PI), lean = d.between(0, LEAN);
        double bend = d.between(0, 2 * StrictMath.PI), bow = d.between(0, BOW);
        double fill = d.between(0.15, 1.5), slope = d.between(-0.35, 0.35);
        Slot[] slots = new Slot[present ? 1 + (int) (d.next() * 4) : 0];
        for (int i = 0; i < slots.length; i++) {
            double heading = d.between(0, 2 * StrictMath.PI);
            double height0 = d.between(foot + 8, foot + height - 8), rise = d.between(-0.2, 0.2);
            // Most slots are short; a few run far.
            double far = d.next(), length = 8 + (SLOT - 8) * far * far;
            slots[i] =
                    new Slot(
                            StrictMath.cos(heading),
                            StrictMath.sin(heading),
                            height0,
                            rise,
                            length,
                            d.between(1, 3.2),
                            d.between(2, 4.5),
                            d.between(-0.8, 0.8) * r,
                            d.between(-CURVE, CURVE),
                            d.between(1, KINK),
                            d.between(9, 24));
        }
        Jam[] jams = new Jam[present ? height / (GAP + 1) + 1 : 0];
        byte[] at = new byte[present ? height : 0];
        Pipe p =
                new Pipe(
                        present,
                        x,
                        z,
                        r,
                        StrictMath.cos(axis),
                        StrictMath.sin(axis),
                        stretch,
                        three,
                        two,
                        lean * StrictMath.cos(turn),
                        lean * StrictMath.sin(turn),
                        bow * StrictMath.cos(bend),
                        bow * StrictMath.sin(bend),
                        foot,
                        foot + height,
                        fill,
                        slope,
                        slots,
                        jams,
                        at,
                        h);
        if (present) jam(p, jagged);
        return p;
    }

    /**
     * Fills a pipe with jams from the foot up. Each lies on a side that leaves no long drop under
     * it, or on the best of those tried, so no two pipes are choked alike and none has a fall that
     * kills. Drops are looked up in every column, by the rule that carves.
     */
    private static void jam(Pipe p, Jagged jagged) {
        CollapseChambers.Draw d = new CollapseChambers.Draw(SeededNoise.mix(p.hash ^ 0x4a414dL));
        Arrays.fill(p.at, (byte) -1);
        int count = 0, y = p.foot + (int) Math.max(3, p.fill * p.r);
        // Where a fall down each column would end so far, over all the pipe reaches.
        double span = 1.7 * p.r * WIDEST + MOVE;
        double half = (p.top - p.foot) / 2.0;
        int west = (int) Math.floor(p.x - half * Math.abs(p.dx) - Math.abs(p.bx) - span);
        int north = (int) Math.floor(p.z - half * Math.abs(p.dz) - Math.abs(p.bz) - span);
        int across = (int) Math.ceil(2 * (p.x - west)) + 2;
        int[] ground = new int[across * ((int) Math.ceil(2 * (p.z - north)) + 2)];
        for (int i = 0; i < ground.length; i++) {
            int bx = west + i % across, bz = north + i / across;
            double fill = heap(p, bx + 0.5 - p.axisX(p.foot), bz + 0.5 - p.axisZ(p.foot), bx, bz);
            ground[i] = p.foot + (int) Math.max(0, fill);
        }
        while (true) {
            double thin = d.next();
            int core = 1 + (int) (2.5 * thin * thin), down = 1 + (int) (3.4 * d.next());
            int up = 1 + (int) (2.8 * d.next());
            double tilt = d.next() < 0.6 ? d.between(-1.4, 1.4) : 0;
            if (tilt != 0) core = Math.max(2, core);
            double free = d.next();
            int bottom = y + GAP + (int) ((SPREAD - GAP + 1) * free * free);
            int low = bottom + down + (tilt == 0 ? 0 : 1);
            if (low + core + up + 1 >= p.top) {
                // Under the roof a thin one still breaks the fall.
                core = up = 1;
                down = 0;
                tilt = 0;
                low = y + GAP;
                if (low + 1 + GAP >= p.top) return;
            }
            double x = p.axisX(low), z = p.axisZ(low), radius = p.radius(low);
            double most = radius * WIDEST + MOUTH;
            int side = 2 * (int) Math.ceil(most) + 2, n = 0;
            double[] atX = new double[side * side], atZ = new double[side * side];
            int[] land = new int[side * side];
            for (int i = 0; i < ground.length; i++) {
                double dx = west + i % across + 0.5 - x, dz = north + i / across + 0.5 - z;
                double square = dx * dx + dz * dz;
                if (square >= most * most) {
                    ground[i] = low;
                    continue;
                }
                double away = Math.max(0.1, StrictMath.sqrt(square));
                double rim = p.rim(radius, dx, dz, away);
                if (away > rim + MOVE) {
                    // The wall ends the fall, unless a slot has burst it open there.
                    boolean burst = false;
                    if (away < rim + MOUTH)
                        for (Slot s : p.slots) burst |= slotted(p, s, jagged, rim, dx, dz, low);
                    if (!burst) {
                        ground[i] = low;
                        continue;
                    }
                }
                atX[n] = x + dx;
                atZ[n] = z + dz;
                land[n++] = ground[i];
            }
            // The deepest first, so a bad side is dropped after a few columns.
            long[] order = new long[n];
            for (int k = 0; k < n; k++) order[k] = (long) land[k] << 32 | k;
            Arrays.sort(order);
            int deep = (int) order[0];
            double aim = StrictMath.atan2(atZ[deep] - z, atX[deep] - x);
            Jam best = null;
            int least = Integer.MAX_VALUE;
            for (int i = 0; i < (least > DROP + 2 ? MORE : TRIES) && least > DROP; i++) {
                // Any side at first, then over the deepest column, then low and choking all but the
                // way.
                double angle =
                        i < 4
                                ? d.between(0, 2 * StrictMath.PI)
                                : aim + d.between(-0.9, 0.9) * (i < TRIES ? 1 : 2);
                boolean choked = i >= 9, last = i >= 17;
                if (choked) {
                    core = Math.min(core, 2);
                    down = Math.min(down, 1);
                    up = Math.min(up, 1);
                    if (last) {
                        // Uneven on one side only, and at the very last on neither.
                        core = 1;
                        down = i < TRIES ? i & 1 : 0;
                        up = i < TRIES ? 1 - down : 0;
                        tilt = 0;
                    }
                    low = y + GAP + down + (tilt == 0 ? 0 : 1);
                }
                // Over the deepest column no side does better than to cover it.
                if (i >= TRIES && least <= low - land[deep] - UNDER) break;
                double wx = StrictMath.cos(angle), wz = StrictMath.sin(angle);
                double wide = Math.max(2, Math.min(5, d.between(0.3, 0.65) * radius));
                double open = p.rim(radius, -wx, -wz, 1);
                double way = Math.min(WAY, (last ? 0.3 : 0.36) * (open + p.rim(radius, wx, wz, 1)));
                // Some jams choke most of the pipe, others are ledges.
                double edge =
                        Math.max(
                                choked ? -open : d.between(-0.6, 0.2) * open,
                                way + 0.4 * wide - open);
                Jam jam =
                        new Jam(
                                wx,
                                wz,
                                x,
                                z,
                                edge,
                                radius,
                                wide,
                                low,
                                core,
                                down,
                                up,
                                tilt,
                                SeededNoise.mix(p.hash + 31L * low));
                int worst = 0;
                for (int k = 0; k < n && worst < least; k++) {
                    int c = (int) order[k], past = jam.top() - land[c];
                    if (past <= worst) break;
                    int under = jam.roof() - land[c] - UNDER;
                    worst = Math.max(worst, jam.holds(jagged, atX[c], atZ[c]) ? under : past);
                }
                if (worst >= least) continue;
                least = worst;
                best = jam;
            }
            Arrays.fill(p.at, best.bottom() - p.foot, best.top() - p.foot, (byte) count);
            p.jams[count++] = best;
            y = best.top();
            for (int k = 0; k < n; k++)
                if (best.holds(jagged, atX[k], atZ[k]))
                    ground[
                                    ((int) Math.floor(atZ[k]) - north) * across
                                            + (int) Math.floor(atX[k])
                                            - west] =
                            best.low + best.core - (best.tilt == 0 ? 0 : 1);
        }
    }

    private static void carve(Pipe p, Jagged jagged, Fill fill, int x, int y, int z, byte[] out) {
        double wall = 1.7 * p.r * WIDEST + MOVE;
        // The pipe's own turn, so its blocks never line up with the world's axes.
        double tx = 0.6 + 0.2 * (p.hash >>> 63), tz = 0.8 - 0.2 * (p.hash >>> 63);
        Slot[] near = new Slot[p.slots.length];
        Arrays.fill(fill.of, null);
        for (int by = Math.max(y, p.foot); by < Math.min(y + EDGE, p.top); by++) {
            double px = p.axisX(by), pz = p.axisZ(by), radius = p.radius(by);
            // No direction's rim is nearer than the least or farther than the most.
            double least = radius / (1 + STRETCH) * (1 - THREE - TWO) - 0.6 * MOVE;
            double most = radius * WIDEST + MOVE;
            int slots = 0;
            for (Slot s : p.slots) {
                double reach = wall + s.length, high = s.high + 1.6;
                double rise = by - s.y - s.rise * (reach / 2);
                if (Math.abs(rise) > high + Math.abs(s.rise) * reach / 2) continue;
                double ex = px + s.x * reach, ez = pz + s.z * reach;
                double side =
                        s.wide + 1.6 + Math.abs(s.shift) + Math.abs(s.curve) * s.length + s.kink;
                if (x > Math.max(px, ex) + side || x + EDGE < Math.min(px, ex) - side) continue;
                if (z > Math.max(pz, ez) + side || z + EDGE < Math.min(pz, ez) - side) continue;
                near[slots++] = s;
            }
            if (slots == 0 && (x > px + most || x + EDGE < px - most)) continue;
            if (slots == 0 && (z > pz + most || z + EDGE < pz - most)) continue;
            int row = p.at[by - p.foot];
            Jam jam = row < 0 ? null : p.jams[row];
            double rubble = p.fill * p.r + Math.abs(p.slope) * most + 3;
            for (int lz = 0; lz < EDGE; lz++)
                for (int lx = 0; lx < EDGE; lx++) {
                    double dx = x + lx + 0.5 - px, dz = z + lz + 0.5 - pz;
                    double square = dx * dx + dz * dz;
                    if (slots == 0 && square >= most * most) continue;
                    double d = StrictMath.sqrt(square), rim = 0;
                    int at = CaveType.index(lx, by - y, lz);
                    boolean inside = d < least;
                    if (!inside) {
                        rim = p.rim(radius, dx, dz, d);
                        double moved = 0;
                        if (d > rim - 0.6 * MOVE && d < rim + MOVE) {
                            // Read on the rim, so the wall moves alike all along a direction and
                            // no broken block is left hanging in the air.
                            double qx = dx * rim / d, qz = dz * rim / d;
                            double a = qx * tx + qz * tz, c = qz * tx - qx * tz;
                            moved = BLOCK * jagged.body(p.hash, a, by, c, 6, 3);
                            // Only where the large block leaves it open do the small ones count.
                            if (d >= rim + moved - 0.6 * CHIP && d < rim + moved + CHIP)
                                moved += CHIP * jagged.body(p.hash + 2, a, by, c, 2.2, 1.7);
                        }
                        inside = d < rim + moved;
                    }
                    if (!inside) {
                        for (int k = 0; k < slots; k++)
                            if (slotted(p, near[k], jagged, rim, dx, dz, by)) {
                                // The jams run on into a slot's mouth.
                                byte cell = AIR;
                                if (jam != null && d < rim + MOUTH)
                                    cell = fill.at(jam, jagged, lz * EDGE + lx, x + lx, by, z + lz);
                                if (out[at] == ROCK) out[at] = cell;
                                break;
                            }
                        continue;
                    }
                    // Where two pipes cross, neither cuts away what jams the other.
                    if (out[at] != ROCK && out[at] != AIR) continue;
                    if (by - p.foot < rubble && by - p.foot < heap(p, dx, dz, x + lx, z + lz))
                        out[at] = RUBBLE;
                    else
                        out[at] =
                                jam == null
                                        ? AIR
                                        : fill.at(jam, jagged, lz * EDGE + lx, x + lx, by, z + lz);
                }
        }
    }

    /** How high the rubble stands over the foot in a column. */
    private static double heap(Pipe p, double dx, double dz, int bx, int bz) {
        long patch = SeededNoise.cell(p.hash, Math.floorDiv(bx, 3), Math.floorDiv(bz, 3));
        return p.fill * p.r + p.slope * (dx * p.az - dz * p.ax) + 3 * SeededNoise.unit(patch);
    }

    /** What one jam puts in the columns of a box, each worked out when first asked for. */
    private static final class Fill {
        private final Jam[] of = new Jam[CaveType.EDGE * CaveType.EDGE];
        private final int[] from = new int[of.length], to = new int[of.length];
        private final byte[] made = new byte[of.length];

        /** What the jam leaves in a cell of its rows: a block of rubble, or the way past it. */
        byte at(Jam jam, Jagged jagged, int column, int bx, int by, int bz) {
            if (of[column] != jam) {
                of[column] = jam;
                look(jam, jagged, column, bx + 0.5, bz + 0.5);
            }
            return by >= from[column] && by < to[column] ? made[column] : AIR;
        }

        private void look(Jam jam, Jagged jagged, int column, double x, double z) {
            from[column] = to[column] = 0;
            if (!jam.holds(jagged, x, z)) return;
            double along = jam.along(jagged.u, jagged.v), offX = x - jagged.u, offZ = z - jagged.v;
            long h = jagged.hash;
            double tilt = jam.tilt * Math.max(-0.7, Math.min(0.7, along / jam.radius));
            int low = jam.low + (int) Math.round(tilt);
            made[column] = (h >>> 9 & 3) == 0 ? JAMMED : RUBBLE;
            from[column] = low - reach(jagged, h + 1, jam.down, x, z, offX, offZ);
            to[column] = low + jam.core + reach(jagged, h + 2, jam.up, x, z, offX, offZ);
        }

        /**
         * How far a block reaches past its core, over or under it: it tapers off along a lean of
         * its own, and is broken into stones that reach unevenly far.
         */
        private static int reach(
                Jagged jagged, long side, int most, double x, double z, double offX, double offZ) {
            if (most == 0) return 0;
            long g = SeededNoise.mix(side);
            double lean =
                    TIP * ((g & 255) / 127.5 - 1) * offX
                            + TIP * ((g >>> 8 & 255) / 127.5 - 1) * offZ;
            jagged.block(g, x, z, STONE, STONE);
            double reach = (most + 1) * SeededNoise.unit(SeededNoise.mix(g)) + lean;
            reach += 2.4 * SeededNoise.unit(jagged.hash) - 1.2;
            return (int) Math.max(0, Math.min(most, reach));
        }
    }

    /** An uneven zigzag from -1 to 1: straight runs between bends at uneven places. */
    private static double kinked(Slot s, double along) {
        double turn = along / s.period;
        int at = (int) Math.floor(turn);
        double t = turn - at, bend = 0.25 + 0.5 * bent(s, at, 2);
        // Each run has a bend of its own, so the bends never lie at even steps.
        double a = 2 * bent(s, at, 1) - 1, b = 2 * bent(s, at + 1, 1) - 1;
        double middle = 2 * bent(s, at, 3) - 1;
        return t < bend
                ? a + (middle - a) * t / bend
                : middle + (b - middle) * (t - bend) / (1 - bend);
    }

    private static double bent(Slot s, int at, int what) {
        return SeededNoise.unit(SeededNoise.cell(Double.doubleToLongBits(s.y), at, what));
    }

    /**
     * Whether a burst slot opens a cell outside the pipe: a narrow crack running out from the wall,
     * closing toward its end, its floor climbing or dropping gently.
     */
    private static boolean slotted(
            Pipe p, Slot s, Jagged jagged, double rim, double dx, double dz, int by) {
        double along = dx * s.x + dz * s.z;
        if (along <= 0 || along >= rim + s.length) return false;
        double past = Math.max(0, along - rim) / s.length;
        double shut = 1 - 0.6 * past;
        double zigzag = s.kink * kinked(s, along);
        double off = dz * s.x - dx * s.z - s.shift - s.curve * past * past * s.length - zigzag;
        double rise = by - s.y - s.rise * along;
        double side = Math.abs(off) - s.wide * shut * (0.65 + 0.35 * kinked(s, 1.7 * along + 90)),
                over = Math.abs(rise) - s.high * shut;
        // A moved block is between 0.96 in and 1.6 out, so most cells need no noise.
        if (side >= 1.6 || over >= 1.6) return false;
        if (side < -0.96 && over < -0.96) return true;
        double move = 1.6 * jagged.body(p.hash + 1, along, by, off, 4, 3);
        return side < move && over < move;
    }
}
