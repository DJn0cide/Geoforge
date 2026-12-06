package com.geoforge.mod.biome;

import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.mod.Geoforge;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.Reader;
import java.util.*;

/**
 * Data-driven biome compatibility table, loaded from {@code data/<ns>/geoforge/biomes/*.json}
 * (datapack-overridable; later packs override entries with the same id).
 */
public final class BiomeTable {
    public enum Role { CORE, VARIANT, TRANSITION, RARE, CAVE }

    public record Surface(Optional<ResourceLocation> top, Optional<ResourceLocation> filler, Optional<ResourceLocation> underwater) {
        static final Surface NONE = new Surface(Optional.empty(), Optional.empty(), Optional.empty());
    }

    public record Entry(ResourceLocation id, double temperature, double humidity, int terrainMask, Role role,
                        double weight, Surface surface, boolean drafted) {
        public boolean allows(int terrain) { return (terrainMask & (1 << terrain)) != 0; }
    }

    private static volatile BiomeTable current = new BiomeTable(new TreeMap<>());

    public static BiomeTable get() { return current; }

    public static void set(BiomeTable t) { current = t; }

    private final SortedMap<ResourceLocation, Entry> entries;

    public BiomeTable(SortedMap<ResourceLocation, Entry> entries) { this.entries = entries; }

    public Collection<Entry> entries() { return entries.values(); }

    public Entry get(ResourceLocation id) { return entries.get(id); }

    public static BiomeTable load(ResourceManager rm) {
        SortedMap<ResourceLocation, Entry> map = new TreeMap<>();
        Map<ResourceLocation, List<Resource>> files = rm.listResourceStacks("geoforge/biomes", p -> p.getPath().endsWith(".json"));
        List<ResourceLocation> keys = new ArrayList<>(files.keySet());
        Collections.sort(keys);
        for (ResourceLocation file : keys) {
            for (Resource res : files.get(file)) {
                try (Reader r = res.openAsReader()) {
                    JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
                    if (root.has("replace") && root.get("replace").getAsBoolean()) map.clear();
                    for (JsonElement el : root.getAsJsonArray("biomes")) {
                        Entry e = parse(el.getAsJsonObject());
                        map.put(e.id, e); // weight 0 = explicitly disabled (not auto-drafted)
                    }
                } catch (Exception ex) {
                    Geoforge.LOG.error("Bad Geoforge biome table {}: {}", file, ex.toString());
                }
            }
        }
        Geoforge.LOG.info("Geoforge biome table: {} entries", map.size());
        return new BiomeTable(map);
    }

    public static Entry parse(JsonObject o) {
        ResourceLocation id = ResourceLocation.parse(o.get("id").getAsString());
        double t = o.has("temperature") ? o.get("temperature").getAsDouble() : 12;
        double h = o.has("humidity") ? o.get("humidity").getAsDouble() : 0.5;
        int mask = 0;
        if (o.has("terrain")) {
            JsonArray arr = o.getAsJsonArray("terrain");
            for (JsonElement el : arr) {
                int c = BiomeClassifier.classOf(el.getAsString());
                if (c < 0) Geoforge.LOG.warn("Unknown terrain affinity '{}' for {}", el.getAsString(), id);
                else mask |= 1 << c;
            }
        } else mask = (1 << BiomeClassifier.LOWLAND) | (1 << BiomeClassifier.UPLAND);
        Role role = o.has("role") ? Role.valueOf(o.get("role").getAsString().toUpperCase(Locale.ROOT)) : Role.CORE;
        double w = o.has("weight") ? o.get("weight").getAsDouble() : 1.0;
        Surface s = Surface.NONE;
        if (o.has("surface")) {
            JsonObject so = o.getAsJsonObject("surface");
            s = new Surface(opt(so, "top"), opt(so, "filler"), opt(so, "underwater"));
        }
        return new Entry(id, t, h, mask, role, w, s, false);
    }

    private static Optional<ResourceLocation> opt(JsonObject o, String k) {
        return o.has(k) ? Optional.of(ResourceLocation.parse(o.get(k).getAsString())) : Optional.empty();
    }

    public static JsonObject toJson(Entry e) {
        JsonObject o = new JsonObject();
        o.addProperty("id", e.id.toString());
        o.addProperty("temperature", Math.round(e.temperature * 10) / 10.0);
        o.addProperty("humidity", Math.round(e.humidity * 100) / 100.0);
        JsonArray arr = new JsonArray();
        for (int c = 0; c < BiomeClassifier.NAMES.length; c++) if (e.allows(c)) arr.add(BiomeClassifier.NAMES[c]);
        o.add("terrain", arr);
        o.addProperty("role", e.role.name().toLowerCase(Locale.ROOT));
        o.addProperty("weight", e.weight);
        return o;
    }
}
