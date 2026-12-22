package com.geoforge.mod.structure;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.Datum;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.IntStream;

/**
 * Dev check (-PstructureSurvey=n): builds every structure n times on vanilla terrain and on Geoforge terrain, no chunks, and writes
 * how each start sits on its ground to run/structure-survey.csv. tools/structure_survey.py compares the two: a structure is right
 * when it sits on Geoforge ground the way it sits on vanilla ground.
 */
public final class StructureSurvey {
    private StructureSurvey() {}

    private record Site(ChunkPos pos, Holder<Biome> biome, boolean wet) {}
    private record World(String name, ChunkGenerator gen, RandomState rs, LevelHeightAccessor level) {}

    public static void run(MinecraftServer server, int n) {
        ServerLevel lvl = server.overworld();
        if (!(lvl.getChunkSource().getGenerator() instanceof GeoChunkGenerator geo)) return;
        long t0 = System.nanoTime();
        var ra = server.registryAccess();
        var settings = ra.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(NoiseGeneratorSettings.OVERWORLD);
        var preset = ra.registryOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getHolderOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        long seed = lvl.getSeed();
        World vanilla = new World("vanilla", new NoiseBasedChunkGenerator(MultiNoiseBiomeSource.createFromPreset(preset), settings),
                RandomState.create(settings.value(), ra.lookupOrThrow(Registries.NOISE), seed), LevelHeightAccessor.create(-64, 384));
        World ours = new World("geoforge", geo, lvl.getChunkSource().randomState(), lvl);
        Set<Structure> placed = Collections.newSetFromMap(new IdentityHashMap<>());
        ra.registryOrThrow(Registries.STRUCTURE_SET).forEach(s -> s.structures().forEach(e -> placed.add(e.structure().value())));
        var reg = ra.registryOrThrow(Registries.STRUCTURE);
        List<String> rows = Collections.synchronizedList(new ArrayList<>());
        for (World w : List.of(vanilla, ours)) {
            List<Site> sites = IntStream.range(0, 900).parallel().mapToObj(i -> {
                Random r = new Random(i * 7919L + 13);
                ChunkPos cp = new ChunkPos(r.nextInt(16000) - 8000, r.nextInt(16000) - 8000);
                int x = cp.getMiddleBlockX(), z = cp.getMiddleBlockZ();
                int top = height(w, x, z, false), floor = height(w, x, z, true);
                Holder<Biome> b = w == ours ? GeoChunkGenerator.surfaceBiomeAt(x, z)
                        : w.gen.getBiomeSource().getNoiseBiome(x >> 2, top >> 2, z >> 2, w.rs.sampler());
                return new Site(cp, b, top > floor + 2);
            }).toList();
            reg.entrySet().parallelStream().forEach(e -> {
                Structure s = e.getValue();
                if (!placed.contains(s)) return;
                String id = e.getKey().location().toString();
                var biomes = s.biomes();
                List<Site> fit = sites.stream().filter(q -> q.biome != null && biomes.contains(q.biome)).toList();
                boolean any = fit.isEmpty();
                if (any) fit = sites.stream().filter(q -> !q.wet).toList();
                int ok = 0, tries = 0;
                for (Site q : fit) {
                    if (ok >= n || tries >= n * 8) break;
                    tries++;
                    String row = one(w, server, s, q, seed);
                    if (row == null) continue;
                    ok++;
                    rows.add(w.name + "," + id + "," + net.minecraft.core.registries.BuiltInRegistries.STRUCTURE_TYPE.getKey(s.type()) + "," + s.step().getSerializedName()
                            + "," + s.terrainAdaptation().getSerializedName() + "," + (any ? "any" : "biome") + "," + q.wet + "," + row);
                }
                if (ok == 0) rows.add(w.name + "," + id + "," + net.minecraft.core.registries.BuiltInRegistries.STRUCTURE_TYPE.getKey(s.type()) + "," + s.step().getSerializedName()
                        + "," + s.terrainAdaptation().getSerializedName() + "," + (any ? "any" : "biome") + ",none," + tries + ",,,,,,,,,,,");
            });
        }
        try (PrintWriter p = new PrintWriter(Path.of("structure-survey.csv").toFile())) {
            p.println("world,id,type,step,adapt,sites,wet,x,z,first_min,first_max,ground,floor,relief,pieces,floating,buried,min_y,hang_before,hang_after");
            rows.stream().sorted().forEach(p::println);
        } catch (Exception ex) { Geoforge.LOG.error("structure survey", ex); }
        Geoforge.LOG.info("SELFTEST structure survey: {} rows, {} s", rows.size(), (System.nanoTime() - t0) / 1_000_000_000L);
    }

