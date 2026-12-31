package com.geoforge.core;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.AirPhysics;
import com.geoforge.core.model.Calendar;
import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.geoforge.core.model.Weather.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The conditions follow the climate, never rain from open sky, and never jump. */
class WeatherTest {
    static WorldModel model;
    static Weather weather;
    /** From the least to the most a value can be: changes are measured against it. */
    static final float[] RANGE = new float[VALUES];

    @BeforeAll
    static void build() {
        model = WorldModel.build(GeoSettings.defaults(424242L).withMapSize(1_600_000, 800_000), null);
        weather = new Weather(model);
        java.util.Arrays.fill(RANGE, 1);
        RANGE[TEMPERATURE] = RANGE[DEW_POINT] = RANGE[WATER_TEMPERATURE] = 60;
        RANGE[CHILL] = 6;
        RANGE[RISING] = 2;
        RANGE[LID_HEIGHT] = 2000;
        for (int i = WIND_X; i <= CARRY_HIGH_Z; i++) RANGE[i] = 30;
        RANGE[GROUND] = RANGE[LOWLAND] = 1000;
    }

    /** A random place of the planet, in game blocks; land only when asked. */
    private static double[] place(Hash.Rng r, boolean land) {
        while (true) {
            double mx = r.range(0, model.settings.mapWidth()), mz = r.range(0.03, 0.97) * model.settings.mapHeight();
            if (!land || model.l0.elevation(mx, mz) > 5) return new double[]{(mx - model.spawnX) / model.hScale(), (mz - model.spawnZ) / model.hScale()};
        }
    }
    private static double climateHumidity(double[] p) { return model.l0.humidity(model.toMapX(p[0]), model.toMapZ(p[1])); }
    private static float[] at(double[] p, double seconds) { float[] v = new float[VALUES]; weather.at(p[0], p[1], seconds, v, 0); return v; }

    /** The game asks by the block and often: a cell answers for all its blocks, for a while, with what the weather says at its middle. */
    @Test
    void rainCellsSayWhatTheWeatherSays() {
        com.geoforge.core.model.RainCells cells = new com.geoforge.core.model.RainCells(weather);
        Hash.Rng r = new Hash.Rng(9);
        int wet = 0;
        for (int i = 0; i < 400; i++) {
            double[] p = place(r, true);
            int x = (int) Math.floor(p[0]), z = (int) Math.floor(p[1]);
            double s = r.range(0, 200_000), turn = Math.floor(s / 10) * 10;
            int mx = Math.floorDiv(x, 64) * 64 + 32, mz = Math.floorDiv(z, 64) * 64 + 32;
            float[] v = at(new double[]{mx, mz}, turn);
            assertEquals(v[RAIN], cells.rain(x, z, s));
            assertEquals(v[STORM], cells.storm(x, z, s));
            assertEquals(v[RAIN], cells.rain(mx - 32, mz + 31, turn + 9.9), "the whole cell, the whole turn");
            float later = at(new double[]{mx, mz}, turn + 1200)[RAIN];
            assertEquals(later, cells.rain(x, z, turn + 1200), "asked anew when its turn is over");
            if (v[RAIN] > 0.1) wet++;
        }
        assertTrue(wet > 8 && wet < 200, "rain at some places and not at most: " + wet);
    }

    /** Clear far out, green and brown by climate on land; no sudden change (smoothInPlace and smoothInTime have these numbers, too). */
    @Test
    void waterByPlace() {
        Hash.Rng r = new Hash.Rng(17);
        double[][] sum = new double[4][4];
        for (int k = 0; k < 60_000; k++) {
            double[] p = place(r, false);
            double e = model.l0.elevation(model.toMapX(p[0]), model.toMapZ(p[1])), h = climateHumidity(p);
            float[] v = at(p, r.range(0, 1e7));
            for (int i = DIRT; i <= PEAT; i++) assertTrue(v[i] >= 0 && v[i] <= 1);
            int c = e < -200 ? 0 : e > 5 && h < 0.2 ? 1 : e > 5 && v[GROUND] < 63 + 12 && h > 0.75 && v[TEMPERATURE] > 10 ? 2 : e > 5 && v[GROUND] > 63 + 250 ? 3 : -1;
            if (c < 0) continue;
            sum[c][3]++;
            for (int i = 0; i < 3; i++) sum[c][i] += v[DIRT + i];
        }
        String[] names = {"deep sea", "dry land", "warm marsh", "mountains"};
        for (int c = 0; c < 4; c++) { for (int i = 0; i < 3; i++) sum[c][i] /= sum[c][3]; System.out.printf("water, %-10s dirt %.2f plants %.2f peat %.2f (%.0f places)%n", names[c], sum[c][0], sum[c][1], sum[c][2], sum[c][3]); }
        assertTrue(sum[0][0] < 0.01 && sum[0][1] < 0.06 && sum[0][2] == 0, "the deep sea is clear");
        assertTrue(sum[1][0] > 0.3 && sum[1][0] > sum[3][0], "dry land has muddy rivers");
        assertTrue(sum[2][1] > 0.4 && sum[2][2] > 0.3, "marshes are green and brown");
    }

