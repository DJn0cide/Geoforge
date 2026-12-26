package com.geoforge.mod.client.screen;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.MapRender;
import com.geoforge.core.model.BiomeClassifier;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.Geology;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.net.GeoNetwork;
import com.geoforge.mod.world.ModelCache;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import net.minecraft.server.level.ServerLevel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * In-game world map (default key 0): drag to pan, scroll to zoom, click to pick a point, Teleport to go there
 * (operator permission). Far zoom draws from the macro model; below 256 blocks/pixel it samples the real terrain
 * columns (rivers, valleys, cliffs) with hillshading.
 */
public final class GeoMapScreen extends Screen {
    private static final ResourceLocation TEX = Geoforge.id("world_map");
    private static final ResourceLocation WEATHER_TEX = Geoforge.id("world_map_weather");
    private static final long WEATHER_MS = 10_000;
    private static WeatherLayer weather = WeatherLayer.OFF;
    private static int layer = 1;                 // remembered between openings
    private static double savedScale = 64;

    private final GeoSettings settings;
    private WorldModel model;
    private int mx0, my0, mw, mh;                // map rect (gui px)
    private double cx, cz;                        // view centre (map coords)
    private double scale = savedScale;            // map blocks per gui pixel

    /** One finished weather picture and the view it shows. */
    private record WeatherPicture(int[] px, int w, int h, double cx, double cz, double scale) {}
    private volatile WeatherPicture weatherReady;
    private WeatherPicture weatherShown;
    private DynamicTexture weatherTex;
    private boolean weatherDirty = true;
    private volatile boolean weatherBusy;
    private long weatherAt;

    private DynamicTexture tex;
    private int texW, texH;
    private volatile int[] pending;
    private volatile double pendCx, pendCz, pendScale;
    private double texCx, texCz, texScale;        // view the current texture shows
    private final AtomicInteger gen = new AtomicInteger();
    private boolean dirty = true;
    private long lastChange;
    private boolean rendering;

    private double pressX, pressY;
    private boolean dragging;
    private Double targetX, targetZ;              // selected point (map coords)
    private String targetInfo = "";
    private Button tpButton, viewButton;
    private static boolean showSites = false;
    private volatile java.util.List<com.geoforge.mod.structure.StructureRarity.Site> sites = java.util.List.of();
    private String sitesFor;                      // view key the sites were fetched for
    private volatile boolean sitesBusy;
    private String sitesNote = "";

    public GeoMapScreen(GeoSettings settings) {
        super(Component.literal("World map"));
        this.settings = settings;
    }

