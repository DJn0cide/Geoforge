package com.geoforge.core.math;

import java.util.Arrays;
import java.util.function.IntUnaryOperator;

/** Sorting whole numbers by a key without boxing them. Equal keys keep their order. */
public final class Order {
    private Order() { }

    /** The entries of ids, by their key, smallest first. */
    public static int[] by(int[] ids, IntUnaryOperator key) {
        long[] k = new long[ids.length];
        for (int q = 0; q < k.length; q++) k[q] = (long) key.applyAsInt(ids[q]) << 32 | q;
        Arrays.sort(k);
        int[] out = new int[k.length];
        for (int q = 0; q < k.length; q++) out[q] = ids[(int) k[q]];
        return out;
    }

    /** The positions 0 to v.length - 1 by their value, smallest first. No value may be below 0. */
    public static int[] of(float[] v) {
        long[] k = new long[v.length];
        for (int q = 0; q < k.length; q++) k[q] = (long) Float.floatToIntBits(v[q]) << 32 | q;
        Arrays.sort(k);
        int[] out = new int[k.length];
        for (int q = 0; q < k.length; q++) out[q] = (int) k[q];
        return out;
    }
}
