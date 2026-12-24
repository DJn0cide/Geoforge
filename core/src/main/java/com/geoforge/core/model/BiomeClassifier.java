package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;

/**
 * Pure biome inputs for a surface column: terrain class, climate and the biome patch it lies in.
 * Patches are warped Voronoi cells of size settings.biomeSize(); land patches use the climate at the
 * patch site so a whole patch resolves to one biome; mountains use column climate (altitude zonation).
 */
public final class BiomeClassifier {
    public static final int DEEP_OCEAN = 0, OCEAN = 1, SHELF = 2, COAST = 3, RIVER = 4, LAKE = 5, WETLAND = 6,
            LOWLAND = 7, UPLAND = 8, PLATEAU = 9, MOUNTAIN = 10, HIGH_ALPINE = 11, CAVE = 12, SALT_FLAT = 13;
    public static final String[] NAMES = {"deep_ocean", "ocean", "shelf", "coast", "river", "lake", "wetland",
            "lowland", "upland", "plateau", "mountain", "high_alpine", "cave", "salt_flat"};

    /** Mutable result (reuse per thread). */
    public static final class Result {
        public int terrain;
        public double temp, hum;
        public long patchId;
        /** Local terrain slope (rise per block) from landscape(). */
        public double slope;
        /** Shade of the slope (+1 pole-facing .. -1 sun-facing) and closeness to a river corridor (0..1). */
        public double aspect, riparian;
        public double patchRand;
        /** In the dales, glens or alpine meadows: green country, no biome in autumn colours. */
        public boolean green;
        public boolean border;
        public long borderPair;
        public double borderRand;
        /** Terrain position: 0 none, SUMMIT, SLOPE, VALLEY. */
        public int zone;
        /** Patchiness noises for forest patches inside open biomes and clearings inside forests (~[-1,1]). */
        public double forestN, clearN;
        /** Forest stand age 0 (young regrowth) .. 1 (old growth). */
        public double age;
        /** Mean temperature of the warmest month (degC), from landscape(); decides the treeline. */
        public double warm = 99;
        /** Room for whoever draws a biome from this result. */
        public double[] scratch = {};
    }

    /** Forest stand age at a game position, 0 (young) .. 1 (old growth); shared by the sampler and the biome picker. */
    public static double standAge(long worldSeed, double gx, double gz) {
        long s = Hash.hash(worldSeed, 0xA6E1L);
        double n = Noise.fbm(s, gx / 900.0, gz / 900.0, 3) + 0.3 * Noise.fbm(s ^ 0x5L, gx / 210.0, gz / 210.0, 2);
        return Noise.smoothstep(-0.5, 0.5, n);
    }

    /** Wetland landforms of the sampler (bogs, salt marsh, mangroves) take wetland biomes whatever the class. */
    public static void special(byte sp, Result r) {
        if ((sp == ColumnSampler.SP_BOG || sp == ColumnSampler.SP_MARSH || sp == ColumnSampler.SP_MANGROVE)
                && (r.terrain == LOWLAND || r.terrain == COAST || r.terrain == UPLAND || r.terrain == WETLAND)) r.terrain = WETLAND;
    }

    public static final int ZONE_NONE = 0, ZONE_SUMMIT = 1, ZONE_SLOPE = 2, ZONE_VALLEY = 3;

    private final WorldModel m;
    private final MacroL0 l0;
    private final Geology geo;
    private final double patch, invWs;
    private final long sPatch, sWarpX, sWarpZ, sSwamp, sLush, sForest, sClear, sAge;

    private final Noise.Cells nz = new Noise.Cells(41);     // see ColumnSampler: not thread-safe

