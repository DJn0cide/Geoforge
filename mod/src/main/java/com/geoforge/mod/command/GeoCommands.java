package com.geoforge.mod.command;

import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.model.Calendar;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.biome.BiomeTable;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Perf;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

public final class GeoCommands {
    private GeoCommands() {}

    private static int date(CommandSourceStack src) {
        var level = src.getServer().overworld();
        String text = GeoCalendar.text(level, src.getPosition().z);
        if (text == null) { src.sendFailure(Component.literal("Not a Geoforge world")); return 0; }
        src.sendSuccess(() -> Component.literal(text + " (day " + GeoCalendar.day(level) + " of the world)"), false);
        return 1;
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("geoforge").requires(s -> s.hasPermission(2))
                .then(Commands.literal("perf").executes(c -> {
                    c.getSource().sendSuccess(() -> Component.literal(Perf.report()), false);
                    return 1;
                }))
                .then(Commands.literal("perfreset").executes(c -> { Perf.reset(); return 1; }))
                .then(Commands.literal("info").executes(c -> {
                    GeoChunkGenerator g = Geoforge.overworldGenerator(c.getSource().getServer());
                    if (g == null) { c.getSource().sendFailure(Component.literal("Not a Geoforge world")); return 0; }
                    WorldModel m = g.model();
                    var p = c.getSource().getPosition();
                    double mx = m.toMapX(p.x), mz = m.toMapZ(p.z);
                    c.getSource().sendSuccess(() -> Component.literal(String.format(
                            "Map pos %.0f, %.0f (spawn offset %d, %d) lat %.2f | sea T %.1fC hum %.2f geo %.2f | datum y %d | seed %d",
                            mx, mz, m.spawnX, m.spawnZ, m.l0.latitude(mz), m.l0.seaTemperature(mx, mz), m.l0.humidity(mx, mz),
                            m.l0.geothermal(mx, mz), g.datumAt((int) p.x, (int) p.z), m.settings.seed())), false);
                    return 1;
                }))
                .then(Commands.literal("date").executes(c -> date(c.getSource()))
                        .then(Commands.literal("set").then(Commands.argument("day", LongArgumentType.longArg(0, 1_000_000)).executes(c -> {
                            var level = c.getSource().getServer().overworld();
                            level.setDayTime(Calendar.withDay(level.getDayTime(), LongArgumentType.getLong(c, "day")));
                            return date(c.getSource());
                        }))))
                .then(Commands.literal("dumpbiomes").executes(c -> {
                    GeoChunkGenerator g = Geoforge.overworldGenerator(c.getSource().getServer());
                    if (g == null) { c.getSource().sendFailure(Component.literal("Not a Geoforge world")); return 0; }
                    BiomePicker p = g.geoBiomes().picker();
                    JsonArray listed = new JsonArray(), drafted = new JsonArray();
                    for (BiomeTable.Entry e : p.allEntries) (e.drafted() ? drafted : listed).add(BiomeTable.toJson(e));
                    JsonObject root = new JsonObject();
                    root.addProperty("_help", "Copy entries into data/<ns>/geoforge/biomes/<file>.json {\"biomes\":[...]} and correct them. "
                            + "terrain classes: " + String.join(", ", BiomeClassifier.NAMES) + "; roles: core, variant, transition, rare, cave; weight 0 disables.");
                    root.add("drafted_unlisted", drafted);
                    root.add("listed", listed);
                    try {
                        Path out = FabricLoader.getInstance().getConfigDir().resolve("geoforge/biome_dump.json");
                        Files.createDirectories(out.getParent());
                        Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(root));
                        c.getSource().sendSuccess(() -> Component.literal("Wrote " + (listed.size() + drafted.size())
                                + " biomes (" + drafted.size() + " auto-drafted) to " + out), false);
                    } catch (Exception ex) {
                        c.getSource().sendFailure(Component.literal(ex.toString()));
                    }
                    return 1;
                })));
    }
}
