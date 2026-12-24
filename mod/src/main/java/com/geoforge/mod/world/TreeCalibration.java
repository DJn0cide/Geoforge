package com.geoforge.mod.world;

import com.geoforge.mod.Geoforge;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/**
 * How many tree placements really reach the tree feature, per biome and tree type, per chunk of that biome's ground.
 * The LODs estimate tree counts from the features' placement rules, but some rules can only be decided in a real
 * world (sapling survival on the actual ground, modded filters); counting what real decoration does lets the LOD
 * scale its estimate to the truth ({@link Used}). Kept across sessions in config/geoforge/lod_tree_calibration.txt.
 */
public final class TreeCalibration {
    private TreeCalibration() {}

    private static final Map<String, DoubleAdder> AREA = new ConcurrentHashMap<>();          // biome -> chunks of ground
    private static final Map<String, LongAdder> TRIES = new ConcurrentHashMap<>();           // biome|tree -> placements tried
    private static final Map<String, LongAdder> REJECTED = new ConcurrentHashMap<>();        // ... refused by the cover factor
    private static final Map<String, LongAdder> PLACED = new ConcurrentHashMap<>();          // ... grown by the tree feature
    private static final String[] TAGS = {"T", "R", "P"};
    @SuppressWarnings("unchecked")
    private static final Map<String, LongAdder>[] COUNTS = new Map[]{TRIES, REJECTED, PLACED};
    private static volatile boolean loaded;

    /** The cover factor (treeline, stand age, disturbance, walls) refused the placement. */
    public static void rejected(Holder<Biome> b, TreeConfiguration tc) { counters(b, tc)[1].increment(); }

    /** The tree feature grew the tree. */
    public static void placed(Holder<Biome> b, TreeConfiguration tc) { counters(b, tc)[2].increment(); }

    // the three counters of a (biome, tree) pair, looked up by identity (no string keys per tree)
    private static final Map<Holder<Biome>, Map<TreeConfiguration, LongAdder[]>> PAIRS = new ConcurrentHashMap<>();

    private static LongAdder[] counters(Holder<Biome> b, TreeConfiguration tc) {
        load();
        return PAIRS.computeIfAbsent(b, k -> new ConcurrentHashMap<>()).computeIfAbsent(tc, t -> {
            String k = biomeId(b) + "|" + key(t);
            return new LongAdder[]{TRIES.computeIfAbsent(k, kk -> new LongAdder()), REJECTED.computeIfAbsent(k, kk -> new LongAdder()),
                    PLACED.computeIfAbsent(k, kk -> new LongAdder())};
        });
    }

    /**
     * The counts of a biome as the LODs use them: a copy taken once enough of it is known and again each time the measured ground has doubled, the same
     * for all threads and kept in the file. Live counts would give the same far tree another kind or colour from tile to tile and from start to start.
     */
    public static final class Used {
        public final double area;
        private final Map<String, long[]> counts = new java.util.HashMap<>();       // tree -> tried, refused, grown
        private Used(double area) { this.area = area; }

        /** Measured placements of a tree type per chunk of the biome's ground. */
        public double perChunk(TreeConfiguration tc) { long[] n = counts.get(key(tc)); return n == null ? 0 : n[0] / area; }

        /**
         * Measured share of placements the tree feature completes once the cover factor let them through (the ground fits
         * the tree's clearance box), or NaN with fewer than 20 such placements.
         */
        public double success(TreeConfiguration tc) {
            long[] n = counts.get(key(tc));
            long t = n == null ? 0 : n[0] - n[1];
            return t < 20 ? Double.NaN : Math.min(1, n[2] / (double) t);
        }
    }

    /** Chunks of a biome's ground decorated before its measured counts replace the estimate. */
    private static final double ENOUGH = 6;
    private static final Map<String, Used> USED = new ConcurrentHashMap<>();
    private static final class Biome_ {
        final String id;
        final DoubleAdder live;
        volatile Used used;
        Biome_(String id) { this.id = id; live = AREA.computeIfAbsent(id, k -> new DoubleAdder()); used = USED.get(id); }
    }
    private static final Map<Holder<Biome>, Biome_> BIOMES = new ConcurrentHashMap<>();
    private static Biome_ biome(Holder<Biome> b) { Biome_ e = BIOMES.get(b); return e != null ? e : BIOMES.computeIfAbsent(b, k -> { load(); return new Biome_(biomeId(k)); }); }

    /** What the LODs know of this biome, null while too little of it was seen. The same object as long as nothing changes. */
    public static Used used(Holder<Biome> b) {
        Biome_ e = biome(b);
        Used u = e.used;
        double a = e.live.sum();
        return a < ENOUGH || u != null && a < 2 * u.area ? u : renew(e);
    }