    public BiomeClassifier(WorldModel m) {
        this.m = m;
        this.l0 = m.l0;
        this.geo = new Geology(m.l0);
        // biome size is meant in game blocks at compression 2 (the original default): convert to map units
        this.patch = Math.max(1000, m.settings.biomeSize()) * m.hScale() / 2.0;
        this.invWs = 1.0 / m.settings.worldScale();
        long seed = m.settings.seed();
        this.sPatch = Hash.hash(seed, 0xB10E1L);
        this.sWarpX = Hash.hash(seed, 0xB10E2L);
        this.sWarpZ = Hash.hash(seed, 0xB10E3L);
        this.sSwamp = Hash.hash(seed, 0xB10E4L);
        this.sLush = Hash.hash(seed, 0xB10E5L);
        this.sForest = Hash.hash(seed, 0xB10E6L);
        this.sClear = Hash.hash(seed, 0xB10E7L);
        this.sAge = Hash.hash(seed, 0xA6E1L);
    }

    // the patch centres of the 3x3 cells around the last one asked for: hashing them is most of the search
    private int siteI = Integer.MIN_VALUE, siteJ;
    private final double[] siteX = new double[9], siteZ = new double[9];
    private final long[] siteId = new long[9];

    private void sites(int ci, int cj) {
        if (ci == siteI && cj == siteJ) return;
        siteI = ci; siteJ = cj;
        for (int q = 0; q < 9; q++) {
            int ii = ci + q % 3 - 1, jj = cj + q / 3 - 1;
            long h = siteId[q] = Hash.hash(sPatch, ii, jj);
            siteX[q] = (ii + 0.15 + 0.7 * Hash.unit(h)) * patch;
            siteZ[q] = (jj + 0.15 + 0.7 * Hash.unit(Hash.mix(h))) * patch;
        }
    }

    public static int classOf(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i;
        return -1;
    }

    /**
     * @param gx,gz    game coordinates
     * @param surfaceY game y of the surface block
     * @param kind     ColumnSampler kind
     */
    /**
     * Patch-space warp: large bends plus strong smaller-scale wiggles, so patch borders meander like real vegetation and
     * soil boundaries instead of reading as Voronoi polygons from the air.
     */
    private double warpX(double mx, double mz) {
        return mx + 0.35 * patch * nz.fbm(0, sWarpX, mx / (patch * 1.3), mz / (patch * 1.3), 4)
                + 0.14 * patch * nz.fbm(4, sWarpX ^ 0x5L, mx / (patch * 0.32), mz / (patch * 0.32), 3)
                + 0.05 * patch * nz.fbm(7, sWarpX ^ 0x6L, mx / (patch * 0.09), mz / (patch * 0.09), 2);
    }

    private double warpZ(double mx, double mz) {
        return mz + 0.35 * patch * nz.fbm(9, sWarpZ, mx / (patch * 1.3), mz / (patch * 1.3), 4)
                + 0.14 * patch * nz.fbm(13, sWarpZ ^ 0x5L, mx / (patch * 0.32), mz / (patch * 0.32), 3)
                + 0.05 * patch * nz.fbm(16, sWarpZ ^ 0x6L, mx / (patch * 0.09), mz / (patch * 0.09), 2);
    }

