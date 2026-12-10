package com.geoforge.mod.structure;

import com.geoforge.core.math.Hash;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.google.gson.JsonArray;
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
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

import java.io.Reader;
import java.util.*;

/**
 * Structure groups ("pools"): several structure sets (e.g. villages from different mods) share one placement grid;
 * at each site exactly one member is picked deterministically (seed + site + group salt), among members whose
 * structures can spawn in the biome there. Data: data/<ns>/geoforge/structure_groups/*.json
 * <pre>{ "members": [{"structure_set": "minecraft:villages", "weight": 1}, ...],
 *   "spacing": 34, "separation": 8, "salt": 10387312, "spread_type": "linear",
 *   "selection": "per_site" | "per_region", "region_size": 20000 }</pre>
 * Placement fields default to the first member's random_spread placement. If no group mentions the village
 * sets and two or more structure sets contain #minecraft:village structures, an automatic "villages" group is made.
 */
public final class StructureGroups {
    public record Member(ResourceLocation setId, int weight, List<Holder<Structure>> structures) {}

    public static final class Group {
        public final ResourceLocation id;
        public final List<Member> members = new ArrayList<>();
        public int spacing, separation, salt;
        public RandomSpreadType spreadType = RandomSpreadType.LINEAR;
        public boolean perRegion;
        public int regionSize = 20000;
        /** Placement of the first member: the group's grid (for site enumeration). */
        public StructurePlacement placement0;
        Group(ResourceLocation id) { this.id = id; }
    }

    /** placement instance -> (group, member index). Identity map: placements are per structure set. */
    private static volatile Map<StructurePlacement, int[]> INDEX = new IdentityHashMap<>();
    private static volatile List<Group> GROUPS = List.of();
    private static Map<ResourceLocation, JsonObject> rawJson = Map.of();

    private StructureGroups() {}

    // ------------------------------------------------------------------ loading

