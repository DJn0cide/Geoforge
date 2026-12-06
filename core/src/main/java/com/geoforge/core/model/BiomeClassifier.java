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
        public double patchRand;
        public boolean border;
        public long borderPair;
        public double borderRand;
    }

    private final WorldModel m;
    private final MacroL0 l0;
    private final double patch;
    private final long sPatch, sWarpX, sWarpZ;

    public BiomeClassifier(WorldModel m) {
        this.m = m;
        this.l0 = m.l0;
        this.patch = Math.max(1000, m.settings.biomeSize());
        long seed = m.settings.seed();
        this.sPatch = Hash.hash(seed, 0xB10E1L);
        this.sWarpX = Hash.hash(seed, 0xB10E2L);
        this.sWarpZ = Hash.hash(seed, 0xB10E3L);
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
    public void classify(int gx, int gz, int surfaceY, byte kind, Result r) {
        double mx = m.toMapX(gx), mz = m.toMapZ(gz);
        double e = surfaceY - ColumnSampler.SEA_Y;
        // patch (warped jittered-grid Voronoi)
        double wx = mx + 0.35 * patch * Noise.fbm(sWarpX, mx / (patch * 1.3), mz / (patch * 1.3), 4);
        double wz = mz + 0.35 * patch * Noise.fbm(sWarpZ, mx / (patch * 1.3), mz / (patch * 1.3), 4);
        int ci = Noise.fastFloor(wx / patch), cj = Noise.fastFloor(wz / patch);
        double d1 = 1e30, d2 = 1e30;
        long id1 = 0, id2 = 0;
        double s1x = 0, s1z = 0;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                int ii = ci + di, jj = cj + dj;
                long hsh = Hash.hash(sPatch, ii, jj);
                double sx = (ii + 0.15 + 0.7 * Hash.unit(hsh)) * patch;
                double sz = (jj + 0.15 + 0.7 * Hash.unit(Hash.mix(hsh))) * patch;
                double dx = wx - sx, dz = wz - sz;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < d1) { d2 = d1; id2 = id1; d1 = d; id1 = hsh; s1x = sx; s1z = sz; }
                else if (d < d2) { d2 = d; id2 = hsh; }
            }
        }
        r.patchId = id1;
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
                double relief = relief(mx, mz);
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
            r.hum = (t == RIVER || t == COAST || t <= SHELF) ? hCol : hSite;
            if (t <= SHELF || t == COAST || t == RIVER) r.temp = tCol - refE * MacroL0.LAPSE_PER_BLOCK;
        }
    }

    /** Large-scale relief (dimensionless slope) from the L0 elevation over ~1 km. */
    public double relief(double mx, double mz) {
        double d = 768;
        double ex = l0.elevation(mx + d, mz) - l0.elevation(mx - d, mz);
        double ez = l0.elevation(mx, mz + d) - l0.elevation(mx, mz - d);
        return Math.sqrt(ex * ex + ez * ez) / (2 * d);
    }
}