    public void classify(int gx, int gz, int surfaceY, byte kind, Result r) {
        double mx = m.toMapX(gx), mz = m.toMapZ(gz);
        double e = surfaceY - ColumnSampler.SEA_Y;
        // patch (warped jittered-grid Voronoi)
        double wx = warpX(mx, mz), wz = warpZ(mx, mz);
        int ci = Noise.fastFloor(wx / patch), cj = Noise.fastFloor(wz / patch);
        double d1 = 1e30, d2 = 1e30;
        long id1 = 0, id2 = 0;
        double s1x = 0, s1z = 0, s2x = 0, s2z = 0;
        sites(ci, cj);
        for (int q = 0; q < 9; q++) {
            long hsh = siteId[q];
            double sx = siteX[q], sz = siteZ[q], dx = wx - sx, dz = wz - sz;
            double d = dx * dx + dz * dz;
            if (d < d1) { d2 = d1; id2 = id1; s2x = s1x; s2z = s1z; d1 = d; id1 = hsh; s1x = sx; s1z = sz; }
            else if (d < d2) { d2 = d; id2 = hsh; s2x = sx; s2z = sz; }
        }
        d1 = Math.sqrt(d1); d2 = Math.sqrt(d2);
        // ecotones: near a patch border the two neighbours interfinger in groves and outliers (per 4x4 biome cell,
        // clumped), so forests of different species mix over ~100 blocks instead of meeting along a line
        double eco = Math.min(600, 0.08 * patch), halfGap = (d2 - d1) * 0.5;
        if (halfGap < eco) {
            int qxB = gx >> 2, qzB = gz >> 2;
            double clump = 0.5 + 0.5 * nz.fbm(18, sPatch ^ 0xEC1L, qxB / 9.0, qzB / 9.0, 2);
            double u = Hash.unit(Hash.hash(sPatch ^ 0xEC0L, qxB, qzB));
            if (0.75 * clump + 0.25 * u < 0.5 * (1 - halfGap / eco)) {
                long t = id1; id1 = id2; id2 = t;
                double tx = s1x, tz = s1z; s1x = s2x; s1z = s2z; s2x = tx; s2z = tz;
            }
        }
        r.patchId = id1;
        r.green = false;
        r.patchRand = Hash.unit(Hash.hash(id1, 0x77L));
        double bw = Math.min(450, 0.05 * patch);
        r.border = (d2 - d1) * 0.5 < bw;
        long lo = Math.min(id1, id2), hi = Math.max(id1, id2);
        r.borderPair = Hash.hash(lo, hi);
        r.borderRand = Hash.unit(r.borderPair);
        // site climate (sea-level equivalent)
        double siteX = Noise.clamp(s1x, 0, m.settings.mapWidth()), siteZ = Noise.clamp(s1z, 0, m.settings.mapHeight());
        double tSite = l0.seaTemperature(siteX, siteZ);
        double hSite = l0.humidity(siteX, siteZ);
        double tCol = l0.seaTemperature(mx, mz);
        double hCol = l0.humidity(mx, mz);
        // terrain class
        int t;
        switch (kind) {
            case ColumnSampler.OCEAN -> t = e < -120 ? DEEP_OCEAN : e < -25 ? OCEAN : SHELF;
            case ColumnSampler.RIVER -> t = RIVER;
            case ColumnSampler.LAKE, ColumnSampler.SALT_LAKE -> t = LAKE;
            case ColumnSampler.SALT_FLAT -> t = SALT_FLAT;
            case ColumnSampler.BEACH -> t = COAST;
            default -> {
                double relief = e > 230 && e <= 600 ? relief(mx, mz) : 0;      // asked for between these only
                double tHere = tCol - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
                if (e > 900 || (e > 300 && tHere < -8)) t = HIGH_ALPINE;
                else if (e > 600 || (e > 300 && relief > 0.06)) t = MOUNTAIN;
                else if (e > 230 && relief < 0.035) t = PLATEAU;
                else if (e > 110) t = UPLAND;
                else if (e < 25 && hCol > 0.72 && tCol > 6) t = WETLAND;
                else t = LOWLAND;
            }
        }
        r.terrain = t;
        double refE = switch (t) {
            case LOWLAND, LAKE, SALT_FLAT -> 50;
            case WETLAND, RIVER, COAST -> 10;
            case UPLAND -> 200;
            case PLATEAU -> 350;
            case MOUNTAIN, HIGH_ALPINE -> -1;
            default -> 0;
        };
        if (refE < 0) { // altitude zonation: column climate
            r.temp = tCol - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
            r.hum = hCol;
        } else {
            r.temp = tSite - refE * MacroL0.LAPSE_PER_BLOCK;
            if (t == LOWLAND || t == UPLAND || t == PLATEAU || t == MOUNTAIN) {
                double[] c = country(siteX, siteZ);
                r.temp = Noise.lerp(r.temp, c[1], c[0]);
                hSite = Noise.lerp(hSite, c[2], c[0]);
                r.green = green(c);
            }
            r.hum = (t == RIVER || t == COAST || t <= SHELF) ? hCol : hSite;
            if (t <= SHELF || t == COAST || t == RIVER) r.temp = tCol - refE * MacroL0.LAPSE_PER_BLOCK;
        }
    }

