package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;

/**
 * The state of the air at any place and time: a pure function of the planet (its seed) and the clock, so the server and every client agree without a message. It says how warm, damp and
 * restless the air is and whether it rains, never how the sky looks. From present conditions only, no forecast. Everything is smooth in place and time.
 * Design: docs/superpowers/specs/2026-12-25-weather-and-atmosphere-design.md, section 5. Doc: docs/files/Weather.md
 */
public final class Weather {
    /** What {@link #at} writes, in this order; the same as Halcyon's WeatherSource. */
    public static final int
            /** degC near the ground, now */ TEMPERATURE = 0,
            /** degC, never above the temperature */ DEW_POINT = 1,
            /** relative humidity at the height of low, middle and high cloud, 0 to 1 */ HUMIDITY_LOW = 2, HUMIDITY_MID = 3, HUMIDITY_HIGH = 4,
            /** -1 sinking to 1 rising */ RISING = 5,
            /** how much taller a rising parcel would grow, 0 to 1 */ INSTABILITY = 6, STORM = 7,
            /** a warm layer above that holds rising air down: real metres above the ground, 0 to 1 */ LID_HEIGHT = 8, LID_STRENGTH = 9,
            /** the wind one feels, blocks a second, near the ground and high up */ WIND_X = 10, WIND_Z = 11, WIND_HIGH_X = 12, WIND_HIGH_Z = 13,
            /** the steady wind that carries patterns: it changes with the place only, so a pattern never tears */ CARRY_X = 14, CARRY_Z = 15, CARRY_HIGH_X = 16, CARRY_HIGH_Z = 17,
            /** rain, or snow where it is cold, 0 to 1 */ RAIN = 18,
            /** height the temperature is meant for, y: the mean of the land around; 0.052 degC colder per block above it */ GROUND = 19,
            /** share of open water around, 0 to 1 */ WATER = 20,
            /** how much of the land plants cover, 0 to 1 */ PLANTS = 21,
            /** height of the low land within 8,000 blocks, y: clouds hang over it, so mountains reach through them */ LOWLAND = 22,
            /** degC of open water: it hardly notices the day */ WATER_TEMPERATURE = 23,
            /** degC by which air that cooled at the ground and ran into hollows is colder than TEMPERATURE: clear, calm nights until the sun has warmed the land */ CHILL = 24,
            /** degC by which the air between plants is nearer to its dew point than TEMPERATURE says: their shade, and what they breathe out by day, kept under them on still evenings and mornings */ BREATH = 25,
            /** what is in the water at a place, 0 to 1 each ({@link WaterBody}): earth that clouds it, small plants that turn it green, brown clear peat */ DIRT = 26, ALGAE = 27, PEAT = 28;
    public static final int VALUES = 29;

    /** Half the way over which slopes and coasts are felt, blocks. */
    /** Wind of the steady kind, blocks a second, from which the open sea has a full gale: thunder and a wind a fifth stronger (the user's wish, 2026-12-30: the worst storms at sea have lightning). */
    private static final double GALE = 15.3;
    private static final double SLOPE = 3000, COAST = 1000;
    /** Damp air of a front arrives high up first: how far it leans forward, blocks. */
    private static final double LEAN_MID = 5000, LEAN_HIGH = 12_000;

    /** degC between a hollow and the air above it at the end of a clear, still night. */
    private static final double MOST_CHILL = 6;
    /** The same between plants that cover all of the land, on a still, warm evening. */
    private static final double MOST_BREATH = 5;

    private final WorldModel model;
    private final WeatherPattern pattern;
    private final double stepsPerSecond;

    public Weather(WorldModel model) {
        this.model = model;
        pattern = new WeatherPattern(model.settings.seed());
        stepsPerSecond = 20.0 * Calendar.DAY_TICKS / GeoSettings.dayLength(model.settings.dayMinutes());
    }

    /** The weather's clock: real seconds at the world's normal pace since its day 0. A slept night moves it on. */
    public double seconds(long dayTime) { return dayTime / stepsPerSecond; }

