package com.geoforge.mod.structure;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.mixin.ListPoolElementAccessor;
import com.geoforge.mod.mixin.SinglePoolElementInvoker;
import com.geoforge.mod.mixin.StructureTemplateAccessor;
import com.geoforge.mod.mixin.TemplatePieceAccessor;
import com.geoforge.mod.world.GeoState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.ListPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Real structures for LODs, before their chunks exist. For every structure site near an LOD tile the chunk's own
 * structure step runs on a scratch chunk (same placement, pools, biome checks and start heights as the real chunk),
 * and the pieces' templates are read, not placed: per block column the highest block and the block under it.
 * Structures that are not built from templates (old-style pieces) show as their bounding boxes. Underground
 * structures are skipped.
 */
public final class LodStructures {
    private LodStructures() {}

    /** Columns of one structure over its bounding rectangle; top = Integer.MIN_VALUE where it has no block. */
    public static final class Foot {
        public final int x0, z0, w, d;
        public final int[] top, base;
        public final BlockState[] topBlock, wall;
        Foot(int x0, int z0, int w, int d) {
            this.x0 = x0; this.z0 = z0; this.w = w; this.d = d;
            top = new int[w * d]; base = new int[w * d];
            Arrays.fill(top, Integer.MIN_VALUE);
            Arrays.fill(base, Integer.MAX_VALUE);
            topBlock = new BlockState[w * d]; wall = new BlockState[w * d];
        }
        /** Lowest block of the column, Integer.MAX_VALUE if it has none. */
        int baseAt(int x, int z) { return base[(z - z0) * w + (x - x0)]; }
        void put(int x, int y, int z, BlockState s) {
            int i = (z - z0) * w + (x - x0);
            if (i < 0 || x < x0 || x >= x0 + w || z < z0 || z >= z0 + d) return;
            if (y > top[i]) { wall[i] = top[i] == y - 1 ? topBlock[i] : null; topBlock[i] = s; top[i] = y; }
            else if (y == top[i] - 1) wall[i] = s;
            if (y < base[i]) base[i] = y;
        }
    }

    /** The columns of one piece. */
    static Foot foot(StructurePiece p, StructureTemplateManager tm) {
        BoundingBox b = p.getBoundingBox();
        Foot f = new Foot(b.minX(), b.minZ(), b.getXSpan(), b.getZSpan());
        piece(p, tm, f);
        return f;
    }

    private static volatile ServerLevel LEVEL;
    private static final Map<Long, List<Foot>> CACHE = new ConcurrentHashMap<>();
    private static final int CACHE_MAX = 4096, MARGIN = 160, MAX_BOX = 128;
    private static final Set<String> TOO_TALL = ConcurrentHashMap.newKeySet();
    public static final java.util.concurrent.atomic.AtomicLong BUILD_NS = new java.util.concurrent.atomic.AtomicLong(), BUILDS = new java.util.concurrent.atomic.AtomicLong();

    public static void start(ServerLevel overworld) { LEVEL = overworld; CACHE.clear(); }
    public static void stop() { LEVEL = null; CACHE.clear(); }
    public static boolean active() { return LEVEL != null; }

    /** Footprints of the surface structures touching a block rectangle (empty past the given LOD step). */
    public static List<Foot> gather(int x0, int z0, int x1, int z1, int step) {
        ServerLevel lvl = LEVEL;
        if (lvl == null || step > 16) return List.of();
        var state = lvl.getChunkSource().getGeneratorState();
        long seed = state.getLevelSeed();
        int cx0 = (x0 - MARGIN) >> 4, cz0 = (z0 - MARGIN) >> 4, cx1 = (x1 + MARGIN) >> 4, cz1 = (z1 + MARGIN) >> 4;
        Set<Long> chunks = new HashSet<>();
        for (StructureRarity.SetInfo s : StructureRarity.sets()) {
            if (s.category() == StructureRarity.Category.UNDERGROUND) continue;
            if (!(s.placement() instanceof RandomSpreadStructurePlacement rs)) continue;
            int sp = Math.max(2, (int) Math.round(rs.spacing() * GeoState.structureSpacing * StructureRarity.mul(rs)));
            int stride = Math.max(1, sp / 2);
            for (int k = Math.floorDiv(cx0, stride) - 1; k <= Math.floorDiv(cx1, stride) + 1; k++)
                for (int l = Math.floorDiv(cz0, stride) - 1; l <= Math.floorDiv(cz1, stride) + 1; l++) {
                    ChunkPos c = rs.getPotentialStructureChunk(seed, k * stride, l * stride);
                    if (c.x < cx0 || c.z < cz0 || c.x > cx1 || c.z > cz1) continue;
                    long key = c.toLong();
                    if (chunks.contains(key)) continue;
                    if (rs.isStructureChunk(state, c.x, c.z)) chunks.add(key);
                }
        }
        List<Foot> out = new ArrayList<>();
        for (long key : chunks) {
            List<Foot> f = CACHE.get(key);
            if (f == null) {
                f = build(lvl, new ChunkPos(key));
                if (CACHE.size() > CACHE_MAX) CACHE.clear();
                CACHE.put(key, f);
            }
            for (Foot ft : f) if (ft.x0 <= x1 && ft.z0 <= z1 && ft.x0 + ft.w > x0 && ft.z0 + ft.d > z0) out.add(ft);
        }
        return out;
    }