    /**
     * River corridors: low flat ground next to rivers turns to wetland (swamp) along roughly a quarter of their
     * length, and about half of the corridors get a modest humidity bonus (riparian woods / lusher variants).
     * Call after {@link #classify} with the sampler's nearest-river data for the column.
     */
    public void riparian(int gx, int gz, int surfaceY, double riverDist, double riverRise, double riverWidth, Result r) {
        r.riparian = 0;
        if (riverWidth <= 0 || (r.terrain != LOWLAND && r.terrain != UPLAND)) return;
        double corridor = 60 + 2.5 * riverWidth + 150 * Noise.smoothstep(8, 80, riverWidth);
        if (riverDist > corridor * 2.5) return;
        r.riparian = Noise.clamp(1 - riverDist / (25 + 1.2 * riverWidth), 0, 1) * Noise.smoothstep(12, 3, riverRise);
        double mx = m.toMapX(gx), mz = m.toMapZ(gz);
        double f = Noise.clamp(1 - riverDist / corridor, 0, 1);
        if (f > 0 && r.terrain == LOWLAND && riverRise < 2.5 + 4 * f && r.temp > 3 && surfaceY - ColumnSampler.SEA_Y < 90) {
            double n = nz.fbm(20, sSwamp, mx * invWs / 1400.0, mz * invWs / 1400.0, 2);
            if (n > 0.2 - 0.3 * (r.hum - 0.5)) { r.terrain = WETLAND; return; }
        }
        double lush = nz.fbm(22, sLush, mx * invWs / 2600.0, mz * invWs / 2600.0, 2);
        if (lush > 0.0) {
            double g = Noise.clamp(1 - riverDist / (corridor * 2.5), 0, 1);
            r.hum = Math.min(1.0, r.hum + 0.16 * g * Noise.smoothstep(0.0, 0.25, lush));
        }
    }

    /**
     * Local landscape structure inside a biome patch: hill/ridge tops, slopes, valley floors (from the sampler's
     * topographic position and slope), plus patch noises for forest stands and clearings. Call after classify().
     */
    public void landscape(int gx, int gz, double topo, double slope, Result r) {
        r.zone = ZONE_NONE;
        r.forestN = 0; r.clearN = 0; r.age = 0;
        r.slope = slope;
        r.aspect = 0;
        double mx = m.toMapX(gx), mz = m.toMapZ(gz);
        r.warm = l0.warmestMonth(mx, mz, r.temp);
        if (r.terrain != LOWLAND && r.terrain != UPLAND && r.terrain != PLATEAU && r.terrain != MOUNTAIN) return;
        // jitter the zone boundaries so they wander instead of following contour lines
        double qx = mx * invWs, qz = mz * invWs;
        double j = 0.12 * nz.fbm(24, sClear ^ 0x5L, qx / 180.0, qz / 180.0, 2);
        if (topo + j > 0.42 && slope < 0.45) r.zone = ZONE_SUMMIT;
        else if (topo + j < -0.35) r.zone = ZONE_VALLEY;
        else if (slope > 0.12) r.zone = ZONE_SLOPE;
        // standAge() with the noise cells kept from column to column
        r.age = Noise.smoothstep(-0.5, 0.5, nz.fbm(36, sAge, gx / 900.0, gz / 900.0, 3) + 0.3 * nz.fbm(39, sAge ^ 0x5L, gx / 210.0, gz / 210.0, 2));
        r.forestN = nz.fbm(26, sForest, qx / 1100.0, qz / 1100.0, 3) + 0.25 * nz.fbm(29, sForest ^ 0x3L, qx / 240.0, qz / 240.0, 2);
        r.clearN = nz.fbm(31, sClear, qx / 700.0, qz / 700.0, 3) + 0.25 * nz.fbm(34, sClear ^ 0x3L, qx / 160.0, qz / 160.0, 2);
    }

    /**
     * The biome patch at a map point as if its ground were ordinary lowland: fills patchId/patchRand and the
     * lowland climate (r.terrain = LOWLAND); returns the distance (map units) to the patch border. Used to decide
     * terrain that depends on the patch's biome (dune fields only in sandy biomes).
     */
    public double lowlandPatch(double mx, double mz, Result r) {
        double d = border(mx, mz, r);
        lowland(r);
        return d;
    }

