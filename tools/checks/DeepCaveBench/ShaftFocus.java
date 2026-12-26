package cc.orthrus.riven.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Where the bench looks for great shafts, and what it reports of the one it finds. */
final class ShaftFocus {
    private static final int WORLD = 32768;

    private ShaftFocus() {}

    /** The shaft nearest the world's origin, after the signpost check. */
    static CaveCandidate.Focus of(long seed) {
        int checked = checkSignpost(seed);
        GreatShafts.Shafts shafts = new GreatShafts.Shafts(new CavePlans(seed));
        GreatShafts.Plan best = null;
        int count = 0, reach = WORLD / 2 / GreatShafts.CELL + 1;
        for (int cz = -reach; cz <= reach; cz++)
            for (int cx = -reach; cx <= reach; cx++) {
                GreatShafts.Plan p = shafts.plan(0, cx, cz);
                if (!p.present) continue;
                if (Math.abs(p.x) < WORLD / 2 && Math.abs(p.z) < WORLD / 2) count++;
                if (best == null || StrictMath.hypot(p.x, p.z) < StrictMath.hypot(best.x, best.z))
                    best = p;
            }
        int boundary = best.boundary;
        String note =
                format(
                                "seed %d: %d shafts at Y %d in a world of %d x %d; signpost check passed at"
                                        + " %d points%n",
                                seed, count, boundary, WORLD, WORLD, checked)
                        + describe(shafts, best);
        // The axis leans, so the cuts go through it half way up rather than at the border.
        int middle = (best.top + best.foot) / 2;
        return new CaveCandidate.Focus(
                (int) Math.floor(shafts.axisX(best, middle)),
                (int) Math.floor(shafts.axisZ(best, middle)),
                boundary - 144,
                boundary + 208,
                note);
    }

    private static String format(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }

    /** One shaft's measures, the widths taken from the cells it carves. */
    private static String describe(GreatShafts.Shafts shafts, GreatShafts.Plan p) {
        StringBuilder gaps = new StringBuilder();
        for (int i = 1; i < p.ledges; i++)
            gaps.append(' ').append(p.ledgeY[i - 1] - p.ledgeDrop[i - 1] - p.ledgeY[i]);
        return format(
                "  shaft at (%d, %d): Y %d to %d, %d tall, %d above the border and %d below;"
                        + " neck radius %.1f%n"
                        + "  width as carved: %.0f across at Y %d, %.0f at Y %d, %.0f at Y %d%n"
                        + "  %d ledges, %d left out of %d, gaps from one to the next:%s; %d from the"
                        + " last to the cone's top%n"
                        + "  chamber half-length %.0f, height %.0f, cone %.0f high",
                (int) Math.floor(p.x),
                (int) Math.floor(p.z),
                p.foot,
                p.top,
                p.top - p.foot,
                p.top - p.boundary,
                p.boundary - p.foot,
                p.neck,
                width(shafts, p, p.top - 30),
                p.top - 30,
                width(shafts, p, p.boundary),
                p.boundary,
                width(shafts, p, p.chamberTop + 6),
                p.chamberTop + 6,
                p.ledges,
                p.left,
                p.ledges + p.left,
                gaps,
                p.ledgeY[p.ledges - 1] - p.ledgeDrop[p.ledges - 1] - (p.foot + (int) p.cone),
                p.length,
                p.height,
                p.cone);
    }

    /**
     * The signpost against a search of many more cells, at points scattered over several of them
     * and on their borders, asked forwards, backwards and of fresh carvers. Returns the points.
     */
    private static int checkSignpost(long seed) {
        Random random = new Random(seed);
        List<int[]> points = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            int x = random.nextInt(8 * GreatShafts.CELL) - 4 * GreatShafts.CELL,
                    z = random.nextInt(8 * GreatShafts.CELL) - 4 * GreatShafts.CELL;
            points.add(new int[] {x, z});
            points.add(
                    new int[] {Math.floorDiv(x, GreatShafts.CELL) * GreatShafts.CELL - (i & 1), z});
        }
        GreatShafts.Shafts warm = new GreatShafts.Shafts(new CavePlans(seed)),
                every = new GreatShafts.Shafts(new CavePlans(seed));
        List<GreatShafts.Nearest> answers = new ArrayList<>();
        for (int[] at : points) {
            GreatShafts.Nearest expected = null;
            for (int cz = -6; cz <= 6; cz++)
                for (int cx = -6; cx <= 6; cx++) {
                    GreatShafts.Plan p = every.plan(0, cx, cz);
                    if (!p.present) continue;
                    double d = StrictMath.hypot(p.x - at[0], p.z - at[1]);
                    if (d <= GreatShafts.CELL && (expected == null || d < expected.distance()))
                        expected = new GreatShafts.Nearest(p.x, p.z, p.foot, p.top, d);
                }
            GreatShafts.Nearest got = warm.nearest(at[0], at[1]);
            if (got == null ? expected != null : !got.equals(expected))
                throw new IllegalStateException(
                        "signpost at " + at[0] + ", " + at[1] + ": " + got + ", not " + expected);
            answers.add(got);
        }
        for (int i = points.size() - 1; i >= 0; i--) {
            int[] at = points.get(i);
            GreatShafts.Shafts asked =
                    i % 50 == 0 ? new GreatShafts.Shafts(new CavePlans(seed)) : warm;
            GreatShafts.Nearest got = asked.nearest(at[0], at[1]);
            if (got == null ? answers.get(i) != null : !got.equals(answers.get(i)))
                throw new IllegalStateException("signpost depends on what was asked before");
        }
        return points.size();
    }

    /** Blocks across the circle that holds as many open cells as the shaft's slice at y. */
    private static double width(GreatShafts.Shafts shafts, GreatShafts.Plan p, int y) {
        byte[] box = new byte[CaveType.CELLS];
        int cells = 0, span = 5;
        int bx = Math.floorDiv((int) shafts.axisX(p, y), CaveType.EDGE),
                bz = Math.floorDiv((int) shafts.axisZ(p, y), CaveType.EDGE);
        for (int z = bz - span; z <= bz + span; z++)
            for (int x = bx - span; x <= bx + span; x++) {
                Arrays.fill(box, CaveType.ROCK);
                shafts.shaft(p, x * CaveType.EDGE, y, z * CaveType.EDGE, box);
                for (int i = 0; i < CaveType.EDGE * CaveType.EDGE; i++)
                    if (box[i] == CaveType.AIR) cells++;
            }
        return 2 * StrictMath.sqrt(cells / StrictMath.PI);
    }
}
