package cc.orthrus.riven.worldgen;

import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Finished plans of one kind, shared by every thread that carves the caves of one world. A plan is
 * kept under what it is planned from, a number and a place, and never changes once it is here.
 *
 * <p>Nothing here waits. A thread that misses plans for itself, outside any lock, and offers the
 * result, so a plan may ask for other plans while it is made. When two threads plan the same thing
 * at once, the second takes the first's if it finds it; in a set already full each may store and
 * use its own. The copies are equal, so this only pushes out one more old plan. The number of plans
 * is fixed: a full set of {@link #WAYS} drops its oldest, which is only planned again.
 */
class SharedPlans<T> {
    /** Places a plan may lie in; those round one cube then do not push each other out. */
    private static final int WAYS = 4;

    private record Entry<T>(long id, int x, int z, T plan) {
        boolean is(long id, int x, int z) {
            return this.x == x && this.z == z && this.id == id;
        }
    }

    private final AtomicReferenceArray<Entry<T>> entries;

    /** How many plans each full set has dropped, which tells its oldest. */
    private final AtomicIntegerArray dropped;

    /** Room for this many plans, a power of two and at least {@link #WAYS}. */
    SharedPlans(int capacity) {
        if (capacity < WAYS || Integer.bitCount(capacity) != 1)
            throw new IllegalArgumentException("Not a power of two from 4 up: " + capacity);
        entries = new AtomicReferenceArray<>(capacity);
        dropped = new AtomicIntegerArray(capacity / WAYS);
    }

    /** The plan kept under a key, or null. */
    T get(long id, int x, int z) {
        int first = set(id, x, z) * WAYS;
        for (int way = 0; way < WAYS; way++) {
            Entry<T> entry = entries.get(first + way);
            // A set fills from its first place on and never empties.
            if (entry == null) return null;
            if (entry.is(id, x, z)) return entry.plan;
        }
        return null;
    }

    /** Offers a finished plan. Returns the one to use: this one, or an equal one kept before. */
    T keep(long id, int x, int z, T plan) {
        int set = set(id, x, z), first = set * WAYS;
        Entry<T> mine = new Entry<>(id, x, z, plan);
        for (int way = 0; way < WAYS; way++) {
            Entry<T> entry = entries.get(first + way);
            if (entry == null) entry = entries.compareAndExchange(first + way, null, mine);
            if (entry == null) return plan;
            if (entry.is(id, x, z)) return entry.plan;
        }
        entries.set(first + (dropped.getAndIncrement(set) & WAYS - 1), mine);
        return plan;
    }

    private int set(long id, int x, int z) {
        return (int) SeededNoise.cell(id, x, z) & dropped.length() - 1;
    }
}
