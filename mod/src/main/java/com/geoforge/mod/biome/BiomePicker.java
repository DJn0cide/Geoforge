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
    /** The same without biomes in autumn colours, for the green countries (Result.green). */
    private final List<Candidate>[] greenByTerrain;
    private final List<Candidate> caves;
    private final Holder<Biome> fallback, deepDark;
    public final List<BiomeTable.Entry> allEntries;

    static final class Candidate {
        final BiomeTable.Entry entry;
        final Holder<Biome> holder;
        /** FOREST, OPEN, OLD; 0 until first asked for (tags are not there yet when the table is made). */
        byte traits;
        final boolean transition, rare, common;
        /** Its weight in a draw, before the climate. */
        final double weight;
        Candidate(BiomeTable.Entry entry, Holder<Biome> holder) {
            this.entry = entry; this.holder = holder;
            BiomeTable.Role r = entry.role();
            transition = r == BiomeTable.Role.TRANSITION; rare = r == BiomeTable.Role.RARE;
            common = !transition && !rare && r != BiomeTable.Role.CAVE;
            weight = entry.weight() * (transition ? 1 : roleMult(r));
        }
    }
    private static final byte KNOWN = 1, FOREST = 2, OPEN = 4, OLD = 8;

    /** Asked per candidate and column, so without a map and without looking at names. */
    private boolean has(Candidate c, byte trait) {
        int t = c.traits;
        if (t == 0) {
            String id = c.holder.unwrapKey().map(k -> k.location().getPath()).orElse("");
            boolean forest = isForest(c.holder);
            t = KNOWN | (forest ? FOREST : 0) | (isOpenGrass(c.holder) ? OPEN : 0)
                    | (forest && (id.contains("old_growth") || id.contains("ancient") || id.contains("primeval")) ? OLD : 0);
            c.traits = (byte) t;
        }
        return (t & trait) != 0;
    }

    @SuppressWarnings("unchecked")
    public BiomePicker(BiomeTable table, HolderSet<Biome> candidates) {
        this.table = table;
        Map<ResourceLocation, Holder<Biome>> hs = new TreeMap<>();
        for (Holder<Biome> h : candidates) h.unwrapKey().ifPresent(k -> hs.put(k.location(), h));
        this.holders = hs;
        byTerrain = new List[BiomeClassifier.NAMES.length];
        for (int i = 0; i < byTerrain.length; i++) byTerrain[i] = new ArrayList<>();
        greenByTerrain = new List[byTerrain.length];
        for (int i = 0; i < byTerrain.length; i++) greenByTerrain[i] = new ArrayList<>();
        caves = new ArrayList<>();
        List<BiomeTable.Entry> all = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Holder<Biome>> e : hs.entrySet()) {
            BiomeTable.Entry entry = table.get(e.getKey());
            if (entry == null) entry = BiomeDrafts.draft(e.getKey(), e.getValue());
            all.add(entry);
            if (entry.weight() <= 0) continue;
            Candidate c = new Candidate(entry, e.getValue());
            if (entry.role() == BiomeTable.Role.CAVE) { caves.add(c); continue; }
            String id = e.getKey().getPath();
            boolean autumn = id.contains("golden") || id.contains("maple") || id.contains("aspen") || id.contains("autumn");
            for (int t = 0; t < byTerrain.length; t++) if (entry.allows(t)) {
                byTerrain[t].add(c);
                if (!autumn) greenByTerrain[t].add(c);
            }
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
        List<Candidate> list = r.green && !greenByTerrain[r.terrain].isEmpty() ? greenByTerrain[r.terrain] : byTerrain[r.terrain];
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
        if (h == null) return fallback;
        return zonate(h, list, r);
    }

    // ------------------------------------------------------------------ landscape zonation
    private final Map<Holder<Biome>, Boolean> forestCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** Wooded biome (forest, taiga, jungle, groves...)? Tags first, then id keywords (works for modded biomes). */
    public boolean isForest(Holder<Biome> h) {
        Boolean cached = forestCache.get(h);       // computeIfAbsent locks on a hit; this runs per candidate per column
        if (cached != null) return cached;
        return forestCache.computeIfAbsent(h, b -> {
            if (b.is(net.minecraft.tags.BiomeTags.IS_FOREST) || b.is(net.minecraft.tags.BiomeTags.IS_TAIGA) || b.is(net.minecraft.tags.BiomeTags.IS_JUNGLE)) return true;
            String id = b.unwrapKey().map(k -> k.location().getPath()).orElse("");
            for (String k : new String[]{"forest", "wood", "taiga", "jungle", "grove", "rainforest", "pinewood", "redwood", "sugi", "aspen", "fir", "larch", "maple", "cypress", "orchard"})
                if (id.contains(k)) return true;
            return false;
        });
    }

    private boolean isOpenGrass(Holder<Biome> h) {
        if (isForest(h)) return false;
        String id = h.unwrapKey().map(k -> k.location().getPath()).orElse("");
        return id.contains("plain") || id.contains("meadow") || id.contains("savanna") || id.contains("field") || id.contains("prairie")
                || id.contains("steppe") || id.contains("shrub") || id.contains("heath") || id.contains("grass") || id.contains("lavender");
    }

    /**
     * Terrain-driven variety inside a patch: smooth hill/ridge tops of wooded patches become open summit biomes
     * (e.g. meadows above Vosges-like forests), open grassland gets forest stands, and forests get clearings.
     */
    private Holder<Biome> zonate(Holder<Biome> h, List<Candidate> list, BiomeClassifier.Result r) {
        if (r.zone == BiomeClassifier.ZONE_NONE && r.forestN == 0 && r.clearN == 0 && r.riparian == 0 && r.aspect == 0) return h;
        boolean forest = isForest(h);
        // temperate country is a mosaic: open meadows and fields on valley floors and gentle ground, forest on slopes
        // and ridges (Swiss valleys, the Paris basin, Midwest) - not one continuous forest
        double temperate = Noise.smoothstep(1, 6, r.temp) * (1 - Noise.smoothstep(19, 25, r.temp))
                * Noise.smoothstep(0.25, 0.4, r.hum) * (1 - Noise.smoothstep(0.82, 0.95, r.hum));
        double gentle = 1 - Noise.smoothstep(0.06, 0.22, r.slope);
        boolean openHere = temperate > 0 && r.zone != BiomeClassifier.ZONE_SUMMIT
                && ((r.zone == BiomeClassifier.ZONE_VALLEY && gentle > 0.5 && r.clearN > -0.45)
                || r.clearN > 0.42 - 0.8 * temperate * (0.35 + 0.65 * gentle));
        // alpine meadows: around the treeline the forest gives way to open grassland, not to bare thinned woods
        if (forest && (r.terrain == BiomeClassifier.MOUNTAIN || r.terrain == BiomeClassifier.UPLAND || r.terrain == BiomeClassifier.HIGH_ALPINE)
                && r.warm < 11.5 + 1.5 * r.clearN) {
            Holder<Biome> open = closest(list, r.temp, r.hum, false);
            if (open != null) return open;
        }
        // gallery forests: rivers through open dry-to-temperate country are lined with woods
        if (!forest && r.riparian > 0.45 && r.temp > 2 && r.hum < 0.75 && r.slope < 0.3) {
            Holder<Biome> f = closest(list, r.temp, Math.min(1, r.hum + 0.25), true);
            if (f != null) return f;
        }
        // slope aspect: shaded slopes carry cooler forest (conifers), sunny ones warmer, drier woods
        if (forest && Math.abs(r.aspect) > 0.45 && r.slope > 0.12) {
            Holder<Biome> f = closest(list, r.temp - 3.5 * r.aspect, r.hum + 0.06 * r.aspect, true);
            if (f != null && f != h) return f;
        }
        if (forest && (r.zone == BiomeClassifier.ZONE_SUMMIT || r.clearN > 0.42 || openHere)) {
            Holder<Biome> open = closest(list, r.temp - (r.zone == BiomeClassifier.ZONE_SUMMIT ? 2.5 : 0), r.hum - 0.08, false);
            if (open != null) return open;
        } else if (!forest && !openHere && isOpenGrass(h) && r.zone != BiomeClassifier.ZONE_SUMMIT && r.hum > 0.25 && r.temp > -6
                && r.forestN > 0.36 - (r.zone == BiomeClassifier.ZONE_VALLEY ? 0.1 : 0)) {
            Holder<Biome> f = closest(list, r.temp, r.hum + 0.15, true);
            if (f != null) return f;
        }
        // old stands: where an old-growth variant of the forest exists (taiga, birch, modded), the oldest stands use it
        if (forest && r.age > 0.78) {
            Holder<Biome> old = closestOld(list, r.temp, r.hum);
            if (old != null) return old;
        }
        return h;
    }

    private Holder<Biome> closestOld(List<Candidate> list, double t, double hum) {
        double best = Double.MAX_VALUE;
        Holder<Biome> pick = null;
        for (Candidate c : list) {
            if (c.entry.role() == BiomeTable.Role.CAVE || c.entry.role() == BiomeTable.Role.TRANSITION) continue;
            if (!has(c, OLD)) continue;
            double d = dist2(c.entry, t, hum);
            if (d < best) { best = d; pick = c.holder; }
        }
        return best < 0.8 ? pick : null;
    }

    /** Closest-climate core/variant candidate that is (or is not) wooded. */
    private Holder<Biome> closest(List<Candidate> list, double t, double hum, boolean wooded) {
        double best = Double.MAX_VALUE;
        Holder<Biome> pick = null;
        for (Candidate c : list) {
            if (!c.common || !has(c, wooded ? FOREST : OPEN)) continue;
            double d = dist2(c.entry, t, hum);
            if (d < best) { best = d; pick = c.holder; }
        }
        return best < 3.0 ? pick : null;
    }

    private Holder<Biome> weighted(List<Candidate> list, BiomeClassifier.Result r, boolean transition, double rnd) {
        double best = Double.MAX_VALUE, bestAny = Double.MAX_VALUE;
        int n = list.size();
        double[] dist = r.scratch.length >= n ? r.scratch : (r.scratch = new double[n * 2]);
        for (int i = 0; i < n; i++) {
            Candidate c = list.get(i);
            if (c.transition != transition) { dist[i] = Double.POSITIVE_INFINITY; continue; }
            double d = dist[i] = dist2(c.entry, r.temp, r.hum);
            bestAny = Math.min(bestAny, d);
            if (transition || !c.rare) best = Math.min(best, d); // climate anchor: core/variant
        }
        if (best == Double.MAX_VALUE) best = bestAny;
        if (best == Double.MAX_VALUE || (transition && best > 1.5)) return null;
        double total = 0;
        double limit = best + 0.8;
        int near = 0, only = -1;
        for (int i = 0; i < n; i++) if (dist[i] <= limit) { near++; only = i; }
        if (near == 1) return list.get(only).weight > 0 ? list.get(only).holder : null;       // half of all columns: nothing to draw
        for (int i = 0; i < n; i++) {
            double d = dist[i];
            if (d > limit) { dist[i] = Double.POSITIVE_INFINITY; continue; }
            total += dist[i] = list.get(i).weight * (d <= best ? 1 : StrictMath.exp(-(d - best)));
        }
        if (total <= 0) return null;
        double x = rnd * total;
        Holder<Biome> last = null;
        for (int i = 0; i < n; i++) {
            double w = dist[i];
            if (w == Double.POSITIVE_INFINITY) continue;
            last = list.get(i).holder;
            if ((x -= w) < 0) return last;
        }
        return last;
    }

    /**
     * Cave biome at a block position (game coords), or null to keep the surface biome. Underground space is split
     * into 3D regions (jittered cells ~300 blocks wide, ~140 tall). Most are plain stone caves (the surface biome) near the
     * surface, a third of them deep down. Deep dark grows from nothing 40 blocks down to a third of the regions at 300. A quarter
     * to a third get another cave biome (lush, dripstone, other mods), by a climate-weighted draw.
     * @param depthBelowDatum blocks below the local datum
     */
    public Holder<Biome> cave(long seed, int gx, int y, int gz, double depthBelowDatum, double temp, double hum) {
        return new CaveSearch(seed, temp, hum).at(gx, y, gz, depthBelowDatum);
    }

    /** {@link #cave} for many positions of one chunk: keeps the noise cells, the region centres and the last draw. */
    public final class CaveSearch {
        private final long seed;
        private final double temp, hum;
        private final Noise.Cell3 warpX, warpZ;
        private int ix, iy, iz;
        private boolean set;
        private final long[] h = new long[27];
        private final double[] px = new double[27], py = new double[27], pz = new double[27];
        private long drawnFor;
        private Holder<Biome> drawn;

        public CaveSearch(long seed, double temp, double hum) {
            this.seed = seed; this.temp = temp; this.hum = hum;
            warpX = new Noise.Cell3(Hash.hash(seed, 0xCA70L));
            warpZ = new Noise.Cell3(Hash.hash(seed, 0xCA71L));
        }

        public Holder<Biome> at(int gx, int y, int gz, double depthBelowDatum) {
            if (depthBelowDatum < 8 || (caves.isEmpty() && deepDark == null)) return null;
            // warp so region borders wander
            double wx = 60 * warpX.at(gx / 200.0, y / 120.0, gz / 200.0);
            double wz = 60 * warpZ.at(gx / 200.0, y / 120.0, gz / 200.0);
            double cx = (gx + wx) / 300.0, cy = y / 140.0, cz = (gz + wz) / 300.0;
            int x0 = Noise.fastFloor(cx), y0 = Noise.fastFloor(cy), z0 = Noise.fastFloor(cz);
            if (!set || x0 != ix || y0 != iy || z0 != iz) {
                set = true; ix = x0; iy = y0; iz = z0;
                int q = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++, q++) {
                    long hh = Hash.hash(seed ^ 0xCA72L, ix + dx, iy + dy, iz + dz);
                    h[q] = hh;
                    px[q] = ix + dx + Hash.unit(hh); py[q] = iy + dy + Hash.unit(Hash.mix(hh)); pz[q] = iz + dz + Hash.unit(Hash.mix(hh ^ 7));
                }
            }
            long best = 0; double bd = Double.MAX_VALUE, centre = 0;
            for (int q = 0; q < 27; q++) {
                double d = (cx - px[q]) * (cx - px[q]) + (cy - py[q]) * (cy - py[q]) * 1.5 + (cz - pz[q]) * (cz - pz[q]);
                if (d < bd) { bd = d; best = h[q]; centre = py[q] * 140; }
            }
            double r = Hash.unit(Hash.mix(best ^ 0x51L));
            // by the depth of the region's middle, so that a region is one biome from top to bottom
            double depth = y + depthBelowDatum - centre;
            double dark = deepDark == null ? 0 : 0.33 * Math.max(0, Math.min(1, (depth - 40) / 260));
            if (r < dark) return deepDark;
            if (caves.isEmpty() || r >= dark + 0.25 + 0.08 * Noise.smoothstep(40, 220, depth)) return null;
            if (drawn == null || drawnFor != best) { drawn = draw(best, temp, hum); drawnFor = best; }
            return drawn;
        }
    }

    /** Climate-weighted draw (soft): local climate matters, but every cave biome stays possible. */
    private Holder<Biome> draw(long best, double temp, double hum) {
        double total = 0;
        for (Candidate c : caves) total += c.entry.weight() * StrictMath.exp(-0.1 * dist2(c.entry, temp, hum));
        double x = Hash.unit(Hash.mix(best ^ 0x53L)) * total;
        for (Candidate c : caves) {
            x -= c.entry.weight() * StrictMath.exp(-0.1 * dist2(c.entry, temp, hum));
            if (x < 0) return c.holder;
        }
        return caves.get(caves.size() - 1).holder;
    }
}
