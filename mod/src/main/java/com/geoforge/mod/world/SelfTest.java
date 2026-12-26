package com.geoforge.mod.world;

import com.geoforge.mod.Geoforge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
        Map<Integer, Integer> diamonds = new TreeMap<>();        // diamond ore by 50-block band of absolute y
        int topDiamond = Integer.MIN_VALUE;
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            net.minecraft.world.level.chunk.LevelChunkSection[] secs = c.getSections();
            for (int si = 0; si < secs.length; si++) {
                net.minecraft.world.level.chunk.LevelChunkSection sec = secs[si];
                int sy = level.getMinBuildHeight() + 16 * si;
                if (sec.hasOnlyAir() || !sec.maybeHas(st -> { String d = st.getBlock().getDescriptionId(); return d.endsWith("_ore") || d.endsWith("_log"); })) continue;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState st = sec.getBlockState(x, y, z);
                    String id = st.getBlock().getDescriptionId();
                    if (id.endsWith("_ore") || id.endsWith("_log")) counts.merge(id.substring(id.lastIndexOf('.') + 1), 1, Integer::sum);
                    if (st.is(Blocks.DIAMOND_ORE) || st.is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
                        diamonds.merge(Math.floorDiv(sy + y, 50) * 50, 1, Integer::sum);
                        topDiamond = Math.max(topDiamond, sy + y);
                    }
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
        Geoforge.LOG.info("SELFTEST diamonds by y band: {} (highest at y {})", diamonds, topDiamond);
    }

    /** Air fraction per 100-block depth band below the datum, and surface breaches, over the inner chunks. */
    private static void caveReport(ServerLevel level, int cx0, int cz0, int r) {
        if (r < 0 || !(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        int bands = 12;
        long[] air = new long[bands], tot = new long[bands];
        int openings = 0, cols = 0;
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            int datum = gen.datumAt(c.getPos().getMinBlockX() + 8, c.getPos().getMinBlockZ() + 8);
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int z = 0; z < 16; z += 2) for (int x = 0; x < 16; x += 2) {
                int top = c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
                cols++;
                // opening: air within 6 blocks under the terrain surface line of the original column
                for (int y = GeoChunkGenerator.MIN_Y + 5; y < top; y++) {
                    p.set(c.getPos().getMinBlockX() + x, y, c.getPos().getMinBlockZ() + z);
                    BlockState st = c.getBlockState(p);
                    int b = (datum - y) / 100;
                    if (b >= 0 && b < bands) { tot[b]++; if (st.isAir()) air[b]++; }
                }
            }
        }
        // cave decoration and chunk biomes actually stored underground (16+ blocks below the surface)
        Map<String, Integer> decor = new TreeMap<>(), chunkCave = new TreeMap<>();
        java.util.Set<String> decorIds = java.util.Set.of("moss_block", "moss_carpet", "pointed_dripstone", "dripstone_block", "sculk",
                "sculk_vein", "glow_lichen", "cave_vines", "cave_vines_plant", "azalea", "flowering_azalea", "spore_blossom", "big_dripleaf",
                "small_dripleaf", "rooted_dirt", "amethyst_block", "calcite", "smooth_basalt");
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            int minTop = Integer.MAX_VALUE;
            for (int z = 0; z < 16; z += 4) for (int x = 0; x < 16; x += 4) minTop = Math.min(minTop, c.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z));
            var secs = c.getSections();
            for (int si = 0; si < secs.length; si++) {
                int y0 = c.getMinBuildHeight() + si * 16;
                if (y0 + 15 > minTop - 16) break;
                var sec = secs[si];
                for (int qy = 0; qy < 4; qy++) for (int qz = 0; qz < 4; qz++) for (int qx = 0; qx < 4; qx++)
                    chunkCave.merge(sec.getNoiseBiome(qx, qy, qz).unwrapKey().map(k -> k.location().toString()).orElse("?"), 1, Integer::sum);
                if (sec.hasOnlyAir()) continue;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState st = sec.getBlockState(x, y, z);
                    if (st.isAir()) continue;
                    var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock());
                    if (!key.getNamespace().equals("minecraft") || decorIds.contains(key.getPath())) decor.merge(key.toString(), 1, Integer::sum);
                }
            }
        }
        // what lines the caves: block below / above air, 150+ blocks below the datum, by lush/other biome
        Map<String, Integer> floor = new TreeMap<>();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            int datum = gen.datumAt(c.getPos().getMinBlockX() + 8, c.getPos().getMinBlockZ() + 8);
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int z = 0; z < 16; z += 3) for (int x = 0; x < 16; x += 3) for (int y = c.getMinBuildHeight() + 6; y < datum - 150; y++) {
                p.set(c.getPos().getMinBlockX() + x, y, c.getPos().getMinBlockZ() + z);
                if (!c.getBlockState(p).isAir()) continue;
                BlockState below = c.getBlockState(p.below()), above = c.getBlockState(p.above());
                if (!below.isAir()) floor.merge("F:" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(below.getBlock()).getPath(), 1, Integer::sum);
                if (!above.isAir()) floor.merge("C:" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(above.getBlock()).getPath(), 1, Integer::sum);
                String b = c.getNoiseBiome(x >> 2, y >> 2, z >> 2).unwrapKey().map(k -> k.location().getPath()).orElse("?");
                floor.merge("airIn:" + b, 1, Integer::sum);
            }
        }
        Geoforge.LOG.info("SELFTEST deep cave linings: {}", floor);
        Geoforge.LOG.info("SELFTEST cave decoration blocks (16+ below surface): {}", decor);
        Geoforge.LOG.info("SELFTEST chunk biomes stored underground: {}", chunkCave);
        Geoforge.LOG.info("SELFTEST deep decoration placements: {}", new TreeMap<>(DeepDecoration.STATS));
        StringBuilder sb = new StringBuilder();
        for (int b = 0; b < bands; b++) if (tot[b] > 0) sb.append(String.format("%d-%d:%.1f%% ", b * 100, b * 100 + 99, 100.0 * air[b] / tot[b]));
        Geoforge.LOG.info("SELFTEST cave air by depth below datum: {}", sb);
        // underground biomes over a wider area (noise biomes, no chunk generation needed)
        Map<String, Integer> cb = new TreeMap<>();
        var src = level.getChunkSource().getGenerator().getBiomeSource();
        var sampler = level.getChunkSource().randomState().sampler();
        for (int i = -20; i <= 20; i++) for (int j = -20; j <= 20; j++) for (int d = 60; d <= 700; d += 80) {
            int x = cx0 * 16 + i * 96, z = cz0 * 16 + j * 96;
            int y = gen.datumAt(x, z) - d;
            String id = src.getNoiseBiome(x >> 2, y >> 2, z >> 2, sampler).unwrapKey().map(k -> k.location().getPath()).orElse("?");
            cb.merge(id, 1, Integer::sum);
        }
        Geoforge.LOG.info("SELFTEST underground biomes (60-700 below datum): {}", cb);
        caveCensus(level, gen);
    }

    /** Share of each cave biome by depth, over land all over the planet: 300 places, 9 cave regions in each. */
    private static void caveCensus(ServerLevel level, GeoChunkGenerator gen) {
        var src = gen.getBiomeSource();
        var sampler = level.getChunkSource().randomState().sampler();
        var m = gen.model();
        java.util.Random rnd = new java.util.Random(5);
        int[] depths = {40, 90, 150, 220, 300, 400, 520, 640};
        List<Map<String, Integer>> at = new ArrayList<>();
        for (int d : depths) at.add(new TreeMap<>());
        int places = 0;
        for (int tries = 0; tries < 20_000 && places < 300; tries++) {
            int x0 = m.toGameX(rnd.nextDouble() * m.settings.mapWidth()), z0 = m.toGameZ((0.1 + 0.8 * rnd.nextDouble()) * m.settings.mapHeight());
            if (gen.datumAt(x0, z0) < 66) continue;
            places++;
            for (int i = 0; i < 9; i++) {
                int x = x0 + i % 3 * 400, z = z0 + i / 3 * 400, datum = gen.datumAt(x, z);
                for (int k = 0; k < depths.length; k++) {
                    int y = datum - depths[k];
                    if (y < GeoChunkGenerator.MIN_Y + 8) continue;
                    var h = src.getNoiseBiome(x >> 2, y >> 2, z >> 2, sampler);
                    var e = gen.geoBiomes().picker().entryFor(h);
                    boolean cave = h.is(net.minecraft.world.level.biome.Biomes.DEEP_DARK) || e != null && e.role() == com.geoforge.mod.biome.BiomeTable.Role.CAVE;
                    at.get(k).merge(cave ? h.unwrapKey().map(b -> b.location().getPath()).orElse("?") : "plain", 1, Integer::sum);
                }
            }
        }
        for (int k = 0; k < depths.length; k++) {
            int sum = Math.max(1, at.get(k).values().stream().mapToInt(Integer::intValue).sum());
            StringBuilder b = new StringBuilder();
            at.get(k).forEach((id, n) -> b.append(String.format("%s %.1f%%  ", id, 100.0 * n / sum)));
            Geoforge.LOG.info("SELFTEST cave biomes {} below datum ({} samples): {}", depths[k], sum, b);
        }
    }

    /** The LOD generator, or null (said in the log) when Distant Horizons is not in this run. */
    private static Object lodGenerator(GeoChunkGenerator gen) throws ReflectiveOperationException {
        Class<?> level;
        try {
            level = Class.forName("com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper");
        } catch (ClassNotFoundException e) {
            Geoforge.LOG.info("SELFTEST: no LOD comparison (run with -PwithDH)");
            return null;
        }
        return Class.forName("com.geoforge.mod.compat.dh.GeoDhGenerator").getConstructor(level, GeoChunkGenerator.class).newInstance(null, gen);
    }

    /** Snow depth and ice, white ground in chunks vs LOD, rock over geodes, hot rock by depth. */
    private static void groundReport(ServerLevel level, GeoChunkGenerator gen, int cx0, int cz0, int r) {
        int[] layers = new int[9];
        long cols = 0, white = 0, lodWhite = 0, agree = 0, iceCols = 0, iceSum = 0, iceMax = 0, wet = 0;
        int geodeMin = Integer.MAX_VALUE, geodeBlocks = 0;
        long[] magma = new long[14], lava = new long[14], basalt = new long[14], rock = new long[14];
        Object lod = null;
        java.lang.reflect.Method snowM = null;
        try {
            lod = Class.forName("com.geoforge.mod.compat.dh.GeoDhGenerator").getConstructor(
                    Class.forName("com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper"), GeoChunkGenerator.class).newInstance(null, gen);
            snowM = lod.getClass().getMethod("benchSnow", int.class, int.class, int.class, int.class);
        } catch (Throwable t) { Geoforge.LOG.info("SELFTEST ground: no LOD comparison (run with -PwithDH)"); }
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
            int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
            byte[] lw = null;
            try { if (snowM != null) lw = (byte[]) snowM.invoke(lod, bx, bz, 0, 16); } catch (Exception e) { throw new RuntimeException(e); }
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int y = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                cols++;
                BlockState st = c.getBlockState(p.set(bx + x, y, bz + z));
                if (!st.getFluidState().isEmpty() || st.is(Blocks.ICE)) { wet++; continue; }
                if (st.is(Blocks.SNOW)) { layers[st.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)]++; y--; }
                boolean w = st.is(Blocks.SNOW) || st.is(Blocks.SNOW_BLOCK);
                int th = 0;
                while (true) {
                    BlockState b = c.getBlockState(p.set(bx + x, y - th, bz + z));
                    if (!(b.is(Blocks.SNOW_BLOCK) || b.is(Blocks.PACKED_ICE) || b.is(Blocks.BLUE_ICE))) break;
                    th++;
                }
                if (th > 0) { iceCols++; iceSum += th; iceMax = Math.max(iceMax, th); }
                if (w) white++;
                if (lw != null) { boolean l = lw[z * 16 + x] != 0; if (l) lodWhite++; if (l == w) agree++; }
            }
            var secs = c.getSections();
            for (int si = 0; si < secs.length; si++) {
                int y0 = c.getMinBuildHeight() + si * 16;
                var sec = secs[si];
                if (sec.hasOnlyAir()) continue;
                boolean geode = sec.maybeHas(b -> b.is(Blocks.BUDDING_AMETHYST) || b.is(Blocks.AMETHYST_BLOCK));
                if (!geode && y0 > -300) continue;
                for (int yy = 0; yy < 16; yy++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState b = sec.getBlockState(x, yy, z);
                    if (geode && (b.is(Blocks.BUDDING_AMETHYST) || b.is(Blocks.AMETHYST_BLOCK))) {
                        geodeBlocks++;
                        geodeMin = Math.min(geodeMin, c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - (y0 + yy));
                    }
                    int band = (-300 - (y0 + yy)) / 16;
                    if (y0 + yy > -300 || band > 13) continue;
                    if (b.is(Blocks.MAGMA_BLOCK)) magma[band]++;
                    else if (b.is(Blocks.SMOOTH_BASALT)) basalt[band]++;
                    else if (b.is(Blocks.LAVA)) lava[band]++;
                    else if (!b.isAir()) rock[band]++;
                }
            }
        }
        long land = Math.max(1, cols - wet);
        Geoforge.LOG.info(String.format("SELFTEST ground: white %.1f%% of dry columns, LOD white %.1f%%, same in %.1f%%; snow layers 1..8 %s; snow/ice blocks on %.1f%% of columns, mean %.1f, max %d",
                100.0 * white / land, 100.0 * lodWhite / land, 100.0 * agree / land, java.util.Arrays.toString(layers), 100.0 * iceCols / land, iceCols == 0 ? 0 : iceSum / (double) iceCols, iceMax));
        Geoforge.LOG.info("SELFTEST geodes: {} amethyst blocks, thinnest cover {}", geodeBlocks, geodeBlocks == 0 ? "-" : geodeMin);
        StringBuilder sb = new StringBuilder();
        for (int b = 0; b < 14; b++) {
            double t = Math.max(1, magma[b] + basalt[b] + lava[b] + rock[b]);
            sb.append(String.format("%n  y %d: magma %.2f%% smooth basalt %.2f%% lava %.2f%%", -300 - b * 16, 100 * magma[b] / t, 100 * basalt[b] / t, 100 * lava[b] / t));
        }
        Geoforge.LOG.info("SELFTEST hot rock by depth:{}", sb);
        sideBySide(level, gen, cx0, cz0, r);
        mouthReport(level, gen, cx0, cz0, r);
        oreDepthReport(level, cx0, cz0, r);
        slice(level, cx0, cz0, r);
        lodEditTest(level, cx0, cz0);
    }

    /** Ores by height: blocks per 10 000 rock blocks, and how much of it is exposed in caves; plus what lines special caves. */
    private static void oreDepthReport(ServerLevel level, int cx, int cz, int r) {
        var cats = com.geoforge.core.ore.OreProvinces.Category.values();
        int size = 25, bands = 36, top = 388;                                 // y 388 .. -512
        long[][] n = new long[bands][cats.length];
        long[] rock = new long[bands], exposed = new long[bands];
        Map<String, int[]> lining = new TreeMap<>();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx + dx, cz + dz, ChunkStatus.FULL, true);
            var secs = c.getSections();
            for (int si = 0; si < secs.length; si++) {
                var sec = secs[si];
                int y0 = c.getMinBuildHeight() + si * 16;
                if (sec.hasOnlyAir() || y0 > top) continue;
                boolean hasAir = sec.maybeHas(BlockState::isAir);
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState st = sec.getBlockState(x, y, z);
                    int b = (top - (y0 + y)) / size;
                    if (b < 0 || b >= bands || st.isAir() || !st.getFluidState().isEmpty()) continue;
                    rock[b]++;
                    boolean open = hasAir && x > 0 && x < 15 && y > 0 && y < 15 && z > 0 && z < 15 && (sec.getBlockState(x - 1, y, z).isAir() || sec.getBlockState(x + 1, y, z).isAir()
                            || sec.getBlockState(x, y - 1, z).isAir() || sec.getBlockState(x, y + 1, z).isAir() || sec.getBlockState(x, y, z - 1).isAir() || sec.getBlockState(x, y, z + 1).isAir());
                    String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
                    if (open) {
                        String bio = sec.getNoiseBiome(x >> 2, y >> 2, z >> 2).unwrapKey().map(k -> k.location().getPath()).orElse("?");
                        if (bio.equals("lost_caves") || bio.equals("deep_dark") || bio.equals("frosted_caves")) lining.computeIfAbsent(bio + " " + id, k -> new int[1])[0]++;
                    }
                    if (!id.endsWith("_ore")) continue;
                    n[b][com.geoforge.core.ore.OreProvinces.categorize(id).ordinal()]++;
                    if (open) exposed[b]++;
                }
            }
        }
        StringBuilder sb = new StringBuilder(String.format("%n  %-14s", "y"));
        for (var c : cats) sb.append(String.format("%9s", c.name().toLowerCase()));
        sb.append("      all  seen in caves/chunk");
        double ch = (2 * r + 1) * (2 * r + 1);
        for (int b = 0; b < bands; b++) {
            if (rock[b] < 1000) continue;
            long all = 0;
            sb.append(String.format("%n  %4d..%-8d", top - b * size, top - (b + 1) * size + 1));
            for (int q = 0; q < cats.length; q++) { all += n[b][q]; sb.append(String.format("%9.2f", 1e4 * n[b][q] / rock[b])); }
            sb.append(String.format("%9.1f %9.1f", 1e4 * all / rock[b], exposed[b] / ch));
        }
        Geoforge.LOG.info("SELFTEST ores per 10000 rock blocks:{}", sb);
        StringBuilder lb = new StringBuilder();
        for (String bio : new String[]{"lost_caves", "deep_dark", "frosted_caves"}) {
            int tot = lining.entrySet().stream().filter(e -> e.getKey().startsWith(bio)).mapToInt(e -> e.getValue()[0]).sum();
            if (tot == 0) continue;
            lb.append(String.format("%n  %s (%d exposed blocks):", bio, tot));
            lining.entrySet().stream().filter(e -> e.getKey().startsWith(bio)).sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(16)
                    .forEach(e -> lb.append(String.format(" %s %.2f%%", e.getKey().substring(bio.length() + 1), 100.0 * e.getValue()[0] / tot)));
        }
        Geoforge.LOG.info("SELFTEST cave linings:{}", lb);
        // rock near the surface: blocks per chunk in the top 60 blocks, and what is seen from above or on steps
        Map<String, int[]> near = new TreeMap<>(), seen = new TreeMap<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int tops = 0;
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx + dx, cz + dz, ChunkStatus.FULL, true);
            for (int z = 1; z < 15; z += 2) for (int x = 1; x < 15; x += 2) {
                int g = c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                int low = Math.min(Math.min(c.getHeight(Heightmap.Types.OCEAN_FLOOR, x - 1, z), c.getHeight(Heightmap.Types.OCEAN_FLOOR, x + 1, z)),
                        Math.min(c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z - 1), c.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z + 1)));
                for (int d = 0; d < 60; d++) {
                    String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(c.getBlockState(p.set(c.getPos().getMinBlockX() + x, g - d, c.getPos().getMinBlockZ() + z)).getBlock()).getPath();
                    near.computeIfAbsent(id, q -> new int[1])[0]++;
                    if (d == 0 || g - d > low) { seen.computeIfAbsent(id, q -> new int[1])[0]++; tops++; }
                }
            }
        }
        double cols = 49.0 * ch;
        StringBuilder nb = new StringBuilder(String.format("%n  blocks per column, top 60:"));
        near.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(12).forEach(e -> nb.append(String.format(" %s %.2f", e.getKey(), e.getValue()[0] / cols)));
        nb.append(String.format("%n  visible surface:"));
        int tt = tops;
        seen.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(14).forEach(e -> nb.append(String.format(" %s %.1f%%", e.getKey(), 100.0 * e.getValue()[0] / tt)));
        Geoforge.LOG.info("SELFTEST surface rock:{}", nb);
    }

    /** Picture: a vertical cut through the world from the surface to bedrock, caves black, ores in bright colours. */
    private static void slice(ServerLevel level, int cx, int cz, int r) {
        int n = (2 * r + 1) * 16, top = Integer.MIN_VALUE, z = cz * 16 + 8, x0 = (cx - r) * 16, min = level.getMinBuildHeight();
        for (int x = 0; x < n; x += 8) top = Math.max(top, level.getHeight(Heightmap.Types.OCEAN_FLOOR, x0 + x, z) + 6);
        int h = Math.min(700, top - min);
        BufferedImage img = new BufferedImage(n * 2, h * 2, BufferedImage.TYPE_INT_RGB);
        Map<String, Integer> ore = Map.of("coal", 0x202020, "iron", 0xE8B088, "copper", 0xFF7A30, "gold", 0xFFE000, "redstone", 0xFF2020, "lapis", 0x3050FF, "diamond", 0x40FFFF, "emerald", 0x20FF40);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = 0; x < n; x++) {
            ChunkAccess c = level.getChunk(x0 + x >> 4, z >> 4);
            for (int y = 0; y < h; y++) {
                BlockState st = c.getBlockState(p.set(x0 + x, min + h - 1 - y, z));
                String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
                int col = st.isAir() ? 0 : st.is(Blocks.DEEPSLATE) ? 0x55555C : st.is(Blocks.LAVA) ? 0xFF9000 : st.is(Blocks.MAGMA_BLOCK) ? 0xB03808 : st.is(Blocks.SCULK) || st.is(Blocks.SCULK_VEIN) ? 0x0A5A66 : st.getMapColor(level, p).col;
                if (id.endsWith("_ore")) for (var e : ore.entrySet()) if (id.contains(e.getKey())) col = e.getValue();
                for (int q = 0; q < 4; q++) img.setRGB(x * 2 + (q & 1), y * 2 + (q >> 1), col);
            }
        }
        try { javax.imageio.ImageIO.write(img, "png", level.getServer().getServerDirectory().resolve("geoforge-slice.png").toFile()); } catch (java.io.IOException e) { Geoforge.LOG.error("slice", e); }
    }

    /** Cave mouths: ground that is missing where the terrain model has it, and whether water stands at the edge. */
    private static void mouthReport(ServerLevel level, GeoChunkGenerator gen, int cx, int cz, int r) {
        int cols = 0, open = 0, wetEdge = 0;
        java.util.Set<Long> chunks = new java.util.HashSet<>();
        String where = "-";
        int deepest = 0;
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx + dx, cz + dz, ChunkStatus.FULL, true);
            int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
            var cs = gen.sampler();
            cs.prepare(bx, bz, 16, 1);
            for (int k = 0; k < 256; k++) {
                cols++;
                if (cs.waterY[k] != com.geoforge.core.model.ColumnSampler.NO_WATER) continue;
                int d = cs.surfaceY[k] - c.getHeight(Heightmap.Types.OCEAN_FLOOR, k & 15, k >> 4);
                if (d < 5) continue;
                open++; chunks.add(c.getPos().toLong());
                if (d > deepest) { deepest = d; where = (bx + (k & 15)) + " " + cs.surfaceY[k] + " " + (bz + (k >> 4)); }
                for (int q : new int[]{k - 1, k + 1, k - 16, k + 16})
                    if (q >= 0 && q < 256 && cs.waterY[q] != com.geoforge.core.model.ColumnSampler.NO_WATER && cs.waterY[q] > cs.surfaceY[k] - d) { wetEdge++; break; }
            }
        }
        Geoforge.LOG.info("SELFTEST cave mouths: {} open columns in {} of {} chunks, deepest {} blocks at {}; {} next to open water",
                open, chunks.size(), (2 * r + 1) * (2 * r + 1), deepest, where, wetEdge);
    }

    /** Picture: real chunks (left) and the LOD generated for the same ground (right), from above. */
    private static void sideBySide(ServerLevel level, GeoChunkGenerator gen, int cx, int cz, int r) {
        try {
            Object g = lodGenerator(gen);
            if (g == null) return;
            var m = g.getClass().getMethod("benchTops", int.class, int.class, int[].class);
            int n = (2 * r + 1) * 16, gap = 8;
            int[][] col = new int[2][n * n], hgt = new int[2][n * n];
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                ChunkAccess c = level.getChunk(cx + dx, cz + dz, ChunkStatus.FULL, true);
                int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
                int[] h = new int[256];
                BlockState[] t = (BlockState[]) m.invoke(g, bx, bz, h);
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int o = ((dz + r) * 16 + z) * n + (dx + r) * 16 + x, y = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    p.set(bx + x, y, bz + z);
                    BlockState st = c.getBlockState(p);
                    while (st.getMapColor(level, p).col == 0 && y > c.getMinBuildHeight()) st = c.getBlockState(p.setY(--y));
                    col[0][o] = st.getMapColor(level, p).col; hgt[0][o] = y;
                    col[1][o] = t[z * 16 + x].getMapColor(level, p).col; hgt[1][o] = h[z * 16 + x];
                }
            }
            BufferedImage img = new BufferedImage(2 * n + gap, n, BufferedImage.TYPE_INT_RGB);
            for (int q = 0; q < 2; q++) for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
                int o = z * n + x, d = x > 0 && z > 0 ? hgt[q][o] - hgt[q][o - n - 1] : 0;
                double f = Math.max(0.55, Math.min(1.3, 1 + d * 0.06));
                int c = col[q][o], rr = Math.min(255, (int) ((c >> 16 & 255) * f)), gg = Math.min(255, (int) ((c >> 8 & 255) * f)), bb = Math.min(255, (int) ((c & 255) * f));
                img.setRGB(q * (n + gap) + x, z, rr << 16 | gg << 8 | bb);
            }
            javax.imageio.ImageIO.write(img, "png", level.getServer().getServerDirectory().resolve("geoforge-lod-compare.png").toFile());
        } catch (Throwable t) { Geoforge.LOG.info("SELFTEST no LOD picture: {}", t.toString()); }
    }

    /** Distant Horizons chunk filter: which changes mark a chunk for conversion. */
    private static void lodEditTest(ServerLevel level, int cx, int cz) {
        Geoforge.LOG.info("SELFTEST lod filter: {}, {} chunk events skipped, {} converted", com.geoforge.mod.compat.dh.LodRebuild.active != null ? "on" : "off",
                com.geoforge.mod.compat.dh.LodRebuild.SKIPPED.get(), com.geoforge.mod.compat.dh.LodRebuild.CONVERTED.get());
        if (com.geoforge.mod.compat.dh.LodRebuild.active == null) return;
        String[] what = {"snow layer on the ground (expect no)", "stone deep underground (no)", "stone block on the ground, also under trees (yes)", "three blocks dug out (yes)", "leaves removed (no)", "flowing water (no)"};
        StringBuilder sb = new StringBuilder();
        for (int q = 0; q < what.length; q++) {
            ChunkPos c = new ChunkPos(cx + q, cz);
            boolean before = com.geoforge.mod.compat.dh.LodRebuild.isChanged(c);
            int x = c.getMinBlockX() + 8, z = c.getMinBlockZ() + 8, y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (q >= 4) { BlockPos p = new BlockPos(x, y, z); level.setBlock(p, (q == 4 ? Blocks.OAK_LEAVES : Blocks.WATER).defaultBlockState(), 2); level.setBlock(p, Blocks.AIR.defaultBlockState(), 2); }
            else if (q == 1) { level.setBlock(new BlockPos(x, y - 60, z), Blocks.AIR.defaultBlockState(), 2); level.setBlock(new BlockPos(x, y - 60, z), Blocks.STONE.defaultBlockState(), 2); }
            else if (q == 3) { for (int d = 1; d <= 3; d++) level.setBlock(new BlockPos(x, y - d, z), Blocks.AIR.defaultBlockState(), 2); }
            else level.setBlock(new BlockPos(x, y, z), (q == 0 ? Blocks.SNOW : Blocks.STONE).defaultBlockState(), 2);
            sb.append(String.format("%n  %s: %s -> %s", what[q], before, com.geoforge.mod.compat.dh.LodRebuild.isChanged(c)));
        }
        Geoforge.LOG.info("SELFTEST chunk marked for conversion before -> after:{}", sb);
    }

    /** Surface biome histogram over the whole map (land only) plus a local 250 km square. */
    private static void biomeCensus(ServerLevel level, int cx0, int cz0) {
        if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        var m = gen.model();
        Map<String, Integer> h = new TreeMap<>();
        int n = 0;
        for (int j = 0; j < 64; j++) for (int i = 0; i < 128; i++) {
            double mx = (i + 0.5) * m.settings.mapWidth() / 128.0, mz = (j + 0.5) * m.settings.mapHeight() / 64.0;
            if (m.l0.elevation(mx, mz) <= 0) continue;
            var b = GeoChunkGenerator.surfaceBiomeAt(m.toGameX(mx), m.toGameZ(mz));
            if (b == null) return;
            h.merge(b.unwrapKey().map(k -> k.location().getPath()).orElse("?"), 1, Integer::sum);
            n++;
        }
        StringBuilder sb = new StringBuilder();
        h.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
                .forEach(e -> sb.append(e.getKey()).append('=').append(e.getValue()).append(' '));
        Geoforge.LOG.info("SELFTEST world land biome census ({} samples): {}", n, sb);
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
                var bb = e.getValue().getBoundingBox();
                int sx = (bb.minX() + bb.maxX()) / 2, sz = (bb.minZ() + bb.maxZ()) / 2;
                int surf = level.getChunkSource().getGenerator().getBaseHeight(sx, sz, Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState());
                if (!id.contains("mineshaft") && !id.contains("stronghold") && !id.contains("trial") && !id.contains("ancient_city"))
                    sites.add(id.substring(id.indexOf(':') + 1) + "@" + sx + "," + sz + " y" + bb.minY() + ".." + bb.maxY() + " ground " + surf);
            }
        }
        int n = 2 * r + 1;
        Geoforge.LOG.info("SELFTEST structures in {} chunks ({} s): {}", n * n, String.format("%.1f", (System.nanoTime() - t0) / 1e9), counts);
        Geoforge.LOG.info("SELFTEST structure sites (id@x,z y-range, ground): {}", sites);
        var pv = com.geoforge.mod.structure.StructureRarity.sites(level, (cx0 - r) * 16, (cz0 - r) * 16, (cx0 + r) * 16 + 15, (cz0 + r) * 16 + 15, 5000);
        Map<String, Integer> pc = new TreeMap<>();
        for (var st : pv) pc.merge(st.id(), 1, Integer::sum);
        Geoforge.LOG.info("SELFTEST preview sites ({}): {}", pv.size(), pc);
    }

    /**
     * Travel benchmark (-Dgeoforge.selftest.travel=speeds): a simulated player flies in a straight line at each speed
     * (blocks/s, real time) for 25 s; every chunk entering the view radius is requested at once (FULL, lighting
     * included), generated in parallel like real loading. Reports throughput and how far generation falls behind.
     */
    private static void travel(MinecraftServer server, String speeds, int radius) {
        ServerLevel level = server.overworld();
        var cache = level.getChunkSource();
        int lane = 0;
        for (String sp : speeds.split(":")) {
            double v = Double.parseDouble(sp);
            int z0 = 60_000 + 8_000 * lane++;                       // fresh terrain for every run
            double x0 = -40_000;
            java.util.Set<Long> seen = new java.util.HashSet<>();
            long t0 = System.nanoTime();
            int maxBacklog = 0, lagChunks = 0, loops = 0, samples = 0;
            long busy = 0, sumMissing = 0;
            double dur = 25;
            net.minecraft.world.level.ChunkPos ticket = null;
            int cx = 0, cz = z0 >> 4;
            while (true) {
                double t = (System.nanoTime() - t0) / 1e9;
                if (t > dur) break;
                cx = (int) Math.floor((x0 + v * t) / 16);
                net.minecraft.world.level.ChunkPos here = new net.minecraft.world.level.ChunkPos(cx, cz);
                if (!here.equals(ticket)) {                           // move the player's load ticket
                    cache.addRegionTicket(net.minecraft.server.level.TicketType.FORCED, here, radius, here);
                    if (ticket != null) cache.removeRegionTicket(net.minecraft.server.level.TicketType.FORCED, ticket, radius, ticket);
                    ticket = here;
                }
                for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++)
                    seen.add(((long) (cx + dx) << 32) ^ ((cz + dz) & 0xFFFFFFFFL));
                long tick0 = System.nanoTime(), until = tick0 + 50_000_000L;
                final long deadline = until;
                server.tickServer(() -> System.nanoTime() < deadline);   // a real tick: tickets, unloads, the server's own task queue
                while (System.nanoTime() < until) {
                    long b0 = System.nanoTime();
                    boolean did = server.pollTask() | cache.pollTask();      // the server's own queue too, or its tasks pile up holding chunks
                    if (did) busy += System.nanoTime() - b0; else Thread.onSpinWait();
                }
                loops++;
                if (t < 3) continue;                                    // warm-up
                int missing = 0, missingNear = 0;
                for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius - 2; dx++) {   // not the leading edge
                    if (cache.getChunkNow(cx + dx, cz + dz) == null) {
                        missing++;
                        if (Math.abs(dx) <= 2 && Math.abs(dz) <= 2) missingNear++;
                    }
                }
                maxBacklog = Math.max(maxBacklog, missing);
                sumMissing += missing; samples++;
                lagChunks = Math.max(lagChunks, missingNear);
            }
            double secs = (System.nanoTime() - t0) / 1e9;
            int missingEnd = 0;
            for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++) if (cache.getChunkNow(cx + dx, cz + dz) == null) missingEnd++;
            Geoforge.LOG.info(String.format("SELFTEST travel %.0f blocks/s, view radius %d: %.1f chunks/s needed; holes in view behind the leading edge: "
                            + "avg %.1f, max %d (of %d); missing next to the player: max %d; main thread busy %.0f%%",
                    v, radius, seen.size() / secs, samples > 0 ? (double) sumMissing / samples : 0, maxBacklog, (2 * radius + 1) * (2 * radius - 1),
                    lagChunks, 100.0 * busy / ((System.nanoTime() - t0) * 1.0)));
            // size of what a client receives per chunk (chunk + light packet), raw and compressed
            if (lane == 1) {
                long raw = 0, comp = 0; int n = 0;
                for (int dz = -2; dz <= 2; dz++) for (int dx = -6; dx <= -2; dx++) {
                    var ch = cache.getChunkNow(cx + dx, cz + dz);
                    if (ch == null) continue;
                    var pkt = new net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket(ch, level.getLightEngine(), null, null);
                    var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), server.registryAccess());
                    net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket.STREAM_CODEC.encode(buf, pkt);
                    byte[] b = new byte[buf.readableBytes()];
                    buf.readBytes(b);
                    java.util.zip.Deflater d = new java.util.zip.Deflater();
                    d.setInput(b); d.finish();
                    byte[] out = new byte[b.length + 64];
                    int c = 0; while (!d.finished()) c += d.deflate(out);
                    d.end();
                    raw += b.length; comp += c; n++;
                }
                if (n > 0) Geoforge.LOG.info(String.format("SELFTEST chunk packet: %d KB raw, %d KB compressed per chunk (avg of %d)", raw / n / 1024, comp / n / 1024, n));
            }
            if (ticket != null) cache.removeRegionTicket(net.minecraft.server.level.TicketType.FORCED, ticket, radius, ticket);
            long until = System.nanoTime() + 10_000_000_000L;
            while (System.nanoTime() < until) if (!cache.pollTask()) Thread.onSpinWait();
        }
    }

    /**
     * Tree cover of the real (decorated) chunks against the LOD of the same ground, per biome: share of columns under
     * a canopy or trunk. Detail 0 (fine trees) and detail 2 (coarse canopy mass) are both measured.
     */
    private static void treeReport(ServerLevel level, GeoChunkGenerator gen, int cx0, int cz0, int r) {
        treeReport(level, gen, cx0, cz0, r, new TreeMap<>(), new double[4], true);
    }

    /** Tree survey (-Dgeoforge.selftest.treeSites=n): the tree report over n random land sites, per biome. */
    private static void treeSurvey(ServerLevel level, GeoChunkGenerator gen, int n) {
        var m = gen.model();
        Map<String, double[]> per = new TreeMap<>();
        double[] all = new double[4];
        com.geoforge.core.math.Hash.Rng rng = new com.geoforge.core.math.Hash.Rng(77);
        int done = 0;
        for (int tries = 0; done < n && tries < n * 50; tries++) {
            int gx = rng.nextInt(400_000) - 200_000, gz = rng.nextInt(400_000) - 200_000;
            if (m.l0.elevation(m.toMapX(gx), m.toMapZ(gz)) < 8) continue;
            double[] before = all.clone();
            treeReport(level, gen, gx >> 4, gz >> 4, 2, per, all, false);
            double cols = all[0] - before[0];
            Geoforge.LOG.info(String.format("SELFTEST tree site %d,%d: real %.0f%% lod0 %.0f%% (%s)", gx, gz, 100 * (all[1] - before[1]) / cols,
                    100 * (all[2] - before[2]) / cols, level.getBiome(new BlockPos(gx, 100, gz)).unwrapKey().map(k -> k.location().getPath()).orElse("?")));
            done++;
        }
        StringBuilder sb = new StringBuilder();
        per.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).forEach(e -> {
            double[] a = e.getValue();
            sb.append(String.format("%n  %-48s %6.0f cols  real %5.1f%%  lod0 %5.1f%%  lod2 %5.1f%%", e.getKey(), a[0],
                    100 * a[1] / a[0], 100 * a[2] / a[0], 100 * a[3] / a[0]));
        });
        StringBuilder dc = new StringBuilder();
        for (var h : gen.geoBiomes().picker().holders()) {
            String id = h.unwrapKey().map(k -> k.location().toString()).orElse("?");
            if (per.containsKey(id)) dc.append(System.lineSeparator()).append("  ").append(com.geoforge.mod.compat.dh.TreeFeatures.describe(h));
        }
        Geoforge.LOG.info("SELFTEST LOD tree covers:{}", dc);
        StringBuilder st = new StringBuilder();
        TreeMask.STATS.forEach((k, a) -> st.append(String.format("%n  %-28s returned %d (failed %d), rejected by cover %d (no mask %d)", k, a[0], a[2], a[1], a[3])));
        Geoforge.LOG.info("SELFTEST tree placements:{}", st);
        Geoforge.LOG.info(String.format("SELFTEST tree survey, %d sites: all real %.1f%% lod0 %.1f%% lod2 %.1f%%%s", done,
                100 * all[1] / all[0], 100 * all[2] / all[0], 100 * all[3] / all[0], sb));
    }

    /** LOD structures vs the real chunks: footprints found, build time, and how well the LOD column tops match. */
    private static void lodStructureReport(ServerLevel level, int cx0, int cz0, int r) {
        var LS = com.geoforge.mod.structure.LodStructures.class;
        if (!com.geoforge.mod.structure.LodStructures.active()) { Geoforge.LOG.info("SELFTEST LOD structures: inactive"); return; }
        long t0 = System.nanoTime();
        int bx0 = (cx0 - r) * 16, bz0 = (cz0 - r) * 16, bx1 = (cx0 + r) * 16 + 15, bz1 = (cz0 + r) * 16 + 15;
        int feet = 0;
        for (int z = bz0; z <= bz1; z += 1024) for (int x = bx0; x <= bx1; x += 1024)
            feet += com.geoforge.mod.structure.LodStructures.gather(x, z, Math.min(bx1, x + 1023), Math.min(bz1, z + 1023), 4).size();
        double ms = (System.nanoTime() - t0) / 1e6;
        // real starts above ground in the same area
        int real = 0;
        java.util.List<net.minecraft.world.level.levelgen.structure.StructureStart> surf = new java.util.ArrayList<>();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.STRUCTURE_STARTS, true);
            for (var st : c.getAllStarts().values()) {
                if (!st.isValid()) continue;
                var bb = st.getBoundingBox();
                int g = level.getChunkSource().getGenerator().getBaseHeight(bb.getCenter().getX(), bb.getCenter().getZ(), Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState());
                if (bb.maxY() >= g - 3) { real++; surf.add(st); }
            }
        }
        // column tops: real (full chunks) vs LOD, over the structures' bounding boxes
        int cols = 0, match = 0, lodOnly = 0, realOnly = 0;
        net.minecraft.world.level.block.state.BlockState[] mats = new net.minecraft.world.level.block.state.BlockState[2];
        for (int i = 0; i < Math.min(12, surf.size()); i++) {
            var bb = surf.get(i * Math.max(1, surf.size() / 12) % surf.size()).getBoundingBox();
            var fl = com.geoforge.mod.structure.LodStructures.gather(bb.minX(), bb.minZ(), bb.maxX(), bb.maxZ(), 1);
            for (int z = bb.minZ(); z <= bb.maxZ(); z += 2) for (int x = bb.minX(); x <= bb.maxX(); x += 2) {
                ChunkAccess c = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
                int ground = level.getChunkSource().getGenerator().getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState()) - 1;
                int top = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
                int[] lc = com.geoforge.mod.structure.LodStructures.column(fl, x, z, 1, mats);
                boolean rs = top > ground + 1, ls = lc != null && lc[0] > ground + 1;
                if (!rs && !ls) continue;
                cols++;
                if (rs && ls && Math.abs(lc[0] - top + 1) <= 2) match++;
                else if (ls && !rs) lodOnly++;
                else if (rs && !ls) realOnly++;
            }
        }
        Geoforge.LOG.info(String.format("SELFTEST LOD structures: %d footprints vs %d real surface starts in %d chunks (%.0f ms, %d site builds, %.1f ms each); "
                        + "%d raised columns checked: %.0f%% same top (+-2), %d only in LOD, %d only real", feet, real, (2 * r + 1) * (2 * r + 1), ms,
                com.geoforge.mod.structure.LodStructures.BUILDS.get(), com.geoforge.mod.structure.LodStructures.BUILD_NS.get() / 1e6 / Math.max(1, com.geoforge.mod.structure.LodStructures.BUILDS.get()),
                cols, 100.0 * match / Math.max(1, cols), lodOnly, realOnly));
    }

    private static final Map<String, Integer> GROUND = new TreeMap<>();
    private static final long[] TRUNKS = new long[2];

    private static void treeReport(ServerLevel level, GeoChunkGenerator gen, int cx0, int cz0, int r, Map<String, double[]> per, double[] all, boolean print) {
        try {
            Object g = lodGenerator(gen);
            if (g == null) return;
            var bt = g.getClass().getMethod("benchTrees", int.class, int.class, int.class, int.class);
            StringBuilder grid = new StringBuilder();
            for (int dz = -r; dz <= r; dz++) {
                grid.append(System.lineSeparator()).append("  ");
                for (int dx = -r; dx <= r; dx++) {
                    ChunkAccess c = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true);
                    int bx = c.getPos().getMinBlockX(), bz = c.getPos().getMinBlockZ();
                    byte[] l0 = (byte[]) bt.invoke(g, bx, bz, 0, 16);
                    byte[] l2 = (byte[]) bt.invoke(g, bx, bz, 2, 4);
                    if (print) {   // trunks: real logs standing on the ground vs LOD trunks (detail 0 without 2-block sampling)
                        byte[] f0 = (byte[]) g.getClass().getMethod("benchTreesFull", int.class, int.class).invoke(g, bx, bz);
                        BlockPos.MutableBlockPos tp = new BlockPos.MutableBlockPos();
                        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                            if ((f0[z * 16 + x] & 2) != 0) TRUNKS[1]++;
                            int gy = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                            // walk down the log column to the ground
                            tp.set(bx + x, gy, bz + z);
                            if (!c.getBlockState(tp).is(net.minecraft.tags.BlockTags.LOGS)) continue;
                            while (c.getBlockState(tp).is(net.minecraft.tags.BlockTags.LOGS)) tp.move(0, -1, 0);
                            BlockState under = c.getBlockState(tp);
                            if (under.is(net.minecraft.tags.BlockTags.DIRT) && gy - tp.getY() >= 3) TRUNKS[0]++;
                        }
                    }
                    int real = 0, lod = 0;
                    BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
                    for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                        int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);   // the top block itself
                        mp.set(bx + x, top, bz + z);
                        BlockState s = c.getBlockState(mp);
                        if (s.is(net.minecraft.world.level.block.Blocks.SNOW)) { mp.setY(top - 1); s = c.getBlockState(mp); }
                        boolean tree = s.is(net.minecraft.tags.BlockTags.LEAVES) || s.is(net.minecraft.tags.BlockTags.LOGS);
                        int yy = mp.getY();
                        if (tree) {   // a tree, not a bush: canopy at least 4 blocks over the ground
                            while (yy > top - 48) {
                                mp.setY(--yy);
                                BlockState b2 = c.getBlockState(mp);
                                if (!(b2.isAir() || b2.is(net.minecraft.tags.BlockTags.LEAVES) || b2.is(net.minecraft.tags.BlockTags.LOGS)
                                        || b2.is(net.minecraft.world.level.block.Blocks.VINE) || b2.is(net.minecraft.world.level.block.Blocks.SNOW))) break;
                            }
                            tree = top - yy >= 4;
                        }
                        int ground = tree ? yy : top;
                        if (!tree && print) {
                            mp.setY(top);
                            BlockState gs = c.getBlockState(mp);
                            if (!gs.isSolid()) { mp.setY(top - 1); gs = c.getBlockState(mp); }
                            GROUND.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(gs.getBlock()).getPath(), 1, Integer::sum);
                        }
                        String b = c.getNoiseBiome(x >> 2, (ground) >> 2, z >> 2).unwrapKey().map(k -> k.location().toString()).orElse("?");
                        double[] a = per.computeIfAbsent(b, k -> new double[4]);
                        a[0]++; all[0]++;
                        if (tree) { a[1]++; all[1]++; real++; }
                        if (l0[z * 16 + x] != 0) { a[2]++; all[2]++; lod++; }
                        if (l2[(z >> 2) * 4 + (x >> 2)] != 0) { a[3]++; all[3]++; }
                    }
                    grid.append(String.format("%3d/%-3d", real * 100 / 256, lod * 100 / 256));
                }
            }
            if (!print) return;
            Geoforge.LOG.info("SELFTEST ground under tree-free columns: {}; trunk columns real {} lod {}", GROUND, TRUNKS[0], TRUNKS[1]);
            Map<String, Integer> fate = new TreeMap<>();
            int x0b = (cx0 - r) * 16, z0b = (cz0 - r) * 16, x1b = (cx0 + r) * 16 + 15, z1b = (cz0 + r) * 16 + 15;
            for (BlockPos o : TreeMask.PLACED) {
                if (o.getX() < x0b || o.getX() > x1b || o.getZ() < z0b || o.getZ() > z1b) continue;
                BlockState at = level.getBlockState(o), below = level.getBlockState(o.below());
                String f = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(at.getBlock()).getPath() + " on "
                        + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(below.getBlock()).getPath();
                fate.merge(f, 1, Integer::sum);
            }
            Geoforge.LOG.info("SELFTEST placed spruce origins now hold: {}", fate);
            for (var h : gen.geoBiomes().picker().holders()) {
                String id = h.unwrapKey().map(k -> k.location().toString()).orElse("?");
                if (per.containsKey(id)) Geoforge.LOG.info("SELFTEST tree sources {}:{}", id, com.geoforge.mod.compat.dh.TreeFeatures.sources(h, level.registryAccess()));
            }
            StringBuilder st = new StringBuilder();
            TreeMask.STATS.forEach((k, a) -> st.append(String.format("%n  %-28s returned %d (failed %d), rejected by cover %d", k, a[0], a[2], a[1])));
            Geoforge.LOG.info("SELFTEST tree placements here:{}", st);
            StringBuilder sb = new StringBuilder();
            per.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).forEach(e -> {
                double[] a = e.getValue();
                sb.append(String.format("%n  %-48s %6.0f cols  real %5.1f%%  lod0 %5.1f%%  lod2 %5.1f%%", e.getKey(), a[0],
                        100 * a[1] / a[0], 100 * a[2] / a[0], 100 * a[3] / a[0]));
            });
            Geoforge.LOG.info(String.format("SELFTEST tree cover real vs LOD: all real %.1f%% lod0 %.1f%% lod2 %.1f%%%s%nper chunk real/lod0 %%:%s",
                    100 * all[1] / all[0], 100 * all[2] / all[0], 100 * all[3] / all[0], sb, grid));
        } catch (Throwable t) {
            Geoforge.LOG.error("tree report failed", t);
        }
    }

    /** DH LOD benchmark (-Dgeoforge.selftest.dhbench=true): time the LOD computation per detail level. */
    private static void dhBench(MinecraftServer server) {
        if (!(server.overworld().getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        try {
            Object g = lodGenerator(gen);
            if (g == null) return;
            var m = g.getClass().getMethod("benchFill", int.class, int.class, int.class, int.class);
            Geoforge.LOG.info("SELFTEST LOD settlements within 20 km of spawn: {}", com.geoforge.mod.compat.dh.LodSettlements.debug(gen,
                    gen.model().settings.seed(), -20000, -20000, 20000, 20000));
            for (int i = 0; i < 24; i++) m.invoke(g, -60_000 + i * 128, 40_000, 1, 64);     // JIT warm-up, elsewhere
            ((java.util.concurrent.atomic.AtomicLong) g.getClass().getField("PREP_NS").get(null)).set(0);
            for (int detail : new int[]{0, 1, 2, 3, 4, 6, 8}) {
                int n = detail <= 2 ? 24 : 12;
                long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) {
                    int span = 64 << detail;
                    m.invoke(g, 30_000 + i * span, -20_000 + (detail * 7919) % 50_000, detail, 64);
                }
                var cls = g.getClass();
                long prep = ((java.util.concurrent.atomic.AtomicLong) cls.getField("PREP_NS").get(null)).getAndSet(0);
                Geoforge.LOG.info(String.format("SELFTEST dh-lod detail %d (%d blocks per column): %.1f ms per 64x64 LOD (terrain sampling %.1f)",
                        detail, 1 << detail, (System.nanoTime() - t0) / 1e6 / n, prep / 1e6 / n));
            }
        } catch (Throwable t) {
            Geoforge.LOG.error("dh bench failed", t);
        }
    }

    /** Request a square of chunks at once and wait for all of them. */
    private static void loadAll(MinecraftServer server, ServerLevel level, int cx, int cz, int r) {
        var src = level.getChunkSource();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            ChunkPos p = new ChunkPos(cx + dx, cz + dz);
            src.addRegionTicket(net.minecraft.server.level.TicketType.FORCED, p, 0, p);
        }
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++)
            while (src.getChunkNow(cx + dx, cz + dz) == null) if (!src.pollTask()) java.util.concurrent.locks.LockSupport.parkNanos(100_000);
    }

    /**
     * One line per 16x16x16 section that is not all air: position, hash of its blocks, hash of its biomes. Two runs of the same code differ in a few
     * sections (chunks are decorated in the order the threads get to them); a change that moves blocks shows as many more.
     */
    private static void fingerprint(ServerLevel level, int cx0, int cz0, int r, Path file) {
        StringBuilder sb = new StringBuilder();
        java.util.Map<net.minecraft.world.level.block.state.BlockState, Integer> names = new java.util.IdentityHashMap<>();   // not the numbers: some mods' change with every start
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            var secs = level.getChunk(cx0 + dx, cz0 + dz, ChunkStatus.FULL, true).getSections();
            for (int si = 0; si < secs.length; si++) {
                var sec = secs[si];
                if (sec.hasOnlyAir()) continue;
                long h = 1, b = 1;
                for (int i = 0; i < 4096; i++) h = h * 0x9E3779B97F4A7C15L + names.computeIfAbsent(sec.getBlockState(i & 15, i >> 8, i >> 4 & 15), n -> n.toString().hashCode()) + 1;
                for (int i = 0; i < 64; i++) b = b * 0x9E3779B97F4A7C15L + String.valueOf(sec.getNoiseBiome(i & 3, i >> 4, i >> 2 & 3).unwrapKey()).hashCode();
                sb.append(cx0 + dx).append(' ').append(si).append(' ').append(cz0 + dz).append(' ').append(Long.toHexString(h)).append(' ').append(Long.toHexString(b)).append('\n');
            }
        }
        try { java.nio.file.Files.writeString(file, sb); } catch (java.io.IOException e) { Geoforge.LOG.warn("SELFTEST blocks: {}", e.toString()); }
    }

    private static long cpuTime() {
        return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
    }

    public static void run(MinecraftServer server) {
        if (Boolean.getBoolean("geoforge.selftest.dhbench")) { dhBench(server); server.halt(false); return; }
        if (Boolean.getBoolean("geoforge.selftest.seasons")) { SeasonCheck.run(server); server.halt(false); return; }
        if (Boolean.getBoolean("geoforge.selftest.rain")) { RainCheck.run(server); server.halt(false); return; }
        String travelProp = System.getProperty("geoforge.selftest.travel");
        if (travelProp != null && !travelProp.isEmpty()) {
            travel(server, travelProp, Integer.getInteger("geoforge.selftest.radius", 8));
            if (!Boolean.getBoolean("geoforge.selftest.keep")) server.halt(false);
            return;
        }
        int ss = Integer.getInteger("geoforge.selftest.structureSurvey", 0);
        if (ss > 0) { com.geoforge.mod.structure.StructureSurvey.run(server, ss); server.halt(false); return; }
        int sc = Integer.getInteger("geoforge.selftest.structureChunks", 0);
        if (sc > 0) { com.geoforge.mod.structure.StructureSurvey.chunks(server, sc, 240, -108); server.halt(false); return; }
        int treeSites = Integer.getInteger("geoforge.selftest.treeSites", 0);
        if (treeSites > 0 && server.overworld().getChunkSource().getGenerator() instanceof GeoChunkGenerator tg) {
            treeSurvey(server.overworld(), tg, treeSites);
            server.halt(false);
            return;
        }
        String prop = System.getProperty("geoforge.selftest");
        if (prop == null || prop.isEmpty()) return;
        String[] parts = prop.split(",");
        int r = Integer.parseInt(parts[0]);
        int cx0 = parts.length > 2 ? Integer.parseInt(parts[1]) >> 4 : 0, cz0 = parts.length > 2 ? Integer.parseInt(parts[2]) >> 4 : 0;
        ServerLevel level = server.overworld();
        // warm-up (-Dgeoforge.selftest.warmup=r): compile the generator elsewhere first, then measure steady state
        int warm = Integer.getInteger("geoforge.selftest.warmup", 0);
        if (warm > 0) loadAll(server, level, cx0 + 200, cz0 + 200, warm);
        Perf.reset();
        long cpu0 = cpuTime();
        long t0 = System.nanoTime();
        int n = 2 * r + 1;
        if (warm > 0) loadAll(server, level, cx0, cz0, r);      // all at once: the cores are busy, as with players exploring
        double loadSecs = (System.nanoTime() - t0) / 1e9, loadCpu = (cpuTime() - cpu0) / 1e6;
        if (warm > 0) Geoforge.LOG.info("SELFTEST window {} {}", System.currentTimeMillis() - (long) (loadSecs * 1000), System.currentTimeMillis());
        if (warm > 0) Geoforge.LOG.info(String.format("SELFTEST throughput: %d chunks in %.2f s = %.1f chunks/s; %.1f ms of CPU time per chunk (%d cores seen)",
                n * n, loadSecs, n * n / loadSecs, loadCpu / (n * n), Runtime.getRuntime().availableProcessors()));
        String blocks = System.getProperty("geoforge.selftest.blocks");
        if (blocks != null) fingerprint(level, cx0, cz0, r, Path.of(blocks));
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
        if (Perf.PROFILE_FEATURES) {
            var freg = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE);
            Geoforge.LOG.info("SELFTEST slowest features (total):{}", Perf.topFeatures(500, o -> o instanceof String str ? str : String.valueOf(freg.getKey((net.minecraft.world.level.levelgen.placement.PlacedFeature) o))));
        }
        Geoforge.LOG.info("SELFTEST biomes (samples): {}", biomes);
        try {
            Path out = server.getServerDirectory().resolve("geoforge-selftest.png");
            javax.imageio.ImageIO.write(img, "png", out.toFile());
            Geoforge.LOG.info("SELFTEST image: {}", out.toAbsolutePath());
        } catch (Exception e) {
            Geoforge.LOG.error("SELFTEST image failed", e);
        }
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gt) treeReport(level, gt, cx0, cz0, r - 1);
        if (Boolean.getBoolean("geoforge.selftest.treesOnly")) { server.halt(false); return; }
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gg) groundReport(level, gg, cx0, cz0, r - 1);
        if (ScatterReplay.CHECK) Geoforge.LOG.info("SELFTEST scatter replay: {} runs, {} blocks placed, {} blocks differ", ScatterReplay.CHECKED, ScatterReplay.PLACED_N, ScatterReplay.WRONG);
        if (Boolean.getBoolean("geoforge.selftest.groundOnly")) { server.halt(false); return; }
        oreReport(level, cx0, cz0, Math.min(4, r - 1));
        caveReport(level, cx0, cz0, Math.min(4, r - 1));
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gr && Boolean.getBoolean("geoforge.selftest.roads"))
            Geoforge.LOG.info("SELFTEST roads: {}", Roads.debugSummary(gr, gr.model().settings.seed(), cx0 * 16, cz0 * 16, 7));
        if (Boolean.getBoolean("geoforge.selftest.roads")) {             // what the world map asks for at its widest
            long t = System.nanoTime();
            int found = com.geoforge.mod.structure.StructureRarity.sites(level, cx0 * 16 - 30_000, cz0 * 16 - 30_000, cx0 * 16 + 30_000, cz0 * 16 + 30_000, 100_000).size();
            Geoforge.LOG.info("SELFTEST map sites: {} in a 60 km view, {} ms", found, (System.nanoTime() - t) / 1_000_000);
        }
        biomeCensus(level, cx0, cz0);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "geoforge dumpbiomes");
        int sr = Integer.getInteger("geoforge.selftest.structures", 0);
        if (sr > 0) structureReport(level, cx0, cz0, sr);
        if (sr > 0) lodStructureReport(level, cx0, cz0, Math.min(sr, 60));
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator g2) {
            long tt = System.nanoTime();
            StringBuilder tb = new StringBuilder();
            for (var h : g2.geoBiomes().picker().holders()) tb.append(System.lineSeparator()).append("  ").append(com.geoforge.mod.compat.dh.TreeFeatures.describe(h));
            Geoforge.LOG.info("SELFTEST LOD tree covers from features ({} ms):{}", (System.nanoTime() - tt) / 1_000_000, tb);
        }
        if (!Boolean.getBoolean("geoforge.selftest.keep")) server.halt(false);
    }
}
