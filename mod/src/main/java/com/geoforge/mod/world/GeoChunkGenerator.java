package com.geoforge.mod.world;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.biome.GeoBiomeSource;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.dimension.DimensionType;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Geoforge planet generator. Extends NoiseBasedChunkGenerator (made extendable via access widener) so
 * carvers (CarvingContext) and mods that expect a noise generator keep working, but replaces terrain
 * fill, biomes, surface and heights with the macro-model driven implementation.
 */
public final class GeoChunkGenerator extends NoiseBasedChunkGenerator {
    public static final int MIN_Y = -944, HEIGHT = 2512, SEA = 63;

    public static final MapCodec<GeoChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            GeoCodecs.SETTINGS.fieldOf("settings").forGetter(g -> g.settings),
            RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(g -> g.biomes),
            NoiseGeneratorSettings.CODEC.fieldOf("noise_settings").forGetter(NoiseBasedChunkGenerator::generatorSettings)
    ).apply(i, i.stable(GeoChunkGenerator::new)));

    final GeoSettings settings;
    final HolderSet<Biome> biomes;
    private final GeoBiomeSource geoBiomes;
    private volatile long worldSeed;
    private volatile boolean seedKnown;
    private volatile WorldModel model;

    public GeoChunkGenerator(GeoSettings settings, HolderSet<Biome> biomes, Holder<NoiseGeneratorSettings> noise) {
        super(new GeoBiomeSource(biomes, settings), noise);
        this.settings = settings;
        this.biomes = biomes;
        this.geoBiomes = (GeoBiomeSource) this.biomeSource;
        this.geoBiomes.attach(this::model);
    }

    public GeoSettings settings() { return settings; }

    public HolderSet<Biome> biomesForCodec() { return biomes; }

    public GeoBiomeSource geoBiomes() { return geoBiomes; }

    /** Settings with the effective seed (explicit seed, or the world seed when 0). */
    public GeoSettings effectiveSettings() {
        long s = settings.seed() != 0 ? settings.seed() : worldSeed;
        return settings.withSeed(s);
    }

    public WorldModel model() {
        WorldModel m = model;
        if (m == null) {
            synchronized (this) {
                if (model == null) {
                    model = ModelCache.get(effectiveSettings());
                    GeoState.activeModel = model;
                    installSandMask(model);
                }
                m = model;
            }
        }
        return m;
    }

    // ------------------------------------------------------------------ dune fields only in sandy biomes
    private final java.util.Map<Long, Boolean> sandyPatch = new java.util.concurrent.ConcurrentHashMap<>();
    private final ThreadLocal<Object[]> sandScratch = new ThreadLocal<>();

    /** True for biomes whose surface is loose sand (vanilla desert, sandy modded deserts and dune biomes). */
    public boolean isSandy(Holder<Biome> h) {
        String id = h.unwrapKey().map(k -> k.location().getPath()).orElse("");
        if (id.contains("badlands") || id.contains("mesa") || id.contains("stratified") || id.contains("beach") || id.contains("shore")) return false;
        SurfaceBuilder.Spec spec = SurfaceBuilder.spec(h, geoBiomes.picker());
        return !spec.banded() && (spec.top().is(Blocks.SAND) || spec.top().is(Blocks.RED_SAND));
    }

    private void installSandMask(WorldModel m) {
        m.sandMask = (mx, mz) -> {
            Object[] sc = sandScratch.get();
            if (sc == null || sc[0] != m) {
                sc = new Object[]{m, new BiomeClassifier(m), new BiomeClassifier.Result()};
                sandScratch.set(sc);
            }
            BiomeClassifier cl = (BiomeClassifier) sc[1];
            BiomeClassifier.Result r = (BiomeClassifier.Result) sc[2];
            double border = cl.lowlandPatch(mx, mz, r);
            boolean sandy = sandyPatch.computeIfAbsent(r.patchId, k -> isSandy(geoBiomes.picker().pick(r)));
            return sandy ? com.geoforge.core.math.Noise.smoothstep(0, 300 * m.hScale(), border) : 0;
        };
    }

    /** Called with the world seed before any generation; kicks off the model build. */
    public void initSeed(long seed) {
        ACTIVE = this;
        if (!seedKnown) {
            worldSeed = seed;
            seedKnown = true;
            ModelCache.request(effectiveSettings());
        }
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() { return CODEC; }

    @Override
    public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> lookup, RandomState randomState, long seed) {
        initSeed(seed);
        GeoState.structureSpacing = settings.structureSpacing();
        return super.createState(lookup, randomState, seed);
    }

    // ------------------------------------------------------------------ per-thread scratch
    private static final class Scratch {
        WorldModel model;
        ColumnSampler sampler;
        final BlockState[] mat = new BlockState[2];
        final double[] geo = new double[com.geoforge.core.model.Geology.NF];
    }

    private final ThreadLocal<Scratch> scratch = ThreadLocal.withInitial(Scratch::new);

    ColumnSampler sampler() {
        WorldModel m = model();
        Scratch s = scratch.get();
        if (s.model != m) { s.model = m; s.sampler = new ColumnSampler(m, MIN_Y, MIN_Y + HEIGHT); }
        return s.sampler;
    }

    public int datumAt(int gx, int gz) { return sampler().datumY(gx, gz); }

    /** Overworld generator of the running server (set on server start), for placement-time lookups. */
    public static volatile GeoChunkGenerator ACTIVE;

    /** Surface biome at a game position, or null if no Geoforge world is active. */
    /** {elevation above sea, slope, kind, river distance} of a column, or null outside a Geoforge world. */
    public static float[] siteTerrain(int gx, int gz) {
        GeoChunkGenerator g = ACTIVE;
        if (g == null) return null;
        ColumnSampler cs = g.sampler();
        cs.noErosion = true;   // site checks far from generated land: no erosion tiles
        try { cs.prepare(gx, gz, 1, 1); } finally { cs.noErosion = false; }
        return new float[]{cs.surfaceY[0] - SEA, cs.slope[0], cs.kind[0], cs.riverDist[0]};
    }

    public static Holder<Biome> surfaceBiomeAt(int gx, int gz) {
        GeoChunkGenerator g = ACTIVE;
        if (g == null) return null;
        ColumnSampler cs = g.sampler();
        cs.noErosion = true;
        try { cs.prepare(gx, gz, 1, 1); } finally { cs.noErosion = false; }
        return g.geoBiomes.surface(g.model(), cs, 0, gx, gz);
    }

    // ------------------------------------------------------------------ dimensions
    @Override public int getMinY() { return MIN_Y; }
    @Override public int getGenDepth() { return HEIGHT; }
    @Override public int getSeaLevel() { return SEA; }

    @Override
    public int getSpawnHeight(LevelHeightAccessor level) {
        return sampler().sampleColumn(0, 0) + 1;
    }

    // ------------------------------------------------------------------ biomes
    @Override
    public CompletableFuture<ChunkAccess> createBiomes(RandomState randomState, Blender blender, StructureManager sm, ChunkAccess chunk) {
        WorldModel m = model();
        ColumnSampler cs = sampler();
        ChunkPos pos = chunk.getPos();
        int bx = pos.getMinBlockX(), bz = pos.getMinBlockZ();
        cs.prepare(bx, bz, 4, 4);
        BiomePicker picker = geoBiomes.picker();
        BiomeClassifier cl = geoBiomes.classifier(m);
        BiomeClassifier.Result r = new BiomeClassifier.Result();
        @SuppressWarnings("unchecked") Holder<Biome>[] surface = new Holder[16];
        int[] surfY = new int[16];
        for (int k = 0; k < 16; k++) {
            int gx = bx + (k & 3) * 4, gz = bz + (k >> 2) * 4;
            cl.classify(gx, gz, cs.surfaceY[k], cs.kind[k], r);
            cl.riparian(gx, gz, cs.surfaceY[k], cs.riverDist[k], cs.riverRise[k], cs.riverWidth[k], r);
            cl.landscape(gx, gz, cs.topo[k], cs.slope[k], r);
            BiomeClassifier.special(cs.special[k], r);
            r.aspect = cs.aspect[k];
            surface[k] = picker.pick(r);
            surfY[k] = cs.surfaceY[k];
        }
        long seed = m.settings.seed();
        int datum = cs.datumY(bx + 8, bz + 8);
        int qx0 = QuartPos.fromBlock(bx), qz0 = QuartPos.fromBlock(bz);
        double temp = m.l0.seaTemperature(m.toMapX(bx + 8), m.toMapZ(bz + 8));
        double hum = m.l0.humidity(m.toMapX(bx + 8), m.toMapZ(bz + 8));
        // below the top of the lava zone (geothermal: molten rock, lava lakes, almost no open caves) there is nothing
        // for cave biomes to decorate: each column keeps the cave biome found at that depth, no per-cell lookups
        double geoF = m.settings.geothermalStrength() * (0.5 + m.l0.geothermal(m.toMapX(bx + 8), m.toMapZ(bz + 8)));
        int yDeep = geoF > 0 ? datum - (int) (Geothermal.lavaCaves / geoF) : Integer.MIN_VALUE;
        @SuppressWarnings("unchecked") Holder<Biome>[] deep = new Holder[16];
        if (yDeep > GeoChunkGenerator.MIN_Y) for (int k = 0; k < 16; k++) {
            int y = Math.min(yDeep, surfY[k] - 20) & ~3;
            Holder<Biome> cave = picker.cave(seed, bx + (k & 3) * 4, y, bz + (k >> 2) * 4, datum - y, temp, hum);
            deep[k] = cave != null ? cave : surface[k];
        }
        chunk.fillBiomesFromNoise((qx, qy, qz, sampler) -> {
            int k = ((qz - qz0) & 3) * 4 + ((qx - qx0) & 3);
            int y = qy << 2;
            if (y < yDeep && deep[k] != null) return deep[k];
            if (y < surfY[k] - 16) {
                Holder<Biome> cave = picker.cave(seed, qx << 2, y, qz << 2, datum - y, temp, hum);
                if (cave != null) return cave;
            }
            return surface[k];
        }, randomState.sampler());
        return CompletableFuture.completedFuture(chunk);
    }

    // ------------------------------------------------------------------ terrain fill
    static final BlockState STONE = Blocks.STONE.defaultBlockState(), DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState(),
            WATER = Blocks.WATER.defaultBlockState(), BEDROCK = Blocks.BEDROCK.defaultBlockState(),
            AIR = Blocks.AIR.defaultBlockState(), ICE = Blocks.ICE.defaultBlockState();

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState, StructureManager sm, ChunkAccess chunk) {
        long t0 = System.nanoTime();
        ColumnSampler cs = sampler();
        ChunkPos pos = chunk.getPos();
        int bx = pos.getMinBlockX(), bz = pos.getMinBlockZ();
        cs.prepare(bx, bz, 16, 1);
        int dsTop = cs.datumY(bx + 8, bz + 8) - 63; // vanilla y=0 equivalent: deepslate below
        long seed = model().settings.seed();
        int minSurf = Integer.MAX_VALUE, maxTop = Integer.MIN_VALUE, minWaterTop = Integer.MAX_VALUE;
        for (int k = 0; k < 256; k++) {
            int s = cs.surfaceY[k];
            minSurf = Math.min(minSurf, s);
            int top = Math.max(s, cs.waterY[k] == ColumnSampler.NO_WATER ? s : cs.waterY[k]);
            maxTop = Math.max(maxTop, top);
        }
        Heightmap hmOcean = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap hmSurf = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        LevelChunkSection[] sections = chunk.getSections();
        int bedrockTop = MIN_Y + 4;
        for (int si = 0; si < sections.length; si++) {
            int y0 = MIN_Y + si * 16, y1 = y0 + 15;
            if (y0 > maxTop) break;
            LevelChunkSection sec = sections[si];
            // uniform fast paths: no per-block work
            if (y1 < minSurf && y0 > bedrockTop) {
                BlockState u = null;
                if (y0 >= dsTop + 1) u = STONE;
                else if (y1 < dsTop - 8) u = DEEPSLATE;
                if (u != null) {
                    sections[si] = new LevelChunkSection(
                            new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, u, PalettedContainer.Strategy.SECTION_STATES),
                            sec.getBiomes());
                    continue;
                }
            }
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int k = z * 16 + x;
                    int surf = cs.surfaceY[k];
                    int wy = cs.waterY[k];
                    int top = Math.max(surf, wy == ColumnSampler.NO_WATER ? surf : wy);
                    int yEnd = Math.min(y1, top);
                    for (int y = y0; y <= yEnd; y++) {
                        BlockState st;
                        if (y <= surf) {
                            if (y == MIN_Y || (y <= bedrockTop && (Hash.hash(seed, bx + x, y, bz + z) >>> 61) < (bedrockTop - y + 1) * 8 / 5)) st = BEDROCK;
                            else if (y < dsTop - 8) st = DEEPSLATE;
                            else if (y < dsTop) st = ((Hash.hash(seed ^ 0xD5L, bx + x, y, bz + z) >>> 61) < (dsTop - y)) ? DEEPSLATE : STONE;
                            else st = STONE;
                        } else {
                            st = cs.kind[k] == ColumnSampler.LAVA ? Blocks.LAVA.defaultBlockState() : WATER;
                        }
                        sec.setBlockState(x, y & 15, z, st, false);
                    }
                }
            }
        }
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int k = z * 16 + x;
                hmOcean.update(x, cs.surfaceY[k], z, STONE);
                int wy = cs.waterY[k];
                if (wy != ColumnSampler.NO_WATER && wy > cs.surfaceY[k]) hmSurf.update(x, wy, z, WATER);
                else hmSurf.update(x, cs.surfaceY[k], z, STONE);
            }
        }
        Perf.record(Perf.FILL, System.nanoTime() - t0);
        return CompletableFuture.completedFuture(chunk);
    }

    // ------------------------------------------------------------------ surface
    @Override
    public void buildSurface(WorldGenRegion region, StructureManager sm, RandomState randomState, ChunkAccess chunk) {
        long t0 = System.nanoTime();
        WorldModel m = model();
        ColumnSampler cs = sampler();
        ChunkPos pos = chunk.getPos();
        int bx = pos.getMinBlockX(), bz = pos.getMinBlockZ();
        cs.prepare(bx, bz, 16, 1);
        BiomePicker picker = geoBiomes.picker();
        BlockState[] mat = scratch.get().mat;
        long seed = m.settings.seed();
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        float[] snowScores = new float[256], snowTmp = new float[1];
        boolean[] scree = new boolean[256];
        // rock province of this chunk (lithology varies over tens of km)
        double[] gf = scratch.get().geo;
        new com.geoforge.core.model.Geology(m.l0).sample(m.toMapX(bx + 8), m.toMapZ(bz + 8), gf, 0);
        int province = SurfaceBuilder.rockProvince(gf[com.geoforge.core.model.Geology.F_LITH], gf[com.geoforge.core.model.Geology.F_HARD],
                gf[com.geoforge.core.model.Geology.F_ARC]);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int k = z * 16 + x;
                int y = cs.surfaceY[k];
                int slope = 0;
                if (x > 0) slope = Math.max(slope, Math.abs(y - cs.surfaceY[k - 1]));
                if (x < 15) slope = Math.max(slope, Math.abs(y - cs.surfaceY[k + 1]));
                if (z > 0) slope = Math.max(slope, Math.abs(y - cs.surfaceY[k - 16]));
                if (z < 15) slope = Math.max(slope, Math.abs(y - cs.surfaceY[k + 16]));
                Holder<Biome> biome = chunk.getNoiseBiome(QuartPos.fromBlock(bx + x), QuartPos.fromBlock(y), QuartPos.fromBlock(bz + z));
                SurfaceBuilder.Spec spec = SurfaceBuilder.spec(biome, picker);
                // terrain derivatives for the snow model (one-sided at the chunk edge)
                int xl = x > 0 ? k - 1 : k, xr = x < 15 ? k + 1 : k, zl = z > 0 ? k - 16 : k, zr = z < 15 ? k + 16 : k;
                double dhdx = (cs.surfaceY[xr] - cs.surfaceY[xl]) / (double) Math.max(1, (xr - xl)), dhdz = (cs.surfaceY[zr] - cs.surfaceY[zl]) / (double) Math.max(1, (zr - zl) / 16);
                double slopeF = Math.max(Math.abs(dhdx), Math.abs(dhdz));
                double curv = (x > 0 && x < 15 ? cs.surfaceY[k - 1] + cs.surfaceY[k + 1] - 2.0 * y : 0) + (z > 0 && z < 15 ? cs.surfaceY[k - 16] + cs.surfaceY[k + 16] - 2.0 * y : 0);
                int depth = SurfaceBuilder.column(m, spec, cs, k, bx + x, bz + z, slope, mat, seed, slopeF, curv, dhdz, snowTmp);
                snowScores[k] = snowTmp[0];
                boolean banded = depth < 0;
                if (banded) depth = -depth;
                // exposed rock: a wall is visible from the top of this column down to its lowest neighbour (mirrored at
                // the chunk edge); paint it with the bedrock strata instead of uniform stone
                int lowN = y;
                lowN = Math.min(lowN, x > 0 ? cs.surfaceY[k - 1] : 2 * y - cs.surfaceY[k + 1]);
                lowN = Math.min(lowN, x < 15 ? cs.surfaceY[k + 1] : 2 * y - cs.surfaceY[k - 1]);
                lowN = Math.min(lowN, z > 0 ? cs.surfaceY[k - 16] : 2 * y - cs.surfaceY[k + 16]);
                lowN = Math.min(lowN, z < 15 ? cs.surfaceY[k + 16] : 2 * y - cs.surfaceY[k - 16]);
                int exposed = Math.min(96, y - lowN);
                boolean rocky = !banded && mat[0] != SurfaceBuilder.SAND && mat[0] != SurfaceBuilder.RED_SAND
                        && cs.waterY[k] == ColumnSampler.NO_WATER && cs.kind[k] != ColumnSampler.LAVA;
                byte sp = cs.special[k];
                if (rocky && mat[0] == SurfaceBuilder.STONE) mat[0] = SurfaceBuilder.wallRock(province, sp, bx + x, y, bz + z, seed, m);
                if (rocky && mat[1] == SurfaceBuilder.STONE) mat[1] = mat[0];
                // talus: scree aprons at the foot of rock walls (higher ground close by, moderate slope)
                if (rocky && slopeF < 1.3 && (mat[0] == SurfaceBuilder.GRASS || mat[0] == SurfaceBuilder.DIRT
                        || mat[0] == SurfaceBuilder.GRAVEL || mat[0] == SurfaceBuilder.COARSE || mat[0] == SurfaceBuilder.PODZOL)) {
                    int hiN = y;
                    for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
                        int xx = x + dx, zz = z + dz;
                        if (xx < 0 || zz < 0 || xx > 15 || zz > 15) continue;
                        hiN = Math.max(hiN, cs.surfaceY[zz * 16 + xx] - (Math.abs(dx) + Math.abs(dz)));
                    }
                    long hh = Hash.hash(seed ^ 0x7A1L, bx + x, bz + z);
                    double p = com.geoforge.core.math.Noise.smoothstep(6, 16, hiN - y);
                    if (p > 0 && ((hh >>> 40) & 1023) / 1023.0 < p) { mat[0] = SurfaceBuilder.scree(province, hh); mat[1] = SurfaceBuilder.GRAVEL; scree[k] = true; }
                }
                for (int d = 0; d < depth; d++) {
                    int yy = y - d;
                    if (yy <= MIN_Y + 5) break;
                    mp.set(bx + x, yy, bz + z);
                    BlockState cur = chunk.getBlockState(mp);
                    if (!cur.is(Blocks.STONE) && !cur.is(Blocks.DEEPSLATE)) break;
                    BlockState st = d == 0 ? mat[0] : (banded && d > 1 ? SurfaceBuilder.band(yy, seed) : mat[1]);
                    chunk.setBlockState(mp, st, false);
                }
                if (rocky && exposed >= 3) {
                    for (int yy = y - Math.max(1, depth); yy > y - exposed - 1 && yy > MIN_Y + 5; yy--) {
                        mp.set(bx + x, yy, bz + z);
                        BlockState cur = chunk.getBlockState(mp);
                        if (!cur.is(Blocks.STONE) && !cur.is(Blocks.DEEPSLATE)) continue;
                        chunk.setBlockState(mp, SurfaceBuilder.wallRock(province, sp, bx + x, yy, bz + z, seed, m), false);
                    }
                }
                // frozen water surface
                int wy = cs.waterY[k];
                if (wy != ColumnSampler.NO_WATER && wy > y) {
                    double t = m.l0.temperature(m.toMapX(bx + x), m.toMapZ(bz + z), wy - SEA);
                    if (t < -6) {
                        mp.set(bx + x, wy, bz + z);
                        chunk.setBlockState(mp, ICE, false);
                    }
                }
            }
        }
        SnowModel.put(pos.x, pos.z, snowScores);
        TreeMask.put(pos.x, pos.z, java.util.Arrays.copyOf(cs.treeF, 256));
        alpineFlowersAndFalls(chunk, cs, m, seed, snowScores, province);
        SurfaceDetails.apply(chunk, cs, m, seed, province, scree, snowScores);
        Roads.paint(this, chunk, cs, seed);
        Perf.record(Perf.SURFACE, System.nanoTime() - t0);
    }


    private static final BlockState[] ALPINE_FLOWERS = {Blocks.CORNFLOWER.defaultBlockState(), Blocks.ALLIUM.defaultBlockState(),
            Blocks.AZURE_BLUET.defaultBlockState(), Blocks.OXEYE_DAISY.defaultBlockState(), Blocks.DANDELION.defaultBlockState(),
            Blocks.SHORT_GRASS.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState()};

    /**
     * Alpine meadows get flowers just below and above the treeline; and where a rock wall drops into a humid valley,
     * a spring at its lip feeds a waterfall down the face into a plunge pool.
     */
    private void alpineFlowersAndFalls(ChunkAccess chunk, ColumnSampler cs, WorldModel m, long seed, float[] snow, int province) {
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        int bestK = -1, bestDrop = 0, bestLow = 0;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int k = z * 16 + x, y = cs.surfaceY[k];
            if (cs.waterY[k] != ColumnSampler.NO_WATER) continue;
            double t = m.l0.temperature(m.toMapX(bx + x), m.toMapZ(bz + z), y - SEA);
            mp.set(bx + x, y, bz + z);
            // flowers on meadow grass around the treeline
            if (t > -2.5 && t < 4 && snow[k] < SnowModel.LAYER && chunk.getBlockState(mp).is(Blocks.GRASS_BLOCK)) {
                double patch = com.geoforge.core.math.Noise.fbm(seed ^ 0xF10L, (bx + x) / 14.0, (bz + z) / 14.0, 2);
                long h = Hash.hash(seed ^ 0xF11L, bx + x, bz + z);
                if (patch > 0.1 && (h >>> 54) < 1024 * 0.22) {
                    mp.setY(y + 1);
                    if (chunk.getBlockState(mp).isAir()) chunk.setBlockState(mp, ALPINE_FLOWERS[(int) ((h >>> 30) % ALPINE_FLOWERS.length)], false);
                }
            }
            // waterfall candidates: a high column next to a much lower one inside the chunk
            if (x > 0 && x < 15 && z > 0 && z < 15 && t > 1 && snow[k] < SnowModel.LAYER) {
                int low = Math.min(Math.min(cs.surfaceY[k - 1], cs.surfaceY[k + 1]), Math.min(cs.surfaceY[k - 16], cs.surfaceY[k + 16]));
                if (y - low > bestDrop) { bestDrop = y - low; bestK = k; bestLow = low; }
            }
        }
        // limestone and chalk: rain sinks into the rock and comes out again as springs at the foot of the walls
        boolean karst = province == 0 || province == 4;
        if (bestK < 0 || bestDrop < (karst ? 7 : 14)) return;
        double hum = m.l0.humidity(m.toMapX(bx + 8), m.toMapZ(bz + 8));
        double roll = Hash.unit(Hash.hash(seed ^ 0xFA11L, chunk.getPos().x, chunk.getPos().z));
        int x = bestK & 15, z = bestK >> 4, top = cs.surfaceY[bestK];
        int[] nk = {bestK - 1, bestK + 1, bestK - 16, bestK + 16};
        int lk = nk[0];
        for (int q : nk) if (cs.surfaceY[q] < cs.surfaceY[lk]) lk = q;
        int lx = lk & 15, lz = lk >> 4;
        if (karst && hum > 0.3 && roll < 0.22 + 0.3 * (hum - 0.3)) {
            mp.set(bx + x, bestLow + 1, bz + z);                                       // the spring mouth in the wall
            chunk.setBlockState(mp, Blocks.WATER.defaultBlockState(), false);
            chunk.markPosForPostprocessing(mp);
            mp.set(bx + x, bestLow + 2, bz + z);
            if (!chunk.getBlockState(mp).isAir()) chunk.setBlockState(mp, Blocks.MOSSY_COBBLESTONE.defaultBlockState(), false);
            return;
        }
        if (hum < 0.4 || roll > 0.12 + 0.2 * (hum - 0.4)) return;
        BlockState falling = Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 8);
        mp.set(bx + x, top, bz + z);
        chunk.setBlockState(mp, Blocks.WATER.defaultBlockState(), false);              // spring at the lip
        for (int y = top; y > bestLow; y--) {                                           // the fall down the face
            mp.set(bx + lx, y, bz + lz);
            if (chunk.getBlockState(mp).isAir()) chunk.setBlockState(mp, falling, false);
        }
        mp.set(bx + lx, bestLow, bz + lz);                                              // plunge pool
        chunk.setBlockState(mp, Blocks.WATER.defaultBlockState(), false);
        chunk.markPosForPostprocessing(mp.set(bx + x, top, bz + z));
    }

    // ------------------------------------------------------------------ carvers (datum per start chunk)
    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState randomState, BiomeManager biomeManager,
                             StructureManager sm, ChunkAccess chunk, GenerationStep.Carving step) {
        long t0 = System.nanoTime();
        BiomeManager bm2 = biomeManager.withDifferentSource((x, y, z) -> this.biomeSource.getNoiseBiome(x, y, z, randomState.sampler()));
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        ChunkPos cp = chunk.getPos();
        ColumnSampler cs = sampler();
        Aquifer aquifer = Aquifer.createDisabled((x, y, z) -> LAVA_STATUS_FOR.apply(y));
        GeoCarvingContext ctx = new GeoCarvingContext(this, region.registryAccess(), chunk.getHeightAccessorForGeneration(), randomState);
        CarvingMask mask = ((ProtoChunk) chunk).getOrCreateCarvingMask(step);
        CarveGuard guard = new CarveGuard();
        guard.minX = cp.getMinBlockX(); guard.minZ = cp.getMinBlockZ(); guard.seed = seed;
        int minSurf = Integer.MAX_VALUE;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            guard.surf[z * 16 + x] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
            minSurf = Math.min(minSurf, guard.surf[z * 16 + x]);
        }
        CarveGuard.set(guard);
        try {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                ChunkPos cp2 = new ChunkPos(cp.x + dx, cp.z + dz);
                ChunkAccess c2 = region.getChunk(cp2.x, cp2.z);
                BiomeGenerationSettings gs = c2.carverBiome(() -> this.getBiomeGenerationSettings(
                        this.biomeSource.getNoiseBiome(QuartPos.fromBlock(cp2.getMinBlockX()), 0, QuartPos.fromBlock(cp2.getMinBlockZ()), randomState.sampler())));
                int datum = cs.datumY(cp2.getMinBlockX() + 8, cp2.getMinBlockZ() + 8);
                int prev = Datum.set(datum);
                LavaLevel.set(Math.min(datum - 117, minSurf - 40)); // carver lava never near the surface
                try {
                    int idx = 0;
                    for (Holder<ConfiguredWorldCarver<?>> h : gs.getCarvers(step)) {
                        ConfiguredWorldCarver<?> carver = h.value();
                        if (skipCarver(h)) { idx++; continue; }
                        random.setLargeFeatureSeed(seed + idx, cp2.x, cp2.z);
                        if (carver.isStartChunk(random)) {
                            // ~2.5% of carver starts may open to the surface (cave mouths, open ravines)
                            guard.allowBreach = Hash.unit(Hash.hash(seed ^ 0xB4EAL, cp2.x * 31 + idx, cp2.z)) < 0.025;
                            try {
                                carver.carve(ctx, chunk, bm2::getBiome, random, aquifer, cp2, mask);
                            } catch (RuntimeException ex) {
                                disableCarver(h, ex);
                            }
                        }
                        idx++;
                    }
                } finally {
                    Datum.restore(prev);
                }
            }
        }
        } finally {
            CarveGuard.set(null);
        }
        Perf.record(Perf.CARVE, System.nanoTime() - t0);
        if (step == GenerationStep.Carving.AIR) {
            int datum = cs.datumY(cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);
            Caverns.apply(this, chunk, datum);
            KarstRivers.apply(this, chunk, datum);
            LavaTubes.apply(this, chunk, cs);
        }
    }

    // carvers that cannot run on Geoforge terrain (e.g. YUNG's Better Caves needs vanilla's noise aquifer and fixed y
    // ranges; Geoforge provides its own datum-relative caves + deep caverns instead)
    private static final java.util.Set<Object> BROKEN_CARVERS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static boolean skipCarver(Holder<ConfiguredWorldCarver<?>> h) {
        if (BROKEN_CARVERS.contains(h)) return true;
        String ns = h.unwrapKey().map(k -> k.location().getNamespace()).orElse("");
        if (ns.equals("bettercaves")) {
            if (BROKEN_CARVERS.add(h)) com.geoforge.mod.Geoforge.LOG.info("Geoforge: carver {} disabled in Geoforge worlds (uses vanilla noise aquifers / absolute y; Geoforge supplies its own cave system)", h.unwrapKey().map(k -> k.location()).orElse(null));
            return true;
        }
        return false;
    }

    private static void disableCarver(Holder<ConfiguredWorldCarver<?>> h, RuntimeException ex) {
        if (BROKEN_CARVERS.add(h)) com.geoforge.mod.Geoforge.LOG.warn("Geoforge: carver {} failed on Geoforge terrain and is disabled for this session: {}",
                h.unwrapKey().map(k -> k.location()).orElse(null), ex.toString());
    }

    private static final ThreadLocal<int[]> LAVA_LEVEL_TL = ThreadLocal.withInitial(() -> new int[]{-54});
    private static final class LavaLevel { static void set(int y) { LAVA_LEVEL_TL.get()[0] = y; } }
    private static final Aquifer.FluidStatus AIR_STATUS = new Aquifer.FluidStatus(DimensionType.MIN_Y * 2, Blocks.AIR.defaultBlockState());
    private static final Function<Integer, Aquifer.FluidStatus> LAVA_STATUS_FOR = y -> {
        int lvl = LAVA_LEVEL_TL.get()[0];
        return y < lvl ? new Aquifer.FluidStatus(lvl, Blocks.LAVA.defaultBlockState()) : AIR_STATUS;
    };

    /** Carving context that answers top materials from our surface table instead of vanilla surface rules. */
    final class GeoCarvingContext extends CarvingContext {
        GeoCarvingContext(GeoChunkGenerator gen, RegistryAccess ra, LevelHeightAccessor h, RandomState rs) {
            super(gen, ra, h, null, rs, gen.generatorSettings().value().surfaceRule());
        }

        @Override
        public Optional<BlockState> topMaterial(Function<BlockPos, Holder<Biome>> biome, ChunkAccess chunk, BlockPos pos, boolean underFluid) {
            if (underFluid) return Optional.empty();
            SurfaceBuilder.Spec spec = SurfaceBuilder.spec(biome.apply(pos), geoBiomes.picker());
            return Optional.of(spec.top());
        }
    }

    // ------------------------------------------------------------------ features & structures with datum
    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager sm) {
        long t0 = System.nanoTime();
        ChunkPos cp = chunk.getPos();
        int datum = datumAt(cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);
        int prev = Datum.set(datum);
        OreContext.set(model(), cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);
        try {
            super.applyBiomeDecoration(level, chunk, sm);
            DeepDecoration.apply(this, level, chunk, datum);
        } finally {
            SnowModel.drop(cp.x, cp.z);
            TreeMask.drop(cp.x, cp.z);
            OreContext.clear();
            Datum.restore(prev);
        }
        Geothermal.apply(this, chunk, datum);
        Perf.record(Perf.FEATURES, System.nanoTime() - t0);
    }

    @Override
    public void createStructures(RegistryAccess ra, ChunkGeneratorStructureState state, StructureManager sm, ChunkAccess chunk, StructureTemplateManager tm) {
        ChunkPos cp = chunk.getPos();
        int prev = Datum.set(datumAt(cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8));
        try {
            super.createStructures(ra, state, sm, chunk, tm);
        } finally {
            Datum.restore(prev);
        }
    }

    // ------------------------------------------------------------------ heights
    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState rs) {
        ColumnSampler cs = sampler();
        cs.prepare(x, z, 1, 1);
        int s = cs.surfaceY[0];
        int w = cs.waterY[0];
        if (type == Heightmap.Types.OCEAN_FLOOR_WG || type == Heightmap.Types.OCEAN_FLOOR) return s + 1;
        return (w != ColumnSampler.NO_WATER && w > s ? w : s) + 1;
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor level, RandomState rs) {
        ColumnSampler cs = sampler();
        cs.prepare(x, z, 1, 1);
        int s = cs.surfaceY[0], w = cs.waterY[0];
        int dsTop = cs.datumY(x, z) - 63;
        BlockState[] states = new BlockState[HEIGHT];
        for (int i = 0; i < HEIGHT; i++) {
            int y = MIN_Y + i;
            states[i] = y <= MIN_Y ? BEDROCK : y <= s ? (y < dsTop ? DEEPSLATE : STONE) : (w != ColumnSampler.NO_WATER && y <= w ? WATER : AIR);
        }
        return new NoiseColumn(MIN_Y, states);
    }

    @Override
    public void addDebugScreenInfo(List<String> list, RandomState rs, BlockPos pos) {
        WorldModel m = model;
        if (m == null) { list.add("Geoforge: model building " + Math.round(ModelCache.progress * 100) + "%"); return; }
        double mx = m.toMapX(pos.getX()), mz = m.toMapZ(pos.getZ());
        ColumnSampler cs = sampler();
        cs.prepare(pos.getX(), pos.getZ(), 1, 1);
        BiomeClassifier.Result r = new BiomeClassifier.Result();
        geoBiomes.classifier(m).classify(pos.getX(), pos.getZ(), cs.surfaceY[0], cs.kind[0], r);
        list.add(String.format("Geoforge map %.0f %.0f lat %.1f | T %.1fC H %.2f | %s | datum %d",
                mx, mz, m.l0.latitude(mz), m.l0.temperature(mx, mz, pos.getY() - SEA), m.l0.humidity(mx, mz),
                BiomeClassifier.NAMES[r.terrain], cs.datumY(pos.getX(), pos.getZ())));
    }
}