    /** Dev check (-PstructureChunks=n): n surface structures on uneven ground in finished chunks: how much of their base has no ground under it. */
    public static void chunks(MinecraftServer server, int n, int cx, int cz) {
        ServerLevel lvl = server.overworld();
        if (!(lvl.getChunkSource().getGenerator() instanceof GeoChunkGenerator geo)) return;
        long t0 = System.nanoTime();
        int done = 0, cols = 0, bad = 0, badStarts = 0;
        List<String> worst = new ArrayList<>();
        var reg = server.registryAccess().registryOrThrow(Registries.STRUCTURE);
        List<Structure> all = reg.stream().filter(s -> s.step() == net.minecraft.world.level.levelgen.GenerationStep.Decoration.SURFACE_STRUCTURES).toList();
        Random rnd = new Random(5);
        // plant structures on uneven ground and let the chunks grow around them; 6 km apart
        for (int i = 0; i < 4000 && done < n && System.nanoTime() - t0 < 60_000_000_000L; i++) {
            ChunkPos cp = new ChunkPos(cx + rnd.nextInt(3000), cz + rnd.nextInt(3000));
            Holder<Biome> bio = GeoChunkGenerator.surfaceBiomeAt(cp.getMiddleBlockX(), cp.getMiddleBlockZ());
            Structure s = all.get(rnd.nextInt(all.size()));
            if (bio == null || !s.biomes().contains(bio)) continue;
            int prev = Datum.set(geo.datumAt(cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8));
            StructureStart st;
            try { st = s.generate(server.registryAccess(), geo, geo.getBiomeSource(), lvl.getChunkSource().randomState(), server.getStructureManager(), lvl.getSeed(), cp, 0, lvl, q -> true); }
            catch (RuntimeException e) { continue; }
            finally { Datum.restore(prev); }
            if (!st.isValid()) continue;
            BoundingBox b = st.getBoundingBox();
            if (b.getXSpan() > 80 || b.getZSpan() > 80 || StructureGround.hanging(geo, st)[0] < 10) continue;
            lvl.getChunk(cp.x, cp.z, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, true).setStartForStructure(s, st);
            for (int z = b.minZ() >> 4; z <= b.maxZ() >> 4; z++) for (int x = b.minX() >> 4; x <= b.maxX() >> 4; x++) lvl.getChunk(x, z);
            int[] r = StructureGround.standing(geo, st, lvl);
            done++; cols += r[0]; bad += r[1];
            int pc = 100 * r[1] / Math.max(1, r[0]);
            if (pc > 10) badStarts++;
            worst.add(String.format("%3d%% %s @%d,%d,%d", pc, reg.getKey(s), b.getCenter().getX(), b.minY(), b.getCenter().getZ()));
        }
        worst.sort(Comparator.reverseOrder());
        Geoforge.LOG.info("SELFTEST structure ground: {} structures on uneven ground, {} with over 10% of the base in the air, {} of {} columns ({} s) {}", done, badStarts, bad, cols,
                (System.nanoTime() - t0) / 1_000_000_000L, worst.subList(0, Math.min(12, worst.size())));
    }

    private static String hang(GeoChunkGenerator g, StructureStart st) {
        int[] h = StructureGround.hanging(g, st);
        return "," + h[0] + "," + h[1];
    }

    private static int height(World w, int x, int z, boolean floor) {
        return w.gen.getBaseHeight(x, z, floor ? Heightmap.Types.OCEAN_FLOOR_WG : Heightmap.Types.WORLD_SURFACE_WG, w.level, w.rs);
    }

    /** First piece against the surface and the solid ground at its centre, ground relief under it, share of pieces off or under the ground. */
    private static String one(World w, MinecraftServer server, Structure s, Site q, long seed) {
        int prev = w.gen instanceof GeoChunkGenerator g ? Datum.set(g.datumAt(q.pos.getMinBlockX() + 8, q.pos.getMinBlockZ() + 8)) : Datum.set(Datum.NONE);
        try {
            StructureStart st = s.generate(server.registryAccess(), w.gen, w.gen.getBiomeSource(), w.rs, server.getStructureManager(), seed, q.pos, 0, w.level, b -> true);
            if (!st.isValid()) return null;
            BoundingBox f = st.getPieces().get(0).getBoundingBox();
            int cx = f.getCenter().getX(), cz = f.getCenter().getZ();
            int ground = height(w, cx, cz, false), floor = height(w, cx, cz, true), lo = floor, hi = floor;
            for (int i = 0; i < 4; i++) {
                int h = height(w, (i & 1) == 0 ? f.minX() : f.maxX(), i < 2 ? f.minZ() : f.maxZ(), true);
                lo = Math.min(lo, h); hi = Math.max(hi, h);
            }
            int np = st.getPieces().size(), step = Math.max(1, np / 24), seen = 0, fl = 0, bu = 0;
            for (int i = 0; i < np; i += step) {
                BoundingBox b = st.getPieces().get(i).getBoundingBox();
                int h = height(w, b.getCenter().getX(), b.getCenter().getZ(), true);
                seen++;
                if (b.minY() > h + 2) fl++;
                if (b.maxY() < h - 2) bu++;
            }
            return cx + "," + cz + "," + (f.minY() - floor) + "," + (f.maxY() - floor) + "," + ground + "," + floor + "," + (hi - lo) + "," + np + ","
                    + 100 * fl / seen + "," + 100 * bu / seen + "," + st.getBoundingBox().minY()
                    + (w.gen instanceof GeoChunkGenerator gg && s.step() == net.minecraft.world.level.levelgen.GenerationStep.Decoration.SURFACE_STRUCTURES ? hang(gg, st) : ",,");
        } catch (Throwable t) {
            return null;
        } finally {
            Datum.restore(prev);
        }
    }
}
