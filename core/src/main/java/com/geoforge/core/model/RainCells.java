package com.geoforge.core.model;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Rain and storm of each cell of 64 x 64 blocks as the weather says them for its middle, asked once in {@link #RENEW} seconds: the game asks for single blocks, thousands of times a tick.
 * The same question has the same answer on every machine. Any thread.
 */
public final class RainCells {
    public static final int CELL = 64, RENEW = 10;
    /** A power of two: a server's loaded chunks are a few hundred cells. */
    private static final int SIZE = 4096;

    private record Cell(int x, int z, long turn, float rain, float storm) {}

    private final Weather weather;
    private final AtomicReferenceArray<Cell> cells = new AtomicReferenceArray<>(SIZE);

    public RainCells(Weather weather) { this.weather = weather; }

    /** How hard it rains or snows at a block, 0 to 1. seconds: {@link Weather#seconds}. */
    public float rain(int blockX, int blockZ, double seconds) { return cell(blockX, blockZ, seconds).rain; }

    /** How much of a thunderstorm stands over a block, 0 to 1. */
    public float storm(int blockX, int blockZ, double seconds) { return cell(blockX, blockZ, seconds).storm; }

    private Cell cell(int blockX, int blockZ, double seconds) {
        int x = Math.floorDiv(blockX, CELL), z = Math.floorDiv(blockZ, CELL), at = (x & 63) | (z & 63) << 6;
        long turn = (long) Math.floor(seconds / RENEW);
        Cell c = cells.get(at);
        if (c == null || c.x != x || c.z != z || c.turn != turn) {
            float[] v = new float[Weather.VALUES];
            weather.at(x * CELL + CELL / 2, z * CELL + CELL / 2, turn * RENEW, v, 0);
            cells.set(at, c = new Cell(x, z, turn, v[Weather.RAIN], v[Weather.STORM]));
        }
        return c;
    }
}