    /** What all places on one line from west to east share at one time, and the river cells last looked up: neighbours need the same ones. Of one thread. */
    private final class Line {
        final double gz, z, warm, cooled, breathed, a, u, v, high, ux, uz, tropics, polar, coast;
        final long steps;
        final WeatherPattern.Drift systems, cells;
        final long[] at = new long[256];
        final double[] wet = new double[256];

        Line(double gz, double seconds) {
            this.gz = gz;
            z = model.toMapZ(gz);
            coast = COAST * model.hScale();
            double t = seconds * stepsPerSecond, days = t / Calendar.DAY_TICKS;
            steps = (long) Math.floor(t);
            warm = AirPhysics.dayWave((days - Math.floor(days)) * 24 + 6);    // 1 at 15 o'clock, -1 at 3
            cooled = AirPhysics.cooled((days - Math.floor(days)) * 24 + 6);
            breathed = AirPhysics.breathed((days - Math.floor(days)) * 24 + 6);
            double lat = model.l0.latitude(z), u, v;
            a = Math.abs(lat);
            // the steady wind of the latitude: trades, westerlies, polar easterlies, and the jet above them
            if (a < 30) { u = -6 * (1 - a / 30 * (a / 30)); v = 1.2 * Math.sin(Math.PI * a / 30); }
            else if (a < 60) { u = 9 * Math.sin(Math.PI * (a - 30) / 30); v = -0.8 * Math.sin(Math.PI * (a - 30) / 30); }
            else { double k = Math.PI * Math.min(1, (a - 60) / 30); u = -4 * Math.sin(k); v = 0.6 * Math.sin(k); }
            u += 2;                                                           // so the border between trades and westerlies moves, too
            if (lat < 0) v = -v;
            double jet = (a - 40) / 16, pace = Math.max(Math.hypot(u, v), 1);
            high = 14 * Math.exp(-jet * jet) + 3 - 5 * Math.max(0, 1 - a / 20);
            ux = u / pace;
            uz = v / pace;
            this.u = u;
            this.v = v;
            tropics = smoothstep(12, 20, a) * (1 - smoothstep(32, 40, a));
            polar = 0.6 * smoothstep(55, 70, a);
            systems = pattern.systems(u, v, seconds);
            cells = pattern.cells(u, v, seconds);
            java.util.Arrays.fill(at, Long.MIN_VALUE);
        }

        /** Share of lake and wide river in a cell of the grid of rivers. */
        double cell(HydroL1 hy, int i, int j) {
            long key = (long) j << 32 | i & 0xFFFFFFFFL;
            int slot = (j & 7) << 5 | i & 31;
            if (at[slot] == key) return wet[slot];
            int r;
            at[slot] = key;
            return wet[slot] = hy.lake(i, j) >= 0 ? 1 : (r = hy.river(i, j)) == 0 ? 0 : Math.min(1, HydroL1.width(r) / (double) hy.cellSize);
        }

        /** The same at a place on the map, smooth between the cells. */
        double fresh(double x, double z) {
            HydroL1 hy = model.hydro;
            if (hy == null) return 0;
            double cx = x / hy.cellSize - 0.5, cz = z / hy.cellSize - 0.5;
            int i = (int) Math.floor(cx), j = (int) Math.floor(cz);
            double fx = cx - i, fz = cz - j;
            return (cell(hy, i, j) * (1 - fx) + cell(hy, i + 1, j) * fx) * (1 - fz) + (cell(hy, i, j + 1) * (1 - fx) + cell(hy, i + 1, j + 1) * fx) * fz;
        }
    }

    /** Writes {@link #VALUES} numbers from out[from] on. gx, gz: blocks. Any thread. */
    public void at(double gx, double gz, double seconds, float[] out, int from) { at(new Line(gz, seconds), gx, out, from); }

    /** The same for a square of across x across places, step blocks apart, row by row from (x0, z0) on: cheaper than one by one. */
    public void fill(double seconds, double x0, double z0, double step, int across, float[] out) {
        for (int z = 0; z < across; z++) row(seconds, x0, z0 + z * step, step, across, out, z * across * VALUES);
    }

    /** One such row. */
    public void row(double seconds, double x0, double gz, double step, int across, float[] out, int from) {
        Line line = new Line(gz, seconds);
        for (int x = 0; x < across; x++) at(line, x0 + x * step, out, from + x * VALUES);
    }

