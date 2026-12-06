package com.geoforge.core.model;

import java.util.Arrays;

/** Open-addressing int->int hash map (keys >= 0). Read-only use after build is thread-safe. */
public final class IntIntMap {
    private int[] keys;
    private int[] vals;
    private int size, mask;

    public IntIntMap(int expected) {
        int cap = Integer.highestOneBit(Math.max(16, expected * 2 - 1)) << 1;
        keys = new int[cap];
        vals = new int[cap];
        Arrays.fill(keys, -1);
        mask = cap - 1;
    }

    private static int slot(int k) {
        int h = k * 0x9E3779B1;
        return h ^ (h >>> 16);
    }

    public void put(int k, int v) {
        if ((size + 1) * 2 > keys.length) grow();
        int i = slot(k) & mask;
        while (keys[i] != -1 && keys[i] != k) i = (i + 1) & mask;
        if (keys[i] == -1) size++;
        keys[i] = k;
        vals[i] = v;
    }

    /** Value or {@code def} when absent. */
    public int get(int k, int def) {
        int i = slot(k) & mask;
        while (true) {
            int kk = keys[i];
            if (kk == k) return vals[i];
            if (kk == -1) return def;
            i = (i + 1) & mask;
        }
    }

    public boolean contains(int k) { return get(k, Integer.MIN_VALUE) != Integer.MIN_VALUE || hasExact(k); }

    private boolean hasExact(int k) {
        int i = slot(k) & mask;
        while (true) {
            int kk = keys[i];
            if (kk == k) return true;
            if (kk == -1) return false;
            i = (i + 1) & mask;
        }
    }

    public int size() { return size; }

    private void grow() {
        int[] ok = keys, ov = vals;
        keys = new int[ok.length * 2];
        vals = new int[ok.length * 2];
        Arrays.fill(keys, -1);
        mask = keys.length - 1;
        size = 0;
        for (int i = 0; i < ok.length; i++) if (ok[i] != -1) put(ok[i], ov[i]);
    }

    /** Entries in key order (deterministic serialisation). */
    public int[][] sortedEntries() {
        int[] ks = new int[size];
        int c = 0;
        for (int k : keys) if (k != -1) ks[c++] = k;
        Arrays.sort(ks);
        int[] vs = new int[size];
        for (int i = 0; i < size; i++) vs[i] = get(ks[i], 0);
        return new int[][]{ks, vs};
    }
}
