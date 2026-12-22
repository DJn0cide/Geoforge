package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.Geology;
import com.geoforge.core.model.WorldModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DripstoneThickness;
import net.minecraft.core.Direction;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Water under limestone (after the carvers, own chunk only): underground rivers winding at the regional water table,
 * a few blocks deep with an air gap and dripstone above; where the ground dips close to them the roof is gone (karst
 * windows) and where they meet a valley side they spill out as springs. In warm karst lowlands, cenotes: round
 * collapse shafts with sheer walls down to the water table (Yucatan).
 */
public final class KarstRivers {
    private KarstRivers() {}

    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WATER = Blocks.WATER.defaultBlockState(),
            GRAVEL = Blocks.GRAVEL.defaultBlockState(), DRIP = Blocks.DRIPSTONE_BLOCK.defaultBlockState(),
            TIP = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN)
                    .setValue(PointedDripstoneBlock.THICKNESS, DripstoneThickness.TIP);

    public static void apply(GeoChunkGenerator gen, ChunkAccess chunk, int datum) {
        WorldModel m = gen.model();
        ChunkPos cp = chunk.getPos();
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        double[] gf = new double[Geology.NF];
        new Geology(m.l0).sample(m.toMapX(bx + 8), m.toMapZ(bz + 8), gf, 0);
        double karst = Geology.karstOf(gf[Geology.F_LITH], gf[Geology.F_ARC]);
        if (karst < 0.3 && gf[Geology.F_LITH] < 0.62) return;          // limestone country only
        long seed = m.settings.seed();
        long s1 = Hash.hash(seed, 0xCA57A1L), s2 = s1 ^ 0x11L, s3 = s1 ^ 0x22L, s4 = s1 ^ 0x33L, s5 = s1 ^ 0x44L, s6 = s1 ^ 0x55L;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight() + 6;
        boolean warm = gf[Geology.F_TEMP] > 15;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int gx = bx + x, gz = bz + z;
            int s = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            if (chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) > s + 1) continue;     // under surface water
            // next to surface water (lake, river, sea): no openings that would drain it or stand below it
            boolean wetNear = false;
            for (int d = 0; d < 4 && !wetNear; d++) {
                int xx = Math.max(0, Math.min(15, x + (d == 0 ? -2 : d == 1 ? 2 : 0))), zz = Math.max(0, Math.min(15, z + (d == 2 ? -2 : d == 3 ? 2 : 0)));
                wetNear = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, xx, zz) > chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, xx, zz) + 1;
            }
            // regional water table: a little under the local base level, changing slowly - and never under the sea:
            // groundwater drains to the rivers and the sea, it does not stand below them
            int wl = Math.max(GeoChunkGenerator.SEA + 1, datum - 12 + (int) Math.round(8 * Noise.fbm(s6, gx / 3000.0, gz / 3000.0, 2)));
            // ---- cenotes
            if (warm) {
                double cell = 230;
                int ci = Math.floorDiv(gx, (int) cell), cj = Math.floorDiv(gz, (int) cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(s5 ^ 0xCE0L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.18 * karst) continue;
                    double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double r = 4 + 6 * Hash.unit(Hash.mix(hh ^ 2));
                    double d = Noise.hypot(gx + 0.5 - px, gz + 0.5 - pz) / r;
                    if (d >= 1 || s - wl < 5 || s - wl > 32) continue;
                    int bottom = wl - 4 - (int) (6 * (1 - d * d));
                    for (int y = Math.max(minY, bottom); y <= s; y++) {
                        p.set(gx, y, gz);
                        if (chunk.getBlockState(p).is(Blocks.BEDROCK)) continue;
                        chunk.setBlockState(p, y <= wl ? WATER : AIR, false);
                    }
                    if (d > 0.75 && ((hh ^ gx * 31L ^ gz) & 3) == 0 && wl + 1 < s)   // hanging roots and vines on the rim
                        chunk.setBlockState(p.set(gx, s - 1, gz), Blocks.HANGING_ROOTS.defaultBlockState(), false);
                }
            }
            // ---- underground rivers
            if (Noise.fbm(s2, gx / 1100.0, gz / 1100.0, 2) < -0.15) continue;
            double wx = 40 * Noise.fbm(s3, gx / 300.0, gz / 300.0, 2), wz = 40 * Noise.fbm(s4, gx / 300.0, gz / 300.0, 2);
            double n = Math.abs(Noise.fbm(s1, (gx + wx) / 260.0, (gz + wz) / 260.0, 3));
            double hw = 0.02 + 0.012 * (0.5 + 0.5 * Noise.fbm(s5, gx / 180.0, gz / 180.0, 1));
            if (n >= hw) continue;
            if (s <= wl + 2) continue;                       // the valley floor is at the water: the river is out (spring)
            double q = n / hw, c = Math.sqrt(1 - q * q);
            int bed = wl - 1 - (int) Math.round(2.5 * c);
            int ceil = wl + 2 + (int) Math.round(3 * c);
            // where the roof is thin it has fallen in only in places (short karst windows, not the river's whole
            // course): elsewhere the passage stays under at least 3 blocks of rock, or is not there at all
            boolean window = !wetNear && Noise.fbm(s5 ^ 0x3D1L, gx / 22.0, gz / 22.0, 2) > 0.45;
            if (s - ceil < 3 && !window) {
                ceil = s - 3;
                if (ceil < wl + 1) continue;
            }
            boolean open = s - ceil < 3;                    // roof too thin: collapsed (karst window, spring mouth)
            int top = open ? s : ceil;
            for (int y = Math.max(minY, bed); y <= top; y++) {
                p.set(gx, y, gz);
                BlockState cur = chunk.getBlockState(p);
                if (cur.is(Blocks.BEDROCK) || cur.is(Blocks.LAVA)) continue;
                chunk.setBlockState(p, y <= wl ? WATER : AIR, false);
            }
            p.set(gx, bed - 1, gz);
            if (bed - 1 > minY && !chunk.getBlockState(p).isAir()) chunk.setBlockState(p, GRAVEL, false);
            if (!open) {
                long dh = Hash.hash(s1 ^ 0xD21L, gx, gz);
                if ((dh & 7) < 2) {
                    p.set(gx, ceil + 1, gz);
                    if (!chunk.getBlockState(p).isAir()) chunk.setBlockState(p, DRIP, false);
                    if (((dh >>> 3) & 3) == 0 && ceil > wl + 2) chunk.setBlockState(p.set(gx, ceil, gz), TIP, false);
                }
            } else chunk.markPosForPostprocessing(p.set(gx, wl, gz));      // spills out where the ground is lower
        }
    }
}
