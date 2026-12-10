package com.geoforge.mod.mixin;

import com.geoforge.core.ore.OreProvinces;
import com.geoforge.mod.world.OreContext;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Ore provinces: scales the number of times each ore placed-feature runs in a chunk by geological richness.
 * Only active while a Geoforge chunk is being decorated (OreContext set); runs are sequential on the same
 * feature-seeded random, so the result stays deterministic.
 */
@Mixin(ChunkGenerator.class)
public abstract class OrePlacementMixin {
    @WrapOperation(method = "applyBiomeDecoration", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;placeWithBiomeCheck(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean geoforge$ores(PlacedFeature pf, WorldGenLevel level, ChunkGenerator gen, RandomSource rand, BlockPos pos, Operation<Boolean> op) {
        if (com.geoforge.mod.world.Perf.PROFILE_FEATURES) {
            long t0 = System.nanoTime();
            try { return geoforge$ores0(pf, level, gen, rand, pos, op); }
            finally { com.geoforge.mod.world.Perf.feature(pf, System.nanoTime() - t0); }
        }
        return geoforge$ores0(pf, level, gen, rand, pos, op);
    }

    private boolean geoforge$ores0(PlacedFeature pf, WorldGenLevel level, ChunkGenerator gen, RandomSource rand, BlockPos pos, Operation<Boolean> op) {
        OreContext ctx = OreContext.get();
        // no random surface lava ponds in Geoforge worlds (lava belongs to volcanoes and the deep underground)
        if (ctx != null && OreContext.isSurfaceLavaLake(pf, level)) return false;
        if (ctx == null || OreContext.DISABLED) return op.call(pf, level, gen, rand, pos);
        if (ctx.skipCliffPaint(pf, level)) return false;
        if (com.geoforge.mod.world.FeatureBudget.pointless(pf, level, pos)) return false;
        if (com.geoforge.mod.world.FastFeatures.handle(pf, level, pos, rand, false)) return true;
        double prevBudget = com.geoforge.mod.world.FeatureBudget.enter(pf, level);
        try { return geoforge$ores1(pf, level, gen, rand, pos, op, ctx); }
        finally { com.geoforge.mod.world.FeatureBudget.set(prevBudget); }
    }

    private boolean geoforge$ores1(PlacedFeature pf, WorldGenLevel level, ChunkGenerator gen, RandomSource rand, BlockPos pos,
                                   Operation<Boolean> op, OreContext ctx) {
        OreProvinces.Category c = OreContext.categoryOf(pf);
        if (c == null) return op.call(pf, level, gen, rand, pos);
        if (c == OreProvinces.Category.DIAMOND) return false;      // diamonds: by absolute depth only (DeepOres)
        double m = ctx.multiplier(c);
        int runs = (int) m;
        double frac = m - runs;
        if (rand.nextDouble() < frac) runs++;
        boolean any = false;
        for (int i = 0; i < runs; i++) any |= op.call(pf, level, gen, rand, pos);
        return any;
    }
}