    /** The first half of {@link #lowlandPatch}: patchId and the distance to the border. */
    public double border(double mx, double mz, Result r) {
        double wx = warpX(mx, mz), wz = warpZ(mx, mz);
        int ci = Noise.fastFloor(wx / patch), cj = Noise.fastFloor(wz / patch);
        double d1 = 1e30, d2 = 1e30, s1x = 0, s1z = 0;
        long id1 = 0;
        sites(ci, cj);
        for (int q = 0; q < 9; q++) {
            long hsh = siteId[q];
            double sx = siteX[q], sz = siteZ[q], dx = wx - sx, dz = wz - sz, d = dx * dx + dz * dz;
            if (d < d1) { d2 = d1; d1 = d; id1 = hsh; s1x = sx; s1z = sz; } else if (d < d2) d2 = d;
        }
        r.patchId = id1;
        r.green = false;
        patchX = s1x; patchZ = s1z;
        return (Math.sqrt(d2) - Math.sqrt(d1)) * 0.5;
    }

    private double patchX, patchZ;

    /** Climate given to patches around the desert ranges: drier than any biome's niche, so only true deserts are near enough to be drawn (dry savannas are not). */
    private static final double DESERT_T = 26, DESERT_H = -0.12;
    private final long[] cKey = new long[64];
    private final double[][] cVal = new double[64][];
    private final double[] cGeo = new double[Geology.NF];

    /**
     * {weight 0..1, temperature, humidity} a patch (centre at map x, z) is pulled towards by the country it lies in, so that its biomes fit the
     * land: sand deserts at the desert ranges, badlands at the buttes, meadows and light woods in the Dales, heather in the glens, alpine meadows.
     */
    private double[] country(double x, double z) {
        long key = Double.doubleToLongBits(x) * 31 + Double.doubleToLongBits(z);
        int s = (int) (Hash.mix(key) & 63);
        if (cVal[s] != null && cKey[s] == key) return cVal[s];
        geo.sample(x, z, cGeo, 0);
        double[][] c = {{cGeo[Geology.F_HAJAR], DESERT_T, DESERT_H}, {cGeo[Geology.F_RED], 22.5, 0.08}, {cGeo[Geology.F_DALE], 12.5, 0.52, 1},
                {cGeo[Geology.F_GLEN], 7.5, 0.54, 1}, {cGeo[Geology.F_ALP], 5.5, 0.53, 1}};
        double[] best = c[0];
        for (double[] v : c) if (v[0] > best[0]) best = v;
        best[0] = Noise.smoothstep(0.25, 0.5, best[0]);
        cKey[s] = key; cVal[s] = best;
        return best;
    }

    private static boolean green(double[] c) { return c.length > 3 && c[0] > 0.5; }

    /** The second half: what the patch {@link #border} just found is like. */
    public void lowland(Result r) {
        r.patchRand = Hash.unit(Hash.hash(r.patchId, 0x77L));
        r.border = false; r.zone = ZONE_NONE; r.forestN = 0; r.clearN = 0;
        r.terrain = LOWLAND;
        double siteX = Noise.clamp(patchX, 0, m.settings.mapWidth()), siteZ = Noise.clamp(patchZ, 0, m.settings.mapHeight());
        double t = l0.seaTemperature(siteX, siteZ), h = l0.humidity(siteX, siteZ);
        double[] c = country(siteX, siteZ);
        r.temp = Noise.lerp(t - 50 * MacroL0.LAPSE_PER_BLOCK, c[1], c[0]);
        r.green = green(c);
        r.hum = Noise.lerp(h, c[2], c[0]);
    }

    /** Large-scale relief (dimensionless slope) from the L0 elevation over ~1 km. */
    public double relief(double mx, double mz) {
        double d = 768;
        double ex = l0.elevation(mx + d, mz) - l0.elevation(mx - d, mz);
        double ez = l0.elevation(mx, mz + d) - l0.elevation(mx, mz - d);
        return Math.sqrt(ex * ex + ez * ez) / (2 * d);
    }
}
