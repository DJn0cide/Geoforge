package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.Geology;
import com.geoforge.core.model.WorldModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;

/**
 * Springs in cave walls where they form, replacing vanilla's random water and lava springs (see OreContext):
 * <ul>
 * <li>water: rain soaking down through the rock runs out of the walls of passages above the water table - common
 * under wet country, most of all in limestone, absent under deserts and permafrost;</li>
 * <li>lava: only in hot rock - the band above the lava zone (Geothermal) and the roots of volcanic arcs and
 * hotspots.</li>
 * </ul>
 * A spring is a source block set into a wall (rock on every other side), as vanilla's, so it pours into the cave.
 */
public final class Springs {
    private Springs() {}

    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    public static void apply(GeoChunkGenerator gen, WorldGenLevel level, ChunkAccess chunk, int datum) {
        WorldModel m = gen.model();
        ChunkPos cp = chunk.getPos();
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        double mx = m.toMapX(bx + 8), mz = m.toMapZ(bz + 8);
        double hum = m.l0.humidity(mx, mz);
        double geo = m.l0.geothermal(mx, mz), arc = m.l0.arc(mx, mz);
        double t = m.l0.seaTemperature(mx, mz);
        int yLava = Geothermal.lavaY(m, bx + 8, bz + 8);
        double[] gf = new double[Geology.NF];
        new Geology(m.l0).sample(mx, mz, gf, 0);
        double karst = Geology.karstOf(gf[Geology.F_LITH], gf[Geology.F_ARC]);
        // seepage: humid and not frozen through; limestone channels it into many springs
        double wet = Noise.smoothstep(0.3, 0.7, hum) * Noise.smoothstep(-6, 0, t) * (1 + 2 * karst);
        // hot crust: volcanic arcs and hotspots heat the rock far above the lava zone
        double hotCrust = Noise.smoothstep(0.55, 0.8, geo) * Noise.smoothstep(0.3, 0.6, Math.max(arc, geo));
        long seed = m.settings.seed();
        long h0 = Hash.hash(seed ^ 0x5B21AL, cp.x, cp.z);
        int surfMin = Integer.MAX_VALUE;
        for (int z = 0; z < 16; z += 5) for (int x = 0; x < 16; x += 5) surfMin = Math.min(surfMin, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z));
        int water = 0, lava = 0, maxWater = wet > 0.6 ? 2 : 1;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight() + 8;
        for (int i = 0; i < 40 && (water < maxWater || lava < 1); i++) {
            long h = Hash.hash(h0, i, 0x51);
            int x = 1 + (int) ((h >>> 4) % 14), z = 1 + (int) ((h >>> 12) % 14);
            // depth: water springs in the upper few hundred blocks, lava springs in the hot band
            boolean tryLava = (i & 1) == 1;
            int y;
            if (tryLava) {
                int top = hotCrust > 0.2 ? surfMin - 30 : yLava + 140;
                int bot = Math.max(minY, yLava);
                if (top <= bot) continue;
                y = bot + (int) ((h >>> 24) % (top - bot));
            } else {
                int top = surfMin - 8, bot = Math.max(minY, datum - 180);
                if (top <= bot) continue;
                y = bot + (int) ((h >>> 24) % (top - bot));
            }
            p.set(bx + x, y, bz + z);
            // find the floor of an open passage at this column near y
            if (!chunk.getBlockState(p).isAir()) continue;
            int up = 0;
            for (q.set(p); up < 6 && chunk.getBlockState(q.move(Direction.UP)).isAir(); up++) {}
            if (up >= 6) continue;                                   // big chamber or open sky: no wall here
            Direction d = SIDES[(int) ((h >>> 40) & 3)];
            q.set(p).move(d);
            if (!isRock(chunk.getBlockState(q))) continue;
            // the source sits in the wall: rock above, below and on the three other sides
            int rock = 0;
            for (Direction e : Direction.values()) {
                if (e == d.getOpposite()) continue;
                if (isRock(level.getBlockState(q.relative(e)))) rock++;
            }
            if (rock < 5) continue;
            double u = Hash.unit(Hash.mix(h ^ 0x77));
            if (tryLava) {
                if (lava >= 1) continue;
                double band = y < yLava + 140 && y >= yLava ? 0.5 : 0;
                if (u >= Math.max(band, 0.3 * hotCrust)) continue;
                level.setBlock(q, Blocks.LAVA.defaultBlockState(), 2);
                level.scheduleTick(q.immutable(), Fluids.LAVA, 0);
                lava++;
            } else {
                if (water >= maxWater || y < yLava + 160) continue;
                if (u >= 0.35 * wet) continue;
                level.setBlock(q, Blocks.WATER.defaultBlockState(), 2);
                level.scheduleTick(q.immutable(), Fluids.WATER, 0);
                water++;
            }
        }
    }

    private static boolean isRock(BlockState s) {
        return s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.CALCITE) || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.SMOOTH_BASALT)
                || s.is(Blocks.BASALT) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.TERRACOTTA) || s.is(Blocks.SANDSTONE);
    }
}