    public static void loadJson(ResourceManager rm) {
        Map<ResourceLocation, JsonObject> m = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, Resource> e : rm.listResources("geoforge/structure_groups", p -> p.getPath().endsWith(".json")).entrySet()) {
            try (Reader r = e.getValue().openAsReader()) {
                String path = e.getKey().getPath();
                String name = path.substring("geoforge/structure_groups/".length(), path.length() - 5);
                m.put(ResourceLocation.fromNamespaceAndPath(e.getKey().getNamespace(), name), JsonParser.parseReader(r).getAsJsonObject());
            } catch (Exception ex) {
                Geoforge.LOG.warn("Geoforge: bad structure group {}: {}", e.getKey(), ex.toString());
            }
        }
        rawJson = m;
    }

    /** Resolve groups against the live registries. Call on server start (after data load). */
    public static void build(RegistryAccess ra) {
        Registry<StructureSet> sets = ra.registryOrThrow(Registries.STRUCTURE_SET);
        List<Group> groups = new ArrayList<>();
        Set<ResourceLocation> used = new HashSet<>();
        for (Map.Entry<ResourceLocation, JsonObject> e : rawJson.entrySet()) {
            Group g = parse(e.getKey(), e.getValue(), sets);
            if (g != null) { groups.add(g); g.members.forEach(mm -> used.add(mm.setId())); }
        }
        if (groups.stream().noneMatch(g -> g.id.getPath().equals("villages"))) {
            Group auto = autoVillages(ra, sets, used);
            if (auto != null) groups.add(auto);
        }
        Map<StructurePlacement, int[]> idx = new IdentityHashMap<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            Group g = groups.get(gi);
            for (int mi = 0; mi < g.members.size(); mi++) {
                StructureSet s = sets.get(g.members.get(mi).setId());
                if (s != null) { idx.put(s.placement(), new int[]{gi, mi}); if (g.placement0 == null) g.placement0 = s.placement(); }
            }
            Geoforge.LOG.info("Geoforge structure group {}: {} members {} (spacing {}, separation {}, {})", g.id, g.members.size(),
                    g.members.stream().map(mm -> mm.setId().toString()).toList(), g.spacing, g.separation, g.perRegion ? "per_region" : "per_site");
        }
        GROUPS = List.copyOf(groups);
        INDEX = idx;
    }

    public static void clear() { INDEX = new IdentityHashMap<>(); GROUPS = List.of(); }

    private static Group parse(ResourceLocation id, JsonObject o, Registry<StructureSet> sets) {
        Group g = new Group(id);
        JsonArray arr = o.getAsJsonArray("members");
        if (arr == null) return null;
        for (JsonElement el : arr) {
            JsonObject mo = el.isJsonObject() ? el.getAsJsonObject() : null;
            String sid = mo != null ? mo.get("structure_set").getAsString() : el.getAsString();
            int w = mo != null && mo.has("weight") ? mo.get("weight").getAsInt() : 1;
            ResourceLocation rl = ResourceLocation.parse(sid);
            StructureSet s = sets.get(rl);
            if (s == null) { Geoforge.LOG.info("Geoforge group {}: member {} not present, skipped", id, rl); continue; }
            if (!(s.placement() instanceof RandomSpreadStructurePlacement)) {
                Geoforge.LOG.warn("Geoforge group {}: member {} is not random_spread, skipped", id, rl); continue;
            }
            g.members.add(new Member(rl, Math.max(1, w), s.structures().stream().map(StructureSet.StructureSelectionEntry::structure).toList()));
        }
        if (g.members.size() < 2) return null;
        RandomSpreadStructurePlacement first = (RandomSpreadStructurePlacement) sets.get(g.members.get(0).setId()).placement();
        g.spacing = o.has("spacing") ? o.get("spacing").getAsInt() : first.spacing();
        g.separation = o.has("separation") ? o.get("separation").getAsInt() : first.separation();
        g.salt = o.has("salt") ? o.get("salt").getAsInt() : (int) Hash.hash(0x5747L, id.hashCode());
        g.spreadType = o.has("spread_type") && o.get("spread_type").getAsString().equals("triangular") ? RandomSpreadType.TRIANGULAR : RandomSpreadType.LINEAR;
        g.perRegion = o.has("selection") && o.get("selection").getAsString().equals("per_region");
        if (o.has("region_size")) g.regionSize = Math.max(2000, o.get("region_size").getAsInt());
        g.separation = Math.min(g.separation, g.spacing - 1);
        return g;
    }

    private static Group autoVillages(RegistryAccess ra, Registry<StructureSet> sets, Set<ResourceLocation> used) {
        var structures = ra.registryOrThrow(Registries.STRUCTURE);
        Group g = new Group(Geoforge.id("villages"));
        for (Map.Entry<net.minecraft.resources.ResourceKey<StructureSet>, StructureSet> e : sets.entrySet()) {
            ResourceLocation rl = e.getKey().location();
            if (used.contains(rl) || !(e.getValue().placement() instanceof RandomSpreadStructurePlacement)) continue;
            boolean village = e.getValue().structures().stream().anyMatch(en ->
                    en.structure().is(StructureTags.VILLAGE) || en.structure().unwrapKey().map(k -> k.location().getPath().contains("village")).orElse(false));
            if (village) g.members.add(new Member(rl, 1, e.getValue().structures().stream().map(StructureSet.StructureSelectionEntry::structure).toList()));
        }
        if (g.members.isEmpty()) return null;   // even one village set: suitability and roads apply to it
        g.members.sort(Comparator.comparing(m -> m.setId().toString()));
        g.spacing = 34; g.separation = 8; g.salt = 10387312;
        return g;
    }

    // ------------------------------------------------------------------ placement

    public static boolean isMember(StructurePlacement p) { return INDEX.containsKey(p); }

    /** Group grid candidate chunk for the cell containing (cx,cz), with the global spacing multiplier applied. */
    public static ChunkPos candidate(StructurePlacement p, long seed, int cx, int cz, double spacingMul) {
        int[] gm = INDEX.get(p);
        Group g = GROUPS.get(gm[0]);
        int sp = Math.max(2, (int) Math.round(g.spacing * spacingMul));
        int se = Math.max(0, Math.min(sp - 1, (int) Math.round(g.separation * spacingMul)));
        int k = Math.floorDiv(cx, sp), l = Math.floorDiv(cz, sp);
        WorldgenRandom r = new WorldgenRandom(new LegacyRandomSource(0L));
        r.setLargeFeatureWithSalt(seed, k, l, g.salt);
        int n = sp - se;
        return new ChunkPos(k * sp + g.spreadType.evaluate(r, n), l * sp + g.spreadType.evaluate(r, n));
    }

    /** Villages go where people settle: gentle ground below the high mountains; valleys and coasts preferred. */
    public static boolean settlementSuitable(double elev, double slope, byte kind, double riverDist, double ice, long seed, int cx, int cz) {
        if (ice >= 1) return false;                 // nobody lives on an ice sheet
        if (kind != com.geoforge.core.model.ColumnSampler.LAND && kind != com.geoforge.core.model.ColumnSampler.BEACH) return false;
        if (elev > 650 || slope > 0.22) return false;
        boolean favoured = riverDist < 400 || elev < 18;
        return favoured || Hash.unit(Hash.hash(seed ^ 0x5E77L, cx, cz)) < 0.5;
    }

    public static boolean isSettlementGroup(Group g) { return g.id.getPath().contains("village"); }

    /** Whether some member of the group is placed at site chunk (cx,cz) for the given surface biome. */
    public static boolean siteHasMember(Group g, long seed, int cx, int cz, Holder<Biome> biome) {
        int picked;
        if (g.perRegion) {
            long rx = Math.floorDiv(cx * 16L, g.regionSize), rz = Math.floorDiv(cz * 16L, g.regionSize);
            picked = pick(g, Hash.hash(seed ^ g.salt, (int) rx, (int) rz), null);
            if (biome != null && picked >= 0 && !valid(g.members.get(picked), biome)) picked = pick(g, Hash.hash(seed ^ g.salt, cx, cz), biome);
        } else picked = pick(g, Hash.hash(seed ^ g.salt, cx, cz), biome);
        return picked >= 0;
    }

    /** True if this placement's member is the one picked at site chunk (cx,cz). */
    public static boolean pickedHere(StructurePlacement p, long seed, int cx, int cz) {
        int[] gm = INDEX.get(p);
        Group g = GROUPS.get(gm[0]);
        if (isSettlementGroup(g)) {
            float[] t = GeoChunkGenerator.siteTerrain(cx * 16 + 8, cz * 16 + 8);
            if (t != null && !settlementSuitable(t[0], t[1], (byte) t[2], t[3], t[4], seed, cx, cz)) return false;
        }
        Holder<Biome> biome = GeoChunkGenerator.surfaceBiomeAt(cx * 16 + 8, cz * 16 + 8);
        int picked;
        if (g.perRegion) {
            long rx = Math.floorDiv(cx * 16L, g.regionSize), rz = Math.floorDiv(cz * 16L, g.regionSize);
            picked = pick(g, Hash.hash(seed ^ g.salt, (int) rx, (int) rz), null);
            if (biome != null && !valid(g.members.get(picked), biome)) picked = pick(g, Hash.hash(seed ^ g.salt, cx, cz), biome);
        } else {
            picked = pick(g, Hash.hash(seed ^ g.salt, cx, cz), biome);
        }
        return picked == gm[1];
    }

    private static boolean valid(Member m, Holder<Biome> biome) {
        for (Holder<Structure> s : m.structures()) if (s.value().biomes().contains(biome)) return true;
        return false;
    }

    private static int pick(Group g, long h, Holder<Biome> biome) {
        int total = 0;
        for (Member m : g.members) if (biome == null || valid(m, biome)) total += m.weight();
        if (total == 0) return -1;
        long r = Math.floorMod(Hash.mix(h), (long) total);
        for (int i = 0; i < g.members.size(); i++) {
            Member m = g.members.get(i);
            if (biome != null && !valid(m, biome)) continue;
            r -= m.weight();
            if (r < 0) return i;
        }
        return -1;
    }

    public static List<Group> groups() { return GROUPS; }
}
