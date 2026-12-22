package com.geoforge.mod.structure;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fits the ground to the structures (vanilla's terrain_adaptation, which works on noise density; Geoforge terrain is a height field).
 * <ul>
 * <li>Surface structures: the ground is raised under the blocks they stand on and runs out as a slope; structures that ask for it
 *     (beard_thin, beard_box) also get the hill cut back around them. Done on the sampled heights before the chunk is filled, so soil,
 *     snow and plants follow by themselves.</li>
 * <li>Buried ones: beard_box (ancient cities) gets its hollow, encapsulate and bury keep solid rock around them when caves are carved.</li>
 * </ul>
 */
public final class StructureGround {
    private StructureGround() {}

    /** How far the ground is reshaped around a structure (what Structure.adjustBoundingBox reserves, so every chunk touched knows the start). */
    public static final int REACH = 12;
    /** Structures further above the ground than this are meant to hang there (sky islands, ships, tree houses). */
    public static final int MAX_FILL = 24;
    private static final int MAX_CUT = 16;
    private static final int NONE_LO = Integer.MIN_VALUE, NONE_HI = Integer.MAX_VALUE;

    /** Per column of the start's surroundings: the ground must reach at least fill and at most cut. */
    private static final class Pad {
        int x0, z0, w, d;
        int[] fill, cut;
        boolean[] foot;                 // the structure itself stands here
        boolean any;
    }

    private static final Pad EMPTY = new Pad();
    private static final ConcurrentHashMap<StructureStart, Pad> PADS = new ConcurrentHashMap<>();   // starts compare by identity

    /** Debug: -Dgeoforge.structureGround=false leaves the ground as it is (before/after comparisons). */
    private static final boolean ON = !"false".equals(System.getProperty("geoforge.structureGround"));

    public static void clear() { PADS.clear(); }

    // ------------------------------------------------------------------ surface

    /** The pads that reach into this chunk. Call before the caller's sampler is prepared: it samples the ground itself. */
    public static List<Object> gather(GeoChunkGenerator gen, StructureManager sm, ChunkAccess chunk) {
        List<Object> out = null;
        for (StructureStart st : sm.startsForStructure(chunk.getPos(), s -> s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES)) {
            Pad p = pad(gen, st, sm);
            if (!p.any) continue;
            if (out == null) out = new ArrayList<>();
            out.add(p);
        }
        return out == null ? List.of() : out;
    }

    private static Pad pad(GeoChunkGenerator gen, StructureStart st, StructureManager sm) {
        Pad p = PADS.get(st);
        if (p != null) return p;
        try { p = build(gen, st); }
        catch (RuntimeException e) { com.geoforge.mod.Geoforge.LOG.debug("Geoforge structure ground: {}", e.toString()); p = EMPTY; }
        if (PADS.size() > 1024) PADS.clear();
        PADS.put(st, p);
        return p;
    }

    private static Pad build(GeoChunkGenerator gen, StructureStart st) {
        MinecraftServer server = com.geoforge.mod.world.GeoState.server;
        if (server == null) return EMPTY;
        TerrainAdjustment ta = st.getStructure().terrainAdaptation();
        boolean cuts = ta == TerrainAdjustment.BEARD_THIN || ta == TerrainAdjustment.BEARD_BOX;
        List<StructurePiece> rigid = new ArrayList<>();
        for (StructurePiece p : st.getPieces())
            if (!(p instanceof PoolElementStructurePiece pe) || pe.getElement().getProjection() == StructureTemplatePool.Projection.RIGID) rigid.add(p);
        BoundingBox bb = null;
        List<StructurePiece> low = new ArrayList<>();
        int[] seat = new int[rigid.size()];
        for (StructurePiece p : rigid) {
            BoundingBox b = p.getBoundingBox();
            // an upper floor: another piece touches it from below
            boolean upper = false;
            for (StructurePiece q : rigid) {
                BoundingBox c = q.getBoundingBox();
                if (q != p && c.minY() + 3 <= b.minY() && c.maxY() >= b.minY() - 2
                        && c.minX() - 1 <= b.maxX() && c.maxX() + 1 >= b.minX() && c.minZ() - 1 <= b.maxZ() && c.maxZ() + 1 >= b.minZ()) { upper = true; break; }
            }
            if (upper) continue;
            int nat = gen.groundAt(b.getCenter().getX(), b.getCenter().getZ());
            // the y of the first block above ground level: pool pieces say how deep their floor sits
            int g = b.minY() + (p instanceof PoolElementStructurePiece pe ? pe.getGroundLevelDelta() : 0);
            if (g - nat > MAX_FILL || nat - g > MAX_CUT) continue;                         // hangs in the air / cellar
            seat[low.size()] = g;
            low.add(p);
            bb = bb == null ? new BoundingBox(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()) : BoundingBox.encapsulatingBoxes(List.of(bb, b)).orElse(bb);
        }
        if (bb == null) return EMPTY;
        Pad pad = new Pad();
        pad.x0 = bb.minX() - REACH; pad.z0 = bb.minZ() - REACH;
        pad.w = bb.getXSpan() + 2 * REACH; pad.d = bb.getZSpan() + 2 * REACH;
        int n = pad.w * pad.d;
        int[] fs = new int[n], cs = new int[n];                                             // source heights
        Arrays.fill(fs, NONE_LO); Arrays.fill(cs, NONE_HI);
        pad.foot = new boolean[n];
        for (int i = 0; i < low.size(); i++) {
            StructurePiece p = low.get(i);
            BoundingBox b = p.getBoundingBox();
            LodStructures.Foot f = LodStructures.foot(p, server.getStructureManager());
            int g = seat[i];
            for (int z = b.minZ(); z <= b.maxZ(); z++) for (int x = b.minX(); x <= b.maxX(); x++) {
                int k = (z - pad.z0) * pad.w + (x - pad.x0), base = f.baseAt(x, z);
                if (base == Integer.MAX_VALUE) continue;
                if (base <= g + 1) { fs[k] = Math.max(fs[k], base - 1); pad.foot[k] = true; }   // stands on the ground here
                if (cuts && base <= g + 4) { cs[k] = Math.min(cs[k], g - 1); pad.foot[k] = true; }
            }
        }
        int[] fd = new int[n], cd = new int[n];                                             // distance to the source, x10
        pad.fill = spread(fs, fd, pad.w, pad.d, true);
        pad.cut = spread(cs, cd, pad.w, pad.d, false);
        for (int k = 0; k < n && !pad.any; k++) pad.any = pad.fill[k] != NONE_LO || pad.cut[k] != NONE_HI;
        return pad.any ? pad : EMPTY;
    }

    /** Height the ground gives up over a distance (x10): level at the wall, then steepening to a 45 degree slope and beyond. */
    private static int drop(int d10) {
        double t = d10 / 10.0;
        return t <= 1.5 ? 0 : (int) Math.round((t - 1.5) * 0.6 + (t - 1.5) * (t - 1.5) * 0.06);
    }

    /** Two passes over the grid carry every source height outwards; the winning source of a column is the one that asks the most there. */
    private static int[] spread(int[] src, int[] dist, int w, int d, boolean up) {
        final int none = up ? NONE_LO : NONE_HI;
        int[] s = src.clone();
        for (int pass = 0; pass < 2; pass++) {
            int a = pass == 0 ? 0 : w * d - 1, step = pass == 0 ? 1 : -1;
            for (int i = 0, k = a; i < w * d; i++, k += step) {
                int x = k % w, z = k / w, bs = s[k], bd = dist[k];
                for (int q = 0; q < 4; q++) {
                    int dx = (q == 0 ? -1 : q - 2) * step, dz = (q == 0 ? 0 : -1) * step;
                    int xx = x + dx, zz = z + dz;
                    if (xx < 0 || zz < 0 || xx >= w || zz >= d) continue;
                    int j = zz * w + xx;
                    if (s[j] == none) continue;
                    int nd = dist[j] + (dx != 0 && dz != 0 ? 14 : 10);
                    if (nd > REACH * 10) continue;
                    if (bs == none || (up ? s[j] - drop(nd) > bs - drop(bd) : s[j] + drop(nd) < bs + drop(bd))) { bs = s[j]; bd = nd; }
                }
                s[k] = bs; dist[k] = bd;
            }
        }
        for (int k = 0; k < s.length; k++) if (s[k] != none) s[k] += up ? -drop(dist[k]) : drop(dist[k]);
        return s;
    }

    /** Applies pads (from {@link #gather}) to the chunk's sampled heights. */
    public static void shape(List<Object> pads, ColumnSampler cs, int[] rim, int bx, int bz) {
        if (pads.isEmpty() || !ON) return;
        final int W = 16 + 2 * ColumnSampler.RIM;
        for (int i = 0; i < W * W; i++) {                                              // the neighbours' columns, as they will be shaped there
            int x = i % W - ColumnSampler.RIM, z = i / W - ColumnSampler.RIM;
            if (x >= 0 && z >= 0 && x < 16 && z < 16) continue;
            for (Object o : pads) {
                Pad p = (Pad) o;
                int px = bx + x - p.x0, pz = bz + z - p.z0;
                if (px < 0 || pz < 0 || px >= p.w || pz >= p.d) continue;
                int lo = p.fill[pz * p.w + px], hi = p.cut[pz * p.w + px];
                if (rim[i] > hi && rim[i] - hi <= MAX_CUT + REACH) rim[i] = hi;
                if (rim[i] < lo && lo - rim[i] <= MAX_FILL + REACH) rim[i] = lo;
            }
        }
        int wet = NONE_LO;
        for (int k = 0; k < 256; k++) if (cs.waterY[k] != ColumnSampler.NO_WATER) wet = Math.max(wet, cs.waterY[k]);
        for (int k = 0; k < 256; k++) {
            int x = bx + (k & 15), z = bz + (k >> 4), y0 = cs.surfaceY[k], lo = NONE_LO, hi = NONE_HI;
            boolean foot = false;
            for (Object o : pads) {
                Pad p = (Pad) o;
                int px = x - p.x0, pz = z - p.z0;
                if (px < 0 || pz < 0 || px >= p.w || pz >= p.d) continue;
                int i = pz * p.w + px;
                lo = Math.max(lo, p.fill[i]); hi = Math.min(hi, p.cut[i]);
                foot |= p.foot[i];
            }
            boolean water = cs.waterY[k] != ColumnSampler.NO_WATER;
            int y = y0;
            if (y > hi && y - hi <= MAX_CUT + REACH && !water) y = Math.max(hi, wet);        // never open the bank of a lake or river
            if (y < lo && lo - y <= MAX_FILL + REACH) {
                // in water only what the structure stands on, and not from the bottom of the sea
                if (!water) y = lo; else if (foot && cs.waterY[k] - y0 <= 6) y = lo;
            }
            if (y == y0) continue;
            cs.surfaceY[k] = y;
            rim[((k >> 4) + ColumnSampler.RIM) * W + (k & 15) + ColumnSampler.RIM] = y;
            cs.archLo[k] = cs.archHi[k] = ColumnSampler.NO_WATER;
            cs.fallTop[k] = ColumnSampler.NO_WATER;
            if (water && y >= cs.waterY[k]) { cs.waterY[k] = ColumnSampler.NO_WATER; cs.kind[k] = ColumnSampler.LAND; }
        }
    }

    /** Dev check on finished chunks: {columns the start stands on, those with nothing solid within two blocks under them}. */
    static int[] standing(GeoChunkGenerator gen, StructureStart st, net.minecraft.world.level.LevelReader level) {
        Pad p = pad(gen, st, null);
        int n = 0, bad = 0;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        if (p.any) for (int k = 0; k < p.foot.length; k += 3) {
            if (!p.foot[k] || p.fill[k] == NONE_LO) continue;
            n++;
            boolean solid = false;
            for (int d = 0; d < 2; d++) solid |= !level.getBlockState(q.set(p.x0 + k % p.w, p.fill[k] - d, p.z0 + k / p.w)).getCollisionShape(level, q).isEmpty();
            if (!solid) bad++;
        }
        return new int[]{n, bad};
    }

    /** Dev check: share (%) of the columns a start stands on that hang more than a block over the ground, before and after shaping. */
    static int[] hanging(GeoChunkGenerator gen, StructureStart st) {
        Pad p = pad(gen, st, null);
        if (!p.any) return new int[]{0, 0};
        int n = 0, before = 0, after = 0;
        for (int k = 0; k < p.foot.length; k += 3) {
            if (!p.foot[k] || p.fill[k] == NONE_LO) continue;
            int y = gen.groundAt(p.x0 + k % p.w, p.z0 + k / p.w) - 1;
            n++;
            if (p.fill[k] - y > 1) { before++; if (p.fill[k] - y > MAX_FILL + REACH) after++; }
        }
        return n == 0 ? new int[]{0, 0} : new int[]{100 * before / n, 100 * after / n};
    }

    // ------------------------------------------------------------------ underground

    private static boolean keepsRock(StructureStart st) {
        TerrainAdjustment a = st.getStructure().terrainAdaptation();
        return a == TerrainAdjustment.ENCAPSULATE || a == TerrainAdjustment.BURY
                || a == TerrainAdjustment.BEARD_BOX && st.getStructure().step() != GenerationStep.Decoration.SURFACE_STRUCTURES;
    }

    /** Rock (true) that caves may not take: a bitset over the chunk column, or null when no such structure is near. */
    public static BitSet rockAround(StructureManager sm, ChunkAccess chunk) {
        BitSet out = null;
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ(), y0 = chunk.getMinBuildHeight(), yMax = chunk.getMaxBuildHeight() - 1;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (StructureStart st : sm.startsForStructure(chunk.getPos(), s -> s.terrainAdaptation() != TerrainAdjustment.NONE)) {
            if (!keepsRock(st)) continue;
            boolean hollow = st.getStructure().terrainAdaptation() == TerrainAdjustment.BEARD_BOX;
            for (StructurePiece sp : st.getPieces()) {
                BoundingBox b = sp.getBoundingBox();
                if (b.maxX() + 3 < bx || b.minX() - 3 > bx + 15 || b.maxZ() + 3 < bz || b.minZ() - 3 > bz + 15) continue;
                int lo = Math.max(y0, b.minY() - (hollow ? 5 : 3)), hi = Math.min(yMax, hollow ? b.minY() : b.maxY() + 3);
                for (int z = Math.max(bz, b.minZ() - 3); z <= Math.min(bz + 15, b.maxZ() + 3); z++)
                    for (int x = Math.max(bx, b.minX() - 3); x <= Math.min(bx + 15, b.maxX() + 3); x++)
                        for (int y = lo; y <= hi; y++) {
                            BlockState s = chunk.getBlockState(p.set(x, y, z));
                            if (s.isAir() || !s.getFluidState().isEmpty()) continue;
                            if (out == null) out = new BitSet();
                            out.set(((y - y0) << 8) | (z - bz) << 4 | (x - bx));
                        }
            }
        }
        return out;
    }

    /** Puts the rock back that was carved out of {@link #rockAround}. */
    public static void restoreRock(BitSet rock, ChunkAccess chunk, int deepslateTop) {
        if (rock == null) return;
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ(), y0 = chunk.getMinBuildHeight();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = rock.nextSetBit(0); i >= 0; i = rock.nextSetBit(i + 1)) {
            int y = (i >> 8) + y0;
            BlockState s = chunk.getBlockState(p.set(bx + (i & 15), y, bz + (i >> 4 & 15)));
            if (s.isAir() || !s.getFluidState().isEmpty())
                chunk.setBlockState(p, (y < deepslateTop ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState(), false);
        }
    }

    /** The hollow around buried beard_box structures (ancient cities): vanilla's own density term against solid rock. */
    public static void hollow(StructureManager sm, ChunkAccess chunk) {
        ChunkPos cp = chunk.getPos();
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        for (StructureStart st : sm.startsForStructure(cp, s -> s.terrainAdaptation() == TerrainAdjustment.BEARD_BOX && s.step() != GenerationStep.Decoration.SURFACE_STRUCTURES))
            for (StructurePiece sp : st.getPieces()) {
                BoundingBox b = sp.getBoundingBox();
                if (b.maxX() + REACH < bx || b.minX() - REACH > bx + 15 || b.maxZ() + REACH < bz || b.minZ() - REACH > bz + 15) continue;
                lo = Math.min(lo, b.minY()); hi = Math.max(hi, b.maxY() + REACH);
            }
        if (lo > hi) return;
        Beardifier beard = Beardifier.forStructuresInChunk(sm, cp);
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int top = Math.min(hi, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 8);
            for (int y = Math.max(lo, chunk.getMinBuildHeight() + 6); y <= top; y++)
                if (beard.compute(new DensityFunction.SinglePointContext(bx + x, y, bz + z)) < -0.2) chunk.setBlockState(p.set(bx + x, y, bz + z), air, false);
        }
    }
}
