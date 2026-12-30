package com.geoforge.mod.client.screen;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.SpawnFinder;
import com.geoforge.core.model.WorldModel;
import com.geoforge.core.sim.L0Sim;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.ModelCache;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Geoforge "Customize" screen: sliders, live map preview (coarse P-1 while dragging, L0 when idle,
 * "Refine" for L0+L1 hydrology), layer selection, click-to-pick spawn with zone view and validator.
 */
public final class GeoCustomizeScreen extends Screen {
    private static final ResourceLocation TEX = Geoforge.id("preview_map");
    private static final ResourceLocation ZONE_TEX = Geoforge.id("preview_zone");
    static final String[] LAYER_NAMES = {"Biomes", "Height", "Heightmap", "Relief", "Temperature", "Humidity", "Landforms", "Plates", "Geology", "Heat", "Datum"};
    static final String[] LAYER_TIPS = {"Climate zones (biome families)", "Elevation (colour)",
            "Heightmap: black = sea level, white = world height limit, purple = above the limit (clipped)", "Shaded relief",
            "Temperature at the surface", "Humidity / rainfall",
            "Landform types: plains, hill country, karst plateaus, rifts, volcanic hills, mountains, cliff coasts, mesas, horn country (violet: lone peaks)",
            "Tectonic plates", "Ore provinces: volcanic arcs, cratons, rifts", "Geothermal heat (magma depth)", "Local datum (structure / cave baseline)"};
    static final MapRender.Layer[] LAYERS = {MapRender.Layer.CLIMATE, MapRender.Layer.HEIGHT, MapRender.Layer.HEIGHTMAP, MapRender.Layer.RELIEF,
            MapRender.Layer.TEMPERATURE, MapRender.Layer.HUMIDITY, MapRender.Layer.LANDFORM, MapRender.Layer.PLATES,
            MapRender.Layer.PROVINCES, MapRender.Layer.GEOTHERMAL, MapRender.Layer.DATUM};

    private final CreateWorldScreen parent;
    private final WorldCreationContext context;
    private GeoSettings settings;

    private volatile MacroL0 preview;      // current preview map
    private volatile WorldModel refined;   // full model (after Refine)
    private final AtomicInteger generation = new AtomicInteger();
    private volatile boolean busy;
    private volatile String status = "";
    private long lastChange;
    private boolean dirtyIdle;
    private int layer = 0;
    private boolean showRivers = true;

    private DynamicTexture texture;
    private int texW, texH;
    private volatile int[] pendingPixels;
    private volatile int pendingW, pendingH;

    private DynamicTexture zoneTexture;
    private volatile int[] pendingZone;
    private boolean zoneVisible;
    private static final int ZONE_BLOCKS = 8192;
    private boolean showSites = true;
    private volatile List<com.geoforge.mod.structure.StructureRarity.Site> zoneSites = List.of();
    private volatile String siteSummary = "";
    private boolean structuresReady;

    // map rect on screen
    private int mapX, mapY, mapW, mapH;
    private final List<String> warnings = new ArrayList<>();

    public GeoCustomizeScreen(CreateWorldScreen parent, WorldCreationContext context) {
        super(Component.translatable("geoforge.screen.title"));
        this.parent = parent;
        this.context = context;
        ChunkGenerator g = context.selectedDimensions().overworld();
        GeoSettings s = g instanceof GeoChunkGenerator gg ? gg.settings() : GeoSettings.defaults(0);
        if (s.seed() == 0) s = s.withSeed(parseSeed(parent.getUiState().getSeed()));
        this.settings = s;
    }

    private static long parseSeed(String str) {
        return WorldOptions.parseSeed(str).orElse(WorldOptions.randomSeed());
    }

