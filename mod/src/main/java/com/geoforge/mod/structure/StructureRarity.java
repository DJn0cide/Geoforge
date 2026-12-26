package com.geoforge.mod.structure;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.GeoState;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Structure rarity for Geoforge worlds. A planet-sized world with 32 m blocks should not be as crowded as vanilla, so
 * every random_spread structure set gets a spacing multiplier = global "Spacing" setting x its category's multiplier
 * x an optional per-set override. Categories are guessed from the structures (village tag/name, ocean biomes, start
 * height, generation step). Stored in config/geoforge/structures.json (written with all known sets on first start).
 */
public final class StructureRarity {
    private StructureRarity() {}

    public enum Category {
        SETTLEMENT("Settlements", 3.0, 0xFFE8C040),
        SURFACE("Surface ruins & dungeons", 3.0, 0xFFE05030),
        UNDERGROUND("Underground", 2.0, 0xFFA070E0),
        WATER("Ocean & coast", 2.5, 0xFF40B0F0),
        SKY("Sky", 4.0, 0xFFF0F0F0);

        public final String label;
        public final double def;
        public final int color;
        Category(String label, double def, int color) { this.label = label; this.def = def; this.color = color; }
        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    public record SetInfo(ResourceLocation id, Category category, StructurePlacement placement, List<Holder<Structure>> structures) {}
    public record Site(int x, int z, Category category, String id) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final double[] catMul = new double[Category.values().length];
    private static final Map<String, Double> setMul = new TreeMap<>();
    private static final Map<String, String> setCat = new TreeMap<>();   // user category overrides
    private static volatile Map<StructurePlacement, Double> MUL = new IdentityHashMap<>();
    private static volatile List<SetInfo> SETS = List.of();
    private static boolean loaded;

    static { for (Category c : Category.values()) catMul[c.ordinal()] = c.def; }

    public static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("geoforge").resolve("structures.json"); }