    private static synchronized Used renew(Biome_ e) {
        Used u = USED.get(e.id);
        double a = e.live.sum();
        if (u == null || a >= 2 * u.area) {
            u = new Used(a);
            String of = e.id + "|";
            for (int i = 0; i < COUNTS.length; i++) for (var n : COUNTS[i].entrySet())
                if (n.getKey().startsWith(of)) u.counts.computeIfAbsent(n.getKey().substring(of.length()), k -> new long[3])[i] = n.getValue().sum();
            USED.put(e.id, u);
        }
        return e.used = u;
    }

    /** Stable key of a tree type: trunk and leaves blocks plus the trunk height range. */
    public static String treeKey(TreeConfiguration tc) {
        var r = net.minecraft.util.RandomSource.create(1);
        int lo = Integer.MAX_VALUE, hi = 0;
        for (int i = 0; i < 8; i++) { int h = tc.trunkPlacer.getTreeHeight(r); lo = Math.min(lo, h); hi = Math.max(hi, h); }
        String log = BuiltInRegistries.BLOCK.getKey(tc.trunkProvider.getState(r, net.minecraft.core.BlockPos.ZERO).getBlock()).getPath();
        String leaf = BuiltInRegistries.BLOCK.getKey(tc.foliageProvider.getState(r, net.minecraft.core.BlockPos.ZERO).getBlock()).getPath();
        return log + "/" + leaf + "/" + lo + "-" + hi + "/" + tc.trunkPlacer.getClass().getSimpleName();
    }

    private static final Map<TreeConfiguration, String> KEYS = new ConcurrentHashMap<>();

    public static String key(TreeConfiguration tc) { return KEYS.computeIfAbsent(tc, TreeCalibration::treeKey); }

    static String biomeId(Holder<Biome> b) { return b.unwrapKey().map(k -> k.location().toString()).orElse("?"); }

    /** A decorated chunk's ground: share of its surface per biome (16 samples). */
    static void area(Holder<Biome> b, double chunks) { biome(b).live.add(chunks); }

    /** A tree placement reached the tree feature (before Geoforge's cover factors). */
    public static void tried(Holder<Biome> b, TreeConfiguration tc) {
        counters(b, tc)[0].increment();
    }

    private static Path file() { return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("geoforge").resolve("lod_tree_calibration.txt"); }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            for (String line : Files.readAllLines(f)) {
                String[] p = line.split("\t");
                if (p.length != 3) continue;
                if (p[0].equals("UA")) USED.put(p[1], new Used(Double.parseDouble(p[2])));
                else if (p[0].equals("A")) AREA.computeIfAbsent(p[1], k -> new DoubleAdder()).add(Double.parseDouble(p[2]));
                else for (int i = 0; i < TAGS.length; i++)
                    if (p[0].equals(TAGS[i])) COUNTS[i].computeIfAbsent(p[1], k -> new LongAdder()).add(Long.parseLong(p[2]));
                    else if (p[0].equals("U" + TAGS[i])) {
                        int bar = p[1].indexOf('|');
                        Used u = USED.get(p[1].substring(0, bar));             // its area stands before its counts
                        if (u != null) u.counts.computeIfAbsent(p[1].substring(bar + 1), k -> new long[3])[i] = Long.parseLong(p[2]);
                    }
            }
        } catch (Exception e) {
            Geoforge.LOG.warn("Geoforge: could not read the LOD tree calibration: {}", e.toString());
        }
    }

    /** Saves the counts (server stop). */
    public static synchronized void save() {
        if (!loaded || AREA.isEmpty()) return;
        try {
            StringBuilder sb = new StringBuilder();
            AREA.forEach((k, v) -> sb.append("A\t").append(k).append('\t').append(v.sum()).append('\n'));
            for (int i = 0; i < TAGS.length; i++) {
                String tag = TAGS[i];
                COUNTS[i].forEach((k, v) -> sb.append(tag).append('\t').append(k).append('\t').append(v.sum()).append('\n'));
            }
            USED.forEach((k, u) -> {
                sb.append("UA\t").append(k).append('\t').append(u.area).append('\n');
                u.counts.forEach((t, n) -> {
                    for (int i = 0; i < TAGS.length; i++) sb.append('U').append(TAGS[i]).append('\t').append(k).append('|').append(t).append('\t').append(n[i]).append('\n');
                });
            });
            Files.createDirectories(file().getParent());
            Files.writeString(file(), sb.toString());
        } catch (Exception e) {
            Geoforge.LOG.warn("Geoforge: could not save the LOD tree calibration: {}", e.toString());
        }
    }
}
