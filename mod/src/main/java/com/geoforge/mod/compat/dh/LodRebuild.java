package com.geoforge.mod.compat.dh;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Which real chunks Distant Horizons has to turn into LODs on the server. DH relights and converts every chunk that is
 * loaded or saved, about a third of the CPU time while players explore - although {@link GeoDhGenerator} already draws the
 * same land, and every player's own client converts the chunks it has seen. On dedicated servers only chunks that differ
 * from the generated land are converted: those with surface structures and those whose surface somebody changed.
 * Config: config/geoforge/lod.json.
 */
public final class LodRebuild {
    private LodRebuild() {}

    /** The Geoforge overworld whose untouched chunks are skipped, or null (off). Set once its LOD generator is registered. */
    public static volatile ServerLevel active;
    private static volatile Edits edits;
    public static final AtomicLong SKIPPED = new AtomicLong(), CONVERTED = new AtomicLong();

    public static void start(ServerLevel level) {
        active = null;
        edits = null;
        if (!enabled()) return;
        edits = level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(Edits::new, Edits::load, null), "geoforge_lod_edits");
        active = level;
        Geoforge.LOG.info("Geoforge: Distant Horizons converts only changed chunks and structures ({} changed so far); set "
                + "rebuildAllChunks in config/geoforge/lod.json to convert every chunk", edits.size());
    }

    public static void stop() { active = null; edits = null; }

    private static boolean enabled() {
        String dev = System.getProperty("geoforge.lod.rebuildAll");
        if (dev != null) return !Boolean.parseBoolean(dev);
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return false;
        Path p = FabricLoader.getInstance().getConfigDir().resolve("geoforge/lod.json");
        try {
            if (!Files.exists(p)) {
                JsonObject o = new JsonObject();
                o.addProperty("_comment", "Distant Horizons on dedicated servers. rebuildAllChunks false: only chunks with structures or "
                        + "player changes are converted to LODs, everything else uses Geoforge's own LOD (much less CPU time while exploring). "
                        + "true: every chunk is converted, as DH does by default.");
                o.addProperty("rebuildAllChunks", false);
                Files.createDirectories(p.getParent());
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(o));
                return true;
            }
            JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
            return !(o.has("rebuildAllChunks") && o.get("rebuildAllChunks").getAsBoolean());
        } catch (Exception e) {
            Geoforge.LOG.warn("Geoforge: could not read {}: {}", p, e.toString());
            return true;
        }
    }

    /** True if DH need not convert this chunk: it looks like the LOD generated for it. Called from any thread. */
    public static boolean skip(Object mcLevel, ChunkAccess chunk) {
        Edits e = edits;
        if (e == null || mcLevel != active || chunk == null) return false;
        boolean plain = !e.contains(chunk.getPos().toLong()) && !hasSurfaceStructure(chunk);
        (plain ? SKIPPED : CONVERTED).incrementAndGet();
        return plain;
    }

    private static boolean hasSurfaceStructure(ChunkAccess chunk) {
        for (var ref : chunk.getAllReferences().entrySet())
            if (!ref.getValue().isEmpty() && ref.getKey().step() == GenerationStep.Decoration.SURFACE_STRUCTURES) return true;
        return false;
    }

    /** A block of a loaded chunk changed: remember the chunk if that is visible from afar. */
    public static void changed(LevelChunk chunk, int x, int y, int z, BlockState old, BlockState now) {
        Edits e = edits;
        if (e == null || chunk.getLevel() != active || old.getBlock() == now.getBlock()) return;
        if (!solid(old) && !solid(now)) return;                                       // plants, snow, water, ice, leaves, torches
        if (old.is(BlockTags.DIRT) && now.is(BlockTags.DIRT)) return;                // grass spreading or dying
        if (y < chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) - 6) return;   // underground (tree tops don't count as ground)
        e.add(chunk.getPos().toLong());
    }

    private static boolean solid(BlockState s) { return s.canOcclude() && !s.is(net.minecraft.world.level.block.Blocks.SNOW); }

    /** Chunks whose surface was changed after generation (saved with the world). */
    private static final class Edits extends SavedData {
        private final LongOpenHashSet chunks = new LongOpenHashSet();

        static Edits load(CompoundTag tag, HolderLookup.Provider reg) {
            Edits e = new Edits();
            for (long c : tag.getLongArray("chunks")) e.chunks.add(c);
            return e;
        }

        synchronized boolean contains(long c) { return chunks.contains(c); }
        synchronized int size() { return chunks.size(); }
        synchronized void add(long c) { if (chunks.add(c)) setDirty(); }

        @Override
        public synchronized CompoundTag save(CompoundTag tag, HolderLookup.Provider reg) {
            tag.putLongArray("chunks", chunks.toLongArray());
            return tag;
        }
    }

    /** Dev and tests: whether a chunk is remembered as changed. */
    public static boolean isChanged(ChunkPos p) { Edits e = edits; return e != null && e.contains(p.toLong()); }
}
