package com.geoforge.core.model;

/** Picks a default spawn: temperate, moderately humid lowland, far from the coast, near the map centre. */
public final class SpawnFinder {
    private SpawnFinder() {}

    public static int[] autoSpawn(MacroL0 m) {
        double best = -1e18;
        int bi = m.w / 2, bj = m.h / 2;
        for (int j = 2; j < m.h - 2; j += 2) {
            for (int i = 2; i < m.w - 2; i += 2) {
                int k = j * m.w + i;
                int e = m.elev[k];
                if (e < 8 || e > 160) continue;
                double t = m.tSea[k] * 0.01 - e * MacroL0.LAPSE_PER_BLOCK;
                double hu = (m.hum[k] & 0xFF) / 255.0;
                double score = -Math.abs(t - 13) * 2 - Math.abs(hu - 0.6) * 20;
                // prefer land all around (big landmass)
                int land = 0;
                for (int d = -12; d <= 12; d += 4) for (int c = -12; c <= 12; c += 4) {
                    int ii = Math.max(0, Math.min(m.w - 1, i + c)), jj = Math.max(0, Math.min(m.h - 1, j + d));
                    if (m.elev[jj * m.w + ii] > 0) land++;
                }
                score += land * 0.6;
                double dx = (i - m.w / 2.0) / m.w, dz = (j - m.h / 2.0) / m.h;
                score -= (dx * dx + dz * dz) * 20;
                if (score > best) { best = score; bi = i; bj = j; }
            }
        }
        return new int[]{(bi * m.cellSize) + m.cellSize / 2, (bj * m.cellSize) + m.cellSize / 2};
    }
}
