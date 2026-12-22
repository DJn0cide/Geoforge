package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.structure.StructureGroups;
import com.geoforge.mod.structure.StructureRarity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Country roads between settlements. Village sites come from the settlement group's placement grid (same choice as the
 * structure itself: grid candidate, terrain suitability, a member that fits the biome). Each site links to its two
 * nearest neighbours; a link's route is found once with A* over a 32-block terrain grid (cost: distance, climbing,
 * steepness; open water impassable, rivers crossed on bridges), smoothed, cached, and painted chunk by chunk.
 */
public final class Roads {
    private Roads() {}

    private static final ConcurrentHashMap<Long, Optional<int[]>> SITE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, double[]> PATHS = new ConcurrentHashMap<>();
    private static final ThreadLocal<ColumnSampler> SAMPLER = new ThreadLocal<>();
    private static volatile WorldModel samplerModel;

    /** One road link and the rectangle its route stays in. */
    private record Link(int[] a, int[] b, long key, double minX, double minZ, double maxX, double maxZ) {}
    private static final ConcurrentHashMap<Long, List<Link>> LINKS = new ConcurrentHashMap<>();   // by cell of the first site
    private static final ConcurrentHashMap<Long, List<Link>> NEAR = new ConcurrentHashMap<>();    // all links within R cells of a cell
    private static final int R = 5;

    public static void clear() { SITE.clear(); PATHS.clear(); LINKS.clear(); NEAR.clear(); }

    private static long cell(int k, int l) { return ((long) k << 32) ^ (l & 0xFFFFFFFFL); }

    private static List<Link> links(GeoChunkGenerator gen, StructureGroups.Group g, long seed, double mul, int k, int l, double linkMax) {
        List<Link> have = LINKS.get(cell(k, l));
        if (have != null) return have;
        int[] a = site(gen, g, seed, mul, k, l);
        List<Link> out = new ArrayList<>();
        if (a != null) for (int[] b : nearest(gen, g, seed, mul, a, linkMax)) {
            if (b[2] < a[2] || (b[2] == a[2] && b[3] < a[3])) continue;     // each link once (a < b)
            out.add(new Link(a, b, Hash.hash(seed ^ 0x40ADL, a[2] * 31 + b[2], a[3] * 31 + b[3]),
                    Math.min(a[0], b[0]) - 400, Math.min(a[1], b[1]) - 400, Math.max(a[0], b[0]) + 400, Math.max(a[1], b[1]) + 400));
        }
        LINKS.put(cell(k, l), out);
        return out;
    }

    private static double[] path(GeoChunkGenerator gen, Link k) { return PATHS.computeIfAbsent(k.key, kk -> route(gen.model(), k.a, k.b)); }

    private static ColumnSampler sampler(WorldModel m) {
        ColumnSampler cs = SAMPLER.get();
        if (cs == null || cs.model() != m) { cs = new ColumnSampler(m, ColumnSampler.WORLD_MIN, ColumnSampler.WORLD_MAX); cs.noErosion = true; SAMPLER.set(cs); }
        return cs;
    }

    private static StructureGroups.Group settlements() {
        for (StructureGroups.Group g : StructureGroups.groups()) if (StructureGroups.isSettlementGroup(g) && g.placement0 != null) return g;
        return null;
    }

    /** Village site (block x,z) of grid cell (k,l), or null. */
    private static int[] site(GeoChunkGenerator gen, StructureGroups.Group g, long seed, double mul, int k, int l) {
        long key = ((long) k << 32) ^ (l & 0xFFFFFFFFL);
        return SITE.computeIfAbsent(key, kk -> {
            int sp = Math.max(2, (int) Math.round(g.spacing * mul));
            ChunkPos c = StructureGroups.candidate(g.placement0, seed, k * sp, l * sp, mul);
            int x = c.getMiddleBlockX(), z = c.getMiddleBlockZ();
            ColumnSampler cs = sampler(gen.model());
            cs.prepare(x, z, 1, 1);
            if (!StructureGroups.settlementSuitable(cs.surfaceY[0] - 63, cs.slope[0], cs.kind[0], cs.riverDist[0], cs.iceDepth[0], seed, c.x, c.z))
                return Optional.empty();
            Holder<Biome> b = gen.geoBiomes().surface(gen.model(), cs, 0, x, z);
            if (!StructureGroups.siteHasMember(g, seed, c.x, c.z, b)) return Optional.empty();
            return Optional.of(new int[]{x, z, k, l});
        }).orElse(null);
    }

