package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.ore.OreProvinces;
import com.geoforge.core.ore.OreProvinces.Category;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Ores of the deep crust. Vanilla's ore features keep their own curves (diamonds are best around y -59 in lowlands) and end
 * 127 blocks below the datum. Below them there is only a thin scatter, until magma appears in the rock: from there every
 * ore gets more and more common down to bedrock. One depth factor for all of them, times the density each has at its own
 * best vanilla depth, so their relative scarcity stays the same; the regional geology (OreProvinces) applies as above.
 * Diamonds are the exception: vanilla's diamond features are switched off (OrePlacementMixin) and they come from here alone,
 * by absolute height whatever the ground above: none above y -100, then more and more towards bedrock (2.2x vanilla's best
 * density there), times the regional geology.
 * Runs before the cave walls are decorated: the linings replace plain rock only, so veins stay visible in them.
 */
public final class DeepOres {
    private DeepOres() {}

    /** Depth factor between the vanilla zone and the magma, and at bedrock (config: deep_richness in ores.json scales both). */
    static final double SCATTER = 0.2, BEDROCK = 2.2;
    /** The scatter fades in below the vanilla zone, whose curves stay as they are (blocks below the datum). */
    private static final int START = 127, FADE = 40;
    /** Diamonds: highest y, and how the factor grows from 0 there to BEDROCK at the bottom of the world. */
    static final int DIAMOND_TOP = -100;
    private static final double DIAMOND_POW = 0.8;

    /** Regional richness; beyond 4 (ore districts) it counts less, so a district doesn't turn into solid ore down here. */
    private static double soft(double r) { return r <= 4 ? r : 4 + 0.2 * (r - 4); }
    private static final int REACH = 3;                       // blocks a vein extends from its centre

    private record Ore(Category cat, double density, int size, BlockState stone, BlockState deepslate) {}
    // density: blocks per 10 000 rock blocks at the ore's best depth in the vanilla zone (measured in Geoforge worlds with
    // the regional geology switched off, 50-block bands, mean of three landscapes)
    private static final Ore[] ORES = {
            new Ore(Category.COAL, 31, 13, Blocks.COAL_ORE.defaultBlockState(), Blocks.DEEPSLATE_COAL_ORE.defaultBlockState()),
            new Ore(Category.COPPER, 60, 11, Blocks.COPPER_ORE.defaultBlockState(), Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState()),
            new Ore(Category.IRON, 30, 9, Blocks.IRON_ORE.defaultBlockState(), Blocks.DEEPSLATE_IRON_ORE.defaultBlockState()),
            new Ore(Category.REDSTONE, 33, 7, Blocks.REDSTONE_ORE.defaultBlockState(), Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState()),
            new Ore(Category.GOLD, 12, 8, Blocks.GOLD_ORE.defaultBlockState(), Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState()),
            new Ore(Category.LAPIS, 7.5, 6, Blocks.LAPIS_ORE.defaultBlockState(), Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState()),
            new Ore(Category.DIAMOND, 15, 5, Blocks.DIAMOND_ORE.defaultBlockState(), Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState()),
            new Ore(Category.EMERALD, 0.8, 2, Blocks.EMERALD_ORE.defaultBlockState(), Blocks.DEEPSLATE_EMERALD_ORE.defaultBlockState())};

