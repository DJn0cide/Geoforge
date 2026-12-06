package com.geoforge.core.math;

/** Deterministic integer hashing (SplitMix64 finaliser). No platform-dependent operations. */
public final class Hash {
    private Hash() {}

    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    public static long hash(long seed, long a) {
        return mix(seed ^ mix(a * 0x9E3779B97F4A7C15L));
    }

    public static long hash(long seed, int x, int z) {
        return mix(seed ^ mix(x * 0x9E3779B97F4A7C15L ^ (z * 0xC2B2AE3D27D4EB4FL + 0x165667B19E3779F9L)));
    }

    public static long hash(long seed, int x, int y, int z) {
        return mix(seed ^ mix(x * 0x9E3779B97F4A7C15L ^ (y * 0xD6E8FEB86659FD93L) ^ (z * 0xC2B2AE3D27D4EB4FL + 0x165667B19E3779F9L)));
    }

    /** Uniform double in [0,1). */
    public static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Uniform double in [-1,1). */
    public static double signed(long h) {
        return unit(h) * 2.0 - 1.0;
    }

    /** Deterministic sequential RNG (SplitMix64). Not thread-safe; create one per use. */
    public static final class Rng {
        private long state;

        public Rng(long seed) { this.state = mix(seed ^ 0x5DEECE66DL); }

        public long nextLong() {
            state += 0x9E3779B97F4A7C15L;
            return mix(state);
        }

        public double nextDouble() { return unit(nextLong()); }

        public double range(double lo, double hi) { return lo + (hi - lo) * nextDouble(); }

        public int nextInt(int bound) { return (int) ((nextLong() >>> 33) % bound); }
    }
}
