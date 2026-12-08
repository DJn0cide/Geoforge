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
                if (sec.hasOnlyAir() || !sec.maybeHas(st -> { String d = st.getBlock().getDescriptionId(); return d.endsWith("_ore") || d.endsWith("_log"); })) continue;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    BlockState st = sec.getBlockState(x, y, z);
                    String id = st.getBlock().getDescriptionId();
                    if (id.endsWith("_ore") || id.endsWith("_log")) counts.merge(id.substring(id.lastIndexOf('.') + 1), 1, Integer::sum);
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
                while (System.nanoTime() < until) {
                    long b0 = System.nanoTime();
                    if (cache.pollTask()) busy += System.nanoTime() - b0; else Thread.onSpinWait();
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

    /** DH LOD benchmark (-Dgeoforge.selftest.dhbench=true): time the LOD computation per detail level. */
    private static void dhBench(MinecraftServer server) {
        if (!(server.overworld().getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return;
        try {
            Object g = Class.forName("com.geoforge.mod.compat.dh.GeoDhGenerator").getConstructor(
                    Class.forName("com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper"), GeoChunkGenerator.class).newInstance(null, gen);
            var m = g.getClass().getMethod("benchFill", int.class, int.class, int.class, int.class);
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

    public static void run(MinecraftServer server) {
        if (Boolean.getBoolean("geoforge.selftest.dhbench")) { dhBench(server); server.halt(false); return; }
        String travelProp = System.getProperty("geoforge.selftest.travel");
        if (travelProp != null && !travelProp.isEmpty()) {
            travel(server, travelProp, Integer.getInteger("geoforge.selftest.radius", 8));
            if (!Boolean.getBoolean("geoforge.selftest.keep")) server.halt(false);
            return;
        }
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
        if (Perf.PROFILE_FEATURES) {
            var freg = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE);
            Geoforge.LOG.info("SELFTEST slowest features (total):{}", Perf.topFeatures(25, o -> o instanceof String str ? str : String.valueOf(freg.getKey((net.minecraft.world.level.levelgen.placement.PlacedFeature) o))));
        }
        Geoforge.LOG.info("SELFTEST biomes (samples): {}", biomes);
        try {
            Path out = server.getServerDirectory().resolve("geoforge-selftest.png");
            javax.imageio.ImageIO.write(img, "png", out.toFile());
            Geoforge.LOG.info("SELFTEST image: {}", out.toAbsolutePath());
        } catch (Exception e) {
            Geoforge.LOG.error("SELFTEST image failed", e);
        }
        oreReport(level, cx0, cz0, Math.min(4, r - 1));
        caveReport(level, cx0, cz0, Math.min(4, r - 1));
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gr && Boolean.getBoolean("geoforge.selftest.roads"))
            Geoforge.LOG.info("SELFTEST roads: {}", Roads.debugSummary(gr, gr.model().settings.seed(), cx0 * 16, cz0 * 16, 7));
        biomeCensus(level, cx0, cz0);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "geoforge dumpbiomes");
        int sr = Integer.getInteger("geoforge.selftest.structures", 0);
        if (sr > 0) structureReport(level, cx0, cz0, sr);
        if (level.getChunkSource().getGenerator() instanceof GeoChunkGenerator g2) {
            long tt = System.nanoTime();
            StringBuilder tb = new StringBuilder();
            for (var h : g2.geoBiomes().picker().holders()) tb.append(System.lineSeparator()).append("  ").append(com.geoforge.mod.compat.dh.TreeFeatures.describe(h));
            Geoforge.LOG.info("SELFTEST LOD tree covers from features ({} ms):{}", (System.nanoTime() - tt) / 1_000_000, tb);
        }
        if (!Boolean.getBoolean("geoforge.selftest.keep")) server.halt(false);
    }
}
