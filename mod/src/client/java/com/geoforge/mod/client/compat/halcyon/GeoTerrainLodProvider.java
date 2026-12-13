package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.math.Noise;
import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WeatherField;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.client.weather.GeoWeather;
import com.geoforge.mod.world.SnowModel;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.GrassColor;
import net.vulkanmod.halcyon.api.ColumnGrid;
import net.vulkanmod.halcyon.api.HeightfieldGrid;
import net.vulkanmod.halcyon.api.TerrainLodProvider;

/**
 * Far terrain for Halcyon's tier-1 LOD (entrypoint "halcyon:terrain"; only loaded when Halcyon is installed): ground
 * height, water and a ground/canopy colour per column, straight from the client's copy of the world model
 * (ColumnSampler + BiomeClassifier + SnowModel), without blocks or biome registries, so it runs on any client.
 * Colours approximate what the chunks show from afar: grass and leaves tinted by vanilla's colour maps from the
 * column climate, sand on beaches and in hot deserts, bare rock on steep faces and crags, snow where the snow
 * model lays it. Thread-safe (per-thread samplers).
 */
public final class GeoTerrainLodProvider implements TerrainLodProvider {
    private static final class Scratch {
        WorldModel model;
        ColumnSampler cs;
        BiomeClassifier cl;
        final BiomeClassifier.Result r = new BiomeClassifier.Result();
        com.geoforge.mod.compat.dh.LodSurface surface;
        com.geoforge.mod.compat.dh.LodColumns columns;
        ColumnGrid grid;
        final com.geoforge.mod.compat.dh.LodColumns.Sink sink = new com.geoforge.mod.compat.dh.LodColumns.Sink() {
            @Override public void segment(int c, int bottom, int top, net.minecraft.world.level.block.state.BlockState b) { grid.add(c, bottom, top, b); }
            @Override public void tints(int c, int grass, int foliage, int water) {
                grid.grassColor[c] = grass & 0xFFFFFF; grid.foliageColor[c] = foliage & 0xFFFFFF; grid.waterColor[c] = water & 0xFFFFFF;
            }
        };
    }
    /** Block colours (untinted blocks: map colour; tinted ones: their tint at the biome) */
    private static final java.util.concurrent.ConcurrentHashMap<net.minecraft.world.level.block.state.BlockState, Integer> MAP_COLORS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int TINT_BIOME_GRASS = -2, TINT_BIOME_FOLIAGE = -3;
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final int SAND = 0xDBCFA3, GRAVEL = 0x8A8480, STONE = 0x7D7D7D, SNOW = 0xF0F4F8, SALT = 0xE6E4DC,
            MUD = 0x3C3837, DIRT = 0x866043, BURNT = 0x3A3430, BASALT = 0x4A4A4E, CLAY = 0x9EA4B0;

    private volatile WeatherField field;

    @Override public int priority() { return 100; }
    @Override public String name() { return "geoforge"; }

    @Override
    public boolean available() {
        WeatherField f = GeoWeather.field();
        field = f;
        return f != null;
    }

    @Override public Object worldKey() { WeatherField f = field; return f == null ? this : f.model(); }

    @Override
    public double planetRadius() {
        WeatherField f = field;
        if (f == null) return 0.0;
        WorldModel m = f.model();
        return m.settings.mapHeight() / (Math.PI * m.hScale());
    }

