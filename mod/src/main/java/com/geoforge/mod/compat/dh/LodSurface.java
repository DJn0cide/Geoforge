package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Noise;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.SnowModel;
import com.geoforge.mod.world.SurfaceBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Surface of LOD columns from the real generator rules (biome, surface block, snow, tree canopy), shared by
 * renderer LODs that do not go through Distant Horizons (Halcyon's heightfield). Same choices as
 * {@link GeoDhGenerator}'s columns, without blocks below the surface or structures. Needs the server-side
 * generator (singleplayer); one instance per thread.
 */
public final class LodSurface {
    /** Per column of the last {@link #fill}: biome, top block, canopy height above ground (0 = none) and leaves. */
    public final Holder<Biome>[] biome;
    public final BlockState[] top;
    public final float[] canopy;
    public final BlockState[] leaves;
    /** After {@link #cover}: part of the ground under crowns, in place of single trees. */
    public final float[] share;

    private final LodTrees trees = new LodTrees();
    private final BlockState[] mat = new BlockState[4];
    private final float[] snow = new float[1];
    private final LodTrees.Column tc = new LodTrees.Column();

    @SuppressWarnings("unchecked")
    public LodSurface() {
        int n = ColumnSampler.MAX * ColumnSampler.MAX;
        biome = new Holder[n];
        top = new BlockState[n];
        canopy = new float[n];
        leaves = new BlockState[n];
        share = new float[n];
    }

    /** {@code cs} must have been prepared with prepare(x0, z0, n, step). Row-major n x n. */
    public void fill(GeoChunkGenerator gen, ColumnSampler cs, int x0, int z0, int step, int n) { fill(gen, cs, x0, z0, step, n, false); }

    /** The same for a picture from very far: how much is under trees, not which place has one. */
    public void cover(GeoChunkGenerator gen, ColumnSampler cs, int x0, int z0, int step, int n) { fill(gen, cs, x0, z0, step, n, true); }

    private void fill(GeoChunkGenerator gen, ColumnSampler cs, int x0, int z0, int step, int n, boolean shares) {
        WorldModel m = gen.model();
        BiomePicker picker = gen.geoBiomes().picker();
        long seed = m.settings.seed();
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int k = j * n + i;
            int gx = x0 + i * step, gz = z0 + j * step;
            int y = cs.surfaceY[k];
            int kl = i > 0 ? k - 1 : k, kr = i < n - 1 ? k + 1 : k, ku = j > 0 ? k - n : k, kd = j < n - 1 ? k + n : k;
            double dhdx = (cs.surfaceY[kr] - cs.surfaceY[kl]) / (double) (Math.max(1, kr - kl) * step);
            double dhdz = (cs.surfaceY[kd] - cs.surfaceY[ku]) / (double) (Math.max(1, (kd - ku) / n) * step);
            double g = Math.max(Math.abs(dhdx), Math.abs(dhdz));
            double curv = (cs.surfaceY[kl] + cs.surfaceY[kr] + cs.surfaceY[ku] + cs.surfaceY[kd] - 4.0 * y) / ((double) step * step);
            if (shares) g = Math.max(g, cs.slope[k]);
            int slope = (int) Math.min(64, shares ? g + 0.5 : g * step);      // from block to block: over a hundred blocks every hill would be a cliff
            Holder<Biome> b = gen.geoBiomes().surface(m, cs, k, gx, gz);
            SurfaceBuilder.Spec spec = SurfaceBuilder.spec(b, picker);
            snow[0] = 0;
            SurfaceBuilder.column(m, spec, cs, k, gx, gz, slope, mat, seed, g, curv, dhdz, snow);
            int wy = cs.waterY[k];
            boolean dry = wy == ColumnSampler.NO_WATER || wy <= y;
            BlockState ground = mat[0];
            boolean snowy = dry && snow[0] >= SnowModel.LAYER;
            if (snowy) ground = Blocks.SNOW_BLOCK.defaultBlockState();
            biome[k] = b;
            top[k] = ground;
            canopy[k] = 0;
            leaves[k] = null;
            share[k] = 0;
            if (dry && g < 3.0 / step + 0.5 && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.PODZOL) || ground.is(Blocks.MYCELIUM)
                    || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.MUD) || snowy)) {
                double wall = Noise.smoothstep(1.75, 1.0, g);
                if (shares) {
                    share[k] = (float) LodTrees.share(trees.cover(b), seed, gx, gz, cs.treeF[k] * wall, g, tc);
                    if (tc.species != null) leaves[k] = tc.species.leaves();
                    continue;
                }
                LodTrees.query(trees.cover(b), seed, gx, gz, Math.max(3, step), cs.treeF[k] * wall, g, tc);
                if (tc.leafTop > 0 && tc.species != null) {
                    canopy[k] = tc.leafTop;
                    leaves[k] = tc.species.leaves();
                }
            }
        }
    }
}