    private void at(Line line, double gx, float[] out, int from) {
        MacroL0 l0 = model.l0;
        double gz = line.gz, x = model.toMapX(gx), z = line.z, scale = model.hScale(), warm = line.warm, u = line.u, v = line.v, high = line.high, ux = line.ux, uz = line.uz;
        double climate = clamp01(l0.humidity(x, z));

        double s = line.systems.at(gx, gz), c = line.cells.at(gx, gz), n = pattern.rank(s, c);
        // the nine places around: how high the land lies (air does not feel a single cliff), how much is water, and on which side the land is
        double elev = 0, water = 0, landX = 0, landZ = 0, here = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            double px = x + dx * line.coast, pz = z + dz * line.coast, h = l0.elevation(px, pz), land = smoothstep(-6, 6, h);
            if (dx == 0 && dz == 0) here = h;
            elev += Math.max(0, h) * ((dx == 0 ? 2 : 1) * (dz == 0 ? 2 : 1) * 0.0625);
            water += 1 - land + (land > 0 ? land * line.fresh(px, pz) : 0);
            landX += dx * land;
            landZ += dz * land;
        }
        water /= 9;
        double yearMean = l0.temperature(x, z, elev);
        double plants = (1 - water) * smoothstep(7, 12, l0.warmestMonth(x, z, yearMean)) * smoothstep(0.15, 0.65, climate);
        double mean = model.settings.seasons() ? l0.temperature(x, z, elev, line.steps) : yearMean;
        double swing = AirPhysics.swing(climate) * warm * (1 - 0.7 * water);

        // wind against a slope lifts the air, behind the mountain it sinks
        double up = Math.max(0, l0.elevation(x + ux * SLOPE * scale, z + uz * SLOPE * scale)) - Math.max(0, l0.elevation(x - ux * SLOPE * scale, z - uz * SLOPE * scale));
        double lift = Math.max(-1, Math.min(1, up / 150));

        // rain falls here for the wettest share p of the time
        double p = Math.min(0.6, (0.02 + 0.45 * climate * Math.sqrt(climate)) * (1 + 0.65 * lift)), wet = n - (1 - p);
        double damp = 0.35 + 0.5 * climate + 0.2 * (n - 0.5) + 0.08 * water + 0.04 * plants + 0.15 * smoothstep(0, 0.2, wet);
        double dew = AirPhysics.dewPoint(mean, Math.min(damp, 0.97));
        double instability = smoothstep(6, 22, dew) * (0.4 + 0.6 * smoothstep(0.4, 0.9, c)) * (1 - 0.5 * water) * (0.75 + 0.25 * warm);
        double storm = smoothstep(0.4, 0.9, instability) * smoothstep(0.70, 0.92, c) * smoothstep(0.3, 0.6, s);
        // the worst weather of the open sea needs no heat: where a deep low blows hardest, thunder stands in its thickest cells, and the wind is stronger still
        double gust = 0.6 + 0.8 * s, gale = smoothstep(0.7, 1, water) * smoothstep(GALE - 1.6, GALE, Math.hypot(u, v) * gust), squall = gale * clamp01((c - 0.3) / 0.65);
        storm = Math.max(storm, squall);
        instability = Math.max(instability, 0.75 * squall);
        double shower = wet <= 0 ? 0 : Math.pow(Math.min(1, wet / Math.max(p, 0.06)), 1.4), rain = shower + (1 - shower) * 0.8 * clamp01((storm - 0.4) / 0.6);
        // the deck closes before the first drop falls: this is what "no rain without cloud" rests on
        double closed = Math.max(smoothstep(-0.4, 0, wet), smoothstep(0, 0.4, storm)), low = Math.max(clamp01(1 + 1.2 * (1 + 1.5 * (1 - smoothstep(0.1, 0.4, climate))) * (wet + 0.02 + 0.06 * smoothstep(0.1, 0.4, climate))), smoothstep(0, 0.4, storm));

