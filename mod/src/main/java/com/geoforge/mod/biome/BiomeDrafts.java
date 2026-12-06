package com.geoforge.mod.biome;

import com.geoforge.core.model.BiomeClassifier;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;

/** Auto-drafted table entries for biomes the table does not list (from the biome's own climate and tags). */
public final class BiomeDrafts {
    private BiomeDrafts() {}

    static TagKey<Biome> tag(String id) { return TagKey.create(Registries.BIOME, ResourceLocation.parse(id)); }

    static final TagKey<Biome> IS_OCEAN = tag("minecraft:is_ocean"), IS_DEEP_OCEAN = tag("minecraft:is_deep_ocean"),
            IS_BEACH = tag("minecraft:is_beach"), IS_RIVER = tag("minecraft:is_river"), IS_MOUNTAIN = tag("minecraft:is_mountain"),
            C_MOUNTAIN = tag("c:is_mountain"), C_SWAMP = tag("c:is_swamp"), C_CAVE = tag("c:is_cave"),
            C_UNDERGROUND = tag("c:is_underground"), C_PLATEAU = tag("c:is_plateau"), C_RARE = tag("c:is_rare"),
            C_OVERWORLD = tag("c:is_overworld"), MC_OVERWORLD = tag("minecraft:is_overworld"),
            C_PEAK = tag("c:is_mountain/peak"), C_SLOPE = tag("c:is_mountain/slope");

    public static BiomeTable.Entry draft(ResourceLocation id, Holder<Biome> h) {
        Biome b = h.value();
        double vt = b.getBaseTemperature();
        double t = Math.max(-25, Math.min(29, 25 * vt - 5));
        double hum = Math.max(0.03, Math.min(0.95, b.climateSettings.downfall()));
        int mask;
        BiomeTable.Role role = BiomeTable.Role.CORE;
        if (h.is(C_CAVE) || h.is(C_UNDERGROUND)) { mask = 1 << BiomeClassifier.CAVE; role = BiomeTable.Role.CAVE; }
        else if (h.is(IS_DEEP_OCEAN)) mask = 1 << BiomeClassifier.DEEP_OCEAN;
        else if (h.is(IS_OCEAN)) mask = (1 << BiomeClassifier.OCEAN) | (1 << BiomeClassifier.SHELF);
        else if (h.is(IS_BEACH)) mask = 1 << BiomeClassifier.COAST;
        else if (h.is(IS_RIVER)) mask = 1 << BiomeClassifier.RIVER;
        else if (h.is(C_PEAK)) mask = 1 << BiomeClassifier.HIGH_ALPINE;
        else if (h.is(IS_MOUNTAIN) || h.is(C_MOUNTAIN) || h.is(C_SLOPE)) mask = (1 << BiomeClassifier.MOUNTAIN);
        else if (h.is(C_PLATEAU)) mask = (1 << BiomeClassifier.PLATEAU) | (1 << BiomeClassifier.UPLAND);
        else if (h.is(C_SWAMP)) mask = (1 << BiomeClassifier.WETLAND);
        else mask = (1 << BiomeClassifier.LOWLAND) | (1 << BiomeClassifier.UPLAND);
        if (h.is(C_RARE)) role = BiomeTable.Role.RARE;
        return new BiomeTable.Entry(id, t, hum, mask, role, 1.0, BiomeTable.Surface.NONE, true);
    }
}