    @Override
    protected void init() {
        int rows = 16, rowH = 21; // 16 sliders, and the day length next to or under the seed
        boolean twoCols = 24 + 22 + (rows + 1) * rowH > this.height - 30;
        int left = 6, sw = twoCols ? 104 : 150;
        int colW = twoCols ? sw * 2 + 4 : sw;
        mapX = left + colW + 8;
        mapY = 24;
        mapW = this.width - mapX - 6;
        mapH = Math.min(this.height - 96, mapW / 2);
        mapW = mapH * 2;
        addRenderableWidget(Button.builder(Component.literal("Seed: " + settings.seed()), b -> {
            settings = settings.withSeed(WorldOptions.randomSeed());
            b.setMessage(Component.literal("Seed: " + settings.seed()));
            changed();
        }).bounds(left, 24, sw, 20).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Click to reroll"))).build());
        Slider day = new Slider(twoCols ? left + sw + 4 : left, twoCols ? 24 : 46, sw, "Day", GeoSettings.MIN_DAY_MINUTES, GeoSettings.MAX_DAY_MINUTES, settings.dayMinutes(),
                v -> Math.round(v) + " min", v -> settings = settings.withDayMinutes((int) Math.round(v))); // the map stays as it is
        day.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("How long a full day and night last in real time (vanilla: 20 min)")));
        addRenderableWidget(day);
        sliderIndex = 0;
        sx0 = left; sy0 = twoCols ? 46 : 46 + rowH; sliderW = sw; perCol = twoCols ? (rows + 1) / 2 : rows;
        slider("Land", 0.15, 0.75, settings.landFraction(), v -> pct(v), v -> set(s -> with(s, "land", v)));
        slider("Plates", 4, 20, settings.plateCount(), v -> String.valueOf((int) Math.round(v)), v -> set(s -> with(s, "plates", v)));
        slider("Mountains", 0.3, 2.0, settings.mountainHeight(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "mountain", v)));
        slider("Erosion", 0.0, 2.0, settings.erosion(), v -> String.format("%.2f", v), v -> set(s -> with(s, "erosion", v)));
        slider("Rivers", 0.25, 4.0, settings.riverDensity(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "rivers", v)));
        slider("Lakes", 0.25, 4.0, settings.lakeDensity(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "lakes", v)));
        slider("Temp", -15, 15, settings.temperatureOffset(), v -> String.format("%+.1fC", v), v -> set(s -> with(s, "temp", v)));
        slider("Humidity", -0.5, 0.5, settings.humidityOffset(), v -> String.format("%+.2f", v), v -> set(s -> with(s, "hum", v)));
        slider("Polar", 0.5, 2.0, settings.polarExtent(), v -> String.format("%.2f", v), v -> set(s -> with(s, "polar", v)));
        slider("Biomes", 3000, 64000, settings.biomeSize(), v -> ((int) Math.round(v / 100) * 100) / 1000.0 + "k", v -> set(s -> with(s, "biome", v)));
        slider("Spacing", 0.5, 8, settings.structureSpacing(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "spacing", v)));
        slider("Ores", 0.25, 3, settings.oreStrength(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "ore", v)));
        slider("Geothermal", 0.0, 3, settings.geothermalStrength(), v -> String.format("%.2fx", v), v -> set(s -> with(s, "geo", v)));
        slider("World", 1.0, 10.0, settings.worldScale(), v -> "1:" + (Math.round(v * 2) / 2.0), v -> set(s -> with(s, "wscale", Math.round(v * 2) / 2.0)));
        slider("Compress", 1.0, 5.0, settings.horizontalScale(), v -> String.format("%.1fx", v), v -> set(s -> with(s, "hscale", v)));
        slider("Poles", 0, 4, (settings.polarLayout() == GeoSettings.AUTO ? 0 : settings.polarLayout() + 1), v -> new String[]{"Auto", "S land", "N land", "Both sea", "Both land"}[(int) Math.round(v)],
                v -> set(s -> withPolar(s, (int) Math.round(v))));
        int by = mapY + mapH + 6;
        int bw = (mapW - 12) / 4;
        Button viewBtn = Button.builder(Component.literal("View: " + LAYER_NAMES[layer]), b -> {
            layer = (layer + (hasShiftDown() ? LAYERS.length - 1 : 1)) % LAYERS.length;
            b.setMessage(Component.literal("View: " + LAYER_NAMES[layer]));
            b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(LAYER_TIPS[layer] + " (shift-click: previous)")));
            rerender();
            if (zoneVisible) buildZone();
        }).bounds(mapX, by, bw, 20).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(LAYER_TIPS[layer] + " (shift-click: previous)"))).build();
        addRenderableWidget(viewBtn);
        addRenderableWidget(Button.builder(Component.literal(showRivers ? "Rivers: on" : "Rivers: off"), b -> {
            showRivers = !showRivers;
            b.setMessage(Component.literal(showRivers ? "Rivers: on" : "Rivers: off"));
            rerender();
        }).bounds(mapX + bw + 4, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Refine"), b -> refine()).bounds(mapX + 2 * (bw + 4), by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Auto spawn"), b -> {
            settings = settings.withSpawn(GeoSettings.AUTO, GeoSettings.AUTO);
            zoneVisible = false;
            validate();
        }).bounds(mapX + 3 * (bw + 4), by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal(settings.seasons() ? "Seasons: on" : "Seasons: off"), b -> {
            settings = settings.withSeasons(!settings.seasons());   // the map stays as it is
            b.setMessage(Component.literal(settings.seasons() ? "Seasons: on" : "Seasons: off"));
        }).bounds(this.width - inRow(400), this.height - 24, inRow(84), 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Warm summers and cold winters in a year of 60 days. Wine ages by it"))).build());
        addRenderableWidget(Button.builder(Component.literal(settings.localWeather() ? "Weather: local" : "Weather: one"), b -> {
            settings = settings.withLocalWeather(!settings.localWeather());
            b.setMessage(Component.literal(settings.localWeather() ? "Weather: local" : "Weather: one"));
        }).bounds(this.width - inRow(496), this.height - 24, inRow(92), 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Local: it rains where the air is wet enough, a storm comes and goes. One: the game's own weather, everywhere at once"))).build());
        addRenderableWidget(Button.builder(Component.literal(waves(settings)), b -> {
            settings = settings.withHighestWaves(settings.highestWaves() <= 0 ? GeoSettings.MOST_WAVES : settings.highestWaves() - 5);
            b.setMessage(Component.literal(waves(settings)));
        }).bounds(this.width - inRow(584), this.height - 24, inRow(84), 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("How high the highest waves of the sea may get in the worst storms, in blocks. Off: a flat sea"))).build());
        addRenderableWidget(Button.builder(Component.literal(showSites ? "Sites: on" : "Sites: off"), b -> {
            showSites = !showSites;
            b.setMessage(Component.literal(showSites ? "Sites: on" : "Sites: off"));
            refreshSites();
        }).bounds(this.width - inRow(312), this.height - 24, inRow(70), 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Show structure sites in the spawn zone view (Refine, then click the map)"))).build());
        addRenderableWidget(Button.builder(Component.literal("Structures..."), b -> minecraft.setScreen(new StructuresScreen(this, settings.structureSpacing())))
                .bounds(this.width - inRow(238), this.height - 24, inRow(84), 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Structure rarity per category (settlements, ruins, underground, ocean, sky)"))).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> done()).bounds(this.width - inRow(150), this.height - 24, inRow(70), 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose()).bounds(this.width - inRow(76), this.height - 24, inRow(70), 20).build());
        if (preview == null) { startPreview(4096, false); dirtyIdle = true; lastChange = System.currentTimeMillis(); }
        else if (zoneVisible) refreshSites();          // back from the rarity screen
    }

    private int sliderIndex, sx0, sy0, sliderW, perCol;

    private void slider(String label, double min, double max, double val,
                        java.util.function.DoubleFunction<String> fmt, java.util.function.DoubleConsumer on) {
        int col = sliderIndex / perCol, row = sliderIndex % perCol;
        addRenderableWidget(new Slider(sx0 + col * (sliderW + 4), sy0 + row * 21, sliderW, label, min, max, val, fmt, on));
        sliderIndex++;
    }

    private static GeoSettings withPolar(GeoSettings s, int layout) {
        return new GeoSettings(s.seed(), s.mapWidth(), s.mapHeight(), s.landFraction(), s.plateCount(), s.mountainHeight(), s.erosion(),
                s.riverDensity(), s.lakeDensity(), s.temperatureOffset(), s.humidityOffset(), s.polarExtent(),
                layout == 0 ? GeoSettings.AUTO : layout - 1, s.biomeSize(), s.structureSpacing(), s.oreStrength(), s.geothermalStrength(),
                s.spawnX(), s.spawnZ(), s.horizontalScale(), s.worldScale(), s.dayMinutes(), s.seasons(), s.localWeather(), s.highestWaves());
    }

    private static String pct(double v) { return Math.round(v * 100) + "%"; }

    private void set(java.util.function.UnaryOperator<GeoSettings> f) {
        settings = f.apply(settings);
        changed();
    }

    private static GeoSettings with(GeoSettings s, String k, double v) {
        return new GeoSettings(s.seed(), s.mapWidth(), s.mapHeight(),
                k.equals("land") ? v : s.landFraction(),
                k.equals("plates") ? (int) Math.round(v) : s.plateCount(),
                k.equals("mountain") ? v : s.mountainHeight(),
                k.equals("erosion") ? v : s.erosion(),
                k.equals("rivers") ? v : s.riverDensity(),
                k.equals("lakes") ? v : s.lakeDensity(),
                k.equals("temp") ? v : s.temperatureOffset(),
                k.equals("hum") ? v : s.humidityOffset(),
                k.equals("polar") ? v : s.polarExtent(),
                s.polarLayout(),
                k.equals("biome") ? (int) Math.round(v / 100) * 100 : s.biomeSize(),
                k.equals("spacing") ? v : s.structureSpacing(),
                k.equals("ore") ? v : s.oreStrength(),
                k.equals("geo") ? v : s.geothermalStrength(),
                s.spawnX(), s.spawnZ(), k.equals("hscale") ? v : s.horizontalScale(), k.equals("wscale") ? v : s.worldScale(), s.dayMinutes(), s.seasons(), s.localWeather(), s.highestWaves());
    }

    private void changed() {
        refined = null;
        zoneVisible = false;
        lastChange = System.currentTimeMillis();
        dirtyIdle = true;
        startPreview(4096, false);
    }

    private void startPreview(int cell, boolean full) {
        final int gen = generation.incrementAndGet();
        final GeoSettings s = settings;
        busy = true;
        status = cell >= 4096 ? "Preview..." : "Simulating L0...";
        CompletableFuture.runAsync(() -> {
            MacroL0 m = new L0Sim(s, cell, (st, f) -> { if (generation.get() == gen) status = st + " " + Math.round(f * 100) + "%"; }).run();
            if (generation.get() != gen) return;
            preview = m;
            busy = false;
            status = cell >= 4096 ? "Coarse preview (P-1)" : "L0 preview";
            rerender();
            validate();
        });
    }

    private void refine() {
        final int gen = generation.incrementAndGet();
        final GeoSettings s = settings;
        busy = true;
        status = "Refining (L0 + L1 hydrology, ~15 s)...";
        CompletableFuture.runAsync(() -> {
            WorldModel m = ModelCache.request(s).join();
            if (generation.get() != gen) return;
            refined = m;
            preview = m.l0;
            busy = false;
            status = "Refined: rivers " + m.hydro.rivers.size() + " cells, lakes " + m.hydro.lakeLevel.length;
            rerender();
            validate();
        });
    }

    private void rerender() {
        MacroL0 m = preview;
        if (m == null) return;
        int[] px = MapRender.render(m, LAYERS[layer]);
        int w = m.w, h = m.h;
        // downscale to at most 1024 wide for the texture
        int f = Math.max(1, w / 1024);
        if (f > 1) { int[] wh = new int[2]; px = MapRender.downscale(px, w, h, f, wh); w = wh[0]; h = wh[1]; }
        WorldModel r = refined;
        if (r != null && showRivers) overlayHydro(px, w, h, r);
        pendingW = w; pendingH = h;
        pendingPixels = px;
    }

    /** Rivers (large only) and lakes painted where they cover a meaningful share of the pixel. */
    private static void overlayHydro(int[] px, int w, int h, WorldModel r) {
        HydroL1 hy = r.hydro;
        double sx = (double) hy.w / w, sz = (double) hy.h / h;
        double cellsPerPx = sx * sz;
        int[] lakeCount = new int[w * h];
        int[] saltCount = new int[w * h];
        int[][] l = hy.lakeCells.sortedEntries();
        for (int i = 0; i < l[0].length; i++) {
            int k = l[0][i];
            int x = (int) ((k % hy.w) / sx), z = (int) ((k / hy.w) / sz);
            if (x < 0 || z < 0 || x >= w || z >= h) continue;
            if (hy.lakeFlags[l[1][i]] == HydroL1.FLAG_SALT_FLAT) saltCount[z * w + x]++; else lakeCount[z * w + x]++;
        }
        for (int o = 0; o < w * h; o++) {
            if (lakeCount[o] > cellsPerPx * 0.5) px[o] = 0xFF2A70F0;
            else if (saltCount[o] > cellsPerPx * 0.5) px[o] = 0xFFEDEDE6;
        }
        int minWidth = (int) Math.max(24, 12 * sx);
        int[][] e = hy.rivers.sortedEntries();
        for (int i = 0; i < e[0].length; i++) {
            int width = HydroL1.width(e[1][i]);
            if (width < minWidth) continue;
            int k = e[0][i];
            int x = (int) ((k % hy.w) / sx), z = (int) ((k / hy.w) / sz);
            if (x >= 0 && z >= 0 && x < w && z < h) px[z * w + x] = width > 4 * minWidth ? 0xFF1030C0 : 0xFF3060E0;
        }
    }

    private int[] spawnMap() {
        if (settings.spawnX() != GeoSettings.AUTO) return new int[]{settings.spawnX(), settings.spawnZ()};
        WorldModel r = refined;
        if (r != null) return new int[]{r.spawnX, r.spawnZ};
        MacroL0 m = preview;
        return m == null ? null : SpawnFinder.autoSpawn(m);
    }

    private void validate() {
        List<String> w = new ArrayList<>();
        MacroL0 m = preview;
        int[] sp = spawnMap();
        if (m != null && sp != null) {
            double e = m.elevation(sp[0], sp[1]);
            if (e <= 0) w.add("Spawn is in the ocean");
            int land = 0, total = 0;
            for (int a = 0; a < 64; a++) {
                double ang = a * Math.PI * 2 / 64;
                for (double rad : new double[]{50_000, 150_000}) {
                    total++;
                    if (m.elevation(sp[0] + Math.cos(ang) * rad, sp[1] + Math.sin(ang) * rad) > 0) land++;
                }
            }
            if (land < total * 0.25) w.add("Spawn landmass looks small (island?)");
            int ring = 0;
            for (int a = 0; a < 32; a++) {
                double ang = a * Math.PI * 2 / 32, rad = 2048 * settings.structureSpacing() * settings.horizontalScale() * settings.worldScale();
                if (m.elevation(sp[0] + Math.cos(ang) * rad, sp[1] + Math.sin(ang) * rad) > 0) ring++;
            }
            if (ring < 8) w.add("Little land in the first stronghold ring");
            double t = m.temperature(sp[0], sp[1], Math.max(0, e));
            if (t < -8) w.add(String.format("Spawn is very cold (%.0fC)", t));
        }
        synchronized (warnings) { warnings.clear(); warnings.addAll(w); }
    }

    // ------------------------------------------------------------------ input
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (mx >= mapX && my >= mapY && mx < mapX + mapW && my < mapY + mapH && preview != null) {
            double fx = (mx - mapX) / mapW, fz = (my - mapY) / mapH;
            int x = (int) (fx * settings.mapWidth()), z = (int) (fz * settings.mapHeight());
            settings = settings.withSpawn(x, z);
            validate();
            WorldModel r = refined;
            if (r != null) { refined = new WorldModel(settings, r.l0, r.hydro); buildZone(); }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** Zone view: real L2 terrain around the chosen spawn, 16 blocks/pixel over 4096 blocks. */
    private void buildZone() {
        WorldModel m = refined;
        if (m == null) return;
        zoneVisible = true;
        CompletableFuture.runAsync(() -> {
            int px = 512, step = ZONE_BLOCKS / 512;
            final MapRender.Layer zl = LAYERS[layer];
            com.geoforge.core.model.Geology geo = new com.geoforge.core.model.Geology(m.l0);
            double[] gtmp = new double[com.geoforge.core.model.Geology.NF];
            int[] img = new int[px * px];
            int[] hgt = new int[px * px];
            ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
            for (int bz = 0; bz < px; bz += 16) for (int bx = 0; bx < px; bx += 16) {
                cs.prepare(-px * step / 2 + bx * step, -px * step / 2 + bz * step, 16, step);
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int k = z * 16 + x, o = (bz + z) * px + bx + x;
                    hgt[o] = cs.surfaceY[k];
                    int e = cs.surfaceY[k] - 63;
                    int gx = -px * step / 2 + (bx + x) * step, gz = -px * step / 2 + (bz + z) * step;
                    double mx = m.toMapX(gx), mz = m.toMapZ(gz);
                    boolean wet = cs.waterY[k] != ColumnSampler.NO_WATER;
                    int c;
                    if (wet) c = cs.kind[k] == ColumnSampler.OCEAN ? 0xFF1F4F9A : 0xFF2A66D8;
                    else c = switch (zl) {
                        case TEMPERATURE -> MapRender.tempColor(m.l0.temperature(mx, mz, Math.max(0, e)));
                        case HUMIDITY -> MapRender.humColor(m.l0.humidity(mx, mz));
                        case CLIMATE -> MapRender.climateColor(m.l0.temperature(mx, mz, Math.max(0, e)), m.l0.humidity(mx, mz));
                        case LANDFORM -> com.geoforge.core.model.Geology.LANDFORM_COLORS[geo.landform(mx, mz, Math.max(1, cs.macroElev[k]), gtmp)];
                        case HEIGHTMAP -> MapRender.heightmapColor(e);
                        default -> cs.kind[k] == ColumnSampler.BEACH ? 0xFFE6D8A0 : cs.kind[k] == ColumnSampler.SALT_FLAT ? 0xFFF0F0F0
                                : MapRender.hypso(Math.max(1, e));
                    };
                    img[o] = c;
                }
            }
            for (int z = 1; z < px; z++) for (int x = 1; x < px; x++) {
                int o = z * px + x;
                double sh = Math.max(0.55, Math.min(1.45, 1.0 + ((hgt[o - 1] - hgt[o]) + (hgt[o - px] - hgt[o])) * 0.06));
                int c = img[o];
                int r = Math.min(255, (int) (((c >> 16) & 255) * sh)), g = Math.min(255, (int) (((c >> 8) & 255) * sh)), b = Math.min(255, (int) ((c & 255) * sh));
                img[o] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            for (int q = -3; q <= 3; q++) { img[(px / 2) * px + px / 2 + q] = 0xFFFF0000; img[(px / 2 + q) * px + px / 2] = 0xFFFF0000; }
            pendingZone = img;
        });
        refreshSites();
    }

    /** Registries of the world being created: structure pools, rarity and modded-biome matching, as the server will build them. */
    private void prepareStructures() {
        if (structuresReady) return;
        structuresReady = true;
        net.minecraft.core.RegistryAccess ra = context.worldgenLoadContext();
        com.geoforge.mod.structure.StructureBiomes.build(ra, previewGenerator().getBiomeSource() instanceof com.geoforge.mod.biome.GeoBiomeSource gb ? gb.picker() : null);
        com.geoforge.mod.structure.StructureGroups.build(ra);
        com.geoforge.mod.structure.StructureVariants.build(ra);
        com.geoforge.mod.structure.StructureRarity.load();
        com.geoforge.mod.structure.StructureRarity.build(ra);
    }

    private GeoChunkGenerator previewGenerator() {
        net.minecraft.core.RegistryAccess ra = context.worldgenLoadContext();
        ChunkGenerator old = context.selectedDimensions().overworld();
        if (old instanceof GeoChunkGenerator gg) return gg;
        return new GeoChunkGenerator(settings,
                ra.lookupOrThrow(Registries.BIOME).getOrThrow(TagKey.create(Registries.BIOME, Geoforge.id("candidates"))),
                ra.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD));
    }

    /** Surface structure sites in the zone view (same placement, pools and biome rules as the game; underground ones not shown). */
    private void refreshSites() {
        WorldModel m = refined;
        if (m == null || !showSites) { zoneSites = List.of(); siteSummary = ""; return; }
        GeoSettings s = settings;
        CompletableFuture.runAsync(() -> {
            try {
                synchronized (GeoCustomizeScreen.class) { prepareStructures(); }
                com.geoforge.mod.world.GeoState.structureSpacing = s.structureSpacing();
                net.minecraft.core.RegistryAccess ra = context.worldgenLoadContext();
                GeoChunkGenerator gen = previewGenerator();
                var bs = (com.geoforge.mod.biome.GeoBiomeSource) gen.getBiomeSource();
                var rs = net.minecraft.world.level.levelgen.RandomState.create(ra.asGetterLookup(), NoiseGeneratorSettings.OVERWORLD, s.seed());
                var state = net.minecraft.world.level.chunk.ChunkGeneratorStructureState.createForNormal(rs, s.seed(), bs,
                        ra.lookupOrThrow(Registries.STRUCTURE_SET));
                ColumnSampler cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
                int h = ZONE_BLOCKS / 2;
                var sites = com.geoforge.mod.structure.StructureRarity.sites(state, bs.possibleBiomes(), (x, z) -> {
                    cs.prepareSite(x, z);
                    return bs.surface(m, cs, 0, x, z);
                }, null, (x, z) -> 0, -h, -h, h - 1, h - 1, 4000);
                java.util.Map<com.geoforge.mod.structure.StructureRarity.Category, Integer> n = new java.util.EnumMap<>(com.geoforge.mod.structure.StructureRarity.Category.class);
                for (var st : sites) n.merge(st.category(), 1, Integer::sum);
                StringBuilder sb = new StringBuilder();
                n.forEach((c, k) -> sb.append(sb.isEmpty() ? "" : ", ").append(k).append(' ').append(c.label.toLowerCase(java.util.Locale.ROOT)));
                zoneSites = sites;
                siteSummary = sites.isEmpty() ? "No surface structures in this zone" : sb.toString();
            } catch (Throwable t) {
                Geoforge.LOG.warn("Geoforge: structure preview failed: {}", t.toString());
                zoneSites = List.of();
                siteSummary = "Structure preview unavailable";
            }
        });
    }

    // ------------------------------------------------------------------ rendering
    private void uploadIfPending() {
        int[] px = pendingPixels;
        if (px != null) {
            pendingPixels = null;
            int w = pendingW, h = pendingH;
            if (texture == null || texW != w || texH != h) {
                if (texture != null) texture.close();
                texture = new DynamicTexture(w, h, false);
                Minecraft.getInstance().getTextureManager().register(TEX, texture);
                texW = w; texH = h;
            }
            NativeImage img = texture.getPixels();
            for (int z = 0; z < h; z++) for (int x = 0; x < w; x++) img.setPixelRGBA(x, z, argbToAbgr(px[z * w + x]));
            texture.upload();
        }
        int[] zp = pendingZone;
        if (zp != null) {
            pendingZone = null;
            if (zoneTexture == null) {
                zoneTexture = new DynamicTexture(512, 512, false);
                Minecraft.getInstance().getTextureManager().register(ZONE_TEX, zoneTexture);
            }
            NativeImage img = zoneTexture.getPixels();
            for (int z = 0; z < 512; z++) for (int x = 0; x < 512; x++) img.setPixelRGBA(x, z, argbToAbgr(zp[z * 512 + x]));
            zoneTexture.upload();
        }
    }

    private static int argbToAbgr(int c) {
        return (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16);
    }

    @Override
    public void tick() {
        if (dirtyIdle && System.currentTimeMillis() - lastChange > 700 && !busy) {
            dirtyIdle = false;
            startPreview(1024, false);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        uploadIfPending();
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.fill(mapX - 1, mapY - 1, mapX + mapW + 1, mapY + mapH + 1, 0xFF000000);
        if (texture != null) g.blit(TEX, mapX, mapY, 0f, 0f, mapW, mapH, mapW, mapH);
        int[] sp = spawnMap();
        if (sp != null) {
            int sx = mapX + (int) ((double) sp[0] / settings.mapWidth() * mapW), sz = mapY + (int) ((double) sp[1] / settings.mapHeight() * mapH);
            g.fill(sx - 3, sz, sx + 4, sz + 1, 0xFFFF2020);
            g.fill(sx, sz - 3, sx + 1, sz + 4, 0xFFFF2020);
        }
        if (zoneVisible && zoneTexture != null) {
            int zs = Math.min(220, mapH * 2 / 3);
            int zx = mapX + mapW - zs - 4, zy = mapY + 4;
            g.fill(zx - 1, zy - 1, zx + zs + 1, zy + zs + 1, 0xFFFFFFFF);
            g.blit(ZONE_TEX, zx, zy, 0f, 0f, zs, zs, zs, zs);
            g.drawString(font, "Spawn zone, " + ZONE_BLOCKS + " blocks: " + LAYER_NAMES[layer], zx, zy + zs + 2, 0xFFFFFF);
            if (showSites) {
                for (var st : zoneSites) {
                    int px = zx + (int) ((st.x() + ZONE_BLOCKS / 2.0) / ZONE_BLOCKS * zs), pz = zy + (int) ((st.z() + ZONE_BLOCKS / 2.0) / ZONE_BLOCKS * zs);
                    g.fill(px - 2, pz - 2, px + 2, pz + 2, 0xFF000000);
                    g.fill(px - 1, pz - 1, px + 1, pz + 1, st.category().color);
                }
                g.drawString(font, siteSummary, zx, zy + zs + 12, 0xD0D0D0);
                if (mouseX >= zx && mouseY >= zy && mouseX < zx + zs && mouseY < zy + zs) {
                    for (var st : zoneSites) {
                        int px = zx + (int) ((st.x() + ZONE_BLOCKS / 2.0) / ZONE_BLOCKS * zs), pz = zy + (int) ((st.z() + ZONE_BLOCKS / 2.0) / ZONE_BLOCKS * zs);
                        if (Math.abs(px - mouseX) <= 2 && Math.abs(pz - mouseY) <= 2) {
                            g.renderTooltip(font, Component.literal(st.id() + "  (" + st.x() + ", " + st.z() + ")"), mouseX, mouseY);
                            break;
                        }
                    }
                }
            }
        }
        int ty = mapY + mapH + 30;
        g.drawString(font, status + (busy ? "" : ""), mapX, ty, 0xC0C0C0);
        if (mouseX >= mapX && mouseY >= mapY && mouseX < mapX + mapW && mouseY < mapY + mapH) {
            int x = (int) ((double) (mouseX - mapX) / mapW * settings.mapWidth());
            int z = (int) ((double) (mouseY - mapY) / mapH * settings.mapHeight());
            String s = "map " + x + ", " + z + (sp != null ? "   game " + (int) ((x - sp[0]) / (settings.horizontalScale() * settings.worldScale())) + ", " + (int) ((z - sp[1]) / (settings.horizontalScale() * settings.worldScale())) : "");
            g.drawString(font, s, mapX, ty + 11, 0xFFFFA0);
            MacroL0 m = preview;
            if (m != null) {
                double e = m.elevation(x, z);
                g.drawString(font, String.format("elev %.0f blocks, %.1fC, humidity %.2f", e, m.temperature(x, z, Math.max(0, e)), m.humidity(x, z)), mapX, ty + 21, 0xFFFFA0);
            }
        }
        int wy = ty + 34;
        synchronized (warnings) {
            for (String w : warnings) { g.drawString(font, "! " + w, mapX, wy, 0xFFFF6060); wy += 10; }
        }
        if (refined == null) g.drawString(font, "Click map = spawn. Refine = rivers + zone view.", mapX, height - 36, 0x909090);
    }

    private void done() {
        GeoSettings s = settings;
        parent.getUiState().setSeed(Long.toString(s.seed()));
        parent.getUiState().updateDimensions((frozen, dims) -> {
            ChunkGenerator old = dims.overworld();
            HolderSet<Biome> biomes;
            net.minecraft.core.Holder<NoiseGeneratorSettings> noise;
            if (old instanceof GeoChunkGenerator gg) {
                biomes = gg.biomesForCodec();
                noise = gg.generatorSettings();
            } else {
                biomes = frozen.lookupOrThrow(Registries.BIOME).getOrThrow(TagKey.create(Registries.BIOME, Geoforge.id("candidates")));
                noise = frozen.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
            }
            return dims.replaceOverworldGenerator(frozen, new GeoChunkGenerator(s, biomes, noise));
        });
        onClose();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public void removed() {
        if (texture != null) { texture.close(); texture = null; }
        if (zoneTexture != null) { zoneTexture.close(); zoneTexture = null; }
    }

    /** The bottom row is 584 wide; on a narrower screen (large GUI scale) it shrinks. */
    private int inRow(int x) { return Math.min(x, x * (this.width - 6) / 584); }

    private static String waves(GeoSettings s) { return s.highestWaves() <= 0 ? "Waves: off" : "Waves: " + s.highestWaves(); }
}
