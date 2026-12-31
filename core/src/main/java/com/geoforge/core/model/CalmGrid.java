package com.geoforge.core.model;

import java.util.HashMap;
import java.util.Map;

/**
 * How high waves may get around what stands in the sea or on it: cells of 8 blocks, four a chunk, from the planet and from the chunks that are loaded. What is calm calms its neighbours: a full sea begins
 * 24 blocks farther. Changes are eased, nothing jumps when somebody builds. Physics and picture both ask here. One thread.
 */
public final class CalmGrid {
    public static final int CELL = 8;
    /** Blocks of height a limit may rise a block of way, and a second. */
    private static final double RISE = 0.625, EASE = 1.5;
    /** Cells whose neighbours can matter: the highest limit over what it rises a cell, and one more, for things reach into the cell beside theirs. */
    private static final int REACH = 4;
    /** Seconds between two looks at the same chunk, at the same neighbours; when nobody asked for so long it is as new, or gone. */
    private static final double LOOK = 5, NEIGHBOURS = 1, GAP = 2, FORGET = 30;
    private static final int LOOKS = 4;

    public interface Ground {
        /** Writes the limits of a chunk's four cells (x first) from its blocks; false: it is not loaded. */
        boolean look(int chunkX, int chunkZ, float[] own);
        /** The same from the planet alone. */
        void planet(int chunkX, int chunkZ, float[] own);
    }

    private static final class Chunk {
        final float[] own = new float[4], goal = new float[4], shown = new float[4];
        double lookAt = Double.NEGATIVE_INFINITY, goalAt = Double.NEGATIVE_INFINITY, asked = Double.NEGATIVE_INFINITY, used;
        boolean seen;
    }

    private final Ground ground;
    private final Map<Long, Chunk> chunks = new HashMap<>();
    private final float[] around = new float[(2 * REACH + 2) * (2 * REACH + 2)];
    private double now, swept;
    private int left;

    public CalmGrid(Ground ground) { this.ground = ground; }

    /** Any clock that runs on, seconds: once a tick or frame, before anything is asked. */
    public void moment(double seconds) {
        now = seconds;
        left = LOOKS;
        if (Math.abs(now - swept) < FORGET) return;
        swept = now;
        chunks.values().removeIf(c -> now - c.used > FORGET);
    }

    private Chunk known(int cx, int cz) {
        Chunk c = chunks.computeIfAbsent((long) cx << 32 | cz & 0xFFFFFFFFL, k -> { Chunk n = new Chunk(); ground.planet(cx, cz, n.own); return n; });
        c.used = now;
        if (now >= c.lookAt && left > 0) {
            boolean there = ground.look(cx, cz, c.own);
            if (there) left--;
            else if (c.seen) ground.planet(cx, cz, c.own);
            c.seen = there;
            c.lookAt = now + (there ? LOOK + (cx * 31 + cz & 7) * 0.1 : NEIGHBOURS);
        }
        return c;
    }

    private Chunk asked(int cx, int cz) {
        Chunk c = known(cx, cz);
        if (c.asked == now) return c;
        if (now >= c.goalAt) {
            goal(c, cx, cz);
            c.goalAt = now + NEIGHBOURS;
        }
        double past = now - c.asked;
        for (int i = 0; i < 4; i++) {
            float most = (float) (EASE * past);
            c.shown[i] = past > GAP || past < 0 ? c.goal[i] : c.shown[i] + Math.max(-most, Math.min(most, c.goal[i] - c.shown[i]));
        }
        c.asked = now;
        return c;
    }

    /** The lowest of all limits around with what they may rise on the way here; what is calm reaches into the cells beside it. */
    private void goal(Chunk c, int cx, int cz) {
        int side = 2 * REACH + 2;
        for (int j = -REACH / 2; j <= REACH / 2; j++) for (int i = -REACH / 2; i <= REACH / 2; i++) {
            float[] own = known(cx + i, cz + j).own;
            for (int q = 0; q < 4; q++) around[(2 * j + REACH + (q >> 1)) * side + 2 * i + REACH + (q & 1)] = own[q];
        }
        for (int q = 0; q < 4; q++) {
            double least = Double.MAX_VALUE;
            for (int j = -REACH; j <= REACH; j++) for (int i = -REACH; i <= REACH; i++) {
                float v = around[(j + REACH + (q >> 1)) * side + i + REACH + (q & 1)];
                int a = Math.abs(i), b = Math.abs(j);
                if (v <= 0) { a = Math.max(0, a - 1); b = Math.max(0, b - 1); }
                least = Math.min(least, v + CELL * RISE * (Math.max(a, b) + 0.41421 * Math.min(a, b)));
            }
            c.goal[q] = (float) least;
        }
    }

    /** The limit in the middle of a cell, trough to crest. */
    public float cell(int x, int z) { return asked(x >> 1, z >> 1).shown[(z & 1) * 2 + (x & 1)]; }

    /** The limit at a place. */
    public double at(double x, double z) {
        double u = x / CELL - 0.5, v = z / CELL - 0.5;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double fu = u - i, fv = v - j;
        return (cell(i, j) * (1 - fu) + cell(i + 1, j) * fu) * (1 - fv) + (cell(i, j + 1) * (1 - fu) + cell(i + 1, j + 1) * fu) * fv;
    }
}
