package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.biome.BiomePicker;
import com.geoforge.mod.biome.BiomeTable;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;

/** Surface materials per biome (table override -> built-in defaults by biome id/tags), plus climate/slope rules. */
public final class SurfaceBuilder {
    private SurfaceBuilder() {}

    public record Spec(BlockState top, BlockState filler, BlockState underwater, boolean banded) {}

    static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState(), DIRT = Blocks.DIRT.defaultBlockState(),
            SAND = Blocks.SAND.defaultBlockState(), SANDSTONE = Blocks.SANDSTONE.defaultBlockState(),
            RED_SAND = Blocks.RED_SAND.defaultBlockState(), TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState(),
            STONE = Blocks.STONE.defaultBlockState(), GRAVEL = Blocks.GRAVEL.defaultBlockState(),
            SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState(), PACKED_ICE = Blocks.PACKED_ICE.defaultBlockState(),
            PODZOL = Blocks.PODZOL.defaultBlockState(), MYCELIUM = Blocks.MYCELIUM.defaultBlockState(),
            MUD = Blocks.MUD.defaultBlockState(), CLAY = Blocks.CLAY.defaultBlockState(), CALCITE = Blocks.CALCITE.defaultBlockState(),
            COARSE = Blocks.COARSE_DIRT.defaultBlockState(), BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState(),
            TUFF = Blocks.TUFF.defaultBlockState(), BASALT_B = Blocks.BASALT.defaultBlockState(), SMOOTH_SANDSTONE = Blocks.SMOOTH_SANDSTONE.defaultBlockState();

    private static final ConcurrentHashMap<Holder<Biome>, Spec> CACHE = new ConcurrentHashMap<>();
    private static volatile BiomeTable cachedFor;

    public static Spec spec(Holder<Biome> h, BiomePicker picker) {
        BiomeTable t = picker.table();
        if (cachedFor != t) { CACHE.clear(); cachedFor = t; }
        return CACHE.computeIfAbsent(h, k -> build(k, picker));
    }

    private static BlockState block(ResourceLocation id, BlockState def) {
        Block b = BuiltInRegistries.BLOCK.get(id);
        return b == Blocks.AIR && !id.getPath().equals("air") ? def : b.defaultBlockState();
    }

    private static Spec build(Holder<Biome> h, BiomePicker picker) {
        String path = h.unwrapKey().map(ResourceKey::location).map(ResourceLocation::getPath).orElse("");
        BlockState top = GRASS, filler = DIRT, under = null;
        boolean banded = false;
        if (path.contains("badlands") || path.contains("mesa")) { top = RED_SAND; filler = TERRACOTTA; banded = true; }
        else if (path.contains("desert") || path.contains("dune")) { top = SAND; filler = SANDSTONE; }
        else if (h.is(BiomeTags.IS_BEACH) || path.contains("beach")) { top = SAND; filler = SAND; }
        else if (path.contains("stony_shore") || path.contains("stony_peaks")) { top = STONE; filler = STONE; }
        else if (path.contains("mushroom")) { top = MYCELIUM; }
        else if (path.contains("old_growth") && path.contains("taiga")) { top = PODZOL; }
        else if (path.contains("frozen_peaks") || path.contains("jagged_peaks") || path.contains("snowy_slopes")) { top = SNOW_BLOCK; filler = STONE; }
        else if (path.contains("gravelly")) { top = GRAVEL; filler = GRAVEL; }
        else if (path.contains("mangrove")) { top = MUD; filler = MUD; }
        else if (path.contains("savanna") && path.contains("windswept")) { top = COARSE; }
        if (h.is(BiomeTags.IS_OCEAN)) { top = SAND; filler = SAND; under = h.is(BiomeTags.IS_DEEP_OCEAN) ? GRAVEL : SAND; }
        BiomeTable.Entry e = picker.entryFor(h);
        if (e != null) {
            BiomeTable.Surface s = e.surface();
            if (s.top().isPresent()) top = block(s.top().get(), top);
            if (s.filler().isPresent()) filler = block(s.filler().get(), filler);
            if (s.underwater().isPresent()) under = block(s.underwater().get(), under == null ? SAND : under);
        }
        return new Spec(top, filler, under, banded);
    }

