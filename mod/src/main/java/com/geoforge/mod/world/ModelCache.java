package com.geoforge.mod.world;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.sim.L0Sim;
import com.geoforge.mod.Geoforge;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;

/**
 * Builds (once) and caches world models keyed by the macro settings hash. The model is a deterministic
 * function of the settings, so client and server rebuild identical models independently.
 */
public final class ModelCache {
    private ModelCache() {}

    private static final ConcurrentHashMap<Long, CompletableFuture<WorldModel>> CACHE = new ConcurrentHashMap<>();
    /** Progress of the build in flight (0..1) and its stage, for UI. */
    public static volatile double progress = 1.0;
    public static volatile String stage = "";

    /** Macro data depends only on the macro hash; spawn/biome/structure settings are applied by a cheap wrapper. */
    private static long key(GeoSettings s) { return s.macroHash(); }

    public static CompletableFuture<WorldModel> request(GeoSettings s) {
        CompletableFuture<WorldModel> base = CACHE.computeIfAbsent(key(s), k -> CompletableFuture.supplyAsync(() -> build(s), r -> {
            Thread t = new Thread(r, "Geoforge model builder");
            t.setDaemon(true);
            t.start();
        }));
        return base.thenApply(b -> b.settings.equals(s) ? b : new WorldModel(s, b.l0, b.hydro));
    }

    /** Blocks until the model is available. */
    public static WorldModel get(GeoSettings s) {
        return request(s).join();
    }

    public static boolean isReady(GeoSettings s) {
        CompletableFuture<WorldModel> f = CACHE.get(key(s));
        return f != null && f.isDone() && !f.isCompletedExceptionally();
    }

    public static java.nio.file.Path cacheDir() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("geoforge-cache");
    }

    private static WorldModel build(GeoSettings s) {
        long t0 = System.nanoTime();
        java.nio.file.Path file = cacheDir().resolve(com.geoforge.core.io.ModelIO.fileName(s));
        if (java.nio.file.Files.exists(file)) {
            try {
                stage = "loading cached model";
                progress = 0.5;
                WorldModel cached = com.geoforge.core.io.ModelIO.read(s, file);
                if (cached != null) {
                    progress = 1;
                    stage = "done";
                    Geoforge.LOG.info("Planet model loaded from cache in {} s ({})", String.format("%.1f", (System.nanoTime() - t0) / 1e9), file.getFileName());
                    return cached;
                }
            } catch (Exception e) {
                Geoforge.LOG.warn("Geoforge: model cache unreadable ({}), rebuilding", e.toString());
            }
        }
        WorldModel built = build0(s, t0);
        Thread w = new Thread(() -> {
            try {
                com.geoforge.core.io.ModelIO.write(built, file);
                prune();
            } catch (Exception e) {
                Geoforge.LOG.warn("Geoforge: could not write model cache: {}", e.toString());
            }
        }, "Geoforge model cache writer");
        w.setDaemon(true);
        w.start();
        return built;
    }

    /** Keep the four most recent cached models. */
    private static void prune() throws java.io.IOException { prune(".bin.gz", 4); }
    /** Pictures of the planet are small: the eight used last stay. */
    public static void prunePictures() throws java.io.IOException { prune(".view", 8); }

    private static void prune(String kind, int keep) throws java.io.IOException {
        try (var st = java.nio.file.Files.list(cacheDir())) {
            var files = st.filter(f -> f.getFileName().toString().endsWith(kind))
                    .sorted(java.util.Comparator.comparingLong((java.nio.file.Path f) -> f.toFile().lastModified()).reversed()).toList();
            for (int i = keep; i < files.size(); i++) java.nio.file.Files.deleteIfExists(files.get(i));
        }
    }

    private static WorldModel build0(GeoSettings s, long t0) {
        Geoforge.LOG.info("Building planet model (seed {}, worldgen v{}, settings hash {})", s.seed(),
                GeoSettings.WORLDGEN_VERSION, Long.toHexString(s.hash()));
        L0Sim.Progress p = (st, f) -> { progress = f; stage = st; };
        progress = 0;
        WorldModel m = WorldModel.build(s, p);
        progress = 1;
        stage = "done";
        Geoforge.LOG.info("Planet model ready in {} s (spawn at map {}, {}; L1 rivers {}, lakes {}; content hash {})",
                String.format("%.1f", (System.nanoTime() - t0) / 1e9), m.spawnX, m.spawnZ, m.hydro.rivers.size(),
                m.hydro.lakeLevel.length, Long.toHexString(m.contentHash()));
        return m;
    }

    /** Drop models no longer needed (e.g. after leaving a world) to free memory. */
    public static void clear() { CACHE.clear(); }
}