    static void apply(GeoChunkGenerator gen, ChunkAccess chunk, int datum) {
        if (OreContext.DISABLED) return;
        WorldModel m = gen.model();
        long seed = Hash.hash(m.settings.seed(), 0xD0E5L);
        ChunkPos cp = chunk.getPos();
        int x0 = cp.getMinBlockX(), z0 = cp.getMinBlockZ(), minY = GeoChunkGenerator.MIN_Y + 5;
        int surf = Integer.MAX_VALUE;
        for (int z = 0; z < 16; z += 5) for (int x = 0; x < 16; x += 5) surf = Math.min(surf, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z));
        LevelChunkSection[] secs = chunk.getSections();
        // a vein may cross into the next chunk: each chunk also walks its neighbours' veins near the border and writes its
        // own share of them, so no chunk is written from two threads and no vein is cut
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int cx = cp.x + dx, cz = cp.z + dz, bx = cx * 16, bz = cz * 16;
            int deepTop = gen.datumAt(bx + 8, bz + 8) - START;
            int magma = Geothermal.magmaY(m, bx + 8, bz + 8);
            double mx = m.toMapX(bx + 8), mz = m.toMapZ(bz + 8);
            for (int o = 0; o < ORES.length; o++) {
                Ore ore = ORES[o];
                double rich = OreProvinces.richness(m.l0, ore.cat, mx, mz, m.settings.oreStrength()) * OreOverrides.factor(ore.cat);
                if (!(ore.cat == Category.DIAMOND) && OreOverrides.deepRichness <= 0) continue;
                if (ore.cat == Category.EMERALD && rich < 1.2) continue;       // mountain roots of volcanic arcs only, as above ground
                boolean dia = ore.cat == Category.DIAMOND;
                int top = dia ? DIAMOND_TOP : deepTop;
                if (top <= minY) continue;
                for (int y0 = Math.floorDiv(minY, 16) * 16; y0 < top; y0 += 16) {
                    double f;
                    if (dia) f = soft(rich) * BEDROCK * StrictMath.pow(Noise.clamp((top - (y0 + 8)) / (double) (top - minY), 0, 1), DIAMOND_POW);
                    else {
                        double t = Noise.clamp((magma - (y0 + 8)) / (double) Math.max(1, magma - minY), 0, 1);
                        f = soft(rich) * (SCATTER + (BEDROCK - SCATTER) * t) * Noise.smoothstep(0, FADE, top - (y0 + 8)) * OreOverrides.deepRichness;
                    }
                    double n = ore.density * 1e-4 * 4096 * f / ore.size;
                    long h = Hash.hash(seed + o, cx, y0, cz);
                    int veins = (int) n + (Hash.unit(h) < n - (int) n ? 1 : 0);
                    for (int v = 0; v < veins; v++) {
                        h = Hash.mix(h + 0x9E3779B97F4A7C15L);
                        int x = bx + (int) (h & 15), y = y0 + (int) (h >>> 4 & 15), z = bz + (int) (h >>> 8 & 15);
                        if (x < x0 - REACH || x > x0 + 15 + REACH || z < z0 - REACH || z > z0 + 15 + REACH) continue;
                        if (y > top - (dia ? REACH : 0) || y > surf - 12) continue;
                        vein(secs, ore, x, y, z, x0, z0, minY, h);
                    }
                }
            }
        }
    }

    /** A compact, irregular clump: a walk that keeps turning back to its centre. */
    private static void vein(LevelChunkSection[] secs, Ore ore, int cx, int cy, int cz, int x0, int z0, int minY, long h) {
        int size = Math.max(1, (int) Math.round(ore.size * (0.5 + Hash.unit(Hash.mix(h ^ 0x51L)))));
        int x = cx, y = cy, z = cz, placed = 0;
        long done = 0;                                         // visited cells within 2 blocks (5x5x5 would not fit: 4x4x4)
        for (int i = 0; i < size * 4 && placed < size; i++) {
            int lx = x - cx + 1, ly = y - cy + 1, lz = z - cz + 1;
            boolean seen = false;
            if ((lx | ly | lz) >= 0 && lx < 4 && ly < 4 && lz < 4) { long bit = 1L << (ly * 16 + lz * 4 + lx); seen = (done & bit) != 0; done |= bit; }
            if (!seen) {
                placed++;
                if (x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16 && y >= minY) {
                    int si = y - GeoChunkGenerator.MIN_Y >> 4;
                    if (si < secs.length) {
                        BlockState st = secs[si].getBlockState(x & 15, y & 15, z & 15);
                        if (st.is(Blocks.DEEPSLATE) || st.is(Blocks.TUFF)) secs[si].setBlockState(x & 15, y & 15, z & 15, ore.deepslate, false);
                        else if (st.is(Blocks.STONE) || st.is(Blocks.GRANITE) || st.is(Blocks.DIORITE) || st.is(Blocks.ANDESITE))
                            secs[si].setBlockState(x & 15, y & 15, z & 15, ore.stone, false);
                    }
                }
            }
            h = Hash.mix(h + 0x632BE59BD9B4E019L);
            switch ((int) (h >>> 61) % 6) {
                case 0 -> x = x - cx >= REACH - 1 ? x - 1 : x + 1;
                case 1 -> x = cx - x >= REACH - 1 ? x + 1 : x - 1;
                case 2 -> y = y - cy >= REACH - 1 ? y - 1 : y + 1;
                case 3 -> y = cy - y >= REACH - 1 ? y + 1 : y - 1;
                case 4 -> z = z - cz >= REACH - 1 ? z - 1 : z + 1;
                default -> z = cz - z >= REACH - 1 ? z + 1 : z - 1;
            }
        }
    }
}