    /** Paint the roads crossing this chunk. {@code cs} is the chunk's prepared 16x16 sampler. */
    public static void paint(GeoChunkGenerator gen, ChunkAccess chunk, ColumnSampler cs, int[] rim, long seed) {
        StructureGroups.Group g = settlements();
        if (g == null) return;
        if (SITE.size() > 200_000) SITE.clear();
        if (PATHS.size() > 20_000) PATHS.clear();
        double mul = GeoState.structureSpacing * StructureRarity.mul(g.placement0);
        int sp = Math.max(2, (int) Math.round(g.spacing * mul));
        double cellBlocks = sp * 16.0, linkMax = 4.5 * cellBlocks;
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ();
        int ck = Math.floorDiv(bx, sp * 16), cl = Math.floorDiv(bz, sp * 16);
        List<Link> near = NEAR.get(cell(ck, cl));
        if (near == null) {
            if (NEAR.size() > 4096) { NEAR.clear(); LINKS.clear(); }
            near = new ArrayList<>();
            for (int l = cl - R; l <= cl + R; l++) for (int k = ck - R; k <= ck + R; k++) near.addAll(links(gen, g, seed, mul, k, l, linkMax));
            NEAR.put(cell(ck, cl), near);
        }
        // the road segments that come within 4 blocks of this chunk
        double[] seg = null;
        int ns = 0;
        for (Link k : near) {
            if (bx + 16 < k.minX || bx > k.maxX || bz + 16 < k.minZ || bz > k.maxZ) continue;
            double[] p = path(gen, k);
            for (int i = 0; i + 3 < p.length; i += 2) {
                if (bx + 20 < Math.min(p[i], p[i + 2]) || bx - 4 > Math.max(p[i], p[i + 2]) || bz + 20 < Math.min(p[i + 1], p[i + 3]) || bz - 4 > Math.max(p[i + 1], p[i + 3])) continue;
                if (seg == null) seg = new double[64]; else if (ns + 4 > seg.length) seg = Arrays.copyOf(seg, 2 * ns);
                seg[ns++] = p[i]; seg[ns++] = p[i + 1]; seg[ns++] = p[i + 2]; seg[ns++] = p[i + 3];
            }
        }
        if (ns == 0) return;
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        BlockState path = Blocks.DIRT_PATH.defaultBlockState(), gravel = Blocks.GRAVEL.defaultBlockState(),
                plank = Blocks.SPRUCE_SLAB.defaultBlockState(), cobble = Blocks.COBBLESTONE.defaultBlockState();
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            double px = bx + x + 0.5, pz = bz + z + 0.5;
            double best = 1e9;
            for (int i = 0; i < ns; i += 4) {
                double ax = seg[i], az = seg[i + 1], qx = seg[i + 2], qz = seg[i + 3];
                double vx = qx - ax, vz = qz - az, l2 = vx * vx + vz * vz;
                double t = l2 > 0 ? Math.max(0, Math.min(1, ((px - ax) * vx + (pz - az) * vz) / l2)) : 0;
                double dx = ax + vx * t - px, dz = az + vz * t - pz;
                best = Math.min(best, dx * dx + dz * dz);
            }
            if (best > 1.6 * 1.6) continue;
            int k = z * 16 + x, y = cs.surfaceY[k];
            if (cs.waterY[k] != ColumnSampler.NO_WATER && cs.waterY[k] > y) {
                if (cs.kind[k] == ColumnSampler.RIVER) {                       // bridge deck over the river
                    mp.set(bx + x, cs.waterY[k] + 2, bz + z);
                    chunk.setBlockState(mp, plank, false);
                }
                continue;
            }
            mp.set(bx + x, y, bz + z);
            BlockState cur = chunk.getBlockState(mp);
            if (cur.isAir() || !cur.getFluidState().isEmpty()) continue;
            int w = 16 + 2 * ColumnSampler.RIM, r = (z + ColumnSampler.RIM) * w + x + ColumnSampler.RIM;
            int steep = Math.max(Math.max(Math.abs(y - rim[r - 1]), Math.abs(y - rim[r + 1])), Math.max(Math.abs(y - rim[r - w]), Math.abs(y - rim[r + w])));
            boolean worn = ((Hash.hash(seed ^ 0x40AEL, bx + x, bz + z) >>> 60) & 3) == 0;
            chunk.setBlockState(mp, steep >= 2 ? (worn ? cobble : gravel) : (worn ? gravel : path), false);
            mp.setY(y + 1);
            if (!chunk.getBlockState(mp).isAir()) chunk.setBlockState(mp, Blocks.AIR.defaultBlockState(), false);
        }
    }

    /** Village sites {x, z, k, l} whose centre lies in the block rectangle grown by {@code margin} (LODs). */
    public static List<int[]> sitesIn(GeoChunkGenerator gen, long seed, int x0, int z0, int x1, int z1, int margin) {
        List<int[]> out = new ArrayList<>();
        StructureGroups.Group g = settlements();
        if (g == null) return out;
        double mul = GeoState.structureSpacing * StructureRarity.mul(g.placement0);
        int cellB = Math.max(2, (int) Math.round(g.spacing * mul)) * 16;
        for (int l = Math.floorDiv(z0 - margin, cellB); l <= Math.floorDiv(z1 + margin, cellB); l++)
            for (int k = Math.floorDiv(x0 - margin, cellB); k <= Math.floorDiv(x1 + margin, cellB); k++) {
                int[] a = site(gen, g, seed, mul, k, l);
                if (a != null && a[0] >= x0 - margin && a[0] <= x1 + margin && a[1] >= z0 - margin && a[1] <= z1 + margin) out.add(a);
            }
        return out;
    }

    /** Routed road polylines crossing the block rectangle (same routes the chunks paint; LODs). */
    public static List<double[]> pathsIn(GeoChunkGenerator gen, long seed, int x0, int z0, int x1, int z1) {
        List<double[]> paths = new ArrayList<>();
        StructureGroups.Group g = settlements();
        if (g == null) return paths;
        double mul = GeoState.structureSpacing * StructureRarity.mul(g.placement0);
        int sp = Math.max(2, (int) Math.round(g.spacing * mul));
        double cellBlocks = sp * 16.0, linkMax = 4.5 * cellBlocks;
        for (int l = Math.floorDiv(z0, sp * 16) - R; l <= Math.floorDiv(z1, sp * 16) + R; l++)
            for (int k = Math.floorDiv(x0, sp * 16) - R; k <= Math.floorDiv(x1, sp * 16) + R; k++)
                for (Link q : links(gen, g, seed, mul, k, l, linkMax)) {
                    if (x1 < q.minX || x0 > q.maxX || z1 < q.minZ || z0 > q.maxZ) continue;
                    double[] p = path(gen, q);
                    if (p.length >= 4) paths.add(p);
                }
        return paths;
    }

    /** Dev summary: village sites and road links within {@code r} grid cells of a block position. */
    public static String debugSummary(GeoChunkGenerator gen, long seed, int x, int z, int r) {
        StructureGroups.Group g = settlements();
        if (g == null) return "no settlement group";
        double mul = GeoState.structureSpacing * StructureRarity.mul(g.placement0);
        int sp = Math.max(2, (int) Math.round(g.spacing * mul));
        int ck = Math.floorDiv(x, sp * 16), cl = Math.floorDiv(z, sp * 16);
        StringBuilder sb = new StringBuilder();
        int sites = 0, links = 0, routed = 0;
        long t0 = System.nanoTime();
        for (int l = cl - r; l <= cl + r; l++) for (int k = ck - r; k <= ck + r; k++) {
            int[] a = site(gen, g, seed, mul, k, l);
            if (a == null) continue;
            sites++;
            for (int[] b : nearest(gen, g, seed, mul, a, 4.5 * sp * 16)) {
                if (b[2] < a[2] || (b[2] == a[2] && b[3] < a[3])) continue;
                links++;
                long key = Hash.hash(seed ^ 0x40ADL, a[2] * 31 + b[2], a[3] * 31 + b[3]);
                double[] p = PATHS.computeIfAbsent(key, kk -> route(gen.model(), a, b));
                if (p.length >= 4) {
                    routed++;
                    if (routed <= 3) sb.append(String.format(" [%d,%d -> %d,%d: %d pts, mid %d,%d]", a[0], a[1], b[0], b[1], p.length / 2,
                            (int) p[(p.length / 4) * 2], (int) p[(p.length / 4) * 2 + 1]));
                }
            }
        }
        return String.format("spacing %d chunks, %d village sites, %d links, %d routed in %d ms%s", sp, sites, links, routed,
                (System.nanoTime() - t0) / 1_000_000, sb);
    }

    private static List<int[]> nearest(GeoChunkGenerator gen, StructureGroups.Group g, long seed, double mul, int[] a, double maxD) {
        List<int[]> cand = new ArrayList<>();
        for (int l = a[3] - 5; l <= a[3] + 5; l++) for (int k = a[2] - 5; k <= a[2] + 5; k++) {
            if (k == a[2] && l == a[3]) continue;
            int[] b = site(gen, g, seed, mul, k, l);
            if (b != null && com.geoforge.core.math.Noise.hypot(b[0] - a[0], b[1] - a[1]) <= maxD) cand.add(b);
        }
        cand.sort(Comparator.comparingDouble(b -> com.geoforge.core.math.Noise.hypot(b[0] - a[0], b[1] - a[1])));
        return cand.size() > 2 ? cand.subList(0, 2) : cand;
    }

    /** A* route on a 32-block grid between two sites; returns a smoothed polyline {x0,z0,x1,z1,...} or empty. */
    private static double[] route(WorldModel m, int[] a, int[] b) {
        double span = com.geoforge.core.math.Noise.hypot(a[0] - b[0], a[1] - b[1]);
        final int GRID = span > 4000 ? 64 : span > 2000 ? 48 : 32;     // coarser search grid for long links
        int x0 = Math.min(a[0], b[0]) - 12 * GRID, z0 = Math.min(a[1], b[1]) - 12 * GRID;
        int w = (Math.max(a[0], b[0]) + 12 * GRID - x0) / GRID + 1, h = (Math.max(a[1], b[1]) + 12 * GRID - z0) / GRID + 1;
        if ((long) w * h > 90_000) return new double[0];
        ColumnSampler cs = sampler(m);
        float[] hgt = new float[w * h];
        byte[] kind = new byte[w * h];
        for (int bz = 0; bz < h; bz += 16) for (int bx = 0; bx < w; bx += 16) {
            cs.prepare(x0 + bx * GRID, z0 + bz * GRID, 16, GRID);
            for (int z = 0; z < 16 && bz + z < h; z++) for (int x = 0; x < 16 && bx + x < w; x++) {
                int k = z * 16 + x, o = (bz + z) * w + bx + x;
                hgt[o] = cs.surfaceY[k];
                kind[o] = cs.waterY[k] != ColumnSampler.NO_WATER && cs.waterY[k] > cs.surfaceY[k] ? cs.kind[k] : ColumnSampler.LAND;
            }
        }
        int s = ((a[1] - z0) / GRID) * w + (a[0] - x0) / GRID, t = ((b[1] - z0) / GRID) * w + (b[0] - x0) / GRID;
        double[] g = new double[w * h];
        Arrays.fill(g, Double.MAX_VALUE);
        int[] from = new int[w * h];
        Arrays.fill(from, -1);
        PriorityQueue<double[]> open = new PriorityQueue<>(Comparator.comparingDouble(o -> o[0]));
        g[s] = 0;
        int tx = t % w, tz = t / w;
        open.add(new double[]{com.geoforge.core.math.Noise.hypot(s % w - tx, s / w - tz) * GRID, s});
        boolean done = false;
        while (!open.isEmpty()) {
            double[] cur = open.poll();
            int c = (int) cur[1];
            if (c == t) { done = true; break; }
            if (cur[0] - com.geoforge.core.math.Noise.hypot(c % w - tx, c / w - tz) * GRID > g[c] + 1e-6) continue;
            int cx = c % w, cz = c / w;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                int nx = cx + dx, nz = cz + dz;
                if (nx < 0 || nz < 0 || nx >= w || nz >= h) continue;
                int n = nz * w + nx;
                byte kk = kind[n];
                if (kk == ColumnSampler.OCEAN || kk == ColumnSampler.LAKE || kk == ColumnSampler.SALT_LAKE || kk == ColumnSampler.LAVA) continue;
                double dist = (dx != 0 && dz != 0 ? 1.4142 : 1) * GRID;
                double dh = Math.abs(hgt[n] - hgt[c]);
                double grade = dh / dist;
                if (grade > 0.45) continue;                                   // too steep for a road
                // a smooth "land use" field makes routes wander like real country roads instead of ruler lines
                double wx = x0 + nx * GRID, wz = z0 + nz * GRID;
                double wander = 0.5 + 0.5 * com.geoforge.core.math.Noise.fbm(0x40A0L, wx / 420.0, wz / 420.0, 2);
                double cost = dist * (1 + 9 * grade * grade) * (0.75 + 0.6 * wander) + 3.0 * dh + (kk == ColumnSampler.RIVER ? 180 : 0);
                double ng = g[c] + cost;
                if (ng < g[n]) {
                    g[n] = ng; from[n] = c;
                    open.add(new double[]{ng + com.geoforge.core.math.Noise.hypot(nx - tx, nz - tz) * GRID, n});
                }
            }
        }
        if (!done) return new double[0];
        ArrayList<double[]> pts = new ArrayList<>();
        for (int c = t; c != -1; c = from[c]) pts.add(new double[]{x0 + (c % w) * GRID + GRID * 0.5, z0 + (c / w) * GRID + GRID * 0.5});
        Collections.reverse(pts);
        pts.set(0, new double[]{a[0], a[1]});
        pts.set(pts.size() - 1, new double[]{b[0], b[1]});
        // Chaikin smoothing: grid corners -> curving road
        for (int it = 0; it < 3; it++) {
            ArrayList<double[]> q = new ArrayList<>();
            q.add(pts.get(0));
            for (int i = 0; i + 1 < pts.size(); i++) {
                double[] p0 = pts.get(i), p1 = pts.get(i + 1);
                q.add(new double[]{0.75 * p0[0] + 0.25 * p1[0], 0.75 * p0[1] + 0.25 * p1[1]});
                q.add(new double[]{0.25 * p0[0] + 0.75 * p1[0], 0.25 * p0[1] + 0.75 * p1[1]});
            }
            q.add(pts.get(pts.size() - 1));
            pts = q;
        }
        double[] out = new double[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) { out[2 * i] = pts.get(i)[0]; out[2 * i + 1] = pts.get(i)[1]; }
        return out;
    }
}
