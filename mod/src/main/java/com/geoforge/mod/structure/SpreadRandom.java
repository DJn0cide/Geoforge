package com.geoforge.mod.structure;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;

/** Where in its cell a scattered structure stands. One random per thread, seeded anew for each: LODs ask millions of times, and a fresh one is five objects. */
public final class SpreadRandom {
    private SpreadRandom() {}
    private static final ThreadLocal<WorldgenRandom> RANDOM = ThreadLocal.withInitial(() -> new WorldgenRandom(new LegacyRandomSource(0L)));

    /** Cells of {@code spacing * mul} chunks with {@code separation * mul} kept free. */
    public static ChunkPos chunk(long seed, int cx, int cz, int spacing, int separation, double mul, int salt, RandomSpreadType type) {
        int sp = Math.max(2, (int) Math.round(spacing * mul));
        int n = sp - Math.max(0, Math.min(sp - 1, (int) Math.round(separation * mul)));
        int k = Math.floorDiv(cx, sp), l = Math.floorDiv(cz, sp);
        WorldgenRandom r = RANDOM.get();
        r.setLargeFeatureWithSalt(seed, k, l, salt);
        int x = type.evaluate(r, n), z = type.evaluate(r, n);
        return new ChunkPos(k * sp + x, l * sp + z);
    }
}
