package com.geoforge.mod.structure;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.mixin.ListPoolElementAccessor;
import com.geoforge.mod.mixin.SinglePoolElementInvoker;
import com.geoforge.mod.mixin.StructureTemplateAccessor;
import com.geoforge.mod.mixin.TemplatePieceAccessor;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.GeoState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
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
import java.util.concurrent.FutureTask;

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
        private int[] top, base;
        private BlockState[] topBlock, wall;
        /** After {@link #pack}: which columns have blocks, and how many do before each 64 of them. Five of six have none, and thousands of these are kept. */
        private long[] bits;
        private int[] rank;
        Foot(int x0, int z0, int w, int d) {
            this.x0 = x0; this.z0 = z0; this.w = w; this.d = d;
            top = new int[w * d]; base = new int[w * d];
            Arrays.fill(top, Integer.MIN_VALUE);
            Arrays.fill(base, Integer.MAX_VALUE);
            topBlock = new BlockState[w * d]; wall = new BlockState[w * d];
        }
        /** Where the column's values are, -1 for a column without blocks. */
        private int at(int i) {
            if (bits == null) return top[i] == Integer.MIN_VALUE ? -1 : i;
            long b = bits[i >> 6];
            return (b >>> i & 1) == 0 ? -1 : rank[i >> 6] + Long.bitCount(b & (1L << i) - 1);
        }
        /** Keeps only the columns that have blocks; nothing can be put in after that. */
        Foot pack() {
            long[] has = new long[w * d + 63 >> 6];
            int[] before = new int[has.length];
            int n = 0;
            for (int i = 0; i < w * d; i++) {
                if ((i & 63) == 0) before[i >> 6] = n;
                if (top[i] != Integer.MIN_VALUE) { has[i >> 6] |= 1L << i; n++; }
            }
            int[] t = new int[n], b = new int[n];
            BlockState[] tb = new BlockState[n], wb = new BlockState[n];
            n = 0;
            for (int i = 0; i < w * d; i++) if (top[i] != Integer.MIN_VALUE) { t[n] = top[i]; b[n] = base[i]; tb[n] = topBlock[i]; wb[n++] = wall[i]; }
            top = t; base = b; topBlock = tb; wall = wb; rank = before; bits = has;
            return this;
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
    private static final Map<Long, FutureTask<List<Foot>>> CACHE = new ConcurrentHashMap<>(), COARSE = new ConcurrentHashMap<>();
    private static final int CACHE_MAX = 1 << 14, MARGIN = 160, MAX_BOX = 128;
    private static final Set<String> TOO_TALL = ConcurrentHashMap.newKeySet();
    public static final java.util.concurrent.atomic.AtomicLong BUILD_NS = new java.util.concurrent.atomic.AtomicLong(), BUILDS = new java.util.concurrent.atomic.AtomicLong();

    public static void start(ServerLevel overworld) { LEVEL = overworld; LodTemplates.clear(); CACHE.clear(); COARSE.clear(); BIOMES.clear(); }
    public static void stop() { LEVEL = null; LodTemplates.clear(); CACHE.clear(); COARSE.clear(); BIOMES.clear(); }
    public static boolean active() { return LEVEL != null; }

    /** For checks: every structure kept, as text. */
    public static Set<String> list() {
        Set<String> all = new TreeSet<>();
        for (var cache : List.of(CACHE, COARSE)) for (FutureTask<List<Foot>> l : cache.values()) if (l.state() == java.util.concurrent.Future.State.SUCCESS) for (Foot f : l.resultNow()) all.add(f.x0 + " " + f.z0 + " " + f.w + " x " + f.d);
        return all;
    }

    /** For timing tools: sites built, time, what is kept. */
    public static String report() {
        long feet = 0, columns = 0, used = 0;
        for (var cache : List.of(CACHE, COARSE)) for (FutureTask<List<Foot>> l : cache.values()) if (l.state() == java.util.concurrent.Future.State.SUCCESS) for (Foot f : l.resultNow()) { feet++; columns += (long) f.w * f.d; used += f.top.length; }
        return String.format("%d sites built in %.1f s, %d kept with %d structures, %.2f M columns, %.2f M of them with blocks", BUILDS.get(), BUILD_NS.get() / 1e9, CACHE.size() + COARSE.size(), feet, columns / 1e6, used / 1e6);
    }

    /** Footprints of the surface structures touching a block rectangle (empty past the given LOD step). Builds what nobody has asked for yet: seconds for a wide tile. */
    public static List<Foot> gather(int x0, int z0, int x1, int z1, int step) { return find(x0, z0, x1, z1, step, true, () -> false); }

    /** The same, given up (null) between two structures as soon as {@code stop} says so. */
    public static List<Foot> gather(int x0, int z0, int x1, int z1, int step, java.util.function.BooleanSupplier stop) { return find(x0, z0, x1, z1, step, true, stop); }

    /** The same without building anything: null when a structure here has not been built yet. */
    public static List<Foot> ready(int x0, int z0, int x1, int z1, int step) { return find(x0, z0, x1, z1, step, false, () -> false); }

    private static List<Foot> find(int x0, int z0, int x1, int z1, int step, boolean make, java.util.function.BooleanSupplier stop) {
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
            // one look a cell; a placement of some mod's own may have cells of another size
            boolean plain = rs.spacing() > 1 && rs.getClass() == RandomSpreadStructurePlacement.class && !StructureGroups.isMember(rs);
            int stride = plain ? sp : Math.max(1, sp / 2);
            for (int k = Math.floorDiv(cx0, stride) - 1; k <= Math.floorDiv(cx1, stride) + 1; k++)
                for (int l = Math.floorDiv(cz0, stride) - 1; l <= Math.floorDiv(cz1, stride) + 1; l++) {
                    ChunkPos c = rs.getPotentialStructureChunk(seed, k * stride, l * stride);
                    if (c.x < cx0 || c.z < cz0 || c.x > cx1 || c.z > cz1) continue;
                    long key = c.toLong();
                    if (chunks.contains(key) || !fits(lvl, s, c, key)) continue;
                    if (rs.isStructureChunk(state, c.x, c.z)) chunks.add(key);
                }
        }
        List<Foot> out = new ArrayList<>();
        boolean coarse = step > 4;                 // stands on the ground such tiles have; built again, exactly, for nearer ones
        var cache = coarse ? COARSE : CACHE;
        if (!make) for (long key : chunks) { var f = cache.get(key); if (f == null || !f.isDone()) return null; }
        // first what nobody is at, then what other threads have in hand
        List<FutureTask<List<Foot>>> all = new ArrayList<>();
        for (long key : chunks) {
            FutureTask<List<Foot>> f = cache.get(key);
            if (f == null) {
                if (stop.getAsBoolean()) return null;
                if (cache.size() > CACHE_MAX) cache.clear();
                FutureTask<List<Foot>> mine = new FutureTask<>(() -> coarse && lvl.getChunkSource().getGenerator() instanceof GeoChunkGenerator g
                        ? g.onCoarseGround(() -> build(lvl, new ChunkPos(key))) : build(lvl, new ChunkPos(key)));
                f = cache.putIfAbsent(key, mine);
                if (f == null) { f = mine; mine.run(); }
            }
            all.add(f);
        }
        for (var f : all) {
            List<Foot> feet;
            try { feet = f.get(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return out; } catch (java.util.concurrent.ExecutionException e) { continue; }
            for (Foot ft : feet) if (ft.x0 <= x1 && ft.z0 <= z1 && ft.x0 + ft.w > x0 && ft.z0 + ft.d > z0) out.add(ft);
        }
        return out;
    }

    // ---- which sites can hold anything at all
    /** The surface biomes around a site, coarsely: 4 x 4 looks 16 blocks apart. */
    private static final Map<Long, Set<Holder<Biome>>> BIOMES = new ConcurrentHashMap<>();
    private static final int BIOMES_MAX = 1 << 16;
    private static final class Look { WorldModel model; ColumnSampler cs; }
    private static final ThreadLocal<Look> LOOK = ThreadLocal.withInitial(Look::new);

    /**
     * Vanilla asks for the biome last, after the first piece and the exact ground: 97 of 100 sites are given up only then, at 16 ms each. Here none of the set's
     * structures being at home in any biome nearby ends it at once. For LODs only: a structure at the very edge of its biome may be missed.
     */
    private static boolean fits(ServerLevel lvl, StructureRarity.SetInfo s, ChunkPos c, long key) {
        if (!(lvl.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return true;
        Set<Holder<Biome>> here = BIOMES.get(key);
        if (here == null) {
            WorldModel m = gen.model();
            Look l = LOOK.get();
            if (l.model != m) { l.model = m; l.cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT); }
            int x0 = c.getMinBlockX() - 16, z0 = c.getMinBlockZ() - 16;
            l.cs.prepare(x0, z0, 4, 16);
            here = new HashSet<>();
            for (int k = 0; k < 16; k++) here.add(gen.geoBiomes().surface(m, l.cs, k, x0 + (k & 3) * 16, z0 + (k >> 2) * 16));
            if (BIOMES.size() > BIOMES_MAX) BIOMES.clear();
            BIOMES.put(key, here);
        }
        for (Holder<Structure> h : s.structures()) {
            if (StructureVariants.poolOf(h.value()) != null) return true;          // the others of its pool have biomes of their own
            var home = h.value().biomes();
            for (Holder<Biome> b : here) if (home.contains(b)) return true;
        }
        return false;
    }

    /** This thread builds for LODs: its templates go to {@link LodTemplates}, not to the game's own store, which lets go of nothing until memory runs out (a 450 ms pause). */
    public static final ThreadLocal<Boolean> BUILDING = new ThreadLocal<>();

    /**
     * Leaves of a template just read from its file what an LOD asks for: of every column the two highest blocks and the lowest, and whatever carries data (jigsaws,
     * spawn boxes). Before the game brings it up to date, for the few templates {@link LodTemplates} leaves to it.
     */
    public static void thin(CompoundTag t) {
        ListTag blocks = t.getList("blocks", Tag.TAG_COMPOUND), kept = new ListTag();
        List<ListTag> palettes = new ArrayList<>();
        if (t.contains("palettes", Tag.TAG_LIST)) for (Tag p : t.getList("palettes", Tag.TAG_LIST)) palettes.add((ListTag) p);
        else palettes.add(t.getList("palette", Tag.TAG_COMPOUND));
        boolean[] solid = new boolean[palettes.stream().mapToInt(ListTag::size).max().orElse(0)];
        for (ListTag p : palettes) for (int i = 0; i < p.size(); i++) solid[i] |= !LodTemplates.NOTHING.contains(p.getCompound(i).getString("Name"));
        Map<Long, int[]> columns = new java.util.HashMap<>();              // lowest, highest
        for (Tag e : blocks) {
            CompoundTag b = (CompoundTag) e;
            int state = b.getInt("state");
            if (state < 0 || state >= solid.length || !solid[state]) continue;
            ListTag pos = b.getList("pos", Tag.TAG_INT);
            int y = pos.getInt(1);
            int[] c = columns.computeIfAbsent(ChunkPos.asLong(pos.getInt(0), pos.getInt(2)), k -> new int[]{y, y});
            c[0] = Math.min(c[0], y); c[1] = Math.max(c[1], y);
        }
        for (Tag e : blocks) {
            CompoundTag b = (CompoundTag) e;
            int state = b.getInt("state");
            boolean keep = b.contains("nbt");
            if (!keep && state >= 0 && state < solid.length && solid[state]) {
                ListTag pos = b.getList("pos", Tag.TAG_INT);
                int[] c = columns.get(ChunkPos.asLong(pos.getInt(0), pos.getInt(2)));
                keep = pos.getInt(1) == c[0] || pos.getInt(1) >= c[1] - 1;
            }
            if (keep) kept.add(b);
        }
        t.put("blocks", kept);
        t.put("entities", new ListTag());
    }

    private static List<Foot> build(ServerLevel lvl, ChunkPos cp) {
        long t0 = System.nanoTime();
        List<Foot> out = new ArrayList<>();
        BUILDING.set(true);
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
                out.add(f.pack());
            }
        } catch (Throwable t) {
            Geoforge.LOG.debug("Geoforge LOD structures at {}: {}", cp, t.toString());
        } finally { BUILDING.remove(); }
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
        int[] range = new int[2];
        return column(feet, x0, z0, size, mats, range) ? range : null;
    }

    /** Of these the ones a row of columns can meet. */
    public static void row(List<Foot> feet, int z0, int size, List<Foot> out) {
        out.clear();
        for (int n = 0; n < feet.size(); n++) { Foot f = feet.get(n); if (z0 + size > f.z0 && z0 < f.z0 + f.d) out.add(f); }
    }

    /** The same into the caller's own array: top y, base y. False: nothing stands here. */
    public static boolean column(List<Foot> feet, int x0, int z0, int size, BlockState[] mats, int[] range) {
        int bestTop = Integer.MIN_VALUE, base = Integer.MAX_VALUE;
        int st = Math.max(1, size / 3);
        for (int n = 0; n < feet.size(); n++) {
            Foot f = feet.get(n);
            if (x0 + size <= f.x0 || z0 + size <= f.z0 || x0 >= f.x0 + f.w || z0 >= f.z0 + f.d) continue;
            for (int z = z0 + st / 2; z < z0 + size; z += st) for (int x = x0 + st / 2; x < x0 + size; x += st) {
                if (x < f.x0 || z < f.z0 || x >= f.x0 + f.w || z >= f.z0 + f.d) continue;
                int i = f.at((z - f.z0) * f.w + (x - f.x0));
                if (i < 0) continue;
                if (f.top[i] > bestTop) { bestTop = f.top[i]; mats[0] = f.topBlock[i]; mats[1] = f.wall[i] != null ? f.wall[i] : f.topBlock[i]; }
                base = Math.min(base, f.base[i]);
            }
        }
        range[0] = bestTop; range[1] = base;
        return bestTop != Integer.MIN_VALUE;
    }
}
