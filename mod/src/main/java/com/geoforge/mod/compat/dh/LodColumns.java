package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Noise;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.structure.LodStructures;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.SnowModel;
import com.geoforge.mod.world.SurfaceBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Block columns for renderer LODs outside Distant Horizons (Halcyon's tier 2): the same choices as
 * {@link GeoDhGenerator}'s fill (surface layers, rock arches, water and ice, villages and roads, structure footprints,
 * trees, snow), written as plain segments. Needs the server-side generator (singleplayer); one instance per thread.
 */
public final class LodColumns {
    /** Receives the segments of one column, bottom to top (air left out). */
    public interface Sink {
        void segment(int column, int bottom, int top, BlockState block);
        void tints(int column, int grass, int foliage, int water);
    }

    private static final BlockState STONE = Blocks.STONE.defaultBlockState(), WATER = Blocks.WATER.defaultBlockState(),
            LAVA = Blocks.LAVA.defaultBlockState(), ICE = Blocks.ICE.defaultBlockState(), SNOW = Blocks.SNOW_BLOCK.defaultBlockState();

    /** Real structures' footprints (steps up to 16). The first look at one builds it, up to seconds a tile: false for land wanted at once. */
    public boolean structures = true;
    /** Only structures built before, when all of this land's are; {@link #complete} says whether they were. */
    public boolean onlyReady;
    /** After {@link #fill}: nothing is left out. */
    public boolean complete;
    private final LodTrees trees = new LodTrees();
    private final int[] surf = new int[ColumnSampler.MAX * ColumnSampler.MAX];
    private final BlockState[] mat = new BlockState[2], bmat = new BlockState[2], smat = new BlockState[2];
    private final float[] snow = new float[1];
    private final int[] stands = new int[2];
    private final List<LodStructures.Foot> rowFeet = new java.util.ArrayList<>();
    private final LodTrees.Column tc = new LodTrees.Column();
    private ColumnSampler cs;
    private WorldModel model;

    /**
     * A river narrower than a column falls between the looks and breaks into dots: a column whose middle lies within half a column of the river's line is river.
     * Below a quarter of a column's width it is left out: drawn a whole column wide it would be a lie.
     */
    static void keepRivers(ColumnSampler cs, int count, int step) {
        for (int k = 0; k < count; k++) {
            float w = cs.riverWidth[k];
            if (cs.kind[k] != ColumnSampler.LAND || w < step * 0.25f || cs.riverDist[k] + w * 0.5f >= step * 0.5f) continue;
            int water = cs.surfaceY[k] - Math.round(cs.riverRise[k]);
            if (water <= GeoChunkGenerator.MIN_Y + 8) continue;
            cs.kind[k] = ColumnSampler.RIVER;
            cs.waterY[k] = water;
            cs.surfaceY[k] = Math.min(cs.surfaceY[k], water - 2);
        }
    }