    @Override
    protected void init() {
        mx0 = 8; my0 = 24; mw = width - 16; mh = height - 24 - 52;
        int by = height - 24, bw = Math.min(110, (width - 44) / 7);
        viewButton = addRenderableWidget(Button.builder(Component.literal("View: " + GeoCustomizeScreen.LAYER_NAMES[layer]), b -> {
            layer = (layer + (hasShiftDown() ? GeoCustomizeScreen.LAYERS.length - 1 : 1)) % GeoCustomizeScreen.LAYERS.length;
            b.setMessage(Component.literal("View: " + GeoCustomizeScreen.LAYER_NAMES[layer]));
            b.setTooltip(Tooltip.create(Component.literal(GeoCustomizeScreen.LAYER_TIPS[layer])));
            invalidate();
        }).bounds(8, by, bw, 20).tooltip(Tooltip.create(Component.literal(GeoCustomizeScreen.LAYER_TIPS[layer]))).build());
        addRenderableWidget(Button.builder(Component.literal("Center on me"), b -> { centerOnPlayer(); invalidate(); }).bounds(12 + bw, by, bw, 20).build());
        tpButton = addRenderableWidget(Button.builder(Component.literal("Teleport"), b -> teleport()).bounds(16 + 2 * bw, by, bw, 20)
                .tooltip(Tooltip.create(Component.literal("Teleport to the selected point (needs operator permission / cheats)"))).build());
        tpButton.active = targetX != null;
        addRenderableWidget(Button.builder(Component.literal(showSites ? "Sites: on" : "Sites: off"), b -> {
            showSites = !showSites;
            b.setMessage(Component.literal(showSites ? "Sites: on" : "Sites: off"));
            sitesFor = null;
        }).bounds(20 + 3 * bw, by, bw, 20).tooltip(Tooltip.create(Component.literal(
                "Show where structures spawn (singleplayer). Colors: settlements yellow, surface red, underground purple, water blue, sky white"))).build());
        addRenderableWidget(Button.builder(Component.literal("Structures..."), b -> minecraft.setScreen(new StructuresScreen(this, settings.structureSpacing())))
                .bounds(24 + 4 * bw, by, bw, 20).tooltip(Tooltip.create(Component.literal("Structure rarity per category"))).build());
        addRenderableWidget(Button.builder(Component.literal("Weather: " + weather.title), b -> {
            WeatherLayer[] all = WeatherLayer.values();
            weather = all[(weather.ordinal() + (hasShiftDown() ? all.length - 1 : 1)) % all.length];
            b.setMessage(Component.literal("Weather: " + weather.title));
            weatherShown = null;
            weatherDirty = true;
        }).bounds(28 + 5 * bw, by, bw, 20).tooltip(Tooltip.create(Component.literal(
                "The weather right now. Rain: cloud grey, rain blue, storms violet. Damp air: dry brown, damp blue"))).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose()).bounds(width - 8 - bw, by, bw, 20).build());
        if (model == null && ModelCache.isReady(settings)) model = ModelCache.get(settings);
        if (model != null && texScale == 0) centerOnPlayer();
        invalidate();
    }

    private void centerOnPlayer() {
        var p = Minecraft.getInstance().player;
        if (model == null || p == null) return;
        cx = model.toMapX(p.getX());
        cz = model.toMapZ(p.getZ());
    }

    private void invalidate() { dirty = weatherDirty = true; lastChange = System.currentTimeMillis(); }

    // ------------------------------------------------------------------ rendering job
    private void startRender() {
        final WorldModel m = model;
        if (m == null) return;
        final int id = gen.incrementAndGet();
        final int w = Math.max(16, mw), h = Math.max(16, mh);
        final double ccx = cx, ccz = cz;
        final double hs = m.hScale();
        // detail mode samples whole game blocks: snap the scale to a whole number of blocks per pixel
        final double sc = scale >= 256 ? scale : Math.max(1, Math.round(scale / hs)) * hs;
        final MapRender.Layer lay = GeoCustomizeScreen.LAYERS[layer];
        rendering = true;
        CompletableFuture.runAsync(() -> {
            int[] px = sc >= 256 ? renderMacro(m, lay, w, h, ccx, ccz, sc) : renderDetail(m, lay, w, h, ccx, ccz, sc, id);
            if (px == null || gen.get() != id) return;
            pendCx = ccx; pendCz = ccz; pendScale = sc;
            pending = px;
            texW = w; texH = h;
        }).whenComplete((v, t) -> { if (gen.get() == id) rendering = false; });
    }

    private static int[] renderMacro(WorldModel m, MapRender.Layer lay, int w, int h, double ccx, double ccz, double sc) {
        MacroL0 l0 = m.l0;
        Geology geo = new Geology(l0);
        int[] px = new int[w * h];
        float[] el = new float[w * h];
        IntStream.range(0, h).parallel().forEach(y -> {
            double[] tmp = new double[Geology.NF];
            for (int x = 0; x < w; x++) {
                double X = ccx + (x - w / 2.0) * sc, Z = ccz + (y - h / 2.0) * sc;
                if (X < 0 || Z < 0 || X > m.settings.mapWidth() || Z > m.settings.mapHeight()) { px[y * w + x] = 0xFF101010; el[y * w + x] = Float.NaN; continue; }
                double e = l0.elevation(X, Z);
                el[y * w + x] = (float) e;
                px[y * w + x] = MapRender.colorAt(l0, geo, lay, X, Z, e, sc, tmp);
            }
        });
        if (lay == MapRender.Layer.RELIEF || lay == MapRender.Layer.HEIGHT) hillshade(px, el, w, h, sc, 0.0035 * Math.max(1, sc / 256));
        // rivers & lakes from the hydrology model
        HydroL1 hy = m.hydro;
        int minW = (int) Math.max(6, sc / 40);
        int[][] r = hy.rivers.sortedEntries();
        for (int i = 0; i < r[0].length; i++) {
            if (HydroL1.width(r[1][i]) < minW) continue;
            int k = r[0][i];
            int x = (int) (((k % hy.w + 0.5) * hy.cellSize - ccx) / sc + w / 2.0), y = (int) (((k / hy.w + 0.5) * hy.cellSize - ccz) / sc + h / 2.0);
            if (x >= 0 && y >= 0 && x < w && y < h && lay != MapRender.Layer.HEIGHTMAP) px[y * w + x] = 0xFF3060E0;
        }
        return px;
    }

    private int[] renderDetail(WorldModel m, MapRender.Layer lay, int w, int h, double ccx, double ccz, double sc, int id) {
        int step = Math.max(1, (int) Math.round(sc / m.hScale()));
        int[] px = new int[w * h];
        float[] el = new float[w * h];
        Geology geo = new Geology(m.l0);
        int bw = (w + 15) / 16, bh = (h + 15) / 16;
        ThreadLocal<ColumnSampler> tl = ThreadLocal.withInitial(() -> new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX));
        IntStream.range(0, bw * bh).parallel().forEach(b -> {
            if (gen.get() != id) return;
            ColumnSampler cs = tl.get();
            double[] tmp = new double[Geology.NF];
            int bx = (b % bw) * 16, by = (b / bw) * 16;
            double X0 = ccx + (bx - w / 2.0) * sc, Z0 = ccz + (by - h / 2.0) * sc;
            cs.prepare(m.toGameX(X0), m.toGameZ(Z0), 16, step);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int ox = bx + x, oy = by + z;
                if (ox >= w || oy >= h) continue;
                int k = z * 16 + x;
                double e = cs.surfaceY[k] - 63;
                el[oy * w + ox] = (float) e;
                int c;
                if (lay == MapRender.Layer.HEIGHTMAP) c = MapRender.heightmapColor(e);
                else if (cs.waterY[k] != ColumnSampler.NO_WATER) c = cs.kind[k] == ColumnSampler.OCEAN ? 0xFF1F4F9A : 0xFF2A66D8;
                else if (cs.kind[k] == ColumnSampler.BEACH && (lay == MapRender.Layer.HEIGHT || lay == MapRender.Layer.RELIEF)) c = 0xFFE6D8A0;
                else c = MapRender.colorAt(m.l0, geo, lay, X0 + x * sc, Z0 + z * sc, e, sc, tmp);
                px[oy * w + ox] = c;
            }
        });
        if (gen.get() != id) return null;
        if (lay != MapRender.Layer.HEIGHTMAP) hillshade(px, el, w, h, step, 0.9);
        return px;
    }

    /** NW-lit hillshade from per-pixel elevations; k scales the slope response. */
    private static void hillshade(int[] px, float[] el, int w, int h, double step, double k) {
        for (int y = 1; y < h; y++) for (int x = 1; x < w; x++) {
            int o = y * w + x;
            float a = el[o], l = el[o - 1], u = el[o - w];
            if (Float.isNaN(a) || Float.isNaN(l) || Float.isNaN(u) || a <= 0) continue;
            double s = ((l - a) + (u - a)) / step * k;
            px[o] = MapRender.shade(px[o], Math.max(0.55, Math.min(1.45, 1.0 + s)));
        }
    }

    private void startWeather() {
        var level = Minecraft.getInstance().level;
        long now = System.currentTimeMillis();
        if (weather == WeatherLayer.OFF || weatherBusy || level == null || !weatherDirty && now - weatherAt < WEATHER_MS) return;
        final WorldModel m = model;
        final WeatherLayer kind = weather;
        final int w = Math.max(16, mw), h = Math.max(16, mh);
        final double ccx = cx, ccz = cz, sc = scale;
        weatherDirty = false; weatherAt = now; weatherBusy = true;
        CompletableFuture.runAsync(() -> {
            var air = com.geoforge.mod.api.GeoWeather.of(m);
            int[] px = kind.render(m, air, w, h, ccx, ccz, sc, com.geoforge.mod.api.GeoWeather.seconds(air, level));
            if (kind == weather) weatherReady = new WeatherPicture(px, w, h, ccx, ccz, sc);
        }).whenComplete((v, t) -> { weatherBusy = false; if (t != null) Geoforge.LOG.error("Weather on the map", t); });
    }

    private void drawWeather(GuiGraphics g) {
        WeatherPicture p = weatherReady;
        if (weather == WeatherLayer.OFF) return;
        if (p != null) {
            weatherReady = null;
            weatherTex = show(weatherTex, WEATHER_TEX, p.px, p.w, p.h);
            weatherShown = p;
        }
        p = weatherShown;
        if (p == null) return;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        blit(g, WEATHER_TEX, p.w, p.h, p.cx, p.cz, p.scale);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }

    /** Draws a finished picture moved to the current view, so panning and zooming answer at once. */
    private void blit(GuiGraphics g, ResourceLocation id, int w, int h, double pcx, double pcz, double pscale) {
        double ratio = pscale / scale;
        int dw = (int) Math.round(w * ratio), dh = (int) Math.round(h * ratio);
        int dx = (int) Math.round(mx0 + mw / 2.0 + (pcx - cx) / scale - dw / 2.0);
        int dy = (int) Math.round(my0 + mh / 2.0 + (pcz - cz) / scale - dh / 2.0);
        g.blit(id, dx, dy, dw, dh, 0, 0, w, h, w, h);
    }

    private static DynamicTexture show(DynamicTexture t, ResourceLocation id, int[] p, int w, int h) {
        if (t == null || t.getPixels() == null || t.getPixels().getWidth() != w || t.getPixels().getHeight() != h) {
            if (t != null) t.close();
            t = new DynamicTexture(w, h, false);
            Minecraft.getInstance().getTextureManager().register(id, t);
        }
        NativeImage img = t.getPixels();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = p[y * w + x];
            img.setPixelRGBA(x, y, (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16));
        }
        t.upload();
        return t;
    }

    private void upload() {
        int[] p = pending;
        if (p == null) return;
        pending = null;
        tex = show(tex, TEX, p, texW, texH);
        texCx = pendCx; texCz = pendCz; texScale = pendScale;
    }

    @Override
    public void tick() {
        if (model == null && ModelCache.isReady(settings)) { model = ModelCache.get(settings); centerOnPlayer(); invalidate(); }
        if (dirty && model != null && System.currentTimeMillis() - lastChange > 120) { dirty = false; startRender(); }
        if (model != null && System.currentTimeMillis() - lastChange > 120) startWeather();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        upload();
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.fill(mx0 - 1, my0 - 1, mx0 + mw + 1, my0 + mh + 1, 0xFF000000);
        if (model == null) {
            g.drawCenteredString(font, String.format("Building planet model: %s %d%%", ModelCache.stage, (int) (ModelCache.progress * 100)),
                    mx0 + mw / 2, my0 + mh / 2, 0xFFFFA0);
            return;
        }
        g.enableScissor(mx0, my0, mx0 + mw, my0 + mh);
        if (tex != null && texScale > 0) blit(g, TEX, texW, texH, texCx, texCz, texScale);
        drawWeather(g);
        if (showSites) drawSites(g, mouseX, mouseY);
        // markers: spawn (game 0,0) and player
        marker(g, model.toMapX(0), model.toMapZ(0), 0xFFFFFF00);
        var p = Minecraft.getInstance().player;
        if (p != null) marker(g, model.toMapX(p.getX()), model.toMapZ(p.getZ()), 0xFFFF3030);
        if (targetX != null) marker(g, targetX, targetZ, 0xFF30FFFF);
        g.disableScissor();
        // texts
        int ty = my0 + mh + 4;
        String scaleTxt = scale >= 1 ? String.format("%.0f blocks/px", scale) : String.format("%.1f px/block", 1 / scale);
        g.drawString(font, scaleTxt + (rendering ? "  (rendering...)" : ""), mx0, ty, 0xA0A0A0);
        if (mouseX >= mx0 && mouseY >= my0 && mouseX < mx0 + mw && mouseY < my0 + mh) {
            double X = toMapX(mouseX), Z = toMapZ(mouseY);
            g.drawString(font, String.format("cursor: x %d  z %d", model.toGameX(X), model.toGameZ(Z)), mx0 + 130, ty, 0xFFFFA0);
        }
        if (targetX != null) g.drawString(font, targetInfo, mx0, ty + 11, 0x80FFFF);
        String date = p == null ? null : com.geoforge.mod.api.GeoCalendar.text(p.level(), p.getZ());
        if (date != null) g.drawString(font, date, mx0 + mw - font.width(date), ty + 11, 0xA0A0A0);
        if (showSites && !sitesNote.isEmpty()) g.drawString(font, sitesNote, mx0 + mw - font.width(sitesNote), ty, 0xC0C0C0);
    }

    // ------------------------------------------------------------------ structure sites (singleplayer preview)
    private void drawSites(GuiGraphics g, int mouseX, int mouseY) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) { sitesNote = "Structure sites: singleplayer only"; return; }
        double hw = mw / 2.0 * scale, hh = mh / 2.0 * scale;
        int x0 = model.toGameX(cx - hw), x1 = model.toGameX(cx + hw), z0 = model.toGameZ(cz - hh), z1 = model.toGameZ(cz + hh);
        if ((long) (x1 - x0) * (z1 - z0) > 60_000L * 60_000L) { sitesNote = "Zoom in to see structure sites"; sites = java.util.List.of(); sitesFor = null; return; }
        String key = (x0 >> 9) + "," + (z0 >> 9) + "," + (x1 >> 9) + "," + (z1 >> 9);
        if (!key.equals(sitesFor) && !sitesBusy && System.currentTimeMillis() - lastChange > 250) {
            sitesFor = key;
            sitesBusy = true;
            sitesNote = "Finding structure sites...";
            final int fx0 = x0, fx1 = x1, fz0 = z0, fz1 = z1;
            ServerLevel level = server.overworld();
            CompletableFuture.runAsync(() -> {                  // never on the server thread: a wide view takes seconds, and the world stands still
                try {
                    long t = System.nanoTime();
                    sites = com.geoforge.mod.structure.StructureRarity.sites(level, fx0, fz0, fx1, fz1, 4000);
                    sitesNote = sites.size() + " structure sites in view" + (sites.size() >= 4000 ? " (capped)" : "");
                    Geoforge.LOG.info("Geoforge map: {} structure sites in {} ms", sites.size(), (System.nanoTime() - t) / 1_000_000);
                } catch (RuntimeException e) {
                    Geoforge.LOG.warn("Geoforge map: could not list structure sites", e);
                    sitesNote = "Structure sites unavailable";
                } finally { sitesBusy = false; }
            });
        }
        String hover = null;
        for (var st : sites) {
            int sx = (int) Math.round(mx0 + mw / 2.0 + (model.toMapX(st.x()) - cx) / scale);
            int sy = (int) Math.round(my0 + mh / 2.0 + (model.toMapZ(st.z()) - cz) / scale);
            g.fill(sx - 2, sy - 2, sx + 3, sy + 3, 0xFF000000);
            g.fill(sx - 1, sy - 1, sx + 2, sy + 2, st.category().color);
            if (Math.abs(mouseX - sx) <= 3 && Math.abs(mouseY - sy) <= 3) hover = st.id() + String.format("  (x %d, z %d)", st.x(), st.z());
        }
        if (hover != null) g.renderTooltip(font, Component.literal(hover), mouseX, mouseY);
    }

    private void marker(GuiGraphics g, double X, double Z, int col) {
        int sx = (int) Math.round(mx0 + mw / 2.0 + (X - cx) / scale), sy = (int) Math.round(my0 + mh / 2.0 + (Z - cz) / scale);
        g.fill(sx - 3, sy, sx + 4, sy + 1, col);
        g.fill(sx, sy - 3, sx + 1, sy + 4, col);
    }

    private double toMapX(double sx) { return cx + (sx - (mx0 + mw / 2.0)) * scale; }
    private double toMapZ(double sy) { return cz + (sy - (my0 + mh / 2.0)) * scale; }

    // ------------------------------------------------------------------ input
    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (inMap(x, y) && button == 0) { pressX = x; pressY = y; dragging = false; return true; }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button == 0 && inMap(pressX, pressY) && model != null) {
            if (Math.abs(x - pressX) + Math.abs(y - pressY) > 3) dragging = true;
            if (dragging) { cx -= dx * scale; cz -= dy * scale; invalidate(); }
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button == 0 && inMap(pressX, pressY) && !dragging && model != null && inMap(x, y)) { select(toMapX(x), toMapZ(y)); return true; }
        dragging = false;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (!inMap(x, y) || model == null) return super.mouseScrolled(x, y, sx, sy);
        double X = toMapX(x), Z = toMapZ(y);
        scale = Math.max(0.25, Math.min(16384, scale * Math.pow(0.8, sy)));
        savedScale = scale;
        // keep the point under the cursor fixed
        cx = X - (x - (mx0 + mw / 2.0)) * scale;
        cz = Z - (y - (my0 + mh / 2.0)) * scale;
        invalidate();
        return true;
    }

    private boolean inMap(double x, double y) { return x >= mx0 && y >= my0 && x < mx0 + mw && y < my0 + mh; }

    private void select(double X, double Z) {
        targetX = X; targetZ = Z;
        tpButton.active = true;
        int gx = model.toGameX(X), gz = model.toGameZ(Z);
        ColumnSampler cs = new ColumnSampler(model, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX);
        cs.prepare(gx, gz, 1, 1);
        int y = cs.surfaceY[0];
        BiomeClassifier cl = new BiomeClassifier(model);
        BiomeClassifier.Result r = new BiomeClassifier.Result();
        cl.classify(gx, gz, y, cs.kind[0], r);
        String biome = "";
        var lvl = Minecraft.getInstance().level;
        if (lvl != null && lvl.hasChunkAt(new BlockPos(gx, y, gz)))
            biome = "  " + lvl.getBiome(new BlockPos(gx, y, gz)).unwrapKey().map(k -> k.location().toString()).orElse("");
        String water = cs.waterY[0] != ColumnSampler.NO_WATER ? " (water to y " + cs.waterY[0] + ")" : "";
        targetInfo = String.format("target: x %d  z %d  surface y %d%s  |  %s, %.1fC, humidity %.2f%s", gx, gz, y, water,
                BiomeClassifier.NAMES[r.terrain], r.temp, r.hum, biome);
    }

    private void teleport() {
        if (targetX == null) return;
        ClientPlayNetworking.send(new GeoNetwork.Teleport(model.toGameX(targetX), model.toGameZ(targetZ)));
        onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        gen.incrementAndGet();
        if (tex != null) { tex.close(); tex = null; }
        if (weatherTex != null) { weatherTex.close(); weatherTex = null; }
        weatherReady = weatherShown = null;
    }
}