    private static List<Foot> build(ServerLevel lvl, ChunkPos cp) {
        long t0 = System.nanoTime();
        List<Foot> out = new ArrayList<>();
        try {
            ProtoChunk pc = new ProtoChunk(cp, UpgradeData.EMPTY, lvl, lvl.registryAccess().registryOrThrow(Registries.BIOME), null);
            StructureTemplateManager tm = lvl.getServer().getStructureManager();
            lvl.getChunkSource().getGenerator().createStructures(lvl.registryAccess(), lvl.getChunkSource().getGeneratorState(),
                    lvl.structureManager(), pc, tm);
            var gen = lvl.getChunkSource().getGenerator();
            for (StructureStart st : pc.getAllStarts().values()) {
                if (!st.isValid()) continue;
                BoundingBox bb = st.getBoundingBox();
                int ground = gen.getBaseHeight(bb.getCenter().getX(), bb.getCenter().getZ(),
                        net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, lvl, lvl.getChunkSource().randomState());
                if (bb.maxY() < ground - 3) continue;                                   // underground
                Foot f = new Foot(bb.minX(), bb.minZ(), bb.getXSpan(), bb.getZSpan());
                for (StructurePiece p : st.getPieces()) piece(p, tm, f);
                out.add(f);
            }
        } catch (Throwable t) {
            Geoforge.LOG.debug("Geoforge LOD structures at {}: {}", cp, t.toString());
        }
        BUILD_NS.addAndGet(System.nanoTime() - t0);
        BUILDS.incrementAndGet();
        return out;
    }

    private static void piece(StructurePiece p, StructureTemplateManager tm, Foot f) {
        if (p instanceof PoolElementStructurePiece pe) {
            if (pe.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING) return;   // paths, fields
            for (StructurePoolElement e : flatten(pe.getElement())) {
                if (!(e instanceof SinglePoolElement se)) continue;
                StructureTemplate t = ((SinglePoolElementInvoker) se).geoforge$template(tm);
                template(t, new StructurePlaceSettings().setRotation(pe.getRotation()), pe.getPosition(), f);
            }
        } else if (p instanceof TemplateStructurePiece tp) {
            TemplatePieceAccessor a = (TemplatePieceAccessor) tp;
            template(a.geoforge$template(), a.geoforge$settings(), a.geoforge$position(), f);
        } else {
            BoundingBox b = p.getBoundingBox();
            if (b.getYSpan() > MAX_BOX) {       // a box that says nothing about the building (seen: 1,500 blocks): nothing beats a pillar to the sky
                if (TOO_TALL.add(p.getClass().getName())) Geoforge.LOG.info("Geoforge LOD: {} has a box {} blocks tall, left out", p.getClass().getName(), b.getYSpan());
                return;
            }
            String n = p.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            BlockState s = n.contains("desert") ? Blocks.SANDSTONE.defaultBlockState() : n.contains("jungle") ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                    : n.contains("swamp") ? Blocks.SPRUCE_PLANKS.defaultBlockState() : n.contains("monument") ? Blocks.PRISMARINE_BRICKS.defaultBlockState()
                    : n.contains("igloo") ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState();
            for (int z = b.minZ(); z <= b.maxZ(); z++) for (int x = b.minX(); x <= b.maxX(); x++) {
                f.put(x, b.minY(), z, s);
                f.put(x, b.maxY() - 1, z, s);
                f.put(x, b.maxY(), z, s);
            }
        }
    }

    private static List<StructurePoolElement> flatten(StructurePoolElement e) {
        if (e instanceof ListPoolElement l) {
            List<StructurePoolElement> out = new ArrayList<>();
            for (StructurePoolElement x : ((ListPoolElementAccessor) l).geoforge$elements()) out.addAll(flatten(x));
            return out;
        }
        return List.of(e);
    }

    private static boolean skip(BlockState s) {
        Block b = s.getBlock();
        return s.isAir() || b == Blocks.STRUCTURE_VOID || b == Blocks.JIGSAW || b == Blocks.STRUCTURE_BLOCK || b == Blocks.BARRIER
                || b == Blocks.LIGHT || !s.getFluidState().isEmpty() && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock;
    }

    private static void template(StructureTemplate t, StructurePlaceSettings ps, BlockPos origin, Foot f) {
        if (t == null) return;
        List<StructureTemplate.Palette> palettes = ((StructureTemplateAccessor) t).geoforge$palettes();
        if (palettes.isEmpty()) return;
        StructureTemplate.Palette pal = ps.getRandomPalette(palettes, origin);
        for (StructureTemplate.StructureBlockInfo info : pal.blocks()) {
            if (skip(info.state())) continue;
            BlockPos w = StructureTemplate.calculateRelativePosition(ps, info.pos()).offset(origin);
            f.put(w.getX(), w.getY(), w.getZ(), info.state().rotate(ps.getRotation()));
        }
    }

    /** Column query: [top y, base y] or null, and the top block / the block under it in mats[0] / mats[1]. */
    public static int[] column(List<Foot> feet, int x0, int z0, int size, BlockState[] mats) {
        int bestTop = Integer.MIN_VALUE, base = Integer.MAX_VALUE;
        int st = Math.max(1, size / 3);
        for (Foot f : feet) {
            if (x0 + size <= f.x0 || z0 + size <= f.z0 || x0 >= f.x0 + f.w || z0 >= f.z0 + f.d) continue;
            for (int z = z0 + st / 2; z < z0 + size; z += st) for (int x = x0 + st / 2; x < x0 + size; x += st) {
                if (x < f.x0 || z < f.z0 || x >= f.x0 + f.w || z >= f.z0 + f.d) continue;
                int i = (z - f.z0) * f.w + (x - f.x0);
                if (f.top[i] == Integer.MIN_VALUE) continue;
                if (f.top[i] > bestTop) { bestTop = f.top[i]; mats[0] = f.topBlock[i]; mats[1] = f.wall[i] != null ? f.wall[i] : f.topBlock[i]; }
                base = Math.min(base, f.base[i]);
            }
        }
        return bestTop == Integer.MIN_VALUE ? null : new int[]{bestTop, base};
    }
}
