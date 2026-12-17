package com.geoforge.mod.structure;

import com.geoforge.core.math.Hash;
import com.geoforge.mod.Geoforge;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

import java.io.Reader;
import java.util.*;

/**
 * Variant pools for structures that other mods replace in code (YUNG's strongholds, mineshafts, fortresses, monuments)
 * or by overriding the vanilla file: the host structure keeps its vanilla placement, and at each of its sites one of
 * host + variants is picked at random. The variants' own structure sets are switched off. The pick is handed to vanilla
 * wrapped in an unregistered holder, so "disable vanilla X" hooks in other mods don't cancel it.
 * Data: data/<ns>/geoforge/structure_variants/*.json  {"host": "minecraft:stronghold", "variants": ["betterstrongholds:stronghold", "set:<structure set>"]}
 */
public final class StructureVariants {
    public record Pool(ResourceLocation id, Structure host, List<Holder<Structure>> members) {}

    private static Map<ResourceLocation, JsonObject> raw = Map.of();
    private static volatile Map<Structure, Pool> BY_HOST = new IdentityHashMap<>();
    private static volatile Set<StructurePlacement> SUPPRESSED = Collections.newSetFromMap(new IdentityHashMap<>());

    private StructureVariants() {}

    public static void loadJson(ResourceManager rm) {
        Map<ResourceLocation, JsonObject> m = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, Resource> e : rm.listResources("geoforge/structure_variants", p -> p.getPath().endsWith(".json")).entrySet()) {
            try (Reader r = e.getValue().openAsReader()) {
                m.put(e.getKey(), JsonParser.parseReader(r).getAsJsonObject());
            } catch (Exception ex) {
                Geoforge.LOG.warn("Geoforge: bad structure variants {}: {}", e.getKey(), ex.toString());
            }
        }
        raw = m;
    }

    public static void build(RegistryAccess ra) {
        Registry<Structure> structures = ra.registryOrThrow(Registries.STRUCTURE);
        Registry<StructureSet> sets = ra.registryOrThrow(Registries.STRUCTURE_SET);
        Map<Structure, Pool> byHost = new IdentityHashMap<>();
        Set<Structure> variants = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<ResourceLocation, JsonObject> e : raw.entrySet()) {
            JsonObject o = e.getValue();
            var host = structures.getHolder(ResourceLocation.parse(o.get("host").getAsString()));
            if (host.isEmpty()) continue;
            List<Holder<Structure>> members = new ArrayList<>();
            members.add(host.get());
            for (JsonElement el : o.getAsJsonArray("variants")) {
                String s = el.getAsString();
                if (s.startsWith("set:")) {
                    StructureSet set = sets.get(ResourceLocation.parse(s.substring(4)));
                    if (set != null) set.structures().forEach(en -> members.add(en.structure()));
                } else structures.getHolder(ResourceLocation.parse(s)).ifPresent(members::add);
            }
            if (members.size() < 2) continue;
            byHost.put(host.get().value(), new Pool(e.getKey(), host.get().value(), members));
            for (int i = 1; i < members.size(); i++) variants.add(members.get(i).value());
            Geoforge.LOG.info("Geoforge structure variants {}: {}", e.getKey(), members.stream().map(h -> h.unwrapKey().map(k -> k.location().toString()).orElse("?")).toList());
        }
        // a set made only of variants no longer places anything by itself
        Set<StructurePlacement> sup = Collections.newSetFromMap(new IdentityHashMap<>());
        for (StructureSet set : sets) {
            if (!set.structures().isEmpty() && set.structures().stream().allMatch(en -> variants.contains(en.structure().value())
                    && !byHost.containsKey(en.structure().value()))) sup.add(set.placement());
        }
        BY_HOST = byHost;
        SUPPRESSED = sup;
    }

    public static void clear() { BY_HOST = new IdentityHashMap<>(); SUPPRESSED = Collections.newSetFromMap(new IdentityHashMap<>()); }

    public static boolean suppressed(StructurePlacement p) { return SUPPRESSED.contains(p); }

    /** The pool hosted by this structure, or null. */
    public static Pool poolOf(Structure s) { return BY_HOST.get(s); }

    /** Members in the order to try at this site: a random first pick, then the others (if the pick's biomes don't allow it). */
    public static List<Holder<Structure>> order(Pool p, long seed, int cx, int cz) {
        List<Holder<Structure>> l = new ArrayList<>(p.members());
        long h = Hash.hash(seed ^ p.id().hashCode(), cx, cz);
        for (int i = l.size() - 1; i > 0; i--) {                // deterministic shuffle
            h = Hash.mix(h + 0x9E3779B97F4A7C15L);
            int j = (int) Long.remainderUnsigned(h, i + 1);
            Collections.swap(l, i, j);
        }
        return l;
    }
}