    @Test
    void rainOnlyUnderClosedDeck() {
        Hash.Rng r = new Hash.Rng(3);
        int wet = 0;
        for (int k = 0; k < 200_000; k++) {
            float[] v = at(place(r, false), r.range(0, 1e7));
            if (v[RAIN] <= 0) continue;
            wet++;
            assertEquals(1f, v[HUMIDITY_LOW], "rain from open sky");
            assertTrue(v[RISING] >= 0.2f - 1e-6f, "rain from sinking air: " + v[RISING]);
        }
        assertTrue(wet > 10_000);
    }

    /** Clouds hang over the low land: of the highest hundredth of the land nearly all stands well above it, wide plains do not. */
    @Test
    void mountainsStandAboveTheLowland() {
        Hash.Rng r = new Hash.Rng(11);
        java.util.List<float[]> land = new java.util.ArrayList<>();
        for (int k = 0; k < 20_000; k++) land.add(at(place(r, true), 0));
        land.sort((a, b) -> Float.compare(b[GROUND], a[GROUND]));
        int over = 0, plain = 0;
        for (int k = 0; k < 200; k++) if (land.get(k)[GROUND] - land.get(k)[LOWLAND] > 250) over++;
        for (int k = 10_000; k < 20_000; k++) if (land.get(k)[GROUND] - land.get(k)[LOWLAND] < 60) plain++;
        System.out.printf("mountains 250 blocks over the lowland: %d of 200, low half of the land within 60: %d of 10000%n", over, plain);
        assertTrue(over > 150);
        assertTrue(plain > 8_000);
    }

    @Test
    void sharesByClimate() {
        Hash.Rng r = new Hash.Rng(5);
        int[] all = new int[3], wet = new int[3], storm = new int[3];
        for (int k = 0; k < 120_000; k++) {
            double[] p = place(r, true);
            double h = climateHumidity(p);
            int c = h < 0.2 ? 0 : h < 0.6 ? 1 : 2;
            float[] v = at(p, r.range(0, 1e7));
            all[c]++;
            if (v[RAIN] > 0) wet[c]++;
            if (v[STORM] > 0.5) storm[c]++;
        }
        String[] names = {"dry", "temperate", "humid"};
        double[] s = new double[3];
        for (int c = 0; c < 3; c++) {
            s[c] = wet[c] / (double) all[c];
            System.out.printf("%-9s %6d places, rain %.3f, storm %.4f%n", names[c], all[c], s[c], storm[c] / (double) all[c]);
        }
        assertTrue(s[0] < 0.06, "dry: " + s[0]);
        assertTrue(s[1] > 0.08 && s[1] < 0.28, "temperate: " + s[1]);
        assertTrue(s[2] > 0.25 && s[2] < 0.55, "humid: " + s[2]);
    }

