package com.geoforge.mod.world;

import com.geoforge.core.ore.OreProvinces;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;

/**
 * Optional per-ore-category multipliers from config/geoforge/ores.json, e.g. {"diamond": 0.5, "coal": 2}.
 * Written with defaults on first load. Applied on top of province richness (the 15% floor still applies first).
 */
public final class OreOverrides {
    private static final Logger LOG = LoggerFactory.getLogger("geoforge");
    private static final EnumMap<OreProvinces.Category, Double> F = new EnumMap<>(OreProvinces.Category.class);

    /** Amount of ore below the vanilla depth range (see DeepOres); 0 = none. */
    public static volatile double deepRichness = 1;

    private OreOverrides() {}

    public static double factor(OreProvinces.Category c) { return F.getOrDefault(c, 1.0); }

    public static void load() {
        F.clear();
        deepRichness = 1;
        Path p = FabricLoader.getInstance().getConfigDir().resolve("geoforge/ores.json");
        try {
            if (!Files.exists(p)) {
                Files.createDirectories(p.getParent());
                JsonObject o = new JsonObject();
                for (OreProvinces.Category c : OreProvinces.Category.values()) o.addProperty(c.name().toLowerCase(), 1.0);
                o.addProperty("deep_richness", 1.0);
                Files.writeString(p, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(o));
                return;
            }
            JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
            if (o.has("deep_richness")) deepRichness = Math.max(0, o.get("deep_richness").getAsDouble());
            for (OreProvinces.Category c : OreProvinces.Category.values()) {
                String k = c.name().toLowerCase();
                if (o.has(k)) F.put(c, Math.max(0, o.get(k).getAsDouble()));
            }
        } catch (Exception e) {
            LOG.warn("Geoforge: could not read {}: {}", p, e.toString());
        }
    }
}
