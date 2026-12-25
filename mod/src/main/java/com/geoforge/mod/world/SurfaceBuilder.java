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

    /** cover: 0 open, 1 conifer forest, 2 broadleaf forest, 3 dry country (ground-cover patches). */
    public record Spec(BlockState top, BlockState filler, BlockState underwater, boolean banded, int cover) {}

    static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState(), DIRT = Blocks.DIRT.defaultBlockState(),
            SAND = Blocks.SAND.defaultBlockState(), SANDSTONE = Blocks.SANDSTONE.defaultBlockState(),
            RED_SAND = Blocks.RED_SAND.defaultBlockState(), TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState(),
            STONE = Blocks.STONE.defaultBlockState(), GRAVEL = Blocks.GRAVEL.defaultBlockState(),
            SNOW_BLOCK = Blocks.SNOW_BLOCK.defaultBlockState(), PACKED_ICE = Blocks.PACKED_ICE.defaultBlockState(),
            PODZOL = Blocks.PODZOL.defaultBlockState(), MYCELIUM = Blocks.MYCELIUM.defaultBlockState(),
            MUD = Blocks.MUD.defaultBlockState(), CLAY = Blocks.CLAY.defaultBlockState(), CALCITE = Blocks.CALCITE.defaultBlockState(),
            COARSE = Blocks.COARSE_DIRT.defaultBlockState(), COBBLE_RIVER = Blocks.COBBLESTONE.defaultBlockState(), BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState(),
            TUFF = Blocks.TUFF.defaultBlockState(), BASALT_B = Blocks.BASALT.defaultBlockState(), SMOOTH_SANDSTONE = Blocks.SMOOTH_SANDSTONE.defaultBlockState();

    private static final ConcurrentHashMap<Holder<Biome>, Spec> CACHE = new ConcurrentHashMap<>();
    private static volatile BiomeTable cachedFor;

    public static Spec spec(Holder<Biome> h, BiomePicker picker) {
        BiomeTable t = picker.table();
        if (cachedFor != t) { CACHE.clear(); cachedFor = t; }
        Spec known = CACHE.get(h);                 // computeIfAbsent may lock on a hit, and every thread asks for the same few biomes at every column
        return known != null ? known : CACHE.computeIfAbsent(h, k -> build(k, picker));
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
        int cover = 0;
        float down = h.value().climateSettings.downfall();
        boolean conifer = h.is(BiomeTags.IS_TAIGA) || path.contains("spruce") || path.contains("pine") || path.contains("fir")
                || path.contains("conifer") || path.contains("boreal") || path.contains("taiga") || path.contains("larch") || path.contains("redwood");
        if (conifer) cover = 1;
        else if (picker.isForest(h)) cover = 2;
        else if (down < 0.3f) cover = 3;
        return new Spec(top, filler, under, banded, cover);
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
        byte sp = cs.special[idx];
        if (sp == 1) {   // hot spring pool: mineral mats (orange/yellow bacteria) and sinter on the bottom
            int r = (int) ((hsh >>> 20) & 7);
            out[0] = r < 3 ? CALCITE : r < 5 ? Blocks.ORANGE_TERRACOTTA.defaultBlockState() : r < 7 ? Blocks.YELLOW_TERRACOTTA.defaultBlockState() : Blocks.WHITE_TERRACOTTA.defaultBlockState();
            out[1] = CALCITE; return 3;
        }
        if (sp == 2) {   // sinter terraces
            int r = (int) ((hsh >>> 20) & 7);
            out[0] = r < 5 ? CALCITE : r < 6 ? Blocks.YELLOW_TERRACOTTA.defaultBlockState() : Blocks.WHITE_TERRACOTTA.defaultBlockState();
            out[1] = CALCITE; return 3;
        }
        if (kind == ColumnSampler.SALT_FLAT) {
            out[0] = CALCITE; out[1] = SMOOTH_SANDSTONE; return 2;
        }
        if (!wet && cs.iceDepth[idx] >= 1) {   // ice sheet: snow and firn over glacier ice (see iceLayer), rock below
            if (snowOut != null) snowOut[0] = (float) Math.max(SnowModel.GLACIER, SnowModel.score(m, gx, gz, y, slopeF, curv, dhdz, seed));
            out[0] = SNOW_BLOCK;
            int thick = Math.max(1, (int) cs.iceDepth[idx]);
            out[1] = thick > 4 ? PACKED_ICE : SNOW_BLOCK;
            return thick;
        }
        if (kind == ColumnSampler.LAVA) { out[0] = BASALT_B; out[1] = BLACKSTONE; return 4; }
        if (wet) {
            int wd = cs.waterY[idx] - y;
            int rr = (int) ((hsh >>> 36) & 15);
            switch (sp) {
                case ColumnSampler.SP_REEF -> { out[0] = rr < 11 ? CORALS[rr % CORALS.length] : rr < 14 ? SAND : GRAVEL; out[1] = SAND; return 3; }
                case ColumnSampler.SP_KELP -> { out[0] = rr < 7 ? GRAVEL : rr < 11 ? STONE : rr < 13 ? Blocks.ANDESITE.defaultBlockState() : SAND; out[1] = GRAVEL; return 3; }
                case ColumnSampler.SP_SEAGRASS -> { out[0] = rr < 13 ? SAND : GRAVEL; out[1] = SAND; return 3; }
                case ColumnSampler.SP_BOG -> { out[0] = rr < 9 ? MUD : rr < 13 ? Blocks.MOSS_BLOCK.defaultBlockState() : DIRT; out[1] = MUD; return 4; }
                case ColumnSampler.SP_MARSH, ColumnSampler.SP_MANGROVE -> { out[0] = rr < 10 ? MUD : rr < 13 ? CLAY : SAND; out[1] = MUD; return 4; }
                case ColumnSampler.SP_MOOR, ColumnSampler.SP_GLEN_ROCK -> {      // burns: orange-brown cobbles
                    out[0] = rr < 5 ? COBBLE_RIVER : rr < 8 ? GRANITE : rr < 10 ? Blocks.PACKED_MUD.defaultBlockState() : rr < 12 ? ANDESITE : GRAVEL; out[1] = GRAVEL; return 3; }
                case ColumnSampler.SP_RED_PLAIN, ColumnSampler.SP_RED_ROCK -> { out[0] = rr < 9 ? RED_SAND : rr < 13 ? SAND : GRAVEL; out[1] = RED_SANDSTONE; return 3; }
                default -> {}
            }
            if (spec.underwater != null) top = spec.underwater;
            else if (kind == ColumnSampler.OCEAN) top = wd > 40 ? GRAVEL : SAND;
            else if (kind == ColumnSampler.RIVER) {
                // bed load: cobbles and gravel in small/steep streams, sand, silt and clay in big lowland rivers
                double wdt = cs.riverWidth[idx];
                int r = (int) ((hsh >>> 20) & 15);
                if (wdt < 10) top = r < 7 ? GRAVEL : r < 10 ? COBBLE_RIVER : r < 13 ? SAND : DIRT;
                else if (wdt < 40) top = r < 6 ? GRAVEL : r < 11 ? SAND : r < 13 ? CLAY : DIRT;
                else top = r < 7 ? SAND : r < 10 ? CLAY : r < 13 ? (temp > 12 ? MUD : DIRT) : GRAVEL;
            }
            else top = ((hsh >>> 20) & 7) < 2 ? CLAY : (((hsh >>> 24) & 3) == 0 ? GRAVEL : (temp > 15 ? SAND : DIRT));
            out[0] = top;
            out[1] = top == CLAY ? DIRT : (top == GRAVEL ? GRAVEL : (spec.filler == SANDSTONE ? SANDSTONE : (top == SAND ? SAND : DIRT)));
            return 3;
        }
        if (sp == ColumnSampler.SP_RED_PLAIN || sp == ColumnSampler.SP_RED_ROCK) {      // red desert: sheer sandstone, rubble cones, sand on the plain, a green strip by the river
            double p = stony(gx, gz, seed);
            int r = (int) ((hsh >>> 36) & 15);
            out[1] = RED_SANDSTONE;
            if (cs.riverWidth[idx] > 0 && cs.riverDist[idx] < 9 + 6 * p && cs.riverRise[idx] < 5 && slope < 3) { out[0] = r < 11 ? GRASS : SAND; out[1] = DIRT; }
            else if (slope >= 3 || sp == ColumnSampler.SP_RED_ROCK && slope >= 1) out[0] = redRock(gx, y, gz, seed);
            else if (slope == 2) out[0] = r < 5 ? RED_SANDSTONE : r < 9 ? Blocks.ORANGE_TERRACOTTA.defaultBlockState() : r < 13 ? RED_SAND : COARSE;
            else out[0] = p > 0.35 ? (r < 9 ? COARSE : RED_SAND) : p < -0.42 && r < 8 ? Blocks.ORANGE_TERRACOTTA.defaultBlockState() : RED_SAND;
            return 3;
        }
        if (kind == ColumnSampler.BEACH && top == GRASS) { top = temp < 2 ? GRAVEL : SAND; filler = SAND; }
        // ground cover: needle litter (podzol) under conifers, moss in wet broadleaf woods, bare stony soil in dry country
        if (top == GRASS && slope < 3 && spec.cover != 0) {
            double n = com.geoforge.core.math.Noise.fbm(seed ^ 0x6C0L, gx / 9.0, gz / 9.0, 2) + 0.5 * com.geoforge.core.math.Noise.fbm(seed ^ 0x6C1L, gx / 40.0, gz / 40.0, 2);
            double hum = m.l0.humidity(m.toMapX(gx), m.toMapZ(gz));
            if (spec.cover == 1 && n > 0.15) top = n > 0.55 ? COARSE : PODZOL;
            else if (spec.cover == 2 && hum > 0.65 && n > 0.62) top = Blocks.MOSS_BLOCK.defaultBlockState();
            else if (spec.cover == 2 && n > 0.75) top = COARSE;
            else if (spec.cover == 3 && n > 0.3) top = COARSE;
        }
        // river banks: low ground at the water's edge gets gravel/sand bars and bare soil in patches, grass elsewhere
        // (flats barely above the water - inside of bends, slip-off slopes - are wide beaches)
        if (top == GRASS && cs.riverWidth[idx] > 0 && cs.riverRise[idx] < 1.8
                && cs.riverDist[idx] < (cs.riverRise[idx] < 1.1 && cs.riverWidth[idx] >= 12 ? 5 + 0.25 * cs.riverWidth[idx] : 2.5 + 0.08 * cs.riverWidth[idx])) {
            int r = (int) ((hsh >>> 44) & 15);
            double patch = com.geoforge.core.math.Noise.fbm(seed ^ 0xBA5L, gx / 11.0, gz / 11.0, 2);
            if (patch > 0.05) top = cs.riverWidth[idx] < 15 ? (r < 9 ? GRAVEL : r < 12 ? COARSE : SAND) : (r < 8 ? SAND : r < 11 ? GRAVEL : temp > 12 ? MUD : COARSE);
            else if (patch > -0.15 && r < 5) top = COARSE;
        }
        if (slope >= 4 && top != SAND && top != RED_SAND) { top = STONE; filler = STONE; }
        else if (slope >= 3 && y > 300 && top == GRASS) { top = ((hsh >>> 40) & 1) == 0 ? STONE : GRAVEL; filler = STONE; }
        // landforms of the sampler
        if (sp >= ColumnSampler.SP_AVALANCHE) {
            int r = (int) ((hsh >>> 36) & 15);
            double n = com.geoforge.core.math.Noise.fbm(seed ^ 0x5B1L, gx / 7.0, gz / 7.0, 2);
            boolean soft = top != STONE || slope < 4;
            switch (sp) {
                case ColumnSampler.SP_AVALANCHE -> { if (soft) { top = n > 0.35 ? COARSE : n < -0.45 && slope >= 2 ? GRAVEL : GRASS; filler = DIRT; } }
                case ColumnSampler.SP_SCAR -> { top = r < 5 ? COARSE : r < 9 ? GRAVEL : r < 12 ? DIRT : r < 14 ? Blocks.ROOTED_DIRT.defaultBlockState() : COBBLE; filler = r < 9 ? GRAVEL : DIRT; }
                case ColumnSampler.SP_BURN -> { if (soft && top != SAND) { top = n > 0.15 ? COARSE : n > -0.2 ? (r < 6 ? PODZOL : COARSE) : GRASS; } }
                case ColumnSampler.SP_BOG -> { if (soft) { top = n > 0.2 ? Blocks.MOSS_BLOCK.defaultBlockState() : n > -0.15 ? GRASS : r < 8 ? MUD : PODZOL; filler = MUD; depth = 4; } }
                case ColumnSampler.SP_MARSH -> { top = n > 0.3 ? MUD : n > -0.4 ? GRASS : r < 10 ? COARSE : SAND; filler = MUD; depth = 4; }
                case ColumnSampler.SP_MANGROVE -> { top = n > -0.1 ? MUD : r < 6 ? Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState() : GRASS; filler = MUD; depth = 4; }
                case ColumnSampler.SP_PAVEMENT -> { if (soft) { double p = stony(gx, gz, seed); top = r == 0 || p > 0.08 ? GRAVEL : p < -0.3 ? COARSE : spec.top == RED_SAND ? RED_SAND : SAND; } }
                case ColumnSampler.SP_WADI -> { double p = stony(gx, gz, seed); top = r == 0 || p > 0.22 ? GRAVEL : p < -0.5 ? COARSE : spec.top == RED_SAND ? RED_SAND : SAND; filler = top == GRAVEL || top == COARSE ? GRAVEL : SAND; }
                case ColumnSampler.SP_OASIS -> { if (soft) { top = r < 13 ? GRASS : COARSE; filler = DIRT; } }
                case ColumnSampler.SP_YARDANG -> { top = r < 7 ? SMOOTH_SANDSTONE : r < 13 ? SANDSTONE : TERRACOTTA; filler = SANDSTONE; }
                case ColumnSampler.SP_POLYGON -> { if (soft && top != SAND) { int pg = polygon(gx, gz, seed); top = pg == 0 ? (r < 9 ? GRAVEL : COARSE) : pg == 1 ? Blocks.MOSS_BLOCK.defaultBlockState() : r < 5 ? PODZOL : GRASS; } }
                case ColumnSampler.SP_PINGO -> { if (soft) top = r < 4 ? Blocks.MOSS_BLOCK.defaultBlockState() : r < 6 ? COARSE : GRASS; }
                case ColumnSampler.SP_LAVAFLOW -> { top = r < 6 ? BASALT_B : r < 11 ? BLACKSTONE : r < 13 ? TUFF : r < 15 ? Blocks.SMOOTH_BASALT.defaultBlockState() : GRAVEL; filler = BLACKSTONE; }
                case ColumnSampler.SP_OBSIDIAN -> { top = r < 9 ? Blocks.OBSIDIAN.defaultBlockState() : BLACKSTONE; filler = BLACKSTONE; }
                case ColumnSampler.SP_VENT -> { top = r < 5 ? Blocks.YELLOW_TERRACOTTA.defaultBlockState() : r < 8 ? CALCITE : r < 12 ? TUFF : r < 13 ? Blocks.MAGMA_BLOCK.defaultBlockState() : Blocks.WHITE_TERRACOTTA.defaultBlockState(); filler = TUFF; }
                case ColumnSampler.SP_TOR, ColumnSampler.SP_INSELBERG -> { top = outcrop(sp, gx, gz, m, hsh); filler = top; }
                // ledges and gullies that hold soil stay green, the faces are bare
                case ColumnSampler.SP_HORN -> { if (slope >= 2 || (slope == 1 && n > -0.1)) { top = STONE; filler = STONE; } else if (n > 0.2) top = GRAVEL; }
                case ColumnSampler.SP_FIELD, ColumnSampler.SP_PASTURE -> { if (soft) { top = GRASS; filler = DIRT; } }
                case ColumnSampler.SP_MOOR -> { if (soft) { double p = stony(gx, gz, seed);
                    top = slope >= 3 ? (r < 6 ? GRASS : STONE) : p > 0.55 ? (r < 10 ? COARSE : PODZOL) : p > 0.4 ? (r < 9 ? PODZOL : GRASS) : p < -0.6 ? Blocks.MOSS_BLOCK.defaultBlockState() : GRASS; filler = DIRT; } }
                case ColumnSampler.SP_GLEN_ROCK -> { if (slope >= 2 || n > -0.05) { top = STONE; filler = STONE; } else if (r < 3) top = COBBLE; }
                case ColumnSampler.SP_DALE_ROCK -> { if (slope >= 2) { top = STONE; filler = STONE; } }
                case ColumnSampler.SP_ALP_ROCK -> { if (slope >= 2 || n > 0.1) { top = STONE; filler = STONE; } }
                case ColumnSampler.SP_CRAG -> { top = STONE; filler = STONE; }
                case ColumnSampler.SP_DESERT_ROCK -> { if (slope <= 1 && n > 0.25) { top = r < 9 ? GRAVEL : COARSE; filler = GRAVEL; } else { top = desertRock(gx, y, gz, seed); filler = top; } }
                case ColumnSampler.SP_ORANGE_DUNE -> { top = RED_SAND; filler = RED_SAND; }
                case ColumnSampler.SP_FAN -> { if (soft) { double p = stony(gx, gz, seed); top = r == 0 ? COBBLE : p > -0.12 ? GRAVEL : p > -0.45 ? COARSE : SAND; filler = GRAVEL; } }
                default -> {}
            }
        }
        // snow from the snow model (slope, exposure, shade), not a height cut-off; biomes whose default top is snow
        // (peaks/slopes) get bare rock or scree where the model says the snow doesn't stay
        double snow = temp > 4 ? 0 : SnowModel.score(m, gx, gz, y, slopeF, curv, dhdz, seed);
        // below the treeline the ground under winter snow is forest soil (snow layers on grass, where trees root):
        // snowfields and firn only where trees can't grow
        if (snow >= SnowModel.FIELD) {
            double tl = m.l0.treeline(m.toMapX(gx), m.toMapZ(gz), temp);
            snow = Math.min(snow, SnowModel.FIELD - 0.01 + 1.2 * Math.max(0, 0.6 - tl));
        }
        // volcanic ground: fresh rock near the summit, ash/scoria lower down, ordinary soil on the lower flanks
        float volc = cs.volcanic[idx];
        if (volc > 1.2) {   // dry crater floor: magma crust, blackstone, ash
            int pick = (int) ((hsh >>> 40) & 7);
            top = pick < 3 ? Blocks.MAGMA_BLOCK.defaultBlockState() : pick < 6 ? BLACKSTONE : TUFF;
            filler = BLACKSTONE;
        } else if (volc > 0.15 && snow < SnowModel.FIELD && sp != ColumnSampler.SP_LAVAFLOW && sp != ColumnSampler.SP_OBSIDIAN && sp != ColumnSampler.SP_VENT) {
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
        if (peakRock(sp) && (top == STONE || filler == STONE)) {
            BlockState rock = rock(hornProvince(gx, gz, seed), gx, y, gz, seed);
            if (top == STONE) top = rock;
            if (filler == STONE) filler = rock;
        }
        out[0] = top;
        out[1] = filler;
        if (spec.banded && filler == TERRACOTTA) return -depth - 8; // negative => banded terracotta below
        return depth;
    }

    /** Block of an ice sheet {@code d} blocks below its surface: wind-packed snow, then glacier ice, old blue ice at depth. */
    static BlockState iceLayer(int d, int thick, int jitter) {
        if (d < 4 + jitter) return SNOW_BLOCK;
        return d > 24 + 3 * jitter && d > thick / 2 ? Blocks.BLUE_ICE.defaultBlockState() : PACKED_ICE;
    }

    // ------------------------------------------------------------------ rock exposures
    static final BlockState ANDESITE = Blocks.ANDESITE.defaultBlockState(), DIORITE = Blocks.DIORITE.defaultBlockState(),
            GRANITE = Blocks.GRANITE.defaultBlockState(), DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState(),
            COBBLE = Blocks.COBBLESTONE.defaultBlockState(), SMOOTH_STONE = Blocks.SMOOTH_STONE.defaultBlockState();
    // palettes (weights): limestone (pale, white beds), crystalline (granite/gneiss), schist/flysch (dark), volcanic
    // (columnar basalt: the pillar texture of basalt reads as columns on a cliff), chalk (white, thin flint bands)
    static final BlockState POLISHED_BASALT = Blocks.POLISHED_BASALT.defaultBlockState(), SMOOTH_BASALT = Blocks.SMOOTH_BASALT.defaultBlockState();
    private static final BlockState[][] ROCK = {
            {STONE, DIORITE, STONE, CALCITE, DIORITE, CALCITE, STONE, ANDESITE},
            {STONE, STONE, ANDESITE, DIORITE, GRANITE, STONE, ANDESITE, TUFF},
            {STONE, DEEPSLATE, TUFF, STONE, ANDESITE, DEEPSLATE, STONE, TUFF},
            {BASALT_B, BASALT_B, POLISHED_BASALT, TUFF, BASALT_B, BLACKSTONE, SMOOTH_BASALT, TUFF},
            {CALCITE, CALCITE, DIORITE, CALCITE, Blocks.WHITE_TERRACOTTA.defaultBlockState(), CALCITE, TUFF, SMOOTH_STONE},
            // the peaks of horn country: pale dolomite, brown porphyry, grey gabbro
            {DIORITE, DIORITE, ANDESITE, DIORITE, CALCITE, ANDESITE, DIORITE, STONE},
            {Blocks.DRIPSTONE_BLOCK.defaultBlockState(), Blocks.DRIPSTONE_BLOCK.defaultBlockState(), TUFF, Blocks.DRIPSTONE_BLOCK.defaultBlockState(), Blocks.PACKED_MUD.defaultBlockState(), Blocks.DRIPSTONE_BLOCK.defaultBlockState(), TUFF, GRANITE},
            {STONE, ANDESITE, TUFF, STONE, ANDESITE, DEEPSLATE, COBBLE, ANDESITE}};

    static boolean peakRock(byte sp) { return sp == ColumnSampler.SP_HORN || sp == ColumnSampler.SP_CRAG; }

    /** Palette of the peaks and towers around a place: one rock per group of peaks, with ragged contacts. */
    static int hornProvince(int gx, int gz, long seed) {
        double n = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C8L), gx / 2600.0, gz / 2600.0, 2)
                + 0.03 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C9L), gx / 40.0, gz / 40.0, 2);
        return n > 0.02 ? 5 : n < -0.2 ? 6 : 7;
    }

    static final BlockState[] CORALS = {Blocks.TUBE_CORAL_BLOCK.defaultBlockState(), Blocks.BRAIN_CORAL_BLOCK.defaultBlockState(),
            Blocks.BUBBLE_CORAL_BLOCK.defaultBlockState(), Blocks.FIRE_CORAL_BLOCK.defaultBlockState(), Blocks.HORN_CORAL_BLOCK.defaultBlockState()};

    /** Rock province of a chunk: 0 limestone, 1 crystalline, 2 schist, 3 volcanic (columnar basalt), 4 chalk. */
    public static int rockProvince(double lith, double hard, double arc) {
        if (arc > 0.55) return 3;
        if (com.geoforge.core.model.Geology.karstOf(lith, arc) > 0.3 || lith > 0.62 || (lith > 0.54 && arc < 0.3)) return hard < 0.36 && arc < 0.3 ? 4 : 0;
        return hard > 0.55 ? 1 : 2;
    }

    /** Rock of granite tors and inselbergs (red arkose in deserts, grey granite elsewhere, lichen in wet country). */
    static BlockState outcrop(byte sp, int gx, int gz, WorldModel m, long hsh) {
        int r = (int) ((hsh >>> 44) & 15);
        if (sp == ColumnSampler.SP_INSELBERG && m.l0.humidity(m.toMapX(gx), m.toMapZ(gz)) < 0.35)
            return r < 6 ? Blocks.RED_SANDSTONE.defaultBlockState() : r < 10 ? Blocks.ORANGE_TERRACOTTA.defaultBlockState()
                    : r < 13 ? TERRACOTTA : r < 15 ? GRANITE : Blocks.BROWN_TERRACOTTA.defaultBlockState();
        return r < 7 ? GRANITE : r < 10 ? STONE : r < 12 ? ANDESITE : r < 14 && sp == ColumnSampler.SP_TOR ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : DIORITE;
    }

    /** Rock on an exposed wall: the landform's own rock where it has one, else the province's strata. */
    public static BlockState wallRock(int province, byte sp, int gx, int y, int gz, long seed, WorldModel m) {
        switch (sp) {
            case ColumnSampler.SP_TOR, ColumnSampler.SP_INSELBERG -> { return outcrop(sp, gx, gz, m, Hash.hash(seed ^ 0x0C7L, gx, y, gz)); }
            case ColumnSampler.SP_YARDANG -> { return ((y >> 1) & 3) == 0 ? TERRACOTTA : ((y >> 1) & 1) == 0 ? SANDSTONE : SMOOTH_SANDSTONE; }
            case ColumnSampler.SP_LAVAFLOW, ColumnSampler.SP_OBSIDIAN -> { return ((Hash.hash(seed, gx, y, gz) >>> 62) == 0) ? TUFF : BLACKSTONE; }
            case ColumnSampler.SP_HORN, ColumnSampler.SP_CRAG -> { return rock(hornProvince(gx, gz, seed), gx, y, gz, seed); }
            case ColumnSampler.SP_DESERT_ROCK -> { return desertRock(gx, y, gz, seed); }
            case ColumnSampler.SP_RED_PLAIN, ColumnSampler.SP_RED_ROCK -> { return redRock(gx, y, gz, seed); }
            case ColumnSampler.SP_ALP_ROCK, ColumnSampler.SP_PASTURE -> { return paleRock(gx, y, gz, seed); }
            case ColumnSampler.SP_DALE_ROCK, ColumnSampler.SP_FIELD -> { return scarRock(gx, y, gz, seed); }
            case ColumnSampler.SP_GLEN_ROCK, ColumnSampler.SP_MOOR -> { return rock(7, gx, y, gz, seed); }
            default -> { return rock(province, gx, y, gz, seed); }
        }
    }

    private static final BlockState RED_SANDSTONE = Blocks.RED_SANDSTONE.defaultBlockState();

    /** Sandstone of the buttes and red canyons: one orange-red rock, dark streaks running down the faces, a thin pale bed now and then. */
    static BlockState redRock(int gx, int y, int gz, long seed) {
        double streak = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4B10L), gx / 7.0 + y / 90.0, gz / 7.0 - y / 90.0, 2);
        double lens = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4B11L), gx / 160.0, gz / 160.0, 2);
        int bed = (int) Math.floor((y + 5 * lens) / 2.0);
        double b = Hash.unit(Hash.hash(seed ^ 0x4B12L, bed, 0));
        if (b < 0.07) return Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();
        if (b > 0.88) return TERRACOTTA;
        double v = streak + 0.15 * Hash.signed(Hash.hash(seed ^ 0x4B13L, gx, y, gz));
        return v > 0.36 ? Blocks.RED_TERRACOTTA.defaultBlockState() : v < -0.3 ? Blocks.ORANGE_TERRACOTTA.defaultBlockState() : RED_SANDSTONE;
    }

    /** Pale grey limestone of the Alpstein and the scars of the Dales: massive, clean faces, faint beds. */
    static BlockState paleRock(int gx, int y, int gz, long seed) {
        double n = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4B14L), (gx + 0.5 * y) / 15.0, (gz - 0.4 * y) / 15.0, 3)
                + 0.12 * Hash.signed(Hash.hash(seed ^ 0x4B15L, gx, y, gz));
        int bed = (int) Math.floor((y + 0.12 * gx) / 5.0);
        if (Hash.unit(Hash.hash(seed ^ 0x4B16L, bed, 0)) < 0.16 && n > -0.15) return STONE;
        return n > 0.32 ? CALCITE : n < -0.3 ? ANDESITE : DIORITE;
    }

    /** Weathered grey limestone of the Dales' scars. */
    static BlockState scarRock(int gx, int y, int gz, long seed) {
        double n = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4B17L), (gx + 0.5 * y) / 12.0, (gz - 0.4 * y) / 12.0, 2)
                + 0.1 * Hash.signed(Hash.hash(seed ^ 0x4B18L, gx, y, gz));
        return n > 0.3 ? DIORITE : n < -0.2 ? ANDESITE : STONE;
    }

    /** Patches of stones on desert floors, 5-25 blocks wide with ragged edges: about -1 to 1, high = gravel. */
    private static double stony(int gx, int gz, long seed) {
        return com.geoforge.core.math.Noise.fbm(seed ^ 0x4A15L, gx / 24.0, gz / 24.0, 3);
    }

    // desert ranges: main rock, two close shades of it in blotches, then the darker rock of the thin beds
    private static final BlockState DRIPSTONE = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
    private static final BlockState[] OPHIOLITE = {DRIPSTONE, Blocks.PACKED_MUD.defaultBlockState(), TUFF, Blocks.BROWN_TERRACOTTA.defaultBlockState()},
            BUFF_LIMESTONE = {ANDESITE, STONE, DRIPSTONE, TUFF};

    /** Weathered rock of the desert ranges: brown ophiolite in most, grey-buff limestone in the others; low contrast, beds thin and steep. */
    static BlockState desertRock(int gx, int y, int gz, long seed) {
        double n = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4A10L), gx / 3000.0, gz / 3000.0, 2)
                + 0.04 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4A11L), gx / 45.0, gz / 45.0, 2);
        BlockState[] p = n > 0.12 ? BUFF_LIMESTONE : OPHIOLITE;
        // steep beds, bent: one in six is the dark rock, broken up along its length
        double blotch = com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4A14L), (gx + 0.7 * y) / 26.0, (gz - 0.5 * y) / 26.0, 3);
        double dip = 0.75 * y + 0.8 * gx + 0.5 * gz + 60 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x4A16L), gx / 210.0, gz / 210.0, 2);
        int bed = (int) Math.floor(dip / 3.5);
        if (blotch > -0.1 && Hash.unit(Hash.hash(seed ^ 0x4A13L, bed, 0)) < 0.17) return p[3];
        double b = blotch + 0.12 * Hash.signed(Hash.hash(seed ^ 0x4A12L, gx, y, gz));
        return b > 0.22 ? p[1] : b < -0.25 ? p[2] : p[0];
    }

    /** Frost-sorted polygons (~5 blocks): 0 = stony trough on the cell border, 1/2 = moss or grass centre. */
    static int polygon(int gx, int gz, long seed) {
        double cs = 5.0, px = gx / cs, pz = gz / cs;
        int ci = (int) Math.floor(px), cj = (int) Math.floor(pz);
        double d1 = 1e9, d2 = 1e9;
        long id = 0;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            long h = Hash.hash(seed ^ 0x9071L, ci + di, cj + dj);
            double sx = ci + di + 0.15 + 0.7 * Hash.unit(h), sz = cj + dj + 0.15 + 0.7 * Hash.unit(Hash.mix(h));
            double d = com.geoforge.core.math.Noise.hypot(px - sx, pz - sz);
            if (d < d1) { d2 = d1; d1 = d; id = h; } else if (d < d2) d2 = d;
        }
        if ((d2 - d1) * cs < 0.9) return 0;
        return (Hash.mix(id) & 1) == 0 ? 1 : 2;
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
        // limestone: massive beds streaked down the face by water and lichen, not a stack of thin stripes
        if (province == 0 || province == 4) yy = yy / 2.2 + 5 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40C9L), gx / 4.0, gz / 4.0, 2)
                + 3 * com.geoforge.core.math.Noise.fbm(Hash.hash(seed, 0x40CAL), (gx + gz) / 2.0, y / 40.0, 1);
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
        if (province == 4) return r < 4 ? GRAVEL : r < 7 ? CALCITE : DIORITE;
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
