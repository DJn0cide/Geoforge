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
 * scale its estimate to the truth. Kept across sessions in config/geoforge/lod_tree_calibration.txt.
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
     * Measured share of placements the tree feature completes once the cover factor let them through (the ground fits
     * the tree's clearance box), or NaN with fewer than 20 such placements.
     */
    public static double success(Holder<Biome> b, TreeConfiguration tc) {
        load();
        String k = biomeId(b) + "|" + key(tc);
        long t = sum(TRIES, k) - sum(REJECTED, k);
        return t < 20 ? Double.NaN : Math.min(1, sum(PLACED, k) / (double) t);
    }

    private static long sum(Map<String, LongAdder> m, String k) { LongAdder a = m.get(k); return a == null ? 0 : a.sum(); }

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
    static void area(Holder<Biome> b, double chunks) { load(); AREA.computeIfAbsent(biomeId(b), k -> new DoubleAdder()).add(chunks); }

    /** A tree placement reached the tree feature (before Geoforge's cover factors). */
    public static void tried(Holder<Biome> b, TreeConfiguration tc) {
        counters(b, tc)[0].increment();
    }

    /** Chunks of the biome's ground decorated so far. */
    public static double area(Holder<Biome> b) {
        load();
        DoubleAdder a = AREA.get(biomeId(b));
        return a == null ? 0 : a.sum();
    }

    /** Measured placements of a tree type per chunk of the biome's ground, or NaN when not enough is known yet. */
    public static double perChunk(Holder<Biome> b, TreeConfiguration tc, double minArea) {
        double a = area(b);
        if (a < minArea) return Double.NaN;
        LongAdder t = TRIES.get(biomeId(b) + "|" + key(tc));
        return (t == null ? 0 : t.sum()) / a;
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
                if (p[0].equals("A")) AREA.computeIfAbsent(p[1], k -> new DoubleAdder()).add(Double.parseDouble(p[2]));
                else for (int i = 0; i < TAGS.length; i++)
                    if (p[0].equals(TAGS[i])) COUNTS[i].computeIfAbsent(p[1], k -> new LongAdder()).add(Long.parseLong(p[2]));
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
            Files.createDirectories(file().getParent());
            Files.writeString(file(), sb.toString());
        } catch (Exception e) {
            Geoforge.LOG.warn("Geoforge: could not save the LOD tree calibration: {}", e.toString());
        }
    }
}
