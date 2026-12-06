package com.geoforge.mod.world;

import com.geoforge.mod.Geoforge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * Dev self-test (-Dgeoforge.selftest=radiusChunks[,centerX,centerZ]): generates a square of chunks to FULL,
 * reports timings, writes a top-down PNG and biome histogram, then stops the server.
 */
public final class SelfTest {
    private SelfTest() {}

    /** Counts ore blocks in the fully decorated inner chunks and logs them next to the province multipliers. */
    private static void oreReport(ServerLevel level, int cx0, int cz0, int r) {
        if (r < 0 || !(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        Map<String, Integer> counts = new TreeMap<>();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            for (net.minecraft.world.level.chunk.LevelChunkSection sec : c.getSections()) {
                if (sec.hasOnlyAir() || !sec.maybeHas(st -> st.getBlock().getDescriptionId().endsWith("_ore"))) continue;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState st = sec.getBlockState(x, y, z);
                    String id = st.getBlock().getDescriptionId();
                    if (id.endsWith("_ore")) counts.merge(id.substring(id.lastIndexOf('.') + 1), 1, Integer::sum);
                }
            }
        }
        com.geoforge.core.model.WorldModel m = gen.model();
        StringBuilder sb = new StringBuilder();
        double mx = m.toMapX(cx0 * 16 + 8), mz = m.toMapZ(cz0 * 16 + 8);
        for (com.geoforge.core.ore.OreProvinces.Category cat : com.geoforge.core.ore.OreProvinces.Category.values()) {
            sb.append(String.format("%s=%.2f ", cat.name().toLowerCase(),
                    com.geoforge.core.ore.OreProvinces.richness(m.l0, cat, mx, mz, m.settings.oreStrength())));
        }
        int n = 2 * r + 1;
        Geoforge.LOG.info("SELFTEST ores in {} chunks: {}", n * n, counts);
        Geoforge.LOG.info("SELFTEST ore multipliers at centre: {}", sb);
    }

    /** Counts structure starts (STRUCTURE_STARTS status only, cheap) in a (2r+1)^2 chunk square. */
    private static void structureReport(ServerLevel level, int cx0, int cz0, int r) {
        long t0 = System.nanoTime();
        Map<String, Integer> counts = new TreeMap<>();
        java.util.List<String> sites = new java.util.ArrayList<>();
        var reg = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.STRUCTURE_STARTS, true);
            for (var e : c.getAllStarts().entrySet()) {
                if (!e.getValue().isValid()) continue;
                String id = String.valueOf(reg.getKey(e.getKey()));
                counts.merge(id, 1, Integer::sum);
                if (id.contains("village") || id.contains("outpost"))
                    sites.add(id.substring(id.indexOf(':') + 1) + "@" + (cx0 + dx) * 16 + "," + e.getValue().getBoundingBox().minY() + "," + (cz0 + dz) * 16);
            }
        }
        int n = 2 * r + 1;
        Geoforge.LOG.info("SELFTEST structures in {} chunks ({} s): {}", n * n, String.format("%.1f", (System.nanoTime() - t0) / 1e9), counts);
        Geoforge.LOG.info("SELFTEST settlement sites: {}", sites);
    }

    public static void run(MinecraftServer server) {
        String prop = System.getProperty("geoforge.selftest");
        if (prop == null || prop.isEmpty()) return;
        String[] parts = prop.split(",");
        int r = Integer.parseInt(parts[0]);
        int cx0 = parts.length > 2 ? Integer.parseInt(parts[1]) >> 4 : 0, cz0 = parts.length > 2 ? Integer.parseInt(parts[2]) >> 4 : 0;
        ServerLevel level = server.overworld();
        Perf.reset();
        long t0 = System.nanoTime();
        int n = 2 * r + 1;
        BufferedImage img = new BufferedImage(n * 16, n * 16, BufferedImage.TYPE_INT_RGB);
        Map<String, Integer> biomes = new TreeMap<>();
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int dz = -r; dz <= r; dz++) {
            for (int dx = -r; dx <= r; dx++) {
                ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int y = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                    mp.set(c.getPos().getMinBlockX() + x, y, c.getPos().getMinBlockZ() + z);
                    BlockState s = c.getBlockState(mp);
                    int col = s.getMapColor(level, mp).col;
                    int yN = z > 0 ? c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z - 1) : y;
                    double shade = y > yN ? 1.15 : y < yN ? 0.82 : 1.0;
                    int rr = Math.min(255, (int) (((col >> 16) & 255) * shade)), gg = Math.min(255, (int) (((col >> 8) & 255) * shade)), bb = Math.min(255, (int) ((col & 255) * shade));
                    img.setRGB((dx + r) * 16 + x, (dz + r) * 16 + z, (rr << 16) | (gg << 8) | bb);
                    if ((x & 7) == 0 && (z & 7) == 0) {
                        String b = c.getNoiseBiome(x >> 2, y >> 2, z >> 2).unwrapKey().map(k -> k.location().toString()).orElse("?");
                        biomes.merge(b, 1, Integer::sum);
                    }
                }
            }
        }
        double secs = (System.nanoTime() - t0) / 1e9;
        Geoforge.LOG.info("SELFTEST: {} chunks to FULL in {} s ({} ms/chunk wall, multi-threaded)", n * n,
                String.format("%.1f", secs), String.format("%.1f", secs * 1000 / (n * n)));
        Geoforge.LOG.info("SELFTEST: surface y range {}..{}", minY, maxY);
        Geoforge.LOG.info("SELFTEST stage timings:\n{}", Perf.report());
        Geoforge.LOG.info("SELFTEST biomes (samples): {}", biomes);
        try {
            Path out = server.getServerDirectory().resolve("geoforge-selftest.png");
            javax.imageio.ImageIO.write(img, "png", out.toFile());
            Geoforge.LOG.info("SELFTEST image: {}", out.toAbsolutePath());
        } catch (Exception e) {
            Geoforge.LOG.error("SELFTEST image failed", e);
        }
        oreReport(level, cx0, cz0, Math.min(4, r - 1));
        int sr = Integer.getInteger("geoforge.selftest.structures", 0);
        if (sr > 0) structureReport(level, cx0, cz0, sr);
        if (!Boolean.getBoolean("geoforge.selftest.keep")) server.halt(false);
    }
}