    /** n x n columns of {@code step} blocks from (x0, z0), row-major. n <= ColumnSampler.MAX. */
    public void fill(GeoChunkGenerator gen, int x0, int z0, int step, int n, Sink out) {
        WorldModel m = gen.model();
        if (model != m) { model = m; cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT); }
        int half = step >> 1;
        // 1-block columns are sampled every 2 blocks, each sample filling a 2x2 group (as the DH generator does)
        boolean up = step == 1;
        int sw = up ? (n + 1) / 2 : n, sstep = up ? 2 : step;
        cs.prepare(x0 + (up ? 1 : half), z0 + (up ? 1 : half), sw, sstep);
        if (step >= 8) keepRivers(cs, sw * sw, step);
        System.arraycopy(cs.surfaceY, 0, surf, 0, sw * sw);
        BiomePicker picker = gen.geoBiomes().picker();
        long seed = m.settings.seed();
        int minY = GeoChunkGenerator.MIN_Y;
        LodSettlements.Area area = LodSettlements.gather(gen, seed, x0, z0, x0 + n * step, z0 + n * step, step);
        boolean towns = !area.isEmpty();
        List<LodStructures.Foot> feet = !structures ? null : onlyReady ? LodStructures.ready(x0, z0, x0 + n * step, z0 + n * step, step)
                : LodStructures.gather(x0, z0, x0 + n * step, z0 + n * step, step);
        complete = feet != null;
        if (feet == null) feet = List.of();
        double colHalf = step * 0.5;
        Holder<Biome> last = null;               // neighbours mostly share their biome: what belongs to it is looked up when it changes
        SurfaceBuilder.Spec spec = null;
        LodTrees.Cover cover = null;
        int grass = 0, foliage = 0, water = 0;
        boolean grassHere = false;
        for (int o = 0; o < n * n; o++) {
            int ox = o % n, oz = o / n;
            if (ox == 0) LodStructures.row(feet, z0 + oz * step, step, rowFeet);
            int sx = up ? ox >> 1 : ox, sz = up ? oz >> 1 : oz;
            int k = sz * sw + sx;
            int gx = x0 + ox * step + half, gz = z0 + oz * step + half;
            int y = cs.surfaceY[k];
            int slope = 0;
            if (sx > 0) slope = Math.max(slope, Math.abs(y - surf[k - 1]));
            if (sx < sw - 1) slope = Math.max(slope, Math.abs(y - surf[k + 1]));
            if (sz > 0) slope = Math.max(slope, Math.abs(y - surf[k - sw]));
            if (sz < sw - 1) slope = Math.max(slope, Math.abs(y - surf[k + sw]));
            slope = slope / sstep;
            Holder<Biome> biome = gen.geoBiomes().surface(m, cs, k, gx, gz);
            if (biome != last) {
                last = biome; spec = SurfaceBuilder.spec(biome, picker); cover = null;
                Biome b = biome.value();
                grass = b.getGrassColor(gx, gz); foliage = b.getFoliageColor(); water = b.getWaterColor();
                grassHere = b.getSpecialEffects().getGrassColorModifier() != net.minecraft.world.level.biome.BiomeSpecialEffects.GrassColorModifier.NONE;     // swamps: patches
            }
            int oxl = sx > 0 ? k - 1 : k, oxr = sx < sw - 1 ? k + 1 : k, ozl = sz > 0 ? k - sw : k, ozr = sz < sw - 1 ? k + sw : k;
            double dhdx = (surf[oxr] - surf[oxl]) / (double) (Math.max(1, oxr - oxl) * sstep);
            double dhdz = (surf[ozr] - surf[ozl]) / (double) (Math.max(1, (ozr - ozl) / sw) * sstep);
            double curv = (surf[oxl] + surf[oxr] + surf[ozl] + surf[ozr] - 4.0 * y) / ((double) sstep * sstep);
            snow[0] = 0;
            int depth = Math.abs(SurfaceBuilder.column(m, spec, cs, k, gx, gz, slope, mat, seed,
                    Math.max(Math.abs(dhdx), Math.abs(dhdz)), curv, dhdz, snow));
            Biome bv = biome.value();
            out.tints(o, grassHere ? bv.getGrassColor(gx, gz) : grass, foliage, water);
            byte form = cs.special[k];
            if (form == ColumnSampler.SP_HORN || form == ColumnSampler.SP_CRAG) depth = Math.max(depth, 8 + 5 * step);
            int fillerTop = y - depth;                 // world y: stone below, filler up to the surface block
            int aLo = cs.archLo[k], aHi = cs.archHi[k];
            if (aHi != ColumnSampler.NO_WATER && aHi + 1 < fillerTop) {   // rock arch: rock, the opening, rock
                int lo = aLo + 1, hi = aHi + 1, wTop = Math.min(hi, Math.max(lo, cs.waterY[k] + 1));
                out.segment(o, minY, lo, STONE);
                if (wTop > lo) out.segment(o, lo, wTop, WATER);
                out.segment(o, hi, fillerTop, STONE);
            } else out.segment(o, minY, fillerTop, STONE);
            if (y > fillerTop) out.segment(o, fillerTop, y, mat[1]);
            int wy = cs.waterY[k];
            boolean dryCol = wy == ColumnSampler.NO_WATER || wy <= y;
            int bld = 0;
            if (towns && dryCol) {
                bld = LodSettlements.building(area, gx - half + step * 0.5, gz - half + step * 0.5, colHalf, bmat);
                if (bld == 0 && LodSettlements.road(area, gx - half + step * 0.5, gz - half + step * 0.5, colHalf))
                    mat[0] = LodSettlements.PATH;
            }
            BlockState ground = mat[0];
            boolean snowy = dryCol && snow[0] >= SnowModel.LAYER;
            if (snowy && ground != LodSettlements.PATH) mat[0] = SNOW;
            out.segment(o, y, y + 1, mat[0]);
            int cursor = y + 1;
            if (!rowFeet.isEmpty() && LodStructures.column(rowFeet, gx - half, gz - half, step, smat, stands) && stands[0] >= y) {
                int tTop = stands[0] + 1, tBase = stands[1];
                if (tBase > cursor + com.geoforge.mod.structure.StructureGround.MAX_FILL) cursor = tBase;                       // floating
                if (tTop - 1 > cursor) out.segment(o, cursor, tTop - 1, smat[1]);
                if (tTop > cursor) { out.segment(o, Math.max(cursor, tTop - 1), tTop, smat[0]); cursor = tTop; }
                if (wy != ColumnSampler.NO_WATER && wy > y && wy + 1 > cursor) out.segment(o, cursor, wy + 1, WATER);
            } else if (bld > 0) {
                int wallH = bld / 100, ridge = bld % 100;
                out.segment(o, cursor, cursor + wallH, bmat[0]);
                out.segment(o, cursor + wallH, cursor + wallH + 1 + ridge, bmat[1]);
            } else if (wy != ColumnSampler.NO_WATER && wy > y) {
                int rw = wy + 1;
                boolean lava = cs.kind[k] == ColumnSampler.LAVA;
                boolean frozen = !lava && (bv.getBaseTemperature() < 0.15f || m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), wy - GeoChunkGenerator.SEA) < -6);
                if (!frozen || rw - 1 > cursor) out.segment(o, cursor, frozen ? rw - 1 : rw, lava ? LAVA : WATER);
                if (frozen) out.segment(o, rw - 1, rw, ICE);
            } else if (slope < 3 && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL) || ground.is(Blocks.MYCELIUM)
                    || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.MUD))) {
                double g = Math.max(Math.abs(dhdx), Math.abs(dhdz));
                double wall = Noise.smoothstep(1.75, 1.0, g);
                if (cover == null) cover = trees.cover(biome);
                LodTrees.query(cover, seed, gx, gz, step, cs.treeF[k] * wall, g, tc);
                if (tc.leafTop > 0 || tc.trunkTop > 0) {
                    int c0 = cursor;
                    int trunkH = Math.max(0, tc.trunkTop);
                    int leafB = tc.leafTop > 0 ? tc.leafBottom - 1 : -1;
                    int leafT = tc.leafTop > 0 ? tc.leafTop : -1;
                    if (leafB >= 0) trunkH = Math.min(trunkH, leafB);
                    if (trunkH > 0) out.segment(o, c0, c0 + trunkH, tc.species.log());
                    if (leafB >= 0 && leafT > leafB) {
                        boolean cap = snowy && leafT - leafB >= 2;
                        out.segment(o, c0 + leafB, cap ? c0 + leafT - 1 : c0 + leafT, tc.species.leaves());
                        if (cap) out.segment(o, c0 + leafT - 1, c0 + leafT, SNOW);
                    }
                }
            }
        }
    }
}
