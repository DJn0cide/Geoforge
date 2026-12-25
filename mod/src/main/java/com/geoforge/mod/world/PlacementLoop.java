package com.geoforge.mod.world;

import com.geoforge.mod.mixin.EnvironmentScanAccessor;
import com.geoforge.mod.mixin.HeightRangeAccessor;
import com.geoforge.mod.mixin.HeightmapPlacementAccessor;
import com.geoforge.mod.mixin.PlacementFilterInvoker;
import com.geoforge.mod.mixin.RandomOffsetAccessor;
import com.geoforge.mod.mixin.RepeatingPlacementInvoker;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.EnvironmentScanPlacement;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.HeightmapPlacement;
import net.minecraft.world.level.levelgen.placement.InSquarePlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RandomOffsetPlacement;
import net.minecraft.world.level.levelgen.placement.RepeatingPlacement;

import java.util.List;

/**
 * Walks a placed feature's modifiers with plain loops. Vanilla chains them as flat-mapped streams, thousands of short-lived
 * ones per chunk. The order is the stream's (each position goes all the way through before the next one is drawn), so the
 * random numbers and the result are the same.
 */
public final class PlacementLoop {
    private PlacementLoop() {}

    /** Dev comparison: -Dgeoforge.placementLoop=false goes back to vanilla's streams. */
    public static final boolean ON = !"false".equals(System.getProperty("geoforge.placementLoop"));

    public static boolean run(ConfiguredFeature<?, ?> feature, List<PlacementModifier> mods, int i, PlacementContext ctx, RandomSource random, BlockPos pos) {
        for (int n = mods.size(); i < n; i++) {
            PlacementModifier m = mods.get(i);
            if (m instanceof PlacementFilter f) {
                if (!((PlacementFilterInvoker) f).geoforge$shouldPlace(ctx, random, pos)) return false;
                continue;
            }
            Class<?> c = m.getClass();
            if (c == InSquarePlacement.class) {
                int x = random.nextInt(16) + pos.getX(), z = random.nextInt(16) + pos.getZ();
                pos = new BlockPos(x, pos.getY(), z);
            } else if (c == HeightRangePlacement.class) {
                pos = pos.atY(((HeightRangeAccessor) m).geoforge$height().sample(random, ctx));
            } else if (c == HeightmapPlacement.class) {
                int x = pos.getX(), z = pos.getZ(), y = ctx.getHeight(((HeightmapPlacementAccessor) m).geoforge$heightmap(), x, z);
                if (y <= ctx.getMinBuildHeight()) return false;
                pos = new BlockPos(x, y, z);
            } else if (c == RandomOffsetPlacement.class) {
                RandomOffsetAccessor o = (RandomOffsetAccessor) m;
                int x = pos.getX() + o.geoforge$xz().sample(random), y = pos.getY() + o.geoforge$y().sample(random);
                pos = new BlockPos(x, y, pos.getZ() + o.geoforge$xz().sample(random));
            } else if (c == EnvironmentScanPlacement.class) {
                pos = scan((EnvironmentScanAccessor) m, ctx.getLevel(), pos);
                if (pos == null) return false;
            } else {
                boolean any = false;
                // the classes that keep RepeatingPlacement's own getPositions: all of vanilla's; a mod's may override it
                if (m instanceof RepeatingPlacement && c.getName().startsWith("net.minecraft.")) {
                    int count = ((RepeatingPlacementInvoker) m).geoforge$count(random, pos);
                    for (int k = 0; k < count; k++) any |= run(feature, mods, i + 1, ctx, random, pos);
                } else {
                    BlockPos at = pos;
                    int next = i + 1;
                    boolean[] hit = new boolean[1];
                    m.getPositions(ctx, random, at).forEach(p -> { if (run(feature, mods, next, ctx, random, p)) hit[0] = true; });
                    any = hit[0];
                }
                return any;
            }
        }
        if (CAVE_DECOR.get(feature.feature().getClass()) && nearOpenGround(ctx, pos)) return false;
        return feature.place(ctx.getLevel(), ctx.generator(), random, pos);
    }

    /** As EnvironmentScanPlacement.getPositions: the first place that fits on the way up or down, null if none does. */
    private static BlockPos scan(EnvironmentScanAccessor s, WorldGenLevel level, BlockPos from) {
        BlockPos.MutableBlockPos p = from.mutable();
        BlockPredicate target = s.geoforge$target(), allowed = s.geoforge$allowed();
        if (!allowed.test(level, p)) return null;
        for (int k = s.geoforge$steps(); k > 0; k--) {
            if (target.test(level, p)) return p;
            p.move(s.geoforge$direction());
            if (level.isOutsideBuildHeight(p.getY())) return null;
            if (!allowed.test(level, p)) break;
        }
        return target.test(level, p) ? p : null;
    }

    /** Galosphere's cave decoration (pink salt, lichen) spreads 8 blocks sideways from its origin: on steep hills it came out of the slope and covered it. */
    private static final ClassValue<Boolean> CAVE_DECOR = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> c) { return c.getName().startsWith("net.orcinus.galosphere."); }
    };

    private static boolean nearOpenGround(PlacementContext ctx, BlockPos p) {
        if (!(ctx.generator() instanceof GeoChunkGenerator)) return false;
        for (int dz = -9; dz <= 9; dz += 9) for (int dx = -9; dx <= 9; dx += 9)
            if (ctx.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, p.getX() + dx, p.getZ() + dz) < p.getY() + 8) return true;
        return false;
    }
}
