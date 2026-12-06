package com.geoforge.mod.world;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Tree atlas: what the trees of each biome really look like, measured from generated chunks (vanilla and modded
 * trees alike): canopy cover, canopy top/bottom heights, trees per chunk, leaf and log blocks. Used by the
 * Distant Horizons LOD generator so far forests match the real ones. Profiles are kept per world and in a global
 * cache (config/geoforge/tree_atlas.json) so later worlds with the same mods start with a complete atlas.
 * At world start a background survey loads a few chunks for every biome that has no profile yet.
 */
public final class TreeAtlas {
    private TreeAtlas() {}

    /** Accumulated measurements for one biome. */
    public static final class Profile {
        public int chunks, columns, canopyCols, trunks;
        public double topSum, topSq, bottomSum;
        public final Map<String, Integer> leaves = new HashMap<>(), logs = new HashMap<>();

        public double coverage() { return columns == 0 ? 0 : canopyCols / (double) columns; }
        public double topMean() { return canopyCols == 0 ? 0 : topSum / canopyCols; }
        public double topSd() { return canopyCols < 2 ? 0 : Math.sqrt(Math.max(0, topSq / canopyCols - topMean() * topMean())); }
        public double bottomMean() { return canopyCols == 0 ? 0 : bottomSum / canopyCols; }
        /** Trunks per 16x16 chunk (sampled every second column, so x4). */
        public double treesPerChunk() { return chunks == 0 ? 0 : 4.0 * trunks / chunks; }
        public String leaf() { return top(leaves); }
        public String log() { return top(logs); }
        private static String top(Map<String, Integer> m) { return m.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null); }
    }

    private static final Map<String, Profile> PROFILES = new ConcurrentHashMap<>();
    private static final int ENOUGH_CHUNKS = 8;
    private static volatile CountDownLatch surveyDone = new CountDownLatch(0);
    private static volatile Path worldFile;
    private static int sinceSave;

    public static Profile profile(Holder<Biome> b) {
        Profile p = PROFILES.get(key(b));
        return p != null && p.chunks >= 2 ? p : null;
    }

    private static String key(Holder<Biome> b) { return b.unwrapKey().map(k -> k.location().toString()).orElse("?"); }

    /** Block the caller (a DH worker) until the start-up survey finished, at most {@code seconds}. */
    public static void awaitSurvey(int seconds) {
        try { surveyDone.await(seconds, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    // ------------------------------------------------------------------ measurement

    /** Measure a freshly generated chunk (server thread). */
    public static void sample(ServerLevel level, LevelChunk chunk) {
        if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        ChunkPos cp = chunk.getPos();
        int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();
        WorldModel m = gen.model();
        ColumnSampler cs = new ColumnSampler(m, GeoChunkGenerator.MIN_Y, GeoChunkGenerator.MIN_Y + GeoChunkGenerator.HEIGHT);
        cs.prepare(bx, bz, 16, 1);
        Map<String, Profile> touched = new HashMap<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z += 2) for (int x = 0; x < 16; x += 2) {
            int k = z * 16 + x;
            if (cs.waterY[k] != ColumnSampler.NO_WATER) continue;
            int ground = cs.surfaceY[k];
            Holder<Biome> b = chunk.getNoiseBiome(x >> 2, ground >> 2, z >> 2);
            String id = key(b);
            Profile pr = PROFILES.computeIfAbsent(id, i -> new Profile());
            if (pr.chunks >= 64) continue; // saturated
            touched.put(id, pr);
            synchronized (pr) {
                pr.columns++;
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                p.set(bx + x, top, bz + z);
                BlockState t = chunk.getBlockState(p);
                if (t.is(BlockTags.LEAVES) && top > ground + 1) {
                    int y = top;
                    while (y > ground + 1) {
                        p.setY(y - 1);
                        if (!chunk.getBlockState(p).is(BlockTags.LEAVES)) break;
                        y--;
                    }
                    pr.canopyCols++;
                    double rel = top - ground;
                    pr.topSum += rel; pr.topSq += rel * rel;
                    pr.bottomSum += y - ground;
                    pr.leaves.merge(BuiltInRegistries.BLOCK.getKey(t.getBlock()).toString(), 1, Integer::sum);
                }
                p.set(bx + x, ground + 1, bz + z);
                BlockState l = chunk.getBlockState(p);
                if (l.is(BlockTags.LOGS)) {
                    pr.trunks++;
                    pr.logs.merge(BuiltInRegistries.BLOCK.getKey(l.getBlock()).toString(), 1, Integer::sum);
                }
            }
        }
        for (Profile pr : touched.values()) synchronized (pr) { pr.chunks++; }
        if (++sinceSave >= 200) { sinceSave = 0; save(); }
    }

    // ------------------------------------------------------------------ survey

    private static final TicketType<ChunkPos> SURVEY = TicketType.create("geoforge_tree_survey", Comparator.comparingLong(ChunkPos::toLong), 20 * 30);

    /** Start the survey: background search for biome locations, then short-lived tickets so those chunks generate. */
    public static void startSurvey(MinecraftServer server, GeoChunkGenerator gen) {
        if (!Boolean.parseBoolean(System.getProperty("geoforge.treeSurvey", "true"))) return;
        ServerLevel level = server.overworld();
        Set<String> wanted = new HashSet<>();
        for (Holder<Biome> h : gen.geoBiomes().picker().holders()) {
            Profile p = PROFILES.get(key(h));
            if (p == null || p.chunks < ENOUGH_CHUNKS) wanted.add(key(h));
        }
        if (wanted.isEmpty()) { Geoforge.LOG.info("Geoforge tree atlas: complete ({} biomes)", PROFILES.size()); return; }
        CountDownLatch latch = new CountDownLatch(1);
        surveyDone = latch;
        Thread t = new Thread(() -> {
            long t0 = System.nanoTime();
            List<ChunkPos> targets = new ArrayList<>();
            Map<String, Integer> found = new HashMap<>();
            // spiral search around spawn for surface biomes we still need
            outer:
            for (int r = 0; r < 220; r++) for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
                int x = di * 384, z = dj * 384;
                Holder<Biome> b = GeoChunkGenerator.surfaceBiomeAt(x, z);
                if (b == null) break outer;
                String id = key(b);
                if (!wanted.contains(id)) continue;
                int n = found.getOrDefault(id, 0);
                if (n >= 2) continue;
                found.put(id, n + 1);
                targets.add(new ChunkPos(x >> 4, z >> 4));
                if (found.size() == wanted.size() && found.values().stream().allMatch(v -> v >= 2)) break outer;
            }
            Geoforge.LOG.info("Geoforge tree atlas: surveying {} biomes at {} sites (search {} s)", found.size(), targets.size(),
                    String.format("%.1f", (System.nanoTime() - t0) / 1e9));
            // load in small batches on the server thread; the tickets expire on their own
            for (int i = 0; i < targets.size(); i += 4) {
                List<ChunkPos> batch = targets.subList(i, Math.min(targets.size(), i + 4));
                CountDownLatch b = new CountDownLatch(1);
                server.execute(() -> {
                    for (ChunkPos cp : batch) level.getChunkSource().addRegionTicket(SURVEY, cp, 0, cp);
                    b.countDown();
                });
                try {
                    b.await();
                    // wait until the batch is generated (or give up after a while)
                    for (int w = 0; w < 120; w++) {
                        boolean all = true;
                        boolean ready = server.submit(() -> batch.stream().allMatch(cp -> level.getChunkSource().getChunkNow(cp.x, cp.z) != null)).get();
                        if (!ready) all = false;
                        if (all) break;
                        Thread.sleep(250);
                    }
                    // release right away: tall chunks are memory-heavy, don't let survey sites pile up
                    server.execute(() -> { for (ChunkPos cp : batch) level.getChunkSource().removeRegionTicket(SURVEY, cp, 0, cp); });
                } catch (InterruptedException e) { break; }
                catch (java.util.concurrent.ExecutionException e) { Geoforge.LOG.warn("Geoforge tree atlas: survey batch failed", e); break; }
            }
            save();
            Geoforge.LOG.info("Geoforge tree atlas: survey done in {} s, {} biome profiles", String.format("%.0f", (System.nanoTime() - t0) / 1e9), PROFILES.size());
            latch.countDown();
        }, "Geoforge tree survey");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ persistence

    private static Path globalFile() { return FabricLoader.getInstance().getConfigDir().resolve("geoforge/tree_atlas.json"); }

    public static void load(MinecraftServer server) {
        PROFILES.clear();
        worldFile = server.getWorldPath(LevelResource.ROOT).resolve("geoforge/tree_atlas.json");
        read(globalFile());
        read(worldFile);
    }

    private static void read(Path f) {
        if (!Files.exists(f)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            Gson g = new Gson();
            for (var e : o.entrySet()) {
                Profile p = g.fromJson(e.getValue(), Profile.class);
                Profile cur = PROFILES.get(e.getKey());
                if (cur == null || p.chunks > cur.chunks) PROFILES.put(e.getKey(), p);
            }
        } catch (Exception ex) {
            Geoforge.LOG.warn("Geoforge tree atlas: could not read {}: {}", f, ex.toString());
        }
    }

    public static synchronized void save() {
        try {
            Gson g = new GsonBuilder().setPrettyPrinting().create();
            String json = g.toJson(new TreeMap<>(PROFILES));
            for (Path f : new Path[]{globalFile(), worldFile}) {
                if (f == null) continue;
                Files.createDirectories(f.getParent());
                Files.writeString(f, json);
            }
        } catch (Exception ex) {
            Geoforge.LOG.warn("Geoforge tree atlas: could not save: {}", ex.toString());
        }
    }

    /** One line per biome profile (dev). */
    public static String summary() {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(PROFILES).forEach((k, p) -> sb.append(String.format("%n  %-42s chunks %3d cover %.2f trees/chunk %5.1f top %4.1f±%.1f bottom %4.1f leaf %s log %s",
                k, p.chunks, p.coverage(), p.treesPerChunk(), p.topMean(), p.topSd(), p.bottomMean(), p.leaf(), p.log())));
        return sb.toString();
    }

    public static void clear() { PROFILES.clear(); surveyDone = new CountDownLatch(0); worldFile = null; }

    public static ResourceLocation id(String s) { return s == null ? null : ResourceLocation.tryParse(s); }
}