    public static synchronized void load() {
        loaded = true;
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
            if (o.has("categories")) {
                JsonObject c = o.getAsJsonObject("categories");
                for (Category cat : Category.values()) if (c.has(cat.key())) catMul[cat.ordinal()] = clamp(c.get(cat.key()).getAsDouble());
            }
            if (o.has("sets")) {
                for (var e : o.getAsJsonObject("sets").entrySet()) {
                    JsonObject so = e.getValue().getAsJsonObject();
                    if (so.has("multiplier")) setMul.put(e.getKey(), clamp(so.get("multiplier").getAsDouble()));
                    if (so.has("category")) setCat.put(e.getKey(), so.get("category").getAsString().toLowerCase(Locale.ROOT));
                }
            }
        } catch (Exception ex) {
            Geoforge.LOG.warn("Geoforge: could not read {}: {}", f, ex.toString());
        }
    }

    public static synchronized void save() {
        JsonObject o = new JsonObject();
        o.addProperty("_comment", "Geoforge structure rarity. Spacing multiplier per category and per structure set "
                + "(1 = vanilla spacing; 3 = sites 3x further apart, ~9x rarer). Applied on top of the world's Spacing setting. "
                + "Only affects chunks generated after the change.");
        JsonObject c = new JsonObject();
        for (Category cat : Category.values()) c.addProperty(cat.key(), catMul[cat.ordinal()]);
        o.add("categories", c);
        JsonObject sets = new JsonObject();
        Map<String, Category> known = new TreeMap<>();
        for (SetInfo s : SETS) known.put(s.id.toString(), s.category);
        Set<String> all = new TreeSet<>(known.keySet());
        all.addAll(setMul.keySet());
        for (String id : all) {
            JsonObject so = new JsonObject();
            so.addProperty("multiplier", setMul.getOrDefault(id, 1.0));
            if (setCat.containsKey(id)) so.addProperty("category", setCat.get(id));            // user choice
            else if (known.containsKey(id)) so.addProperty("detected_category", known.get(id).key());
            sets.add(id, so);
        }
        o.add("sets", sets);
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(o));
        } catch (Exception ex) {
            Geoforge.LOG.warn("Geoforge: could not write {}: {}", file(), ex.toString());
        }
    }

    private static double clamp(double v) { return Math.max(0.25, Math.min(16, v)); }

    public static synchronized double category(Category c) {
        if (!loaded) load();
        return catMul[c.ordinal()];
    }

    public static synchronized void setCategory(Category c, double v) {
        catMul[c.ordinal()] = clamp(v);
        rebuildMultipliers();
    }

    /** Multiplier for a placement (category x set override); 1 for unknown placements or outside Geoforge worlds. */
    public static double mul(StructurePlacement p) {
        Double d = MUL.get(p);
        return d == null ? 1.0 : d;
    }

    public static List<SetInfo> sets() { return SETS; }

    /** Classify all structure sets of the live registries. Call on server start (after data load). */
    public static synchronized void build(RegistryAccess ra) {
        if (!loaded) load();
        Registry<StructureSet> sets = ra.registryOrThrow(Registries.STRUCTURE_SET);
        List<SetInfo> out = new ArrayList<>();
        for (var e : sets.entrySet()) {
            StructureSet s = e.getValue();
            if (!(s.placement() instanceof RandomSpreadStructurePlacement)) continue;
            ResourceLocation id = e.getKey().location();
            List<Holder<Structure>> structures = s.structures().stream().map(StructureSet.StructureSelectionEntry::structure).toList();
            Category cat = classify(id, structures);
            String ov = setCat.get(id.toString());
            if (ov != null) for (Category c : Category.values()) if (c.key().equals(ov)) cat = c;
            out.add(new SetInfo(id, cat, s.placement(), structures));
        }
        out.sort(Comparator.comparing(si -> si.id.toString()));
        SETS = List.copyOf(out);
        rebuildMultipliers();
        save();
        Map<Category, Integer> n = new EnumMap<>(Category.class);
        for (SetInfo si : out) n.merge(si.category, 1, Integer::sum);
        Geoforge.LOG.info("Geoforge structure rarity: {} sets {} (multipliers {})", out.size(), n, Arrays.toString(catMul));
    }

    private static void rebuildMultipliers() {
        Map<StructurePlacement, Double> m = new IdentityHashMap<>();
        for (SetInfo s : SETS) m.put(s.placement, catMul[s.category.ordinal()] * setMul.getOrDefault(s.id.toString(), 1.0));
        MUL = m;
    }

    public static void clear() { MUL = new IdentityHashMap<>(); SETS = List.of(); }

    static Category classify(ResourceLocation setId, List<Holder<Structure>> structures) {
        String name = setId.getPath().toLowerCase(Locale.ROOT);
        boolean village = false, ocean = true, any = false, under = true, sky = false;
        for (Holder<Structure> h : structures) {
            String sn = h.unwrapKey().map(k -> k.location().getPath()).orElse("").toLowerCase(Locale.ROOT);
            Structure s = h.value();
            any = true;
            if (h.is(StructureTags.VILLAGE) || sn.contains("village") || sn.contains("town") || sn.contains("hamlet") || sn.contains("city")
                    && !sn.contains("ancient_city")) village = true;
            boolean allOcean = s.biomes().size() > 0;
            for (Holder<Biome> b : s.biomes()) if (!b.is(BiomeTags.IS_OCEAN) && !b.is(BiomeTags.IS_BEACH)) { allOcean = false; break; }
            if (!allOcean && !sn.contains("ocean") && !sn.contains("ship") && !sn.contains("underwater") && !sn.contains("monument")
                    && !sn.contains("sea") && !sn.contains("reef")) ocean = false;
            GenerationStep.Decoration step = s.step();
            boolean u = step == GenerationStep.Decoration.UNDERGROUND_STRUCTURES || step == GenerationStep.Decoration.UNDERGROUND_DECORATION
                    || step == GenerationStep.Decoration.STRONGHOLDS || sn.contains("mineshaft") || sn.contains("cave") || sn.contains("dungeon") && sn.contains("deep");
            int start = JigsawHeights.absoluteStart(s);
            if (start != Integer.MIN_VALUE) u = start <= 40;
            if (!u) under = false;
            if (start != Integer.MIN_VALUE && start >= 190 || sn.contains("heavenly") || sn.contains("sky") || sn.contains("floating") || sn.contains("airship"))
                sky = true;
        }
        if (!any) return Category.SURFACE;
        if (village || name.contains("village")) return Category.SETTLEMENT;
        if (sky) return Category.SKY;
        if (ocean) return Category.WATER;
        if (under) return Category.UNDERGROUND;
        return Category.SURFACE;
    }

    // ------------------------------------------------------------------ preview

    /**
     * Structure sites (placement chunks whose biome suits one of the set's structures) in a game-coordinate rectangle.
     * At most {@code limit} sites; sets whose grid would need more than ~40k cells here are skipped. It takes a while over a large
     * rectangle: call it off the server thread (every lookup it makes is safe there).
     */
    public static List<Site> sites(ServerLevel level, int x0, int z0, int x1, int z1, int limit) {
        if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)
                || !(gen.getBiomeSource() instanceof com.geoforge.mod.biome.GeoBiomeSource biomes)) return new ArrayList<>();
        return sites(level.getChunkSource().getGeneratorState(), gen.getBiomeSource().possibleBiomes(), GeoChunkGenerator::surfaceBiomeAt,
                biomes::siteBiome, gen::datumAt, x0, z0, x1, z1, limit);
    }

    public interface SurfaceBiome { Holder<Biome> at(int x, int z); }
    public interface DepthBiome { Holder<Biome> at(int x, int y, int z); }
    public interface Datum { int at(int x, int z); }

    /**
     * Sites in a rectangle, for any biome lookup (the world-creation preview has no level). Underground sites are
     * skipped when {@code depth} is null.
     */
    public static List<Site> sites(net.minecraft.world.level.chunk.ChunkGeneratorStructureState state, Set<Holder<Biome>> possible,
                                   SurfaceBiome surface, DepthBiome depth, Datum datum, int x0, int z0, int x1, int z1, int limit) {
        List<Site> out = new ArrayList<>();
        long seed = state.getLevelSeed();
        int cx0 = x0 >> 4, cz0 = z0 >> 4, cx1 = x1 >> 4, cz1 = z1 >> 4;
        for (SetInfo s : SETS) {
            if (!(s.placement instanceof RandomSpreadStructurePlacement rs)) continue;
            boolean overworld = false;                                   // skip nether/end sets
            for (Holder<Structure> h : s.structures) for (Holder<Biome> b : h.value().biomes()) if (possible.contains(b)) { overworld = true; break; }
            if (!overworld) continue;
            int sp = Math.max(2, (int) Math.round(rs.spacing() * GeoState.structureSpacing * mul(s.placement)));
            long cells = (long) ((cx1 - cx0) / sp + 2) * ((cz1 - cz0) / sp + 2);
            if (cells > 40_000) continue;
            for (int k = Math.floorDiv(cx0, sp) - 1; k <= Math.floorDiv(cx1, sp) + 1; k++) {
                for (int l = Math.floorDiv(cz0, sp) - 1; l <= Math.floorDiv(cz1, sp) + 1; l++) {
                    ChunkPos c = rs.getPotentialStructureChunk(seed, k * sp, l * sp);
                    if (c.x < cx0 || c.z < cz0 || c.x > cx1 || c.z > cz1) continue;
                    if (!rs.isStructureChunk(state, c.x, c.z)) continue;
                    int bx = c.getMiddleBlockX(), bz = c.getMiddleBlockZ();
                    String fit = null;
                    for (Holder<Structure> h : s.structures) {
                        // biome where the structure starts: the surface, or the cave biome at its depth below the datum
                        int abs = JigsawHeights.absoluteStart(h.value());
                        Holder<Biome> b;
                        if (s.category == Category.UNDERGROUND) {
                            if (depth == null) break;
                            int y = datum.at(bx, bz) + (abs != Integer.MIN_VALUE ? abs - 63 : -40);
                            b = depth.at(bx, y, bz);
                        } else b = surface.at(bx, bz);
                        if (b == null || h.value().biomes().contains(b)) { fit = h.unwrapKey().map(kk -> kk.location().toString()).orElse("?"); break; }
                    }
                    if (fit == null) continue;
                    out.add(new Site(c.getMiddleBlockX(), c.getMiddleBlockZ(), s.category, fit));
                    if (out.size() >= limit) return out;
                }
            }
        }
        return out;
    }
}
