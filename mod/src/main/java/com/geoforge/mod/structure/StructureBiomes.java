package com.geoforge.mod.structure;

import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.biome.BiomeTable;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;

import java.util.*;

/**
 * Biome-specific structures also spawn in modded biomes of the same kind: a desert temple listed for minecraft:desert
 * also accepts any other desert the Geoforge biome source places. The kind of a biome is its most specific convention
 * tag (c:is_desert, c:is_jungle, ...); biomes without such a tag match by climate and terrain from the biome table.
 * The widened biome lists replace Structure.biomes() (StructureBiomesMixin).
 */
public final class StructureBiomes {
    private StructureBiomes() {}

    /** Most specific first: a snowy taiga is "snowy" before "taiga", a flower forest "flower_forest" before "forest". */
    private static final String[] KINDS = {"mushroom", "badlands", "desert", "jungle", "swamp", "savanna", "icy", "snowy",
            "taiga", "birch_forest", "dark_forest", "flower_forest", "beach", "deep_ocean", "ocean", "river",
            "mountain/peak", "mountain", "plateau", "plains", "forest", "cave"};
    private static final List<List<TagKey<Biome>>> KIND_TAGS = new ArrayList<>();
    static {
        for (String k : KINDS) KIND_TAGS.add(List.of(
                TagKey.create(Registries.BIOME, ResourceLocation.parse("c:is_" + k)),
                TagKey.create(Registries.BIOME, ResourceLocation.parse("minecraft:is_" + k))));
    }

    private static volatile Map<Structure, HolderSet<Biome>> WIDE = new IdentityHashMap<>();

    public static HolderSet<Biome> widened(Structure s) { return WIDE.get(s); }

    public static void clear() { WIDE = new IdentityHashMap<>(); }

    static int kind(Holder<Biome> h) {
        for (int i = 0; i < KINDS.length; i++) for (TagKey<Biome> t : KIND_TAGS.get(i)) if (h.is(t)) return i;
        return -1;
    }

    /** Call before the levels are created (their structure state reads Structure.biomes()). */
    public static void build(RegistryAccess ra, BiomePicker picker) {
        WIDE = new IdentityHashMap<>();                     // classify against the original lists
        if (picker == null) return;
        Collection<Holder<Biome>> placed = picker.holders();
        Map<Holder<Biome>, Integer> kinds = new HashMap<>();
        for (Holder<Biome> h : placed) kinds.put(h, kind(h));
        Map<Structure, HolderSet<Biome>> wide = new IdentityHashMap<>();
        int widened = 0, added = 0;
        for (Structure s : ra.registryOrThrow(Registries.STRUCTURE)) {
            HolderSet<Biome> own = s.biomes();
            if (own.size() == 0) continue;
            List<Holder<Biome>> ownPlaced = new ArrayList<>();
            for (Holder<Biome> b : own) if (kinds.containsKey(b)) ownPlaced.add(b);
            if (ownPlaced.isEmpty()) continue;              // nether/end structure, or none of its biomes are placed
            Set<Integer> ownKinds = new HashSet<>();
            for (Holder<Biome> b : ownPlaced) ownKinds.add(kinds.get(b));
            List<Holder<Biome>> extra = new ArrayList<>();
            for (Holder<Biome> x : placed) {
                if (own.contains(x)) continue;
                int kx = kinds.get(x);
                boolean ok;
                if (kx >= 0) ok = ownKinds.contains(kx);
                else ok = ownPlaced.stream().anyMatch(b -> similar(picker.entryFor(x), picker.entryFor(b)));
                if (ok) extra.add(x);
            }
            if (extra.isEmpty()) continue;
            List<Holder<Biome>> all = new ArrayList<>();
            own.forEach(all::add);
            all.addAll(extra);
            wide.put(s, HolderSet.direct(all));
            widened++;
            added += extra.size();
        }
        WIDE = wide;
        Geoforge.LOG.info("Geoforge structure biomes: {} structures also accept {} modded biome entries of the same kind", widened, added);
    }

    /** Same terrain class and close climate (for biomes without a kind tag). */
    private static boolean similar(BiomeTable.Entry a, BiomeTable.Entry b) {
        if (a == null || b == null) return false;
        if (a.role() == BiomeTable.Role.CAVE || b.role() == BiomeTable.Role.CAVE) return a.role() == b.role();
        if ((a.terrainMask() & b.terrainMask() & ~(1 << BiomeClassifier.CAVE)) == 0) return false;
        return Math.abs(a.temperature() - b.temperature()) <= 3.5 && Math.abs(a.humidity() - b.humidity()) <= 0.12;
    }
}
