package com.geoforge.core.model;

import java.util.ArrayDeque;
import java.util.HashMap;

/** The colours (yellow, orange, grey as bytes) each chunk section was last built with. One thread. */
public final class SectionColours {
    /** Of 255: a change of a 32nd. */
    public static final int SEEN = 8;
    /** Ticks until a section is marked a second time. */
    public static final int WAIT = 40;
    public static final long NONE = Long.MIN_VALUE;

    private final HashMap<Long, Integer> built = new HashMap<>();
    private final ArrayDeque<long[]> twice = new ArrayDeque<>();    // section, tick
    private boolean sure = true;

    public void reset() { built.clear(); twice.clear(); sure = true; }

    /** The date moves on. {@code finished}: every section has been looked at since it did last, so one without a record was drawn after that, in the colour of the step before. */
    public void change(boolean finished) { sure = finished; }

    /** True if the section must be built again. {@code before}: its colour in the step before, for sections not seen yet; {@code now}: its colour from here on. */
    public boolean look(long key, int before, int now, long tick) {
        Integer was = built.get(key);
        boolean first = was == null;
        if (first && sure) was = before;
        if (was != null && !differs(was, now)) {
            if (first) built.put(key, was);
            return false;
        }
        built.put(key, now);
        // its first build may be under way with the old date, and Sodium ignores a mark until that is done
        if (first) twice.add(new long[]{key, tick + WAIT});
        return true;
    }

    /** A section to mark once more by now, or NONE. */
    public long again(long tick) { return twice.isEmpty() || twice.peek()[1] > tick ? NONE : twice.poll()[0]; }

    public void forget(long key) { built.remove(key); }

    private static boolean differs(int a, int b) {
        for (int k = 0; k <= 16; k += 8) if (Math.abs((a >> k & 255) - (b >> k & 255)) >= SEEN) return true;
        return false;
    }
}