    static final BlockState[] BANDS = {
            Blocks.TERRACOTTA.defaultBlockState(), Blocks.ORANGE_TERRACOTTA.defaultBlockState(),
            Blocks.YELLOW_TERRACOTTA.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
            Blocks.BROWN_TERRACOTTA.defaultBlockState(), Blocks.RED_TERRACOTTA.defaultBlockState(),
            Blocks.WHITE_TERRACOTTA.defaultBlockState(), Blocks.LIGHT_GRAY_TERRACOTTA.defaultBlockState()};

    /**
     * Materials for one column. Writes into {@code out}: [0] = top block, [1] = filler, and returns filler depth.
     * @param slope max height difference to 4-neighbours
     */
    public static int column(WorldModel m, Spec spec, ColumnSampler cs, int idx, int gx, int gz, int slope, BlockState[] out, long seed) {
        return column(m, spec, cs, idx, gx, gz, slope, out, seed, slope, 0, 0, null);
    }

    /**
     * As above, with terrain inputs for the snow model (see {@link SnowModel}); the snow score is written to
     * {@code snowOut[0]} when non-null.
     */
    public static int column(WorldModel m, Spec spec, ColumnSampler cs, int idx, int gx, int gz, int slope, BlockState[] out, long seed,
                             double slopeF, double curv, double dhdz, float[] snowOut) {
        int y = cs.surfaceY[idx];
        byte kind = cs.kind[idx];
        boolean wet = cs.waterY[idx] != ColumnSampler.NO_WATER;
        long hsh = Hash.hash(seed, gx, gz);
        int depth = 3 + (int) (hsh >>> 62);
        BlockState top = spec.top, filler = spec.filler;
        double temp = m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - ColumnSampler.SEA_Y);
        if (kind == ColumnSampler.SALT_FLAT) {
            out[0] = CALCITE; out[1] = SMOOTH_SANDSTONE; return 2;
        }
        if (kind == ColumnSampler.LAVA) { out[0] = BASALT_B; out[1] = BLACKSTONE; return 4; }
        if (wet) {
            int wd = cs.waterY[idx] - y;
            if (spec.underwater != null) top = spec.underwater;
            else if (kind == ColumnSampler.OCEAN) top = wd > 40 ? GRAVEL : SAND;
            else if (kind == ColumnSampler.RIVER) top = ((hsh >>> 20) & 7) < 5 ? GRAVEL : SAND;
            else top = ((hsh >>> 20) & 7) < 2 ? CLAY : (((hsh >>> 24) & 3) == 0 ? GRAVEL : (temp > 15 ? SAND : DIRT));
            out[0] = top;
            out[1] = top == CLAY ? DIRT : (top == GRAVEL ? GRAVEL : (spec.filler == SANDSTONE ? SANDSTONE : (top == SAND ? SAND : DIRT)));
            return 3;
        }
        if (kind == ColumnSampler.BEACH && top == GRASS) { top = temp < 2 ? GRAVEL : SAND; filler = SAND; }
        if (slope >= 4 && top != SAND && top != RED_SAND) { top = STONE; filler = STONE; }
        else if (slope >= 3 && y > 300 && top == GRASS) { top = ((hsh >>> 40) & 1) == 0 ? STONE : GRAVEL; filler = STONE; }
        // snow from the snow model (slope, exposure, shade), not a height cut-off; biomes whose default top is snow
        // (peaks/slopes) get bare rock or scree where the model says the snow doesn't stay
        double snow = temp > 4 ? 0 : SnowModel.score(m, gx, gz, y, slopeF, curv, dhdz, seed);
        // volcanic ground: fresh rock near the summit, ash/scoria lower down, ordinary soil on the lower flanks
        float volc = cs.volcanic[idx];
        if (volc > 0.15 && snow < SnowModel.FIELD) {
            double v = volc + 0.25 * (((hsh >>> 17) & 1023) / 1023.0 - 0.5);
            int pick = (int) ((hsh >>> 40) & 3);
            if (v > 0.6) { top = pick == 0 ? BLACKSTONE : pick == 1 ? TUFF : BASALT_B; filler = TUFF; }
            else if (v > 0.35) { top = pick == 0 ? COARSE : pick == 1 ? TUFF : GRAVEL; filler = TUFF; }
        }
        if (snowOut != null) snowOut[0] = (float) snow;
        boolean defaultSnow = top == SNOW_BLOCK;
        if (snow >= SnowModel.GLACIER && slopeF < 0.6) { top = SNOW_BLOCK; filler = temp < -6 ? PACKED_ICE : SNOW_BLOCK; depth = 5; }
        else if (snow >= SnowModel.FIELD) { top = SNOW_BLOCK; if (filler == DIRT && temp < -4) filler = STONE; }
        else if (defaultSnow || (temp < -3 && slopeF > 0.9)) {
            // cold, bare: rock faces, scree on moderate slopes, tundra-ish grass in sheltered spots
            if (slopeF > 1.0) { top = STONE; filler = STONE; }
            else if (((hsh >>> 33) & 3) == 0 || slopeF > 0.6) { top = GRAVEL; filler = STONE; }
            else if (defaultSnow) { top = STONE; filler = STONE; }
        }
        out[0] = top;
        out[1] = filler;
        if (spec.banded && filler == TERRACOTTA) return -depth - 8; // negative => banded terracotta below
        return depth;
    }

    // ------------------------------------------------------------------ rock exposures
    static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState(), DIORITE = Blocks.DIORITE.defaultBlockState(),
            GRANITE = Blocks.GRANITE.defaultBlockState(), DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState(),
            COBBLE = Blocks.COBBLESTONE.defaultBlockState(), SMOOTH_STONE = Blocks.SMOOTH_STONE.defaultBlockState();
    // palettes (weights): limestone (pale, white beds), crystalline (granite/gneiss), schist/flysch (dark), volcanic
    private static final BlockState[][] ROCK = {
            {STONE, STONE, STONE, SMOOTH_STONE, CALCITE, ANDESITE, STONE, DIORITE},
            {STONE, STONE, ANDESITE, DIORITE, GRANITE, STONE, ANDESITE, TUFF},
            {STONE, DEEPSLATE, TUFF, STONE, ANDESITE, DEEPSLATE, STONE, TUFF},
            {TUFF, BASALT_B, STONE, BLACKSTONE, TUFF, ANDESITE, STONE, BASALT_B}};

    /** Rock province of a chunk: 0 limestone, 1 crystalline, 2 schist, 3 volcanic. */
    public static int rockProvince(double lith, double hard, double arc) {
        if (arc > 0.55) return 3;
        if (com.geoforge.core.model.Geology.karstOf(lith, arc) > 0.3 || lith > 0.62) return 0;
        return hard > 0.55 ? 1 : 2;
    }

    /**
     * Bedrock exposed on a cliff or steep wall at (gx, y, gz): folded and tilted beds 2-9 blocks thick, each bed one
     * rock of the province's palette; thin beds of the minor rocks, thick beds of the main one.
     */
    public static BlockState rock(int province, int gx, int y, int gz, long seed) {
        // regional tilt as a smooth surface (dips of a few degrees to ~20), then folds, then small wobble
        double tilt = 420 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C4L), gx / 5200.0, gz / 5200.0, 2);
        double fold = 22 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C5L), gx / 420.0, gz / 420.0, 2)
                + 3 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C6L), gx / 60.0, gz / 60.0, 2);
        double yy = y + tilt + fold;
        // variable bed thickness: index beds through an uneven staircase
        int bed = (int) Math.floor(yy / 4.0);
        long bh = Hash.hash(seed ^ 0x40C7L, bed, province);
        BlockState[] pal = ROCK[province];
        double u = Hash.unit(bh);
        return u < 0.45 ? pal[0] : pal[1 + (int) (Hash.unit(Hash.mix(bh)) * (pal.length - 1))];
    }

    /** Talus/scree at the foot of rock walls. */
    public static BlockState scree(int province, long h) {
        int r = (int) ((h >>> 50) & 7);
        if (province == 3) return r < 3 ? TUFF : r < 5 ? GRAVEL : BLACKSTONE;
        return r < 4 ? GRAVEL : r < 6 ? COBBLE : (province == 2 ? TUFF : ANDESITE);
    }

    public static BlockState band(int y, long seed) {
        int b = Math.floorMod((int) (Hash.hash(seed, 0xBA2D, y / 2, 0) & 15), BANDS.length);
        return BANDS[b];
    }

    /** Height-adjusted temperature helper for logging/debug. */
    public static double temperatureAt(WorldModel m, int gx, int y, int gz) {
        return m.l0.temperature(m.toMapX(gx), m.toMapZ(gz), y - ColumnSampler.SEA_Y) ;
    }

    static double lapse() { return MacroL0.LAPSE_PER_BLOCK; }
}
