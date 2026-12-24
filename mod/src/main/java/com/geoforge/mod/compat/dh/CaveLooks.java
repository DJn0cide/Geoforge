package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.IdentityHashMap;
import java.util.Map;

/** What covers the rock of a cave in far land, by its biome: in patches as wide as the real ones, not the same ones. */
final class CaveLooks {
    /**
     * floors, roofs: blocks and up to which share of the ground each goes; hangs: what hangs from the roof, under which share of it, how long;
     * lit: the same with a light, which share of those that hang.
     */
    record Look(BlockState[] floors, double[] floorTo, BlockState[] roofs, double[] roofTo, BlockState hangs, double hangShare, int hangLength, BlockState lit, double litShare) {}
    private static final BlockState[] NONE = {};
    private static final double[] NO = {};
    private static BlockState[] of(Block... b) { BlockState[] s = new BlockState[b.length]; for (int i = 0; i < s.length; i++) s[i] = b[i].defaultBlockState(); return s; }
    /** Shares as counted in real chunks (Farfield's -Pcaves, 2026-12-24). A cave of any other biome is bare rock, and really is. */
    private static final Look BARE = new Look(NONE, NO, NONE, NO, null, 0, 0, null, 0),
            LUSH = new Look(of(Blocks.MOSS_BLOCK, Blocks.CLAY), new double[]{0.25, 0.4}, of(Blocks.MOSS_BLOCK), new double[]{0.35},
                    Blocks.CAVE_VINES_PLANT.defaultBlockState(), 0.08, 3, Blocks.CAVE_VINES_PLANT.defaultBlockState().setValue(BlockStateProperties.BERRIES, true), 0.4),
            DRIPSTONE = new Look(of(Blocks.DRIPSTONE_BLOCK), new double[]{0.25}, of(Blocks.DRIPSTONE_BLOCK), new double[]{0.28}, Blocks.DRIPSTONE_BLOCK.defaultBlockState(), 0.05, 2, null, 0),
            DARK = new Look(of(Blocks.SCULK), new double[]{0.18}, of(Blocks.SCULK), new double[]{0.08}, null, 0, 0, null, 0);

    private final Map<Holder<Biome>, Look> known = new IdentityHashMap<>();
    private final long seed;
    private final Noise.Cell3 patch;

    CaveLooks(long seed) { this.seed = Hash.hash(seed, 0xCA90L); patch = new Noise.Cell3(this.seed); }

    Look of(Holder<Biome> biome) {
        return biome == null ? BARE : known.computeIfAbsent(biome, b -> b.is(Biomes.LUSH_CAVES) ? LUSH : b.is(Biomes.DRIPSTONE_CAVES) ? DRIPSTONE : b.is(Biomes.DEEP_DARK) ? DARK : BARE);
    }

    double chance(int x, int y, int z) { return Hash.unit(Hash.hash(seed ^ 0x5L, x, y, z)); }
    boolean lit(Look l, int x, int y, int z) { return l.litShare > 0 && Hash.unit(Hash.hash(seed ^ 0x6L, x, y, z)) < l.litShare; }

    BlockState floor(Look l, int x, int y, int z) { return pick(l.floors, l.floorTo, x, y, z); }
    BlockState roof(Look l, int x, int y, int z) { return pick(l.roofs, l.roofTo, x, y + 1000, z); }

    int hanging(Look l, int x, int y, int z, int room) {
        if (l.hangs == null || Hash.unit(Hash.hash(seed ^ 0x3L, x, y, z)) >= l.hangShare) return 0;
        return Math.min(room / 2, 1 + (int) (Hash.unit(Hash.hash(seed ^ 0x4L, x, y, z)) * 2 * l.hangLength));
    }

    private BlockState pick(BlockState[] blocks, double[] upTo, int x, int y, int z) {
        if (blocks.length == 0) return null;
        double r = 0.5 + 0.9 * patch.at(x / 9.0, y / 9.0, z / 9.0) + 0.3 * (Hash.unit(Hash.hash(seed ^ 0x2L, x, y, z)) - 0.5);
        for (int i = 0; i < blocks.length; i++) if (r < upTo[i]) return blocks[i];
        return null;
    }
}