    @Override
    public void heightfield(int x0, int z0, int step, int n, HeightfieldGrid out) {
        WeatherField f = field;
        if (f == null) return;
        WorldModel m = f.model();
        Scratch s = SCRATCH.get();
        if (s.model != m) {
            s.model = m;
            s.cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
            s.cl = new BiomeClassifier(m);
        }
        ColumnSampler cs = s.cs;
        BiomeClassifier.Result r = s.r;
        cs.prepare(x0, z0, n, step);
        long seed = m.settings.seed();
        // singleplayer: the real generator's biomes, surface blocks and trees (as the chunks and DH LODs show them)
        com.geoforge.mod.world.GeoChunkGenerator gen = generator(m);
        if (gen != null) {
            if (s.surface == null) s.surface = new com.geoforge.mod.compat.dh.LodSurface();
            s.surface.fill(gen, cs, x0, z0, step, n);
        }
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int k = j * n + i;
            int gx = x0 + i * step, gz = z0 + j * step;
            int y = cs.surfaceY[k];
            int kl = i > 0 ? k - 1 : k, kr = i < n - 1 ? k + 1 : k, ku = j > 0 ? k - n : k, kd = j < n - 1 ? k + n : k;
            double dhdx = (cs.surfaceY[kr] - cs.surfaceY[kl]) / (double) (Math.max(1, kr - kl) * step);
            double dhdz = (cs.surfaceY[kd] - cs.surfaceY[ku]) / (double) (Math.max(1, (kd - ku) / n) * step);
            double slope = Math.max(Math.abs(dhdx), Math.abs(dhdz));
            double curv = (cs.surfaceY[kl] + cs.surfaceY[kr] + cs.surfaceY[ku] + cs.surfaceY[kd] - 4.0 * y) / ((double) step * step);

            s.cl.classify(gx, gz, y, cs.kind[k], r);
            BiomeClassifier.special(cs.special[k], r);
            s.cl.landscape(gx, gz, cs.topo[k], cs.slope[k], r);

            // liquid
            int wy = cs.waterY[k];
            byte kind = cs.kind[k];
            boolean wet = wy != ColumnSampler.NO_WATER && wy > y;
            byte liquid = HeightfieldGrid.DRY;
            if (wet) {
                if (kind == ColumnSampler.LAVA) liquid = HeightfieldGrid.LAVA;
                else liquid = m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), wy - ColumnSampler.SEA_Y) < -6 ? HeightfieldGrid.ICE : HeightfieldGrid.WATER;
            }
            out.liquid[k] = liquid;
            out.water[k] = wet ? wy + 1 : 0;
            out.ground[k] = y + 1;

            // ground colour
            double tv = Noise.clamp((r.temp + 5.0) / 35.0, 0, 1), dv = Noise.clamp(r.hum, 0, 1);
            int grass = mul(GrassColor.get(tv, dv), 0.60);
            int ground;
            byte sp = cs.special[k];
            int e = y - ColumnSampler.SEA_Y;
            if (wet) {
                ground = kind == ColumnSampler.OCEAN && e < -12 ? GRAVEL : kind == ColumnSampler.SALT_LAKE ? SALT : SAND;
            } else if (r.terrain == BiomeClassifier.SALT_FLAT || kind == ColumnSampler.SALT_FLAT) {
                ground = SALT;
            } else if (kind == ColumnSampler.BEACH || (r.terrain == BiomeClassifier.COAST && e < 4)) {
                ground = SAND;
            } else if (sp == ColumnSampler.SP_HORN || sp == ColumnSampler.SP_CRAG || sp == ColumnSampler.SP_TOR
                    || r.terrain == BiomeClassifier.HIGH_ALPINE || slope > 1.1) {
                ground = STONE;
            } else if (sp == ColumnSampler.SP_LAVAFLOW || sp == ColumnSampler.SP_OBSIDIAN || sp == ColumnSampler.SP_VENT) {
                ground = BASALT;
            } else if (sp == ColumnSampler.SP_BURN) {
                ground = BURNT;
            } else if (sp == ColumnSampler.SP_BOG || sp == ColumnSampler.SP_MARSH || sp == ColumnSampler.SP_MANGROVE) {
                ground = mix(grass, MUD, 0.45);
            } else if (r.hum < 0.2 && r.temp > 16) {
                ground = SAND;                                           // hot desert
            } else if (r.hum < 0.32 && r.temp > 12) {
                ground = mix(grass, DIRT, 0.35);                         // dry steppe / savanna
            } else if (r.warm < 6) {
                ground = mix(grass, CLAY, 0.4);                          // tundra above the treeline
            } else {
                ground = grass;
            }
            if (!wet && slope > 0.7 && ground != STONE) ground = mix(ground, STONE, Noise.smoothstep(0.7, 1.1, slope));
            boolean snowy = !wet && SnowModel.score(m, gx, gz, y, slope, curv, dhdz, seed) >= SnowModel.LAYER;
            if (snowy) ground = SNOW;
            out.groundColor[k] = ground;
            out.waterColor[k] = 0x3F76E4;
            if (gen != null) {
                var sf = s.surface;
                var b = sf.biome[k].value();
                out.waterColor[k] = b.getWaterColor();
                if (!wet && liquid == HeightfieldGrid.DRY) out.groundColor[k] = blockColor(sf.top[k], b, gx, gz);
                else if (wet) out.groundColor[k] = blockColor(sf.top[k], b, gx, gz);
                if (sf.canopy[k] > 0 && sf.leaves[k] != null) {
                    out.canopy[k] = sf.canopy[k];
                    out.canopyColor[k] = blockColor(sf.leaves[k], b, gx, gz);
                } else { out.canopy[k] = 0; out.canopyColor[k] = 0; }
                continue;
            }

            // canopy: forest where the climate grows trees (below the treeline, moist enough), thinned by the
            // sampler's cover factor, steepness and the classifier's forest/clearing patches
            float canopy = 0;
            int canopyColor = 0;
            boolean land = r.terrain == BiomeClassifier.LOWLAND || r.terrain == BiomeClassifier.UPLAND
                    || r.terrain == BiomeClassifier.PLATEAU || r.terrain == BiomeClassifier.MOUNTAIN
                    || r.terrain == BiomeClassifier.WETLAND;
            if (!wet && land && ground != SAND && ground != STONE && ground != SALT && ground != BASALT) {
                double fp = Noise.smoothstep(0.28, 0.55, r.hum) * Noise.smoothstep(9.0, 12.0, r.warm)
                        * cs.treeF[k] * Noise.smoothstep(1.0, 0.6, slope)
                        + 0.3 * r.forestN - 0.3 * r.clearN;
                if (fp > 0.45) {
                    canopy = (float) (5.0 + 9.0 * r.age);
                    boolean conifer = r.temp < 4 || r.warm < 14;
                    int leaf = conifer ? FoliageColor.getEvergreenColor() : FoliageColor.get(tv, dv);
                    canopyColor = snowy && conifer ? mix(mul(leaf, 0.45), SNOW, 0.5) : mul(leaf, 0.45);
                }
            }
            out.canopy[k] = canopy;
            out.canopyColor[k] = canopyColor;
        }
    }

    /** Tier 2 needs the real generator (singleplayer). */
    @Override
    public boolean hasColumns() {
        WeatherField f = field;
        return f != null && generator(f.model()) != null;
    }

    @Override
    public boolean columns(int x0, int z0, int step, int n, ColumnGrid out) {
        WeatherField f = field;
        if (f == null || n > ColumnGrid.MAX) return false;
        com.geoforge.mod.world.GeoChunkGenerator gen = generator(f.model());
        if (gen == null) return false;
        Scratch s = SCRATCH.get();
        if (s.columns == null) s.columns = new com.geoforge.mod.compat.dh.LodColumns();
        out.reset(n);
        s.grid = out;
        try { s.columns.fill(gen, x0, z0, step, n, s.sink); } finally { s.grid = null; }
        return true;
    }

    /** The singleplayer server's Geoforge generator when it belongs to this world model (null in multiplayer). */
    private static com.geoforge.mod.world.GeoChunkGenerator generator(WorldModel m) {
        var server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return null;
        var lvl = server.overworld();
        if (lvl == null) return null;
        return lvl.getChunkSource().getGenerator() instanceof com.geoforge.mod.world.GeoChunkGenerator g ? g : null;
    }

    /**
     * Colour of a block seen from afar: biome-tinted blocks (grass, oak-like leaves, vines) take the biome's grass or
     * foliage colour times their texture's grey level; fixed-tint blocks (spruce, birch leaves) their tint; the rest
     * their map colour.
     */
    private static int blockColor(net.minecraft.world.level.block.state.BlockState st, net.minecraft.world.level.biome.Biome b, int gx, int gz) {
        int c = MAP_COLORS.computeIfAbsent(st, GeoTerrainLodProvider::baseColor);
        if (c == TINT_BIOME_GRASS) return mul(b.getGrassColor(gx, gz), 0.60);
        if (c == TINT_BIOME_FOLIAGE) return mul(b.getFoliageColor(), 0.45);
        return c;
    }

    private static int baseColor(net.minecraft.world.level.block.state.BlockState st) {
        int tint = -1;
        try { tint = net.minecraft.client.Minecraft.getInstance().getBlockColors().getColor(st, null, null, 0); } catch (RuntimeException ignored) {}
        if (tint != -1) {
            if (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || tint == GrassColor.getDefaultColor()) return TINT_BIOME_GRASS;
            if (tint == FoliageColor.getDefaultColor()) return TINT_BIOME_FOLIAGE;
            return mul(tint & 0xFFFFFF, 0.45);
        }
        try {
            return st.getMapColor(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).col;
        } catch (RuntimeException e) {
            return STONE;
        }
    }

    private static int mul(int c, double f) {
        int rr = (int) (((c >> 16) & 255) * f), gg = (int) (((c >> 8) & 255) * f), bb = (int) ((c & 255) * f);
        return (rr << 16) | (gg << 8) | bb;
    }

    private static int mix(int a, int b, double t) {
        int rr = (int) Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int gg = (int) Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bb = (int) Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return (rr << 16) | (gg << 8) | bb;
    }
}
