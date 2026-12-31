package com.geoforge.mod;

import com.geoforge.core.GeoSettings;
import com.geoforge.mod.biome.BiomeTable;
import com.geoforge.mod.biome.GeoBiomeSource;
import com.geoforge.mod.command.GeoCommands;
import com.geoforge.mod.net.GeoNetwork;
import com.geoforge.mod.world.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Geoforge implements ModInitializer {
    public static final String MOD_ID = "geoforge";
    public static final Logger LOG = LoggerFactory.getLogger("Geoforge");

    public static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(MOD_ID, path); }

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("planet"), GeoChunkGenerator.CODEC);
        Registry.register(BuiltInRegistries.BIOME_SOURCE, id("planet"), GeoBiomeSource.CODEC);

        ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public ResourceLocation getFabricId() { return id("biome_table"); }
            @Override public void onResourceManagerReload(ResourceManager rm) { BiomeTable.set(BiomeTable.load(rm)); }
        });
        ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public ResourceLocation getFabricId() { return id("structure_groups"); }
            @Override public void onResourceManagerReload(ResourceManager rm) { com.geoforge.mod.structure.StructureGroups.loadJson(rm); com.geoforge.mod.structure.StructureVariants.loadJson(rm); }
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, rm, ok) -> {
            if (ok && overworldGenerator(server) != null) {
                com.geoforge.mod.structure.StructureBiomes.build(server.registryAccess(), ((com.geoforge.mod.biome.GeoBiomeSource) overworldGenerator(server).getBiomeSource()).picker());
                com.geoforge.mod.structure.StructureGroups.build(server.registryAccess());
                com.geoforge.mod.structure.StructureVariants.build(server.registryAccess());
                com.geoforge.mod.structure.StructureRarity.build(server.registryAccess());
            }
        });

        ServerLifecycleEvents.SERVER_STARTING.register(Geoforge::onServerStarting);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            com.geoforge.mod.api.GeoCalendar.server = null;
            GeoState.reset(); ModelCache.clear(); GeoChunkGenerator.ACTIVE = null; SnowModel.clear();
            com.geoforge.mod.structure.StructureGroups.clear();
            com.geoforge.mod.structure.StructureVariants.clear();
            com.geoforge.mod.structure.StructureBiomes.clear();
            com.geoforge.mod.structure.LodStructures.stop();
            com.geoforge.mod.structure.StructureGround.clear();
            com.geoforge.mod.structure.StructureRarity.clear();
            com.geoforge.mod.world.Roads.clear();
        });
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { if (overworldGenerator(s) != null) com.geoforge.mod.structure.LodStructures.start(s.overworld()); });
        ServerLifecycleEvents.SERVER_STARTED.register(SelfTest::run);
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> com.geoforge.mod.world.TreeCalibration.save());
        ServerLifecycleEvents.SERVER_STARTING.register(s -> { com.geoforge.mod.world.TravelGovernor.load(); com.geoforge.mod.world.TravelGovernor.reset(); });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(com.geoforge.mod.world.TravelGovernor::tick);
        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> GeoCommands.register(d));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_WORLD_TICK.register(com.geoforge.mod.world.LocalRain::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(com.geoforge.mod.world.LocalRain::onStop);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_WORLD_TICK.register(com.geoforge.mod.sea.SeaSurface::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> com.geoforge.mod.sea.SeaSurface.onStop());
        com.geoforge.mod.sea.SeaTest.init();
        GeoNetwork.init();
        LOG.info("Geoforge initialised (worldgen version {})", GeoSettings.WORLDGEN_VERSION);
    }

    /** Real minutes per day of the running world; vanilla's 20 outside Geoforge worlds. */
    public static volatile int dayMinutes = 20;

    public static GeoChunkGenerator overworldGenerator(MinecraftServer server) {
        LevelStem stem = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).get(LevelStem.OVERWORLD);
        if (stem == null) return null;
        ChunkGenerator g = stem.generator();
        return g instanceof GeoChunkGenerator gg ? gg : null;
    }

    private static boolean dhBound;

    private static void onServerStarting(MinecraftServer server) {
        if (!dhBound && net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) {
            dhBound = true;
            try { com.geoforge.mod.compat.dh.DhCompat.init(); }
            catch (Throwable t) { LOG.warn("Geoforge: Distant Horizons integration unavailable: {}", t.toString()); }
        }
        com.geoforge.mod.compat.dh.LodRebuild.stop();
        GeoState.reset();
        GeoChunkGenerator gen = overworldGenerator(server);
        dayMinutes = gen == null ? 20 : gen.settings().dayMinutes();
        com.geoforge.mod.api.GeoCalendar.server = null;
        if (gen == null) return;
        long seed = server.getWorldData().worldGenOptions().seed();
        gen.initSeed(seed);
        com.geoforge.mod.world.OreOverrides.load();
        com.geoforge.mod.structure.StructureBiomes.build(server.registryAccess(), ((com.geoforge.mod.biome.GeoBiomeSource) gen.getBiomeSource()).picker());
        com.geoforge.mod.structure.StructureGroups.build(server.registryAccess());
        com.geoforge.mod.structure.StructureVariants.build(server.registryAccess());
        com.geoforge.mod.structure.StructureRarity.load();
        com.geoforge.mod.structure.StructureRarity.build(server.registryAccess());
        GeoState.server = server;
        GeoState.structureSpacing = gen.settings().structureSpacing();
        GeoSettings eff = gen.effectiveSettings();
        com.geoforge.mod.api.GeoCalendar.server = eff;
        Path dir = server.getWorldPath(LevelResource.ROOT).resolve("geoforge");
        try {
            Files.createDirectories(dir);
            Path info = dir.resolve("world.json");
            if (Files.exists(info)) {
                String txt = Files.readString(info);
                if (!txt.contains("\"worldgen_version\": " + GeoSettings.WORLDGEN_VERSION + ",")) {
                    LOG.error("=== Geoforge: this world was created with a DIFFERENT worldgen version. New chunks will not match "
                            + "existing terrain. Use the Geoforge version that created it. ({}) ===", txt.replace('\n', ' '));
                } else if (!txt.contains(Long.toHexString(eff.hash()))) {
                    LOG.warn("Geoforge: settings hash differs from the one recorded at creation ({}).", info);
                }
            } else {
                Files.writeString(info, "{\n  \"worldgen_version\": " + GeoSettings.WORLDGEN_VERSION + ",\n  \"settings_hash\": \""
                        + Long.toHexString(eff.hash()) + "\",\n  \"seed\": " + eff.seed() + "\n}\n");
            }
        } catch (Exception e) {
            LOG.warn("Geoforge: could not write world info: {}", e.toString());
        }
        // build the model now (blocking) so the first chunks don't stall the tick thread later
        long t0 = System.nanoTime();
        gen.model();
        LOG.info("Geoforge: model available after {} ms", (System.nanoTime() - t0) / 1_000_000);
    }
}