        double subtropics = line.tropics * (1 - 0.6 * s);
        // land the sun has warmed lifts the air above it, and holds it down once it has cooled
        double rising = 0.5 * (2 * s - 1) + 0.5 * lift + (warm > 0 ? 0.8 : 0.5) * warm * (1 - water) - 0.3 * subtropics;
        rising = Math.max(clamp(rising), -1 + 1.2 * closed + 0.6 * rain);
        double mid = aloft(line, climate, gx - ux * LEAN_MID, gz - uz * LEAN_MID, storm), top = aloft(line, climate, gx - ux * LEAN_HIGH, gz - uz * LEAN_HIGH, storm);

        // felt wind: stronger in a low, and by day from the sea to the land
        gust *= 1 + 0.2 * gale;
        double breeze = 5 * (warm > 0 ? warm : 0.5 * warm);
        double wx = u * gust + breeze * landX / 3, wz = v * gust + breeze * landZ / 3;

        // what holds rising air down: sinking air of the subtropics, cool sea, clear calm nights, polar air
        double sea = water * (1 - smoothstep(12, 24, mean)), polar = line.polar;
        double night = Math.max(0, -warm) * (1 - smoothstep(0, 1, low)) * (1 - smoothstep(4, 9, Math.sqrt(wx * wx + wz * wz)));
        double sum = subtropics + sea + night + polar + 0.15;

        double now = mean + swing * (1 - 0.5 * rain) - 2 * rain;
        out[from + TEMPERATURE] = (float) now;
        out[from + DEW_POINT] = (float) Math.min(dew, now);
        out[from + HUMIDITY_LOW] = (float) low;
        out[from + HUMIDITY_MID] = (float) mid;
        out[from + HUMIDITY_HIGH] = (float) top;
        out[from + RISING] = (float) rising;
        out[from + INSTABILITY] = (float) instability;
        out[from + STORM] = (float) storm;
        out[from + LID_HEIGHT] = (float) ((1800 * subtropics + 700 * sea + 250 * night + 900 * polar + 270) / sum);
        out[from + LID_STRENGTH] = (float) (Math.min(1, Math.max(Math.max(subtropics, sea), Math.max(night, polar))) * (1 - instability) * (1 - rain));
        out[from + WIND_X] = (float) wx;
        out[from + WIND_Z] = (float) wz;
        out[from + WIND_HIGH_X] = (float) (high * (0.8 + 0.4 * s));
        out[from + WIND_HIGH_Z] = (float) (0.3 * v * (0.8 + 0.4 * s));
        out[from + CARRY_X] = (float) u;
        out[from + CARRY_Z] = (float) v;
        out[from + CARRY_HIGH_X] = (float) high;
        out[from + CARRY_HIGH_Z] = (float) (0.3 * v);
        out[from + RAIN] = (float) rain;
        out[from + GROUND] = (float) (ColumnSampler.SEA_Y + elev);
        out[from + WATER] = (float) water;
        out[from + PLANTS] = (float) plants;
        out[from + LOWLAND] = (float) (ColumnSampler.SEA_Y + l0.lowland(x, z));
        out[from + WATER_TEMPERATURE] = (float) (mean + 0.1 * AirPhysics.swing(climate) * warm);
        out[from + CHILL] = (float) (MOST_CHILL * line.cooled * (1 - smoothstep(0.65, 1, low)) * (1 - smoothstep(6, 16, Math.sqrt(wx * wx + wz * wz))) * (1 - water));
        out[from + BREATH] = (float) (MOST_BREATH * plants * smoothstep(0, 18, mean) * line.breathed * (1 - 0.7 * smoothstep(5, 14, Math.sqrt(wx * wx + wz * wz))));
        WaterBody.of(climate, mean, here, elev, rain, Math.sqrt(wx * wx + wz * wz), out, from + DIRT);
    }

    private double aloft(Line line, double climate, double gx, double gz, double storm) {
        double h = clamp01(0.25 + 0.45 * climate + 0.6 * (line.systems.at(gx, gz) - 0.5));
        return h + (1 - h) * storm;
    }

    private static double clamp(double x) { return x < -1 ? -1 : x > 1 ? 1 : x; }
    private static double clamp01(double x) { return x < 0 ? 0 : x > 1 ? 1 : x; }
    private static double smoothstep(double a, double b, double x) { double t = clamp01((x - a) / (b - a)); return t * t * (3 - 2 * t); }
}
