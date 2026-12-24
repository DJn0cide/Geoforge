package com.geoforge.mod.world;

import com.geoforge.core.model.Calendar;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.api.GeoClimate;
import com.mojang.serialization.Codec;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/** Debug (-Pselftest=1,0,0 -Pseasons): the date, the temperature through the year and Vinery's wine, against what they should be. */
final class SeasonCheck {
    private SeasonCheck() {}

    static void run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        long before = level.getDayTime();
        try {
            climate(server, level);
            Geoforge.LOG.info("SELFTEST seasons: climate OK");
            wine(server, level);
            Geoforge.LOG.info("SELFTEST seasons OK");
        } catch (Throwable t) {
            Geoforge.LOG.error("SELFTEST seasons FAILED: {}", t.toString(), t);
        } finally {
            level.setDayTime(before);
        }
    }

    static void check(boolean ok, String what) { if (!ok) throw new IllegalStateException(what); }
    static void near(double want, double got, double by, String what) { check(Math.abs(want - got) <= by, what + ": " + got + ", expected " + want); }

    static void date(MinecraftServer server, long day) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "geoforge date set " + day);
        check(GeoCalendar.day(server.overworld()) == day, "date set " + day);
    }

    private static void climate(MinecraftServer server, ServerLevel level) {
        GeoChunkGenerator g = (GeoChunkGenerator) level.getChunkSource().getGenerator();
        WorldModel m = g.model();
        check(GeoCalendar.seasonsOn(level), "seasons are on");
        int equator = m.toGameZ(m.settings.mapHeight() / 2.0);
        double[] zs = {0, 2.0 * equator};                    // spawn and its mirror image south or north of the equator
        level.setDayTime(9000);
        date(server, 50);
        check(level.getDayTime() == 50 * 24000L + 9000, "date set keeps the hour");
        for (int day : new int[]{20, 50}) {
            date(server, day);
            for (double z : zs) {
                GeoClimate.Sample s = GeoClimate.at(level, 0, 100, z);
                double swing = m.l0.seasonalSwing(m.toMapX(0), m.toMapZ(z)), moved = s.temperature() - s.yearlyMean();
                near((day == 20 ? 1 : -1) * swing, moved, Math.abs(swing) * 0.01 + 0.05, "swing on day " + day);
                Geoforge.LOG.info(String.format("SELFTEST seasons z %.0f: mean %.1f, day %d %.1f, %s", z, s.yearlyMean(), day, s.temperature(), GeoCalendar.text(level, z)));
            }
            check(GeoCalendar.season(level, zs[0]).ordinal() == (GeoCalendar.season(level, zs[1]).ordinal() + 2) % 4, "opposite seasons");
        }
        GeoClimate.Sample a = GeoClimate.at(level, 0, 100, 0);
        date(server, 20);
        near(a.yearlyMean(), GeoClimate.at(level, 0, 100, 0).yearlyMean(), 0, "the yearly mean stays");
        var on = GeoCalendar.server;
        double[] ns = new double[2];
        for (int round = 0; round < 6; round++) {
            GeoCalendar.server = on.withSeasons(round % 2 == 0);
            long t = System.nanoTime();
            double sum = 0;
            for (int i = 0; i < 1_000_000; i++) sum += GeoClimate.at(level, i & 1023, 100, i >> 10).temperature();
            if (sum != 0.5) ns[round % 2] = (System.nanoTime() - t) / 1e6;
        }
        GeoCalendar.server = on;
        Geoforge.LOG.info(String.format("SELFTEST seasons cost: %.0f ns a call with seasons, %.0f without", ns[0], ns[1]));
    }

    /** Vinery by reflection: it is not there when this is compiled. */
    private static void wine(MinecraftServer server, ServerLevel level) throws Exception {
        if (!FabricLoader.getInstance().isModLoaded("vinery")) { Geoforge.LOG.info("SELFTEST seasons: no Vinery, wine skipped"); return; }
        Class<?> years = Class.forName("net.satisfy.vinery.core.wine.WineYears"), comp = Class.forName("net.satisfy.vinery.core.component.WineYearComponent");
        ItemStack bottle = BuiltInRegistries.ITEM.stream().filter(i -> i.getClass().getName().equals("net.satisfy.vinery.core.item.DrinkBlockItem")).findFirst().orElseThrow().getDefaultInstance();
        date(server, 0);
        call(years, "setWineYear", bottle, level);
        final int start = 1000;
        int first = (int) call(years, "getEffectLevel", bottle, level), most = 0;
        Object made = component(bottle, comp);
        most = (int) comp.getMethod("maxLevel").invoke(made);
        int cap = (int) comp.getMethod("maxDuration").invoke(made);
        Geoforge.LOG.info("SELFTEST seasons wine: {} made as {}", bottle, made);
        for (int[] w : new int[][]{{59, 0}, {60, 1}, {240, 4}, {300, 5}}) {
            date(server, w[0]);
            check((int) call(years, "getWineAgeYears", bottle, level) == w[1], "wine's years on day " + w[0] + ": " + call(years, "getWineAgeYears", bottle, level));
            check((int) call(years, "getEffectLevel", bottle, level) == Math.min(most, first + w[1]), "wine's level on day " + w[0]);
            near(Math.min(cap, start + w[1] * 6 * 200), (int) call(years, "getEffectDuration", bottle, level, start), 0, "wine's effect on day " + w[0]);
        }
        // a bottle from before the seasons, saved and read twice
        Object old = comp.getConstructors()[0].newInstance(0, 24, 6, 0, 200, cap, most, 0, -1, 0, 100);
        @SuppressWarnings("unchecked") Codec<Object> codec = (Codec<Object>) comp.getField("CODEC").get(null);
        for (int i = 0; i < 3; i++) {
            check((int) comp.getMethod("durationPerYear").invoke(old) == 1200, "an old bottle, saved " + i + " times: " + old);
            old = codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, old).getOrThrow()).getOrThrow();
        }
        Object raw = comp.getConstructors()[0].newInstance(0, 24, 6, 0, 200, cap, most, 0, -1, 0, 100);
        var on = GeoCalendar.server;
        GeoCalendar.server = on.withSeasons(false);
        try { check((int) comp.getMethod("daysPerYear").invoke(raw) == 24, "seasons off: Vinery's own year"); } finally { GeoCalendar.server = on; }
        date(server, 150);
        call(years, "setWineYear", bottle, level);
        date(server, 0);                                    // as /time set day does
        check((int) call(years, "getWineAgeDays", bottle, level) == 0, "no negative age");
    }

    private static Object component(ItemStack s, Class<?> type) {
        for (var c : s.getComponents()) if (type.isInstance(c.value())) return c.value();
        throw new IllegalStateException("the bottle has no year");
    }

    private static Object call(Class<?> c, String name, Object... args) throws Exception {
        for (var m : c.getMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(null, args);
        throw new NoSuchMethodException(name);
    }
}
