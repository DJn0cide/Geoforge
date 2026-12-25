package com.geoforge.mod.season;

import com.geoforge.core.model.PlantSeason.Kind;
import com.geoforge.mod.Geoforge;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.AttachedStemBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Which plants take which colours of the season: {@code geoforge_plant_kinds.json}, one line a tree. Any thread. */
public final class PlantKinds {
    private PlantKinds() {}

    /** @param autumn 0xRRGGBB, for {@link Kind#AUTUMN} */
    public record Plant(Kind kind, int autumn) {}

    private static final Plant NOT_ONE = new Plant(null, 0);
    private static final Map<String, Plant> LISTED = new HashMap<>();
    private static int defaultAutumn = 0xB5561E;
    private static final ConcurrentHashMap<Block, Plant> KNOWN = new ConcurrentHashMap<>();

    static {
        try (var in = new InputStreamReader(PlantKinds.class.getResourceAsStream("/geoforge_plant_kinds.json"), StandardCharsets.UTF_8)) {
            JsonObject o = JsonParser.parseReader(in).getAsJsonObject();
            defaultAutumn = Integer.parseInt(o.get("default_autumn").getAsString(), 16);
            o.getAsJsonObject("autumn").entrySet().forEach(e -> LISTED.put(e.getKey(), new Plant(Kind.AUTUMN, Integer.parseInt(e.getValue().getAsString(), 16))));
            o.getAsJsonArray("evergreen").forEach(e -> LISTED.put(e.getAsString(), new Plant(Kind.EVERGREEN, 0)));
            o.getAsJsonArray("grass").forEach(e -> LISTED.put(e.getAsString(), new Plant(Kind.GRASS, 0)));
        } catch (Exception e) {
            Geoforge.LOG.error("Geoforge: plant kinds unreadable, leaves all turn alike", e);
        }
    }

    /** Null: not a plant that takes the season's colour. */
    public static Plant of(BlockState state) {
        Plant p = KNOWN.computeIfAbsent(state.getBlock(), PlantKinds::look);
        return p == NOT_ONE ? null : p;
    }

    private static Plant look(Block b) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(b);
        Plant p = LISTED.get(id.toString());
        if (p != null) return p;
        if (b instanceof LeavesBlock) return new Plant(Kind.AUTUMN, defaultAutumn);
        // ferns, grasses and shrubs of other mods; flowers have no tint and are never asked for, stems show their age
        return b instanceof BushBlock && !(b instanceof CropBlock || b instanceof StemBlock || b instanceof AttachedStemBlock) ? new Plant(Kind.GRASS, 0) : NOT_ONE;
    }
}
