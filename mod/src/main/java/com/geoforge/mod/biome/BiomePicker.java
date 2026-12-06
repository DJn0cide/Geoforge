package com.geoforge.mod.biome;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.BiomeClassifier;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

import java.util.*;

/**
 * Maps classifier results to biome holders using the compat table (listed + auto-drafted entries).
 * Immutable once built; rebuilt lazily when the table instance changes. Thread-safe.
 */
public final class BiomePicker {
    private final BiomeTable table;
    private final Map<ResourceLocation, Holder<Biome>> holders;
    private final List<Candidate>[] byTerrain;
    private final List<Candidate> caves;
    private final Holder<Biome> fallback, deepDark;
    public final List<BiomeTable.Entry> allEntries;

    record Candidate(BiomeTable.Entry entry, Holder<Biome> holder) {}

    @SuppressWarnings("unchecked")
    public BiomePicker(BiomeTable table, HolderSet<Biome> candidates) {
        this.table = table;
        Map<ResourceLocation, Holder<Biome>> hs = new TreeMap<>();
        for (Holder<Biome> h : candidates) h.unwrapKey().ifPresent(k -> hs.put(k.location(), h));
        this.holders = hs;
        byTerrain = new List[BiomeClassifier.NAMES.length];
        for (int i = 0; i < byTerrain.length; i++) byTerrain[i] = new ArrayList<>();
        caves = new ArrayList<>();
        List<BiomeTable.Entry> all = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Holder<Biome>> e : hs.entrySet()) {
            BiomeTable.Entry entry = table.get(e.getKey());
            if (entry == null) entry = BiomeDrafts.draft(e.getKey(), e.getValue());
            all.add(entry);
            if (entry.weight() <= 0) continue;
            Candidate c = new Candidate(entry, e.getValue());
            if (entry.role() == BiomeTable.Role.CAVE) { caves.add(c); continue; }
            for (int t = 0; t < byTerrain.length; t++) if (entry.allows(t)) byTerrain[t].add(c);
        }
        allEntries = Collections.unmodifiableList(all);
        fallback = hs.getOrDefault(Biomes.PLAINS.location(), hs.isEmpty() ? null : hs.values().iterator().next());
        deepDark = hs.get(Biomes.DEEP_DARK.location());
    }

    public BiomeTable table() { return table; }

    public Collection<Holder<Biome>> holders() { return holders.values(); }

    public Holder<Biome> holder(ResourceKey<Biome> key) {
        return holders.getOrDefault(key.location(), fallback);
    }

    public BiomeTable.Entry entryFor(Holder<Biome> h) {
        ResourceLocation id = h.unwrapKey().map(ResourceKey::location).orElse(null);
        if (id == null) return null;
        BiomeTable.Entry e = table.get(id);
        return e != null ? e : BiomeDrafts.draft(id, h);
    }

    private static double roleMult(BiomeTable.Role r) {
        return switch (r) { case CORE -> 1.0; case VARIANT -> 0.45; case RARE -> 0.08; case TRANSITION -> 0.0; case CAVE -> 0.0; };
    }

    private static double dist2(BiomeTable.Entry e, double t, double h) {
        double dt = (t - e.temperature()) / 7.0, dh = (h - e.humidity()) / 0.2;
        return dt * dt + dh * dh;
    }

    public Holder<Biome> pick(BiomeClassifier.Result r) {
        List<Candidate> list = byTerrain[r.terrain];
        if (list.isEmpty()) {
            // sensible fallbacks between classes
            int alt = switch (r.terrain) {
                case BiomeClassifier.SALT_FLAT, BiomeClassifier.LAKE, BiomeClassifier.WETLAND, BiomeClassifier.PLATEAU -> BiomeClassifier.LOWLAND;
                case BiomeClassifier.HIGH_ALPINE -> BiomeClassifier.MOUNTAIN;
                case BiomeClassifier.MOUNTAIN -> BiomeClassifier.UPLAND;
                case BiomeClassifier.SHELF -> BiomeClassifier.OCEAN;
                default -> BiomeClassifier.LOWLAND;
            };
            list = byTerrain[alt];
            if (list.isEmpty()) return fallback;
        }
        // transition biomes along patch borders
        if (r.border && r.borderRand < 0.65) {
            Holder<Biome> tr = weighted(list, r, true, r.borderRand / 0.65);
            if (tr != null) return tr;
        }
        Holder<Biome> h = weighted(list, r, false, r.patchRand);
        return h != null ? h : fallback;
    }

    private Holder<Biome> weighted(List<Candidate> list, BiomeClassifier.Result r, boolean transition, double rnd) {
        double best = Double.MAX_VALUE;
        for (Candidate c : list) {
            if ((c.entry.role() == BiomeTable.Role.TRANSITION) != transition) continue;
            best = Math.min(best, dist2(c.entry, r.temp, r.hum));
        }
        if (best == Double.MAX_VALUE || (transition && best > 1.5)) return null;
        double total = 0;
        double limit = best + 0.8;
        for (Candidate c : list) {
            if ((c.entry.role() == BiomeTable.Role.TRANSITION) != transition) continue;
            double d = dist2(c.entry, r.temp, r.hum);
            if (d > limit) continue;
            total += c.entry.weight() * (transition ? 1 : roleMult(c.entry.role())) * Math.exp(-(d - best));
        }
        if (total <= 0) return null;
        double x = rnd * total;
        Holder<Biome> last = null;
        for (Candidate c : list) {
            if ((c.entry.role() == BiomeTable.Role.TRANSITION) != transition) continue;
            double d = dist2(c.entry, r.temp, r.hum);
            if (d > limit) continue;
            double wgt = c.entry.weight() * (transition ? 1 : roleMult(c.entry.role())) * Math.exp(-(d - best));
            last = c.holder;
            if ((x -= wgt) < 0) return c.holder;
        }
        return last;
    }

    /**
     * Cave biome at a block position (game coords) or null to keep the surface biome.
     * @param depthBelowDatum blocks below the local datum
     */
    public Holder<Biome> cave(long seed, int gx, int y, int gz, double depthBelowDatum, double temp, double hum) {
        double n = Noise.gradient3(Hash.hash(seed, 0xCA7EL), gx / 420.0, y / 140.0, gz / 420.0);
        if (deepDark != null && depthBelowDatum > 80) {
            double dd = Noise.gradient3(Hash.hash(seed, 0xDDL), gx / 900.0, y / 200.0, gz / 900.0);
            if (dd > 0.42) return deepDark;
        }
        if (n < 0.22 || caves.isEmpty()) return null;
        double best = Double.MAX_VALUE;
        Candidate pick = null;
        double jitter = Hash.unit(Hash.hash(seed, gx >> 7, y >> 6, gz >> 7)) * 0.6;
        for (Candidate c : caves) {
            double d = dist2(c.entry, temp, hum) - jitter * c.entry.weight();
            if (d < best) { best = d; pick = c; }
        }
        return pick == null ? null : pick.holder;
    }
}