    /**
     * How much of the sky is covered, as Halcyon's CloudModel makes it of these numbers: layers by the humidity up there, heaps where the ground warms damp air. Shares of time
     * clear (under a tenth), scattered, broken and closed (over nine tenths).
     */
    @Test
    void skyByClimate() {
        Hash.Rng r = new Hash.Rng(6);
        double[][] sky = new double[3][4];
        double[] n = new double[3], day = new double[3], night = new double[3], days = new double[3], nights = new double[3], base = new double[3], based = new double[3];
        for (int k = 0; k < 120_000; k++) {
            double[] p = place(r, true);
            double h = climateHumidity(p), t = r.range(0, 1e7), steps = t * 20.0 * Calendar.DAY_TICKS / GeoSettings.dayLength(model.settings.dayMinutes()), hour = (steps / Calendar.DAY_TICKS % 1 * 24 + 6) % 24;
            int c = h < 0.2 ? 0 : h < 0.6 ? 1 : 2;
            float[] v = at(p, t);
            double low = v[HUMIDITY_LOW], humid = Math.exp(17.62 * v[DEW_POINT] / (243.12 + v[DEW_POINT]) - 17.62 * v[TEMPERATURE] / (243.12 + v[TEMPERATURE]));
            double heaps = 0.45 * step(0, 0.5, v[RISING]) * step(0.12, 0.42, humid), cover = Math.max(low <= 0.6 ? 0 : 1 - Math.pow((1 - low) / 0.4, 0.85), heaps);
            n[c]++;
            sky[c][cover < 0.1 ? 0 : cover < 0.45 ? 1 : cover < 0.9 ? 2 : 3]++;
            if (hour > 11 && hour < 17) { days[c]++; if (heaps > 0.1 && low < 0.9) day[c]++; }
            if (hour < 4) { nights[c]++; if (heaps > 0.1 && low < 0.9) night[c]++; }
            if (cover > 0.1) { based[c]++; base[c] += 125 * (v[TEMPERATURE] - v[DEW_POINT]); }
        }
        String[] names = {"dry", "temperate", "humid"};
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < 4; i++) sky[c][i] /= n[c];
            System.out.printf("%-9s clear %.2f scattered %.2f broken %.2f closed %.2f, heaps by day %.2f by night %.2f, base %.0f m%n", names[c], sky[c][0], sky[c][1], sky[c][2], sky[c][3], day[c] / days[c], night[c] / nights[c], base[c] / based[c]);
        }
        assertTrue(sky[0][0] > 0.6, "dry, clear: " + sky[0][0]);
        assertTrue(sky[1][3] > 0.2 && sky[1][3] < 0.45, "temperate, closed: " + sky[1][3]);
        assertTrue(sky[1][1] + sky[1][2] > 0.3, "temperate, clouds with gaps: " + (sky[1][1] + sky[1][2]));
        assertTrue(sky[2][3] > 0.35 && sky[2][3] < 0.62, "humid, closed: " + sky[2][3]);
        for (int c = 0; c < 3; c++) assertTrue(day[c] / days[c] > 1.5 * night[c] / nights[c], names[c] + ": heaps by day");
    }
    private static double step(double a, double b, double x) { double t = Math.max(0, Math.min(1, (x - a) / (b - a))); return t * t * (3 - 2 * t); }

    /** Halcyon makes fog where hollows are colder than the dew point and the ground is not dry, and steam where water is much warmer than the air (its FogModel). Not every morning, and never at noon. */
    @Test
    void foggyMornings() {
        Hash.Rng r = new Hash.Rng(27);
        double[] n = {1, 1, 1}, fog = new double[3], steam = new double[3];
        for (int k = 0; k < 60_000; k++) {
            double[] p = place(r, true);
            double h = climateHumidity(p), day = 1440.0 * r.nextInt(5000);
            int c = h < 0.2 ? 0 : h < 0.6 ? 1 : 2;
            assertEquals(0f, at(p, day + 6 * 60)[CHILL], "chill at noon");
            float[] v = at(p, day + 1430);                                    // ten minutes before sunrise
            if (v[WATER_TEMPERATURE] < 3) continue;                          // frozen land hardly has any
            n[c]++;
            // as Halcyon's FogModel: change both
            double calm = 1 - step(2, 7, Math.hypot(v[WIND_X], v[WIND_Z])), soil = Math.min(1, 3 * v[PLANTS] + v[WATER]);
            if (step(1.5, 7, v[CHILL] - (v[TEMPERATURE] - v[DEW_POINT])) * soil > 0.3) fog[c]++;
            if (step(3, 11, v[WATER_TEMPERATURE] - v[TEMPERATURE]) * calm > 0.3 && v[WATER_TEMPERATURE] > 0) steam[c]++;
        }
        for (int c = 0; c < 3; c++) System.out.printf("%-9s fog in hollows on %.2f of the mornings, steaming water on %.2f%n", new String[]{"dry", "temperate", "humid"}[c], fog[c] / n[c], steam[c] / n[c]);
        assertTrue(fog[0] / n[0] < 0.1, "dry: " + fog[0] / n[0]);
        assertTrue(fog[1] / n[1] > 0.08 && fog[1] / n[1] < 0.4, "temperate: " + fog[1] / n[1]);
        assertTrue(fog[2] / n[2] > 0.05 && fog[2] / n[2] < 0.5, "humid: " + fog[2] / n[2]);
    }

    /** As Halcyon's FogModel: change both. */
    private static double forest(float[] v) { return v[PLANTS] * (1 - step(-3, 0, v[TEMPERATURE] - v[DEW_POINT] - v[BREATH])); }

    /** Between plants the air is dampest in the evening and before sunrise: a warm, wet forest is hardly ever without fog there, one in a mild land on many evenings and mornings and hardly ever at noon. */
    @Test
    void foggyForests() {
        Hash.Rng r = new Hash.Rng(31);
        int[] hours = {60, 360, 780, 900, 1080, 1400};           // 7, 12, 19, 21, 24, 5:20
        double[] n = new double[3];
        double[][] fog = new double[3][hours.length], mean = new double[3][hours.length];
        for (int k = 0; k < 60_000; k++) {
            double[] p = place(r, true);
            double day = 1440.0 * r.nextInt(5000);
            float[] v = at(p, day);
            if (v[PLANTS] < 0.6 || v[WATER_TEMPERATURE] < 3) continue;
            double h = climateHumidity(p);
            int c = h > 0.6 && v[WATER_TEMPERATURE] > 20 ? 2 : h > 0.6 ? 1 : 0;
            n[c]++;
            for (int i = 0; i < hours.length; i++) {
                v = at(p, day + hours[i]);
                double much = forest(v);
                if (much > 0.3) fog[c][i]++;
                mean[c][i] += much;
            }
        }
        for (int c = 0; c < 3; c++) {
            StringBuilder b = new StringBuilder(String.format("%-14s %6.0f places, fog between trees at 7, 12, 19, 21, 24, 5 o'clock:", new String[]{"mild forest", "wet forest", "jungle"}[c], n[c]));
            for (int i = 0; i < hours.length; i++) b.append(String.format(" %.2f (%.2f)", fog[c][i] / n[c], mean[c][i] / n[c]));
            System.out.println(b);
            assertTrue(fog[c][1] < 0.1 * n[c], "gone by noon");
            assertTrue(fog[c][0] > 0.25 * n[c] && fog[c][5] > 0.5 * n[c], "mornings");
            assertTrue(c == 0 || fog[c][3] / n[c] > 1.5 * fog[c - 1][3] / n[c - 1] || fog[c][3] > 0.6 * n[c], "damper and warmer: more evenings");
        }
    }

    @Test
    void stormsNeedHeatAndDamp() {
        Hash.Rng r = new Hash.Rng(9);
        int storms = 0;
        for (int k = 0; k < 200_000; k++) {
            float[] v = at(place(r, false), r.range(0, 1e7));
            if (v[STORM] <= 0.5) continue;
            if (gale(v)) continue;
            storms++;
            assertTrue(v[DEW_POINT] >= 8, "a storm at dew point " + v[DEW_POINT]);
        }
        assertTrue(storms > 200, "storms: " + storms);
    }

    private static boolean gale(float[] v) { return v[WATER] > 0.7 && Math.hypot(v[WIND_X], v[WIND_Z]) > 12.5; }

    @Test
    void thunderOnlyInTheWorstStormsAtSea() {
        Hash.Rng r = new Hash.Rng(21);
        int seas = 0, storms = 0;
        double most = 0;
        for (int k = 0; k < 200_000; k++) {
            double[] p = place(r, false);
            if (model.l0.elevation(model.toMapX(p[0]), model.toMapZ(p[1])) > -60) continue;
            float[] v = at(p, r.range(0, 1e7));
            double wind = Math.hypot(v[WIND_X], v[WIND_Z]);
            seas++;
            most = Math.max(most, wind);
            if (v[STORM] <= 0.5 || v[DEW_POINT] >= 8 && wind < 12.5) continue;       // one of heat, as on land: hardly ever
            storms++;
            assertTrue(wind > 12.5, "thunder at sea in a wind of " + wind);
            assertTrue(v[HUMIDITY_LOW] > 0.9 && v[RAIN] > 0, "thunder needs clouds and rain");
        }
        System.out.printf("thunder at sea %.2f %% of the time, strongest wind %.1f%n", 100.0 * storms / seas, most);
        assertTrue(storms > seas * 0.001 && storms < seas * 0.02, storms + " of " + seas);
        assertTrue(most > 17 && most < 22, "strongest wind " + most);
    }

    @Test
    void smoothInTime() {
        Hash.Rng r = new Hash.Rng(11);
        float[] second = new float[VALUES], hundredth = new float[VALUES];
        for (int k = 0; k < 2000; k++) {
            double[] p = place(r, false);
            double t = r.range(0, 1e6);
            widest(at(p, t), at(p, t + 1), second);
            widest(at(p, t), at(p, t + 0.01), hundredth);
        }
        System.out.println("most in 1 s: " + java.util.Arrays.toString(second));
        for (int i = 0; i < VALUES; i++) {
            assertTrue(second[i] < 0.02, "value " + i + " in 1 s: " + second[i]);
            assertTrue(hundredth[i] < Math.max(second[i] / 20, 1e-5), "value " + i + " jumps: " + hundredth[i] + " in 0.01 s, " + second[i] + " in 1 s");
        }
    }

    @Test
    void smoothInPlace() {
        Hash.Rng r = new Hash.Rng(13);
        float[] block = new float[VALUES];
        for (int k = 0; k < 20_000; k++) {
            double[] p = place(r, false);
            double t = r.range(0, 1e6);
            widest(at(p, t), at(new double[]{p[0] + 1, p[1]}, t), block);
            widest(at(p, t), at(new double[]{p[0], p[1] + 1}, t), block);
        }
        System.out.println("most over a block: " + java.util.Arrays.toString(block));
        for (int i = 0; i < VALUES; i++) assertTrue(block[i] < (i == BREATH ? 0.02 : 0.01), "value " + i + " over one block: " + block[i]);
    }

    private static void widest(float[] a, float[] b, float[] most) {
        for (int i = 0; i < VALUES; i++) most[i] = Math.max(most[i], Math.abs(a[i] - b[i]) / RANGE[i]);
    }

    /** The same climate humidity on both sides of the ridge line, so only the wind's side counts. */
    @Test
    void windwardIsWetter() {
        Hash.Rng r = new Hash.Rng(17);
        double[] rain = new double[2];
        int[] n = new int[2];
        for (int k = 0; k < 60_000; k++) {
            double[] p = place(r, true);
            double h = climateHumidity(p);
            if (h < 0.3 || h > 0.6) continue;
            double t = r.range(0, 1e7);
            float[] v = at(p, t);
            double w = Math.hypot(v[CARRY_X], v[CARRY_Z]);
            if (w < 2) continue;
            double ux = v[CARRY_X] / w * 3000, uz = v[CARRY_Z] / w * 3000;
            double rise = height(p[0] + ux, p[1] + uz) - height(p[0] - ux, p[1] - uz);
            if (Math.abs(rise) < 80) continue;
            int side = rise > 0 ? 0 : 1;
            n[side]++;
            if (v[RAIN] > 0) rain[side]++;
        }
        assertTrue(n[0] > 200 && n[1] > 200, n[0] + " and " + n[1]);
        double windward = rain[0] / n[0], lee = rain[1] / n[1];
        assertTrue(windward > 1.3 * lee, "windward " + windward + ", lee " + lee);
    }
    private static double height(double x, double z) { return Math.max(0, model.l0.elevation(model.toMapX(x), model.toMapZ(z))); }

    @Test
    void seaBreeze() {
        Hash.Rng r = new Hash.Rng(19);
        int coasts = 0;
        double day = 0, night = 0;
        for (int k = 0; k < 200_000 && coasts < 300; k++) {
            double[] p = place(r, false);
            if (model.l0.elevation(model.toMapX(p[0] + 1500), model.toMapZ(p[1])) < 20 || model.l0.elevation(model.toMapX(p[0] - 1500), model.toMapZ(p[1])) > -20) continue;
            coasts++;                       // land to the east
            double t0 = 1440.0 * r.nextInt(5000);        // 6 o'clock; a day of 24 minutes has 1440 s
            float[] a = at(p, t0 + 9 * 60), b = at(p, t0 + 21 * 60);
            day += a[WIND_X] - a[CARRY_X];
            night += b[WIND_X] - b[CARRY_X];
        }
        assertTrue(coasts >= 100, "coasts: " + coasts);
        assertTrue(day / coasts > night / coasts + 3, "towards land by day " + day / coasts + ", at night " + night / coasts);
    }

    @Test
    void nightsAreDamp() {
        Hash.Rng r = new Hash.Rng(23);
        int n = 0, damper = 0;
        while (n < 3000) {
            double[] p = place(r, true);
            double t0 = 1440.0 * r.nextInt(5000);
            float[] a = at(p, t0 + 9 * 60), b = at(p, t0 + 23 * 60);        // 15 and 5 o'clock
            if (a[RAIN] > 0 || b[RAIN] > 0) continue;
            n++;
            if (AirPhysics.relative(b[TEMPERATURE], b[DEW_POINT]) > AirPhysics.relative(a[TEMPERATURE], a[DEW_POINT])) damper++;
        }
        assertTrue(damper > 0.95 * n, damper + " of " + n);
    }

    @Test
    void offTheMap() {
        double far = 10.0 * model.settings.mapWidth();
        for (double x : new double[]{-far, 0, far}) for (double z : new double[]{-far, 0, far}) for (double t : new double[]{0, 1e5, 1e9, -5000}) {
            float[] v = at(new double[]{x, z}, t);
            for (int i = 0; i < VALUES; i++) assertTrue(Float.isFinite(v[i]), "value " + i + " at " + x + " " + z);
            assertTrue(v[DEW_POINT] <= v[TEMPERATURE] + 1e-4);
        }
    }

    @Test
    void sameEverywhere() {
        Weather other = new Weather(model);
        for (int k = 0; k < 200; k++) {
            float[] v = new float[VALUES + 3];
            other.at(k * 977.0, -k * 431.0, k * 1234.5, v, 3);
            assertEquals(java.util.Arrays.toString(at(new double[]{k * 977.0, -k * 431.0}, k * 1234.5)), java.util.Arrays.toString(java.util.Arrays.copyOfRange(v, 3, VALUES + 3)));
        }
    }

    /** One second of a day of 24 minutes is 16.7 steps of the day time; longer days take more seconds for the same steps. */
    @Test
    void clock() {
        assertEquals(1440, weather.seconds(24000), 1e-9);
    }

    @Test
    void speed() {
        int across = 64;
        float[] out = new float[VALUES * across * across * 3];
        double best = 1e9;
        for (int run = 0; run < 40; run++) {
            long t0 = System.nanoTime();
            int at = 0;
            float[] square = new float[VALUES * across * across];
            for (double step : new double[]{256, 1024, 4096}) {
                weather.fill(1e5 + run * 10, -32 * step, -32 * step, step, across, square);
                System.arraycopy(square, 0, out, at, square.length);
                at += square.length;
            }
            best = Math.min(best, (System.nanoTime() - t0) * 1e-3 / (3 * across * across));
        }
        int hash = java.util.Arrays.hashCode(out);
        for (int z = 0, at = 0; z < 7; z++) for (int x = 0; x < 97; x++, at += VALUES) weather.at((x - 48) * 90_123.0, (z - 3) * 71_234.0, 7e5 + z * 1234.5, out, at);
        System.out.printf("conditions: %.3f us a point, hash %08x %08x%n", best, hash, java.util.Arrays.hashCode(out));
        assertTrue(best < 5, best + " us a point");
    }

    /** What floats asks {@link com.geoforge.core.model.SeaField}: no jump where two places or two moments of the weather meet, nor when the clock is set. */
    @Test void theSeaUnderABoatNeverJumps() {
        var sea = new com.geoforge.core.model.Sea(model, new Weather(model), 15);
        var field = new com.geoforge.core.model.SeaField(sea);
        double[] a = new double[3], b = new double[3];
        double x = 2048 * 3 - 5, z = 2048 * 5 - 4, shift = 0, worst = 0, before = Double.NaN;
        for (int i = 0; i < 4000; i++) {           // 200 seconds, over three slots, with the weather's clock set in between
            if (i == 2000) shift = 500_000;
            field.moment(1000 + i * 0.05, shift);
            field.surface(x, z, 15, a);
            if (i > 0) worst = Math.max(worst, Math.abs(a[0] - before));
            before = a[0];
            field.surface(2048 * 3 - 1e-6, z, 15, a);
            field.surface(2048 * 3 + 1e-6, z, 15, b);
            assertEquals(a[0], b[0], 1e-4);
        }
        System.out.printf("most a tick: %.3f blocks%n", worst);
        assertTrue(worst < 0.45, "a tick: " + worst);
        float[] s = new float[64];
        long t = System.nanoTime();
        for (int i = 0; i < 500; i++) sea.strengths(i, 0, i, 7, s, 0);
        System.out.printf("a place: %.1f us%n", (System.nanoTime() - t) / 5e5);
    }
}
