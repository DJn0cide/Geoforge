package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.sim.PriorityFlood;
import com.geoforge.core.sim.TerrainFunctions;

/**
 * L2 runtime terrain: per-column surface height, water level and water kind, computed on demand from
 * the macro model (no cross-chunk state). NOT thread-safe: use one instance per thread.
 * All inputs/outputs in GAME coordinates (the spawn offset is applied internally).
 */
public final class ColumnSampler {
    public static final int SEA_Y = 63;
    public static final int NO_WATER = Integer.MIN_VALUE;
    /** POOL: small standing water that does not change the biome (bog pools, tidal creeks, mangrove flats). */
    public static final byte LAND = 0, OCEAN = 1, RIVER = 2, LAKE = 3, SALT_FLAT = 4, SALT_LAKE = 5, BEACH = 6, LAVA = 7, POOL = 8;
    /** Surface landform tags ({@link #special}): materials, tree cover and small decorations follow them. */
    public static final byte SP_NONE = 0, SP_SPRING_POOL = 1, SP_SINTER = 2, SP_AVALANCHE = 3, SP_SCAR = 4, SP_BURN = 5,
            SP_WINDTHROW = 6, SP_BOG = 7, SP_MARSH = 8, SP_MANGROVE = 9, SP_REEF = 10, SP_KELP = 11, SP_SEAGRASS = 12,
            SP_PAVEMENT = 13, SP_WADI = 14, SP_OASIS = 15, SP_YARDANG = 16, SP_POLYGON = 17, SP_PINGO = 18,
            SP_LAVAFLOW = 19, SP_OBSIDIAN = 20, SP_VENT = 21, SP_TOR = 22, SP_INSELBERG = 23;
    public static final int MAX = 64;   // largest grid per prepare (DH LODs sample 64x64 at once)

    private final WorldModel model;
    private final MacroL0 l0;
    private final HydroL1 hy;
    private final long seed, sDetail, sRidge, sMeander, sLake, sHill, sHill2, sWarp, sSmall, sMicro, sMesa, sCliff, sGorge, sLush,
            sLith, sHard, sVal1, sVal2, sValW;
    private final double[] dtmp = new double[3];
    /** Dev: components of the last detail() call {amp, hills, valleys, micro, broad, hillReg, relPot, basin, karst}. */
    public final double[] dbg = new double[12];

    // geology lattice (slow fields) per prepare(): GN x GN points, bilinear in between
    private static final int GN = 5;
    private static final int F_ARC = Geology.F_ARC, F_AGE = Geology.F_AGE, F_RIFT = Geology.F_RIFT, F_HUM = Geology.F_HUM,
            F_TEMP = Geology.F_TEMP, F_REGION = Geology.F_REGION, F_LITH = Geology.F_LITH, F_HARD = Geology.F_HARD,
            F_CLIFF = Geology.F_CLIFF, F_MESA = Geology.F_MESA, F_GORGE = Geology.F_GORGE, NF = Geology.NF;
    private final Geology geo;
    private final double[] lat = new double[GN * GN * NF];
    private final double[] latG = new double[GN * GN * 2];   // gradient of the terrain shape at lattice nodes
    private double gradX, gradZ;                              // interpolated for the current column
    private final double[] gf = new double[NF];
    private int latN;
    private double latX0, latZ0, latSp;
    private final int minY, maxY;
    private final double erosion, hs, invWs, cdet;
    private final int l1cell;
    private final long sSquig, sErg, sCoast, sVolc;

    // outputs (index = z * size + x)
    public final int[] surfaceY = new int[MAX * MAX + 1];
    public final int[] waterY = new int[MAX * MAX + 1];
    public final byte[] kind = new byte[MAX * MAX + 1];
    /** Macro (pre-carving) elevation above sea, blocks. */
    public final float[] macroElev = new float[MAX * MAX + 1];
    /** Horizontal distance (blocks) from the nearest river channel edge; 0 inside a channel, 1e6 if none near. */
    public final float[] riverDist = new float[MAX * MAX + 1];
    /** Surface height above that river's water level (blocks). */
    public final float[] riverRise = new float[MAX * MAX + 1];
    /** Topographic position -1 (valley floor) .. +1 (hill/ridge top), for biome zonation. */
    public final float[] topo = new float[MAX * MAX + 1];
    /** Local slope of the terrain shape (rise per block). */
    public final float[] slope = new float[MAX * MAX + 1];
    /** Shade: +1 pole-facing (shaded) slope, -1 sun-facing, 0 flat. */
    public final float[] aspect = new float[MAX * MAX + 1];
    /** Width (blocks) of that nearest river, 0 if none. */
    public final float[] riverWidth = new float[MAX * MAX + 1];
    /** Volcanic ground 0..1 (1 near a volcano's summit), for surface materials. */
    public final float[] volcanic = new float[MAX * MAX + 1];
    /** Dry terrain (detail and drainage valleys, before lakes, rivers, volcanoes) - input of the erosion tiles. */
    public final float[] dryE = new float[MAX * MAX + 1];
    /** Erodibility 0..~1.5 of the column (rain, rock, climate) - input of the erosion tiles. */
    public final float[] erodibility = new float[MAX * MAX + 1];
    /** Special surface (SP_*): hot springs, scars, wetlands, reefs, desert and tundra forms, lava flows, outcrops. */
    public final byte[] special = new byte[MAX * MAX + 1];
    /** Tree cover factor 0..1 on top of the biome's own density: stand age, burns, windthrow, avalanche tracks. */
    public final float[] treeF = new float[MAX * MAX + 1];
    /** Dev: blocks the river floodplain fill raised the column by. */
    public final float[] fillUp = new float[MAX * MAX + 1];
    /** Set on samplers that build erosion tiles (no recursion). */
    public boolean noErosion;
    public int size, step, minX, minZ;

    // L1 node cache
    private int ni0, nj0, nw, nh;
    private double[] nodes = new double[64];

    // river segments: 9 points each
    private static final int PTS = 17;
    private int segCount;
    private double[] segX = new double[PTS * 64], segZ = new double[PTS * 64];
    private double[] segLevelA = new double[64], segLevelB = new double[64], segWA = new double[64], segWB = new double[64];
    private double[] segMinX = new double[64], segMaxX = new double[64], segMinZ = new double[64], segMaxZ = new double[64];
    // valley shape per segment end: incision depth, canyon-ness (0 = open valley, 1 = gorge), floodplain half-width
    private double[] segDA = new double[64], segDB = new double[64], segCA = new double[64], segCB = new double[64],
            segFA = new double[64], segFB = new double[64], segReach = new double[64];
    // mountain valley form per segment end: glacial trough share, V-valley share, cut below the macro surface
    private double[] segGA = new double[64], segGB = new double[64], segVA = new double[64], segVB = new double[64],
            segKA = new double[64], segKB = new double[64];

    public ColumnSampler(WorldModel model, int minY, int maxY) {
        this.model = model;
        this.l0 = model.l0;
        this.hy = model.hydro;
        this.seed = model.settings.seed();
        this.sDetail = Hash.hash(seed, 0x2D1L);
        this.sRidge = Hash.hash(seed, 0x2D2L);
        this.sMeander = Hash.hash(seed, 0x2D3L);
        this.sLake = Hash.hash(seed, 0x2D4L);
        this.sHill = Hash.hash(seed, 0x2D5L);
        this.sHill2 = Hash.hash(seed, 0x2D6L);
        this.sWarp = Hash.hash(seed, 0x2D7L);
        this.sSmall = Hash.hash(seed, 0x2D8L);
        this.sMicro = Hash.hash(seed, 0x2D9L);
        this.sMesa = Hash.hash(seed, 0x2DAL);
        this.sCliff = Hash.hash(seed, 0x2DBL);
        this.sGorge = Hash.hash(seed, 0x2DCL);
        this.sLush = Hash.hash(seed, 0x2DDL);
        this.sLith = Hash.hash(seed, 0x2DEL);
        this.sHard = Hash.hash(seed, 0x2DFL);
        this.sVal1 = Hash.hash(seed, 0x2E0L);
        this.sVal2 = Hash.hash(seed, 0x2E1L);
        this.sValW = Hash.hash(seed, 0x2E2L);
        this.erosion = model.settings.erosion();
        this.hs = model.hScale();                                   // map units per game block
        this.invWs = 1.0 / model.settings.worldScale();             // map -> detail coordinates
        this.cdet = model.settings.horizontalScale();               // detail units per game block
        this.l1cell = TerrainFunctions.l1Cell(model.settings);
        this.sSquig = Hash.hash(seed, 0x2E3L);
        this.sErg = Hash.hash(seed, 0x2E4L);
        this.sCoast = Hash.hash(seed, 0x2E5L);
        this.sVolc = Hash.hash(seed, 0x2E6L);
        this.sDrain = Hash.hash(seed, 0x2E7L);
        this.geo = new Geology(model.l0);
        this.minY = minY;
        this.maxY = maxY;
    }

    public WorldModel model() { return model; }

    /** Sample a size x size grid of columns starting at game (gx, gz) with the given block step. */
    public void prepare(int gx, int gz, int size, int step) {
        this.size = size;
        this.step = step;
        this.minX = gx;
        this.minZ = gz;
        double mx0 = model.toMapX(gx), mz0 = model.toMapZ(gz);
        double ms = step * hs;                                     // map units between samples
        double mx1 = mx0 + (size - 1) * ms, mz1 = mz0 + (size - 1) * ms;
        double cm = 16 * hs + 16;     // margin for the shoreline gradient
        cacheNodes(mx0 - cm, mz0 - cm, mx1 + cm, mz1 + cm);
        buildLattice(mx0, mz0, (size - 1) * ms);
        gatherRivers(mx0, mz0, mx1, mz1);
        gatherVolcanoes(mx0, mz0, mx1, mz1);
        gatherPonds(mx0, mz0, mx1, mz1);
        buildDrainage(mx0, mz0, mx1, mz1);
        for (int zz = 0; zz < size; zz++) {
            for (int xx = 0; xx < size; xx++) {
                column(zz * size + xx, mx0 + xx * ms, mz0 + zz * ms);
            }
        }
        if (size >= 4 && !NO_CONTAIN) containLakes(mx0, mz0, ms);
    }

    static final boolean NO_TRIB_CAP = Boolean.getBoolean("geoforge.dev.noTribCap");   // dev comparison only
    static final boolean NO_CONTAIN = Boolean.getBoolean("geoforge.dev.noContain");   // dev comparison only
    private final int[] ringSurf = new int[4 * MAX + 4], ringWater = new int[4 * MAX + 4];
    private final byte[] ringKind = new byte[4 * MAX + 4];

    private static boolean standingWater(byte k, int w) {
        return w != NO_WATER && (k == LAKE || k == SALT_LAKE || k == SALT_FLAT || k == POOL);
    }

    /**
     * No lake water may stand next to lower dry ground (it would hang as a wall): lake levels come from the smooth L1
     * surface while the detail terrain (alpine and drainage valleys) can drop below them right beside the shore. Dry
     * columns next to standing water are raised to its level. The neighbours just outside the grid are sampled too,
     * so both chunks of a border agree (each raises only its own columns, from the same inputs).
     */
    private void containLakes(double mx0, double mz0, double ms) {
        final int n = size, SP = MAX * MAX;
        boolean any = false;
        for (int k = 0; k < n * n; k++) if (standingWater(kind[k], waterY[k])) { any = true; break; }
        if (!any && pCount == 0 && vCount == 0) {
            // no ponds/craters near: only an L1 lake can stand next to this grid
            double mx1 = mx0 + (n - 1) * ms, mz1 = mz0 + (n - 1) * ms;
            int i0 = Noise.fastFloor(mx0 / l1cell - 0.5) - 1, i1 = Noise.fastFloor(mx1 / l1cell - 0.5) + 2;
            int j0 = Noise.fastFloor(mz0 / l1cell - 0.5) - 1, j1 = Noise.fastFloor(mz1 / l1cell - 0.5) + 2;
            boolean lakeNear = false;
            for (int j = j0; j <= j1 && !lakeNear; j++) for (int i = i0; i <= i1; i++) if (hy.lake(i, j) >= 0) { lakeNear = true; break; }
            if (!lakeNear) return;
        }
        // ring order: top row (z=-1, x=-1..n), bottom row (z=n), left column (x=-1, z=0..n-1), right column (x=n)
        int r = 0;
        boolean ringWaterAny = false;
        for (int side = 0; side < 4; side++) {
            int cnt = side < 2 ? n + 2 : n;
            for (int t = 0; t < cnt; t++) {
                int xx = side < 2 ? t - 1 : (side == 2 ? -1 : n), zz = side < 2 ? (side == 0 ? -1 : n) : t;
                column(SP, mx0 + xx * ms, mz0 + zz * ms);
                ringSurf[r] = surfaceY[SP]; ringWater[r] = waterY[SP]; ringKind[r] = kind[SP];
                if (standingWater(kind[SP], waterY[SP])) ringWaterAny = true;
                r++;
            }
        }
        if (!any && !ringWaterAny) return;
        // small pools (bog hollows, creeks) take the lowest level of the pools they touch, so neighbouring pools never
        // stand at different heights side by side
        for (int it = 0, changed = 1; changed != 0 && it < 8; it++) {
            changed = 0;
            for (int zz = 0; zz < n; zz++) for (int xx = 0; xx < n; xx++) {
                int k = zz * n + xx;
                if (kind[k] != POOL || waterY[k] == NO_WATER) continue;
                for (int d = 0; d < 4; d++) {
                    int x2 = xx + (d == 0 ? -1 : d == 1 ? 1 : 0), z2 = zz + (d == 2 ? -1 : d == 3 ? 1 : 0);
                    int w; byte kk;
                    if (x2 >= 0 && z2 >= 0 && x2 < n && z2 < n) { w = waterY[z2 * n + x2]; kk = kind[z2 * n + x2]; }
                    else { int ri = ringIndex(x2, z2, n); w = ringWater[ri]; kk = ringKind[ri]; }
                    if (standingWater(kk, w) && w < waterY[k]) { waterY[k] = w; changed = 1; }
                }
                if (waterY[k] <= surfaceY[k]) { waterY[k] = NO_WATER; kind[k] = LAND; }
            }
        }
        int[] raise = new int[n * n];
        for (int zz = 0; zz < n; zz++) for (int xx = 0; xx < n; xx++) {
            int k = zz * n + xx;
            if (waterY[k] != NO_WATER) continue;
            int need = Integer.MIN_VALUE;
            for (int d = 0; d < 4; d++) {
                int x2 = xx + (d == 0 ? -1 : d == 1 ? 1 : 0), z2 = zz + (d == 2 ? -1 : d == 3 ? 1 : 0);
                int w; byte kk;
                if (x2 >= 0 && z2 >= 0 && x2 < n && z2 < n) { w = waterY[z2 * n + x2]; kk = kind[z2 * n + x2]; }
                else {
                    int ri = ringIndex(x2, z2, n);
                    w = ringWater[ri]; kk = ringKind[ri];
                }
                if (standingWater(kk, w)) need = Math.max(need, w);
            }
            raise[k] = need;
        }
        for (int k = 0; k < n * n; k++) if (raise[k] != Integer.MIN_VALUE && surfaceY[k] < raise[k]) surfaceY[k] = raise[k];
    }

    private static int ringIndex(int x, int z, int n) {
        if (z == -1) return x + 1;
        if (z == n) return n + 2 + x + 1;
        if (x == -1) return 2 * (n + 2) + z;
        return 2 * (n + 2) + n + z;
    }

    /** Convenience single-column sample; returns surface y (results in index 0). */
    public int sampleColumn(int gx, int gz) {
        prepare(gx, gz, 1, 1);
        return surfaceY[0];
    }

    /** Datum (game y) for a position, quantised to 4 blocks. */
    public int datumY(int gx, int gz) {
        double mx = model.toMapX(gx), mz = model.toMapZ(gz);
        // the datum is a regional minimum; never let interpolation put it above the local macro surface
        double d = Math.min(l0.datum(mx, mz), l0.elevation(mx, mz) - 10);
        return SEA_Y + 4 * (int) Math.round(Math.max(0, d) / 4.0);
    }

    // ------------------------------------------------------------------ geology lattice
    private void buildLattice(double mx0, double mz0, double span) {
        latN = span <= 0 ? 1 : GN;
        latX0 = mx0; latZ0 = mz0;
        latSp = latN == 1 ? 1 : span / (GN - 1);
        for (int j = 0; j < latN; j++) for (int i = 0; i < latN; i++)
            geology(mx0 + i * latSp, mz0 + j * latSp, lat, (j * latN + i) * NF);
        // downhill direction for the erosion filter: central differences of the shape at each node (fixed h, so
        // neighbouring chunks agree), interpolated per column
        {   // always: biome zonation needs the same slope at every sampling step (LOD/chunk parity)
            double h = 6 * hs;
            for (int j = 0; j < latN; j++) for (int i = 0; i < latN; i++) {
                int o = (j * latN + i);
                System.arraycopy(lat, o * NF, gf, 0, NF);
                double x = mx0 + i * latSp, z = mz0 + j * latSp;
                double ex1 = shapeAt(x + h, z), ex0 = shapeAt(x - h, z), ez1 = shapeAt(x, z + h), ez0 = shapeAt(x, z - h);
                latG[o * 2] = (ex1 - ex0) / (2 * h);
                latG[o * 2 + 1] = (ez1 - ez0) / (2 * h);
            }
        }
    }

    private double shapeAt(double x, double z) {
        double b = coastBase(x, z);
        return b + shapeDetail(x * invWs, z * invWs, b, false);
    }

    private void geology(double mx, double mz, double[] out, int o) { geo.sample(mx, mz, out, o); }

    private void geoAt(double mx, double mz) {
        if (latN == 1) { System.arraycopy(lat, 0, gf, 0, NF); gradX = latG[0]; gradZ = latG[1]; return; }
        double fx = Noise.clamp((mx - latX0) / latSp, 0, GN - 1.0001), fz = Noise.clamp((mz - latZ0) / latSp, 0, GN - 1.0001);
        int i = (int) fx, j = (int) fz;
        double tx = fx - i, tz = fz - j;
        int a = (j * GN + i) * NF, b = a + NF, c = a + GN * NF, d = c + NF;
        for (int f = 0; f < NF; f++) {
            double top = lat[a + f] + (lat[b + f] - lat[a + f]) * tx;
            double bot = lat[c + f] + (lat[d + f] - lat[c + f]) * tx;
            gf[f] = top + (bot - top) * tz;
        }
        int ga = (j * GN + i) * 2, gb = ga + 2, gc = ga + GN * 2, gd = gc + 2;
        for (int f = 0; f < 2; f++) {
            double top = latG[ga + f] + (latG[gb + f] - latG[ga + f]) * tx;
            double bot = latG[gc + f] + (latG[gd + f] - latG[gc + f]) * tx;
            if (f == 0) gradX = top + (bot - top) * tz; else gradZ = top + (bot - top) * tz;
        }
    }

    // ------------------------------------------------------------------ L1 nodes
    private void cacheNodes(double mx0, double mz0, double mx1, double mz1) {
        int cs = l1cell;
        ni0 = Noise.fastFloor(mx0 / cs - 0.5) - 1;
        nj0 = Noise.fastFloor(mz0 / cs - 0.5) - 1;
        int ni1 = Noise.fastFloor(mx1 / cs - 0.5) + 2;
        int nj1 = Noise.fastFloor(mz1 / cs - 0.5) + 2;
        nw = ni1 - ni0 + 1;
        nh = nj1 - nj0 + 1;
        if (nodes.length < nw * nh) nodes = new double[nw * nh * 2];
        for (int j = 0; j < nh; j++)
            for (int i = 0; i < nw; i++)
                nodes[j * nw + i] = l1Node(ni0 + i, nj0 + j);
    }

    /** L1 node elevation including the drainage incision computed by the hydrology. */
    private double l1Node(int i, int j) {
        return TerrainFunctions.l1Elevation(l0, seed, i, j) - hy.incision(i, j);
    }

    private double node(int i, int j) {
        int a = i - ni0, b = j - nj0;
        if (a < 0 || b < 0 || a >= nw || b >= nh) return l1Node(i, j);   // outside the cache
        return nodes[b * nw + a];
    }

    /** L1 surface with nodes outside lake {@code id} raised to at least {@code floor}. */
    private double l1BicubicLake(double mx, double mz, int id, double floor) {
        int cs = l1cell;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double[] r = lakeRow;
        for (int q = 0; q < 4; q++) {
            int jj = j - 1 + q;
            r[q] = Noise.cubic(lakeNode(i - 1, jj, id, floor), lakeNode(i, jj, id, floor), lakeNode(i + 1, jj, id, floor),
                    lakeNode(i + 2, jj, id, floor), tx);
        }
        return Noise.cubic(r[0], r[1], r[2], r[3], tz);
    }

    private double lakeNode(int i, int j, int id, double floor) {
        double v = node(i, j);
        return hy.lake(i, j) == id ? v : Math.max(v, floor);
    }

    private double l1Bicubic(double mx, double mz) {
        int cs = l1cell;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double r0 = Noise.cubic(node(i - 1, j - 1), node(i, j - 1), node(i + 1, j - 1), node(i + 2, j - 1), tx);
        double r1 = Noise.cubic(node(i - 1, j), node(i, j), node(i + 1, j), node(i + 2, j), tx);
        double r2 = Noise.cubic(node(i - 1, j + 1), node(i, j + 1), node(i + 1, j + 1), node(i + 2, j + 1), tx);
        double r3 = Noise.cubic(node(i - 1, j + 2), node(i, j + 2), node(i + 1, j + 2), node(i + 2, j + 2), tx);
        return Noise.cubic(r0, r1, r2, r3, tz);
    }

    // ------------------------------------------------------------------ rivers
    private static final double REACH = 700, MAX_REACH = 2200;

    private boolean mouth; // the segment being added drains into the sea: carry the channel out past the shoreline

    // river deltas (mouths of big rivers): mouth point (map), width (blocks), seaward direction
    private int dCount;
    private final double[] dX = new double[16], dZ = new double[16], dW = new double[16], dUX = new double[16], dUZ = new double[16];

    private void gatherRivers(double mx0, double mz0, double mx1, double mz1) {
        segCount = 0;
        dCount = 0;
        mouth = false;
        int cs = l1cell;
        int r = Math.min(14, (int) Math.ceil(2300 * hs / cs) + 1); // cover the widest valley reach (blocks -> cells)
        int i0 = Noise.fastFloor(mx0 / cs) - r, i1 = Noise.fastFloor(mx1 / cs) + r;
        int j0 = Noise.fastFloor(mz0 / cs) - r, j1 = Noise.fastFloor(mz1 / cs) + r;
        for (int j = j0; j <= j1; j++) {
            for (int i = i0; i <= i1; i++) {
                int p = hy.river(i, j);
                if (p == 0) continue;
                int d = HydroL1.dir(p);
                int ri = i + PriorityFlood.DX[d], rj = j + PriorityFlood.DZ[d];
                double la = HydroL1.level(p), wa = HydroL1.width(p);
                double lb, wb;
                boolean endLake = false;
                int rp = hy.river(ri, rj);
                if (rp != 0) { lb = HydroL1.level(rp); wb = HydroL1.width(rp); }
                else {
                    int lk = hy.lake(ri, rj);
                    if (lk >= 0) { lb = Math.min(la, hy.lakeLevel[lk]); endLake = true; }
                    else {
                        double eb = l1Node(ri, rj);
                        lb = Math.min(la, Math.max(0, eb));
                        mouth = eb <= 2;
                        if (mouth && wa >= 30 && dCount < dX.length) {
                            dX[dCount] = (ri + 0.5) * cs; dZ[dCount] = (rj + 0.5) * cs; dW[dCount] = wa;
                            double len = Math.hypot(PriorityFlood.DX[d], PriorityFlood.DZ[d]);
                            dUX[dCount] = PriorityFlood.DX[d] / len; dUZ[dCount] = PriorityFlood.DZ[d] / len;
                            dCount++;
                        }
                    }
                    wb = mouth ? wa * 1.6 : wa;
                }
                addSegment(i, j, ri, rj, la, Math.min(la, lb), wa, wb, endLake, rp, mx0, mz0, mx1, mz1);
                mouth = false;
            }
        }
    }

    /** River node position: cell centre jittered (deterministic), so channels don't follow the 512-block grid. */
    private double nodeX(int i, int j) { return (i + 0.5 + 0.34 * Hash.signed(Hash.hash(sMeander ^ 0x4E1L, i, j))) * l1cell; }
    private double nodeZ(int i, int j) { return (j + 0.5 + 0.34 * Hash.signed(Hash.hash(sMeander ^ 0x4E2L, i, j))) * l1cell; }

    /** Main upstream cell (widest river cell draining into (i,j)), or null. */
    private int[] upstream(int i, int j) {
        int best = -1, bi = 0, bj = 0;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            int p = hy.river(i + dx, j + dz);
            if (p == 0) continue;
            int d = HydroL1.dir(p);
            if (i + dx + PriorityFlood.DX[d] != i || j + dz + PriorityFlood.DZ[d] != j) continue;
            int wdt = HydroL1.width(p);
            if (wdt > best) { best = wdt; bi = i + dx; bj = j + dz; }
        }
        return best < 0 ? null : new int[]{bi, bj};
    }

    private void addSegment(int i, int j, int ri, int rj, double la, double lb, double wa, double wb, boolean endLake, int rp,
                            double mx0, double mz0, double mx1, double mz1) {
        double ax = nodeX(i, j), az = nodeZ(i, j), bx = nodeX(ri, rj), bz = nodeZ(ri, rj);
        if (mouth) { // extend into the sea so the channel always reaches real (L2) open water
            bx += (bx - ax) * 1.3; bz += (bz - az) * 1.3;
        }
        // valley shape at both ends (node-based so neighbouring segments agree exactly)
        double cutA = Math.max(0, l1Node(i, j) - la);
        double cutB = Math.max(0, l1Node(ri, rj) - lb);
        double[] va = valley(ax, az, la, wa, nearLake(i, j), cutA);
        double[] vb = endLake ? new double[]{0, 0, wb * 0.5, 0, 0} : valley(bx, bz, lb, wb, nearLake(ri, rj), cutB);
        double slopeMin = Math.min(sideSlope(va[1], wa), sideSlope(vb[1], wb));
        double reach = Math.min(MAX_REACH, Math.max(wa, wb) * 0.5 + Math.max(va[2], vb[2])
                + (Math.max(va[0], vb[0]) + 90) / slopeMin);
        double mtnV = Math.max(va[3] + va[4], vb[3] + vb[4]);
        if (mtnV > 0.01) { // the mountain valley wall must reach the ridges above it
            double cut = Math.max(cutA, cutB), P = 0.7 * cut + (0.3 * cut + 150) / 0.3;
            double x = (-0.3 + Math.sqrt(0.09 + 0.044 * P)) / 0.022;
            reach = Math.max(reach, Math.min(MAX_REACH, Math.max(wa, wb) * 0.5 + Math.max(va[2], vb[2]) + x * 1.1));
        }
        reach = Math.max(reach, Math.max(wa, wb) * 0.5 + REACH);
        double len = Math.sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az));
        double pad = (reach + 16) * hs + 0.6 * len;
        if (Math.max(ax, bx) + pad < mx0 || Math.min(ax, bx) - pad > mx1 || Math.max(az, bz) + pad < mz0 || Math.min(az, bz) - pad > mz1)
            return;
        if (segCount == segLevelA.length) growSegs();
        // Catmull-Rom through upstream(A) - A - B - downstream(B): tangent-continuous across nodes
        int[] up = upstream(i, j);
        double p0x = up != null ? nodeX(up[0], up[1]) : 2 * ax - bx, p0z = up != null ? nodeZ(up[0], up[1]) : 2 * az - bz;
        double p3x, p3z;
        if (rp != 0) {
            int d2 = HydroL1.dir(rp);
            int ni = ri + PriorityFlood.DX[d2], nj = rj + PriorityFlood.DZ[d2];
            p3x = nodeX(ni, nj); p3z = nodeZ(ni, nj);
        } else { p3x = 2 * bx - ax; p3z = 2 * bz - az; }
        double slope = Math.max(0, la - lb) / Math.max(1, len);
        double amp = len * 0.16 / (1.0 + slope * 60.0);
        long hsh = Hash.hash(sMeander, i, j);
        double h1 = Hash.signed(hsh), h2 = Hash.signed(Hash.mix(hsh));
        double nx = -(bz - az) / Math.max(1, len), nz = (bx - ax) / Math.max(1, len);
        int base = segCount * PTS;
        for (int q = 0; q < PTS; q++) {
            double t = q / (double) (PTS - 1), t2 = t * t, t3 = t2 * t;
            double cx = 0.5 * ((2 * ax) + (-p0x + bx) * t + (2 * p0x - 5 * ax + 4 * bx - p3x) * t2 + (-p0x + 3 * ax - 3 * bx + p3x) * t3);
            double cz = 0.5 * ((2 * az) + (-p0z + bz) * t + (2 * p0z - 5 * az + 4 * bz - p3z) * t2 + (-p0z + 3 * az - 3 * bz + p3z) * t3);
            double sn = Math.sin(Math.PI * t);
            double off = amp * (h1 * sn * sn + 0.6 * h2 * sn * Math.sin(2 * Math.PI * t)); // zero offset + slope at nodes
            segX[base + q] = cx + nx * off;
            segZ[base + q] = cz + nz * off;
        }
        double minx = 1e18, maxx = -1e18, minz = 1e18, maxz = -1e18;
        for (int p = 0; p < PTS; p++) {
            minx = Math.min(minx, segX[base + p]); maxx = Math.max(maxx, segX[base + p]);
            minz = Math.min(minz, segZ[base + p]); maxz = Math.max(maxz, segZ[base + p]);
        }
        double reachM = (reach + 16) * hs;    // reach is in blocks; bbox in map units (+ squiggle margin)
        segMinX[segCount] = minx - reachM; segMaxX[segCount] = maxx + reachM;
        segMinZ[segCount] = minz - reachM; segMaxZ[segCount] = maxz + reachM;
        segLevelA[segCount] = la; segLevelB[segCount] = lb;
        segWA[segCount] = wa; segWB[segCount] = wb;
        segDA[segCount] = va[0]; segDB[segCount] = vb[0];
        segCA[segCount] = va[1]; segCB[segCount] = vb[1];
        segFA[segCount] = va[2]; segFB[segCount] = vb[2];
        segReach[segCount] = reach;
        segGA[segCount] = va[3]; segGB[segCount] = vb[3];
        segVA[segCount] = va[4]; segVB[segCount] = vb[4];
        segKA[segCount] = cutA; segKB[segCount] = cutB;
        segCount++;
    }


    // ------------------------------------------------------------------ dendritic drainage (sub-L1 valleys)
    // Dendry-like hierarchy (Gaillard et al. 2019): on each level a jittered grid of points, each linked to its lowest
    // neighbour; a point's height includes the carving of the coarser levels, so finer streams run down into the coarser
    // valleys as tributaries. Routing uses the cheap macro surface minus the L1 drainage incision, so the network follows
    // the regional drainage down to rivers and the sea. Evaluated locally (cached per prepare), identical across chunks.
    private static final double[] DR_CELL = {720, 260, 96};     // blocks
    private static final double[] DR_DEPTH = {32, 15, 6};     // blocks, before the relief factor
    private static final double[] DR_WIDTH = {0.34, 0.3, 0.27}; // half-width, fraction of the cell
    private static final int DRL = 3;
    private final int[] drI0 = new int[DRL], drJ0 = new int[DRL], drN = new int[DRL], drM = new int[DRL];
    private double[][] drPX = new double[DRL][], drPZ = new double[DRL][], drQX = new double[DRL][], drQZ = new double[DRL][],
            drMX = new double[DRL][], drMZ = new double[DRL][], drH = new double[DRL][];
    private boolean[][] drSeg = new boolean[DRL][];
    private final long sDrain;

    /** Routing height at a block position: macro surface minus the L1 drainage incision (bilinear). */
    private double drainBase(double bx, double bz) {
        double mx = bx * hs, mz = bz * hs;
        double e = l0.elevation(mx, mz);
        double gx = mx / l1cell - 0.5, gz = mz / l1cell - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double inc = (hy.incision(i, j) * (1 - tx) + hy.incision(i + 1, j) * tx) * (1 - tz)
                + (hy.incision(i, j + 1) * (1 - tx) + hy.incision(i + 1, j + 1) * tx) * tz;
        return e - inc;
    }

    private void buildDrainage(double mx0, double mz0, double mx1, double mz1) {
        double bx0 = mx0 / hs, bz0 = mz0 / hs, bx1 = mx1 / hs, bz1 = mz1 / hs;
        // margins: columns need segments within 2 cells; points need neighbours and the coarser carving around them
        double[] margin = new double[DRL];
        double acc = 0;
        for (int L = DRL - 1; L >= 0; L--) { acc += 3 * DR_CELL[L]; margin[L] = acc; }
        for (int L = 0; L < DRL; L++) {
            double c = DR_CELL[L];
            if (c < 2.5 * step) { drN[L] = 0; drM[L] = 0; continue; }   // finer than the sampling: invisible, skip
            int i0 = Noise.fastFloor((bx0 - margin[L]) / c), i1 = Noise.fastFloor((bx1 + margin[L]) / c);
            int j0 = Noise.fastFloor((bz0 - margin[L]) / c), j1 = Noise.fastFloor((bz1 + margin[L]) / c);
            int n = i1 - i0 + 1, m = j1 - j0 + 1;
            drI0[L] = i0; drJ0[L] = j0; drN[L] = n; drM[L] = m;
            int sz = n * m;
            if (drPX[L] == null || drPX[L].length < sz) {
                drPX[L] = new double[sz]; drPZ[L] = new double[sz]; drQX[L] = new double[sz]; drQZ[L] = new double[sz];
                drMX[L] = new double[sz]; drMZ[L] = new double[sz]; drH[L] = new double[sz]; drSeg[L] = new boolean[sz];
            }
            double[] PX = drPX[L], PZ = drPZ[L], H = drH[L];
            for (int jj = 0; jj < m; jj++) for (int ii = 0; ii < n; ii++) {
                int k = jj * n + ii;
                long h = Hash.hash(sDrain + L * 0x9E3779B97F4A7C15L, i0 + ii, j0 + jj);
                PX[k] = (i0 + ii + 0.12 + 0.76 * Hash.unit(h)) * c;
                PZ[k] = (j0 + jj + 0.12 + 0.76 * Hash.unit(Hash.mix(h))) * c;
                double hh = drainBase(PX[k], PZ[k]);
                for (int C = 0; C < L; C++) hh -= DR_DEPTH[C] * 1.6 * carveLevel(C, PX[k], PZ[k]);
                H[k] = hh;
            }
            double[] QX = drQX[L], QZ = drQZ[L], MX = drMX[L], MZ = drMZ[L];
            boolean[] SEG = drSeg[L];
            for (int jj = 0; jj < m; jj++) for (int ii = 0; ii < n; ii++) {
                int k = jj * n + ii;
                SEG[k] = false;
                if (ii == 0 || jj == 0 || ii == n - 1 || jj == m - 1) continue;
                int best = -1;
                double bh = H[k];
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    if (di == 0 && dj == 0) continue;
                    int q = (jj + dj) * n + ii + di;
                    // slight preference for the closer (orthogonal) neighbours keeps the network from zig-zagging
                    double hq = H[q] + ((di != 0 && dj != 0) ? 0.15 : 0);
                    if (hq < bh) { bh = hq; best = q; }
                }
                if (best < 0) continue;
                SEG[k] = true;
                QX[k] = PX[best]; QZ[k] = PZ[best];
                double dx = QX[k] - PX[k], dz = QZ[k] - PZ[k];
                double off = (Hash.unit(Hash.hash(sDrain ^ 0x51L, i0 + ii, j0 + jj)) - 0.5) * 0.5;   // meander
                MX[k] = (PX[k] + QX[k]) * 0.5 - dz * off;
                MZ[k] = (PZ[k] + QZ[k]) * 0.5 + dx * off;
            }
        }
    }

    /** 0..1 valley profile of level L at a block position (1 on the channel line). */
    private double carveLevel(int L, double bx, double bz) {
        if (drN[L] == 0) return 0;
        double c = DR_CELL[L];
        int ci = Noise.fastFloor(bx / c), cj = Noise.fastFloor(bz / c);
        int n = drN[L], m = drM[L];
        double best = 1e18;
        double[] PX = drPX[L], PZ = drPZ[L], QX = drQX[L], QZ = drQZ[L], MX = drMX[L], MZ = drMZ[L];
        boolean[] SEG = drSeg[L];
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
            int ii = ci + di - drI0[L], jj = cj + dj - drJ0[L];
            if (ii < 0 || jj < 0 || ii >= n || jj >= m) continue;
            int k = jj * n + ii;
            if (!SEG[k]) continue;
            best = Math.min(best, segDist2(bx, bz, PX[k], PZ[k], MX[k], MZ[k]));
            best = Math.min(best, segDist2(bx, bz, MX[k], MZ[k], QX[k], QZ[k]));
        }
        if (best >= 1e17) return 0;
        double w = DR_WIDTH[L] * c;
        double d = Math.sqrt(best);
        if (d >= w) return 0;
        double t = 1 - d / w;
        return t * t * (3 - 2 * t);
    }

    private static double segDist2(double px, double pz, double ax, double az, double bx, double bz) {
        double vx = bx - ax, vz = bz - az, l2 = vx * vx + vz * vz;
        double t = l2 > 0 ? ((px - ax) * vx + (pz - az) * vz) / l2 : 0;
        t = t < 0 ? 0 : (t > 1 ? 1 : t);
        double dx = ax + vx * t - px, dz = az + vz * t - pz;
        return dx * dx + dz * dz;
    }

    /**
     * Depth (blocks) of the dendritic valleys at a block position. Scaled by the relief potential: little on coastal
     * flats, full on plateaus and hills; reduced in mountain belts (which have their own valley system) and dry
     * sand seas.
     */
    private double drainageCarve(double bx, double bz, double base) {
        double relief = Noise.smoothstep(-6, 50, base) * (1 - 0.55 * oMtn) * (1 - 0.6 * oArid * Noise.smoothstep(0.5, 0.9, oArid));
        if (relief <= 0.01) return 0;
        double d = 0;
        for (int L = 0; L < DRL; L++) {
            double c = carveLevel(L, bx, bz);
            if (L < 2 && c > drAxis) drAxis = c;     // on the axis of a main or secondary valley (wadi floors)
            d += DR_DEPTH[L] * c;
        }
        // higher forelands and plateaus (Prealps, Massif Central) are cut more deeply than coastal lowlands
        return d * relief * (0.6 + 0.6 * erosion) * (1 + 1.3 * Noise.smoothstep(50, 300, base));
    }

    // ------------------------------------------------------------------ small lakes
    // Lakes below the L1 resolution (ponds, kettle lakes, small lakes 15-110 blocks across): many in wet and formerly
    // glaciated country, few in dry country, none on steep ground. Each sits in a gently flattened hollow; its level is
    // just below the lowest point of the smooth macro surface around it, so it can never spill.
    private int pCount;
    private final double[] pX = new double[64], pZ = new double[64], pR = new double[64], pW = new double[64],
            pCos = new double[64], pSin = new double[64], pEl = new double[64], pDepth = new double[64];
    private final long[] pSeed = new long[64];
    private final boolean[] pHot = new boolean[64], pOasis = new boolean[64];
    private static final double P_CELL = 300, P_MAXR = 115;   // blocks

    /** Per-sampler cache of evaluated pond cells: {cx, cz, R, W, cos, sin, el, depth, seed} or an empty array. */
    private final java.util.HashMap<Long, double[]> pondCache = new java.util.HashMap<>();

    private void gatherPonds(double mx0, double mz0, double mx1, double mz1) {
        pCount = 0;
        if (step > 24) return;          // coarse LOD sampling: ponds are smaller than a column
        if (pondCache.size() > 8192) pondCache.clear();
        double dens = model.settings.lakeDensity();
        if (dens <= 0) return;
        double cell = P_CELL * hs, pad = P_MAXR * 1.7 * hs;
        int i0 = Noise.fastFloor((mx0 - pad) / cell), i1 = Noise.fastFloor((mx1 + pad) / cell);
        int j0 = Noise.fastFloor((mz0 - pad) / cell), j1 = Noise.fastFloor((mz1 + pad) / cell);
        for (int j = j0; j <= j1 && pCount < 64; j++) for (int i = i0; i <= i1 && pCount < 64; i++) {
            long ck = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
            double[] site = pondCache.get(ck);
            if (site == null) { site = pondSite(i, j, cell, dens); pondCache.put(ck, site); }
            if (site.length == 0) continue;
            pX[pCount] = site[0]; pZ[pCount] = site[1]; pR[pCount] = site[2]; pW[pCount] = site[3];
            pCos[pCount] = site[4]; pSin[pCount] = site[5]; pEl[pCount] = site[6]; pDepth[pCount] = site[7];
            pSeed[pCount] = (long) site[8];
            pHot[pCount] = site[9] == 1;
            pOasis[pCount] = site[9] == 2;
            pCount++;
        }
    }

    private static final double[] NO_SITE = new double[0];

    private double[] pondSite(int i, int j, double cell, double dens) {
        {
            long h = Hash.hash(sLake ^ 0x90DL, i, j);
            double cx = (i + 0.1 + 0.8 * Hash.unit(h)) * cell, cz = (j + 0.1 + 0.8 * Hash.unit(Hash.mix(h))) * cell;
            double hum = l0.humidity(cx, cz), t = l0.seaTemperature(cx, cz);
            // wet climates, and the cool humid belt that was ice-sheet country (Finland, Canada: lake districts)
            // clustered into lake districts rather than sprinkled evenly
            double district = Noise.smoothstep(-0.1, 0.5, Noise.fbm(sLake ^ 0x91L, cx / (60000.0 * hs), cz / (60000.0 * hs), 2));
            double p = (0.09 * Noise.smoothstep(0.45, 0.9, hum) + 0.3 * Noise.smoothstep(12, 3, t) * Noise.smoothstep(0.45, 0.7, hum)) * district;
            // cirque tarns: in wet mountains just below the climatic snow line, glaciers scooped bowls into the slopes
            double eMac = l0.elevation(cx, cz);
            double tAlt = l0.temperature(cx, cz, Math.max(0, eMac));
            double tarn = Noise.smoothstep(150, 320, eMac) * Noise.smoothstep(-7, -3, tAlt) * Noise.smoothstep(4, 0, tAlt)
                    * Noise.smoothstep(0.3, 0.55, hum);
            p = Math.max(p, 0.35 * tarn);
            // hot springs in geothermal country (Yellowstone, Iceland, Pamukkale); rarer where there is little water
            double hot = Noise.smoothstep(0.55, 0.8, l0.geothermal(cx, cz));
            p = Math.max(p, 0.2 * hot * (0.3 + 0.7 * Noise.smoothstep(0.2, 0.5, hum)));
            // oases: springs where groundwater reaches the surface in hot deserts (few, far apart)
            double oasis = Noise.smoothstep(0.3, 0.15, hum) * Noise.smoothstep(15, 21, t);
            p = Math.max(p, 0.012 * oasis);
            // thaw lakes: permafrost lowlands are dotted with shallow lakes, all elongated the same way (the Arctic
            // coastal plains of Alaska and Siberia)
            double thaw = Noise.smoothstep(-3, -7, t) * Noise.smoothstep(-20, -14, t) * Noise.smoothstep(0.2, 0.4, hum);
            p = Math.max(p, 0.25 * thaw * Noise.smoothstep(150, 40, l0.elevation(cx, cz)));
            p = Math.min(0.9, p * dens);
            if (Hash.unit(Hash.mix(h ^ 0x1L)) >= p) return NO_SITE;
            double baseC = coastBase(cx, cz);
            if (baseC < 3 || l0.temperature(cx, cz, baseC) < (thaw > 0.3 ? -22 : -7)) return NO_SITE;     // sea, or frozen country
            int ci = Noise.fastFloor(cx / l1cell), cj = Noise.fastFloor(cz / l1cell);
            boolean near = false;
            for (int dj = -1; dj <= 1 && !near; dj++) for (int di = -1; di <= 1; di++)
                if (hy.river(ci + di, cj + dj) != 0 || hy.lake(ci + di, cj + dj) >= 0) { near = true; break; }
            if (near) return NO_SITE;
            double u = Hash.unit(Hash.mix(h ^ 0x2L));
            double R = tarn > 0.3 ? 14 + 40 * u : 15 + (P_MAXR - 15) * u * u * u;   // mostly small
            double el = 1 + 0.8 * Hash.unit(Hash.mix(h ^ 0x3L));
            double ang = Math.PI * Hash.unit(Hash.mix(h ^ 0x4L));
            boolean isThaw = thaw > 0.3 && tarn < 0.3, isOasis = !isThaw && oasis > 0.3 && hot < 0.3 && p < 0.02;
            if (isThaw) {                     // oriented across the prevailing wind of the whole region
                el = 1.7 + 0.6 * Hash.unit(Hash.mix(h ^ 0x3L));
                ang = Math.PI * Hash.unit(Hash.hash(sLake ^ 0x7A3L, Noise.fastFloor(cx / (40000.0 * hs)), Noise.fastFloor(cz / (40000.0 * hs))))
                        + 0.15 * Hash.signed(Hash.mix(h ^ 0x8L));
                R = 12 + 45 * u * u;
            }
            if (isOasis) R = 8 + 10 * u;
            // level: lowest smooth macro surface on the rim; reject sloping sites (the hollow would become a pit)
            double lo = 1e9, hi = -1e9;
            for (int q = 0; q < 12; q++) {
                double a = q * Math.PI / 6;
                double rr = R * hs * (q % 2 == 0 ? 1.0 : 1.2) * (1 + (el - 1) * Math.abs(Math.cos(a)));
                double b = coastBase(cx + Math.cos(a + ang) * rr, cz + Math.sin(a + ang) * rr);
                lo = Math.min(lo, b); hi = Math.max(hi, b);
            }
            // sloping sites are fine for cirques: the bowl is cut into the slope (steep headwall on the uphill side)
            if (hi - lo > 3 + 0.04 * R + 70 * tarn) return NO_SITE;
            boolean isHot = hot > 0.3 && Hash.unit(Hash.mix(h ^ 0x7L)) < 0.8;
            if (isHot) R = Math.min(R, 10 + 30 * u);
            double depth = isThaw ? 1.5 + 0.03 * R : 2 + R * (0.06 + 0.08 * Hash.unit(Hash.mix(h ^ 0x5L)));
            return new double[]{cx, cz, R, Math.floor(lo - 0.6), Math.cos(ang), Math.sin(ang), el,
                    depth, (double) (Hash.mix(h ^ 0x6L) >>> 11), isHot ? 1 : isOasis ? 2 : 0};
        }
    }

    // ------------------------------------------------------------------ volcanoes
    private int vCount;
    private final double[] vX = new double[32], vZ = new double[32], vH = new double[32], vR = new double[32], vBase = new double[32], vCrater = new double[32];
    private final int[] vType = new int[32];
    private final boolean[] vActive = new boolean[32], vLake = new boolean[32];
    private final long[] vSeed = new long[32];
    private static final double V_CELL = 9000, V_MAXR = 3600;  // blocks

    /** Volcanoes found by the last prepare(): count, and per volcano game-x/z of the vent, radius (blocks), type, seed. */
    public int volcanoCount() { return vCount; }
    public double volcanoGameX(int v) { return (vX[v] - model.spawnX) / hs; }
    public double volcanoGameZ(int v) { return (vZ[v] - model.spawnZ) / hs; }
    public double volcanoRadius(int v) { return vR[v]; }
    public int volcanoType(int v) { return vType[v]; }
    public long volcanoSeed(int v) { return vSeed[v]; }

    /** Volcanoes near the block being sampled: volcanic arcs (stratovolcanoes), hotspots (shields), rifts (cinder cones). */
    private void gatherVolcanoes(double mx0, double mz0, double mx1, double mz1) {
        vCount = 0;
        double cell = V_CELL * hs, pad = V_MAXR * hs;
        int i0 = Noise.fastFloor((mx0 - pad) / cell), i1 = Noise.fastFloor((mx1 + pad) / cell);
        int j0 = Noise.fastFloor((mz0 - pad) / cell), j1 = Noise.fastFloor((mz1 + pad) / cell);
        for (int j = j0; j <= j1 && vCount < 32; j++) for (int i = i0; i <= i1 && vCount < 32; i++) {
            long h = Hash.hash(sVolc, i, j);
            double cx = (i + 0.15 + 0.7 * Hash.unit(h)) * cell, cz = (j + 0.15 + 0.7 * Hash.unit(Hash.mix(h))) * cell;
            double arc = l0.arc(cx, cz), geo = l0.geothermal(cx, cz), rift = l0.rift(cx, cz);
            double hot = Noise.smoothstep(0.55, 0.85, geo) * (1 - Noise.smoothstep(0.2, 0.5, arc));
            double p = Math.min(0.85, 0.75 * Noise.smoothstep(0.3, 0.7, arc) + 0.5 * hot + 0.25 * Noise.smoothstep(0.4, 0.8, rift));
            if (Hash.unit(Hash.mix(h ^ 0x1L)) >= p) continue;
            double baseE = l0.elevation(cx, cz);
            if (baseE < -160) continue;                                  // too deep: seamount, not a mountain
            // keep clear of large rivers (they would cut the cone)
            int ci = Noise.fastFloor(cx / l1cell), cj = Noise.fastFloor(cz / l1cell);
            boolean river = false;
            int rr = (int) Math.ceil(2600 * hs / l1cell);
            for (int dj = -rr; dj <= rr && !river; dj++) for (int di = -rr; di <= rr; di++) {
                int rp = hy.river(ci + di, cj + dj);
                if (rp != 0) { river = true; break; }
            }
            if (river) continue;
            double u = Hash.unit(Hash.mix(h ^ 0x2L));
            int type = arc > 0.4 ? 0 : hot > 0.4 ? 1 : 2;
            double H, R;
            switch (type) {
                // radii in blocks: horizontal blocks are 4x longer than vertical ones, so a real cone (Fuji, ~15 deg)
                // has a radius close to its height here
                case 0 -> { H = 240 + 320 * u; R = H * (1.8 + 0.8 * Hash.unit(Hash.mix(h ^ 0x3L))); }
                case 1 -> { H = 130 + 200 * u; R = H * (4.0 + 1.8 * Hash.unit(Hash.mix(h ^ 0x3L))); }
                default -> { H = 30 + 55 * u; R = H * 2.6; }
            }
            R = Math.min(R, V_MAXR);
            vX[vCount] = cx; vZ[vCount] = cz; vH[vCount] = H; vR[vCount] = R;
            vBase[vCount] = Math.max(-20, baseE);
            vCrater[vCount] = type == 2 ? 0.28 : type == 1 ? 0.1 + 0.05 * u : 0.06 + 0.04 * Hash.unit(Hash.mix(h ^ 0x4L));
            vType[vCount] = type;
            vActive[vCount] = Hash.unit(Hash.mix(h ^ 0x5L)) < (type == 2 ? 0.15 : 0.55);
            vLake[vCount] = !vActive[vCount] && baseE > 5 && l0.humidity(cx, cz) > 0.4;
            vSeed[vCount] = Hash.mix(h ^ 0x6L);
            vCount++;
        }
    }

    private boolean nearLake(int i, int j) {
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) if (hy.lake(i + di, j + dj) >= 0) return true;
        return false;
    }

    /** Side slope of a valley wall (vertical per horizontal block) for canyon-ness c. */
    private static double sideSlope(double c, double width) {
        double open = 0.10 + 0.6 / Math.sqrt(Math.max(3, width));
        return open + (2.4 - open) * c;
    }

    /**
     * River incision at a node: {depth below the hydrological water level, canyon-ness 0..1, floodplain half-width}.
     * Old crust (cratons) and dry plateaus cut deep; arid/karst-like plateaus cut gorges; old humid lowlands get wide
     * floodplains. Small creeks cut less. Fades to 0 towards the sea so mouths stay at sea level.
     */
    private double[] valley(double mx, double mz, double level, double width, boolean lake, double cut) {
        if (lake) return new double[]{0, 0, width * 0.5, 0, 0};
        double age = l0.craton(mx, mz), hum = l0.humidity(mx, mz);
        double arid = Noise.clamp(1 - hum / 0.45, 0, 1);
        double plateau = Noise.smoothstep(30, 180, level);
        double gorge = Noise.smoothstep(0.05, 0.4, Noise.fbm(sGorge, mx / 30000.0, mz / 30000.0, 3));
        double karst = karst(mx, mz);
        double hilly = Noise.smoothstep(12, 60, level);
        // incision and gorges grow with the river: creeks run in shallow ravines, big rivers cut the canyons
        double size = 0.08 + 0.92 * Math.pow(Noise.smoothstep(2, 60, width), 1.3);
        // old crust: long-lived rivers have cut deep, wide meander valleys even into low plains
        double d = (6 + 38 * age * (0.4 + 0.6 * hilly) + 30 * arid * plateau + 16 * plateau
                + 40 * gorge * plateau + 55 * karst * hilly) * size;
        d *= Noise.smoothstep(1, 22, level) * (0.4 + 0.6 * erosion);
        d = Math.min(d, Math.max(0, level - 1) * 0.9);
        d = Math.min(d, 3 + 1.6 * width);
        double c = Noise.clamp(1.1 * arid * plateau + 0.9 * gorge * plateau + 0.45 * age * hilly + 1.2 * karst * hilly, 0, 1);
        c *= Noise.smoothstep(4, 14, d) * Noise.smoothstep(5, 24, width);
        double flood = (1 - c) * width * 0.5 * (1.5 + 5 * age * Noise.clamp(hum, 0, 1) + 2 * (1 - plateau));
        // inside mountains the graded profile already cut the valley: glaciated ranges get U-troughs with flat
        // floors (Valais, Lauterbrunnen), warm/dry ranges V-valleys (Atlas, Greece); no plateau gorges there
        double mtnV = Noise.smoothstep(40, 160, cut);
        if (mtnV > 0) {
            double seaT = l0.seaTemperature(mx, mz);
            double glac = Noise.smoothstep(19, 11, seaT) * (0.4 + 0.6 * Noise.smoothstep(0.15, 0.45, hum));
            d *= 1 - mtnV;
            c *= 1 - mtnV;
            double g = mtnV * glac, v = mtnV * (1 - glac);
            flood = Math.max(flood, g * (14 + 3.0 * width) + v * (2 + 0.5 * width));
            return new double[]{d, c, flood, g, v};
        }
        return new double[]{d, c, flood, 0, 0};
    }

    private double karst(double mx, double mz) { return geo.karst(mx, mz); }

    private void subdivide(int base, int a, int b, double sin, long hsh, int depth) {
        if (b - a < 2) return;
        int m = (a + b) >>> 1;
        double ax = segX[base + a], az = segZ[base + a], bx = segX[base + b], bz = segZ[base + b];
        double dx = bx - ax, dz = bz - az;
        double off = Hash.signed(Hash.hash(hsh, depth * 31 + m)) * sin * (depth == 1 ? 1.0 : 0.8);
        segX[base + m] = (ax + bx) * 0.5 - dz * off;
        segZ[base + m] = (az + bz) * 0.5 + dx * off;
        subdivide(base, a, m, sin, hsh, depth + 1);
        subdivide(base, m, b, sin, hsh, depth + 1);
    }

    private void growSegs() {
        int c = segLevelA.length * 2;
        segX = java.util.Arrays.copyOf(segX, c * PTS); segZ = java.util.Arrays.copyOf(segZ, c * PTS);
        segLevelA = java.util.Arrays.copyOf(segLevelA, c); segLevelB = java.util.Arrays.copyOf(segLevelB, c);
        segWA = java.util.Arrays.copyOf(segWA, c); segWB = java.util.Arrays.copyOf(segWB, c);
        segMinX = java.util.Arrays.copyOf(segMinX, c); segMaxX = java.util.Arrays.copyOf(segMaxX, c);
        segMinZ = java.util.Arrays.copyOf(segMinZ, c); segMaxZ = java.util.Arrays.copyOf(segMaxZ, c);
        segDA = java.util.Arrays.copyOf(segDA, c); segDB = java.util.Arrays.copyOf(segDB, c);
        segCA = java.util.Arrays.copyOf(segCA, c); segCB = java.util.Arrays.copyOf(segCB, c);
        segFA = java.util.Arrays.copyOf(segFA, c); segFB = java.util.Arrays.copyOf(segFB, c);
        segReach = java.util.Arrays.copyOf(segReach, c);
        segGA = java.util.Arrays.copyOf(segGA, c); segGB = java.util.Arrays.copyOf(segGB, c);
        segVA = java.util.Arrays.copyOf(segVA, c); segVB = java.util.Arrays.copyOf(segVB, c);
        segKA = java.util.Arrays.copyOf(segKA, c); segKB = java.util.Arrays.copyOf(segKB, c);
    }

    // ------------------------------------------------------------------ column
    private void column(int idx, double mx, double mz) {
        special[idx] = 0;
        treeF[idx] = 1;
        fillUp[idx] = 0;
        flowSp = 0;
        double base = coastBase(mx, mz);   // macro elevation with fractal, regionally rugged shorelines
        macroElev[idx] = (float) base;
        double e = base + detail(mx, mz, base);
        // dendritic valleys: applied after the lakes, and not inside lake and pond basins (they would cut the rims)
        drAxis = 0;
        double carve = base > -8 ? drainageCarve(mx / hs, mz / hs, base) * (0.35 + 0.65 * oLand) : 0, carveKeep = 1;
        dryE[idx] = (float) (e - carve);
        erodibility[idx] = (float) ((0.45 + 0.75 * oHum) * (0.55 + 0.5 * erosion) * (1 - 0.6 * oKarst) * (1 - 0.5 * oArid)
                * (0.7 + 0.5 * oMtn));
        double ero = 0;
        if (!noErosion && step <= 4 && base > -8) ero = model.erosion().delta((mx - model.spawnX) / hs, (mz - model.spawnZ) / hs);
        topo[idx] = (float) oTopo;
        slope[idx] = (float) (Math.sqrt(gradX * gradX + gradZ * gradZ) * hs); // per game block
        {
            double gl = Math.sqrt(gradX * gradX + gradZ * gradZ);
            double hemi = mz < model.settings.mapHeight() / 2.0 ? 1 : -1;    // northern hemisphere: north faces are shaded
            aspect[idx] = gl > 1e-9 ? (float) (hemi * gradZ / gl * Noise.smoothstep(0.02, 0.12, slope[idx])) : 0f;
        }
        int water = NO_WATER;
        byte k = LAND;

        // lakes
        int cs = l1cell;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        // L1 lakes, each nearby lake evaluated on its own (4x4 cell window): an inner bilinear weight bounds the water,
        // a wider 2-cell tent keeps the dry ground next to it above the level. Shoreline = contour, at the lake level,
        // of the L1 surface with every cell not in that lake lifted above the level: it follows the landform between
        // lake and shore cells but cannot leak past the rim into lower country (which drains elsewhere).
        int nIds = 0;
        int[] ids = lakeIds;
        for (int dj = -1; dj <= 2; dj++) for (int di = -1; di <= 2; di++) {
            int id = hy.lake(i + di, j + dj);
            if (id < 0) continue;
            boolean seen = false;
            for (int q = 0; q < nIds; q++) if (ids[q] == id) { seen = true; break; }
            if (!seen && nIds < ids.length) ids[nIds++] = id;
        }
        double rimTarget = -1e9, rimF = 0;
        for (int q = 0; q < nIds && k == LAND; q++) {
            int lake = ids[q];
            double wgt = 0, near = 0;
            for (int dj = -1; dj <= 2; dj++) for (int di = -1; di <= 2; di++) {
                if (hy.lake(i + di, j + dj) != lake) continue;
                near += Math.max(0, 1 - Math.abs(tx - di) / 2) * Math.max(0, 1 - Math.abs(tz - dj) / 2);
                if (di >= 0 && di <= 1 && dj >= 0 && dj <= 1) wgt += (di == 0 ? 1 - tx : tx) * (dj == 0 ? 1 - tz : tz);
            }
            double wob = 0.12 * Noise.fbm(sLake, mx * invWs / (90.0 * cdet), mz * invWs / (90.0 * cdet), 3);
            double lk = wgt + wob * Noise.smoothstep(0.0, 0.25, wgt);
            double lvl = hy.lakeLevel[lake];
            byte flags = hy.lakeFlags[lake];
            carveKeep = Math.min(carveKeep, 1 - Noise.smoothstep(0.0, 0.35, near));
            // the basin around a lake is a basin: detail valleys (alpine, drainage) that would drop below the lake's
            // level beside it are filled in towards the L1 surface, so the water is held by real ground, not a wall
            if (e < base && e < lvl + 2) {
                double fill = Noise.smoothstep(0.02, 0.45, near);
                double target = Math.min(base, Math.max(e, lvl + 2));
                e = Noise.lerp(e, target, fill);
            }
            double clamped = l1BicubicLake(mx, mz, lake, lvl + 3);
            // only a little of the local relief shapes the shore, plus bays and points on several scales (fading out
            // towards the edge of the lake's cells, where the water must close)
            double inner = Noise.smoothstep(0.0, 0.45, lk);
            double shore = (7 * Noise.fbm(sLake ^ 0x5L, mx * invWs / (160.0 * cdet), mz * invWs / (160.0 * cdet), 3)
                    + 3 * Noise.fbm(sLake ^ 0x6L, mx * invWs / (45.0 * cdet), mz * invWs / (45.0 * cdet), 2)) * inner;
            double basin = clamped + Noise.clamp((e - base) * 0.3, -5, 5) + shore + 6 * (1 - Noise.smoothstep(0.0, 0.3, lk));
            if (flags == HydroL1.FLAG_SALT_FLAT && lk > 0 && basin < lvl) {
                // salt pan: a dead-flat white crust; in its lowest parts a sheet of water one block deep (the
                // wet-season mirror), patchy towards the edges
                e = lvl;
                k = SALT_FLAT;
                double sheet = Noise.fbm(sLake ^ 0x7L, mx * invWs / (260.0 * cdet), mz * invWs / (260.0 * cdet), 3)
                        + 0.35 * Noise.fbm(sLake ^ 0x8L, mx * invWs / (40.0 * cdet), mz * invWs / (40.0 * cdet), 2);
                if (sheet + 0.04 * (lvl - basin) > 0.25) water = (int) lvl + 1;
            } else if (lk > 0 && basin < lvl) {
                double depthMax = Math.min(40, Math.max(3, hy.lakeDepth[lake]));
                e = Math.min(e, lvl - 1 - Math.min(depthMax, (lvl - basin) * 1.4));
                water = (int) lvl;
                k = flags == HydroL1.FLAG_SALT_LAKE ? SALT_LAKE : LAKE;
            } else {
                double f = Noise.smoothstep(lvl + 10, lvl + 1, basin) * Noise.smoothstep(0.0, 0.25, near);
                if (f > rimF || (f > 0 && lvl > rimTarget)) { rimF = Math.max(rimF, f); rimTarget = Math.max(rimTarget, lvl + 1); }
            }
        }
        // dry ground right next to a lake stays above its level (no leaks through the rim)
        if (k == LAND && rimF > 0 && e < rimTarget) e = Noise.lerp(e, rimTarget, rimF);

        // small lakes: flatten the hollow towards the smooth macro surface, carve a bowl below the level
        if (pCount > 0 && k == LAND) {
            for (int q = 0; q < pCount; q++) {
                double dx = (mx - pX[q]) / hs, dz = (mz - pZ[q]) / hs;
                double ax = dx * pCos[q] + dz * pSin[q], az = -dx * pSin[q] + dz * pCos[q];
                double rr = Math.sqrt(ax * ax / (pEl[q] * pEl[q]) + az * az) / pR[q];
                double lim = pOasis[q] ? 2.4 : 1.7;
                if (rr >= lim) continue;
                double th = StrictMath.atan2(az, ax);
                double wob = 1 + 0.18 * Noise.fbm(pSeed[q], StrictMath.cos(th) * 1.6, StrictMath.sin(th) * 1.6, 2);
                double d = rr / wob;
                if (d >= lim) continue;
                double W = pW[q];
                carveKeep = Math.min(carveKeep, Noise.smoothstep(1.1, 1.7, d));
                // hollow: local relief damped towards a surface just above the level
                double floorE = Math.max(W + 1, Math.min(base, W + 1 + 6 * Noise.smoothstep(1.0, 1.7, d)));
                double keepRel = Noise.smoothstep(0.95, 1.7, d);
                e = floorE + (e - floorE) * keepRel;
                if (d < 1) {
                    double bowl = W - 0.5 - pDepth[q] * Math.sqrt(1 - d * d);
                    e = Math.min(e, bowl);
                    water = (int) W;
                    k = LAKE;
                    if (pHot[q]) special[idx] = 1;
                } else if (pHot[q] && d < 1.5) {
                    // sinter terraces stepping down from the spring
                    special[idx] = 2;
                    double step = Math.floor((d - 1) * 10) * 0.6;
                    e = Math.max(W + 0.5, Math.min(e, W + 1 + step));
                } else if (pOasis[q] && d < 2.4) {
                    special[idx] = SP_OASIS;          // the green ring watered by the spring
                }
                break;
            }
        }

        // near the L1 rivers, side valleys bottom out a few blocks under the river's level: a tributary valley cannot be
        // cut deeper than the river it drains into (else the river ends up perched above filled-in valley floors)
        if (carve > 0 && !NO_TRIB_CAP && hy.rivers.size() > 0) {
            double gx2 = mx / l1cell - 0.5, gz2 = mz / l1cell - 0.5;
            int i2 = Noise.fastFloor(gx2), j2 = Noise.fastFloor(gz2);
            double tx2 = gx2 - i2, tz2 = gz2 - j2, near = 0, lvl = 1e9;
            for (int dj = 0; dj <= 1; dj++) for (int di = 0; di <= 1; di++) {
                int rp = hy.river(i2 + di, j2 + dj);
                if (rp == 0) continue;
                near += (di == 0 ? 1 - tx2 : tx2) * (dj == 0 ? 1 - tz2 : tz2);
                lvl = Math.min(lvl, HydroL1.level(rp));
            }
            if (near > 0) {
                double allowed = Math.max(0, e - (lvl - 4));
                if (carve > allowed) carve -= (carve - allowed) * Noise.smoothstep(0, 0.5, near);
            }
        }
        if (carveKeep > 0) e += (ero - carve) * carveKeep;

        // volcanoes (before rivers; placement keeps them clear of large rivers)
        volcanic[idx] = 0;
        if (vCount > 0) {
            double qx0 = mx * invWs, qz0 = mz * invWs;
            for (int v = 0; v < vCount; v++) {
                double dx = (mx - vX[v]) / hs, dz = (mz - vZ[v]) / hs;           // blocks
                double r = Math.sqrt(dx * dx + dz * dz);
                if (r >= vR[v] * 1.15) continue;
                // irregular outline and radial ribs
                double th = StrictMath.atan2(dz, dx);
                double wob = 1 + 0.12 * Noise.fbm(vSeed[v], StrictMath.cos(th) * 2.5, StrictMath.sin(th) * 2.5, 3);
                double d = r / (vR[v] * wob);
                if (d >= 1) continue;
                double H = vH[v], rc = vCrater[v], h;
                switch (vType[v]) {
                    case 0 -> { // stratovolcano: concave cone, summit crater
                        h = d < rc ? H * StrictMath.pow(1 - rc, 1.7) - 0.07 * H * (1 - (d / rc) * (d / rc)) : H * StrictMath.pow(1 - d, 1.7);
                    }
                    case 1 -> { // shield: broad convex dome, caldera
                        double dome = H * StrictMath.pow(1 - d * d, 1.3);
                        h = d < rc ? H * StrictMath.pow(1 - rc * rc, 1.3) - 0.06 * H * (1 - (d / rc) * (d / rc)) : dome;
                    }
                    default -> { // cinder cone: straight sides, deep crater
                        h = d < rc ? H * (1 - rc) - 0.35 * H * (1 - (d / rc) * (d / rc)) : H * (1 - d);
                    }
                }
                // radial gullies on the flanks (stronger on steep cones)
                if (d > rc * 1.3 && d < 0.95) {
                    double ux = dx / Math.max(1, r), uz = dz / Math.max(1, r);
                    double sl = vType[v] == 1 ? 0.3 : 1.1;
                    h += gully(qx0, qz0, ux, uz, 40 * cdet, vSeed[v] ^ 0x77L, 0.6) * sl * 6 * Noise.smoothstep(rc, rc * 2.5, d) * (1 - d);
                }
                // rise from the local terrain towards the cone's own base level
                double target = vBase[v] + h;
                // the cone replaces the local hills (keeping a little of their texture), blending out at its foot
                double blend = Noise.smoothstep(1.0, 0.55, d);
                double local = e - base;                     // local relief on top of the macro surface
                double cone = target + 0.15 * local;
                e = d < rc ? target : e + (Math.max(cone, d > 0.7 ? e : cone) - e) * blend;
                volcanic[idx] = (float) Math.max(volcanic[idx], Noise.smoothstep(0.75, 0.25, d));
                // young lava flows: tongues radiating down the flanks of active volcanoes and shields, each reaching its
                // own distance, a block or two thick with lobed fronts (Etna, Hawaii, Iceland); viscous strato lava
                // leaves obsidian near the vent
                if ((vActive[v] || vType[v] == 1) && d > rc * 1.1 && d < 1.05) {
                    // flows keep their width (a hundred-odd blocks) as they run downhill: stripes aligned with the
                    // radial direction, not sectors of the cone, wandering and branching
                    double ux = dx / Math.max(1, r), uz = dz / Math.max(1, r);
                    double tongue = gully(qx0, qz0, ux, uz, 260 * cdet, vSeed[v] ^ 0xF10L, 0.5)
                            + 0.25 * Noise.fbm(vSeed[v] ^ 0xF14L, qx0 / (60.0 * cdet), qz0 / (60.0 * cdet), 2);
                    double reach = 0.4 + 0.6 * (0.5 + 0.5 * Noise.fbm(vSeed[v] ^ 0xF12L, qx0 / (700.0 * cdet), qz0 / (700.0 * cdet), 2));
                    double lobe = Noise.fbm(vSeed[v] ^ 0xF11L, qx0 / (28.0 * cdet), qz0 / (28.0 * cdet), 2);
                    double inF = Noise.smoothstep(0.62, 0.72, tongue) * Noise.smoothstep(reach + 0.06 * lobe, reach - 0.02 + 0.06 * lobe, d);
                    if (inF > 0.02) {
                        e += inF * (1.2 + 1.4 * Noise.smoothstep(0.72, 0.95, tongue));
                        if (inF > 0.5) flowSp = vType[v] == 0 && d < 0.4 && tongue > 0.9 ? SP_OBSIDIAN : SP_LAVAFLOW;
                    }
                    // fumarole fields high on active cones
                    if (vActive[v] && d < 0.4 && flowSp == 0
                            && Noise.fbm(vSeed[v] ^ 0xF13L, qx0 / (18.0 * cdet), qz0 / (18.0 * cdet), 2) > 0.45) flowSp = SP_VENT;
                }
                if (d < rc * 0.85) {
                    double rim = vBase[v] + (vType[v] == 0 ? H * StrictMath.pow(1 - rc, 1.7) : vType[v] == 1 ? H * StrictMath.pow(1 - rc * rc, 1.3) : H * (1 - rc));
                    // fill level inside the crater (craters are ~7% of H deep for strato/shield, ~35% for cinder cones)
                    double fillDepth = vType[v] == 2 ? 0.12 * H : 0.025 * H;
                    if (vActive[v]) { water = (int) Math.floor(rim - fillDepth); k = LAVA; }
                    else if (vLake[v]) { water = (int) Math.floor(rim - fillDepth * 0.8); k = LAKE; }
                    else volcanic[idx] = 1.5f;   // dry crater floor: fumaroles, magma crust
                }
            }
        }

        // rivers (geometry in game blocks: map distances are divided by hs)
        float rDist = 1e6f, rRise = 0, rWidth = 0;
        if (segCount > 0) {
            double qx = mx * invWs, qz = mz * invWs;  // detail coordinates
            // squiggle warp (blocks): channels wander around the spline; strongest for small streams
            double sqx = Noise.fbm(sSquig, qx / (60.0 * cdet), qz / (60.0 * cdet), 3) + 0.4 * Noise.fbm(sSquig ^ 0x2L, qx / (24.0 * cdet), qz / (24.0 * cdet), 2);
            double sqz = Noise.fbm(sSquig ^ 0x1L, qx / (60.0 * cdet), qz / (60.0 * cdet), 3) + 0.4 * Noise.fbm(sSquig ^ 0x3L, qx / (24.0 * cdet), qz / (24.0 * cdet), 2);
            double bestD = 1e18, bestW = 0, bestHw = 0, bestSide = 0, bestG = 0, bestFlood = 0, chanBed = 1e18;
            for (int s = 0; s < segCount; s++) {
                if (mx < segMinX[s] || mx > segMaxX[s] || mz < segMinZ[s] || mz > segMaxZ[s]) continue;
                double wsq = Math.min(segWA[s], segWB[s]);
                double amp = (4 + 20 * (1 - Noise.smoothstep(4, 50, wsq))) * hs;
                double px0 = mx + amp * sqx, pz0 = mz + amp * sqz;
                int base0 = s * PTS;
                double dmin = 1e18, tAt = 0;
                for (int p = 0; p < PTS - 1; p++) {
                    double ax = segX[base0 + p], az = segZ[base0 + p];
                    double bx = segX[base0 + p + 1], bz = segZ[base0 + p + 1];
                    double vx = bx - ax, vz = bz - az;
                    double l2 = vx * vx + vz * vz;
                    double t = l2 > 0 ? ((px0 - ax) * vx + (pz0 - az) * vz) / l2 : 0;
                    t = t < 0 ? 0 : (t > 1 ? 1 : t);
                    double px = ax + vx * t - px0, pz = az + vz * t - pz0;
                    double d2 = px * px + pz * pz;
                    if (d2 < dmin) { dmin = d2; tAt = (p + t) / (PTS - 1); }
                }
                double d = Math.sqrt(dmin) / hs;           // blocks
                double inc = segDA[s] + (segDB[s] - segDA[s]) * tAt;
                double wl = segLevelA[s] + (segLevelB[s] - segLevelA[s]) * tAt - inc;
                double width = segWA[s] + (segWB[s] - segWA[s]) * tAt;
                double hw = width * 0.5;
                // fjords: where a glacial trough reaches the sea its floor was scoured far below sea level - the sea
                // floods in (Norway, Patagonia, New Zealand); deepest at the mouth, fading up-valley
                double gTf = segGA[s] + (segGB[s] - segGA[s]) * tAt;
                double fj = gTf > 0.15 && wl < 3 ? Noise.smoothstep(0.15, 0.6, gTf) * Noise.smoothstep(3, 0.5, wl) * 70 : 0;
                if (d < hw) {
                    double maxDepth = 1.5 + Math.sqrt(width) * 0.6;
                    double r = d / hw;
                    // channel cross-section shoaling to nothing at the edge: natural banks, no 1-block step
                    double bed = wl - 0.2 - maxDepth * Math.pow(1 - r * r, 0.8) - fj;
                    e = Math.min(e, bed);
                    chanBed = Math.min(chanBed, bed);
                    if (k == LAND || k == RIVER) {
                        int wy = (int) Math.floor(wl);
                        if (water == NO_WATER || wy > water) water = wy;
                        k = RIVER;
                    }
                } else {
                    double c = segCA[s] + (segCB[s] - segCA[s]) * tAt;
                    double flood = segFA[s] + (segFB[s] - segFA[s]) * tAt;
                    double var = Noise.fbm(sLush, qx / (350.0 * cdet), qz / (350.0 * cdet), 2);          // varies along the river
                    flood *= 0.55 + 0.9 * (0.5 + 0.5 * var);
                    // irregular valley edge: spurs and side gullies instead of a perfect offset of the river line
                    double jag = (flood + 20) * 0.9 * Noise.fbm(sLush ^ 0x9L, qx / (85.0 * cdet), qz / (85.0 * cdet), 3);
                    double side = d - hw - flood + jag;
                    double slope = sideSlope(c, width) * (0.7 + 0.6 * (0.5 + 0.5 * Noise.fbm(sLush ^ 0x5L, qx / (225.0 * cdet), qz / (225.0 * cdet), 2)));
                    double bank = wl + 0.25 + (side > 0 ? side * slope : 0);
                    double gT = segGA[s] + (segGB[s] - segGA[s]) * tAt, vT = segVA[s] + (segVB[s] - segVA[s]) * tAt;
                    if (side > 0 && gT + vT > 0.01) {
                        double cut = segKA[s] + (segKB[s] - segKA[s]) * tAt;
                        // U: parabolic walls steepening upwards, then gentler shoulders (alpine pastures) above the
                        // trimline; V: straight steep walls
                        double riseU = 0.3 * side + 0.011 * side * side, trim = 0.7 * cut;
                        if (riseU > trim) riseU = trim + (riseU - trim) * 0.3;
                        double riseV = side * (1.0 + 0.5 * (0.5 + 0.5 * var));
                        double m = gT + vT;
                        double riseM = (gT * riseU + vT * riseV) / m;
                        riseM *= 1 + 0.12 * Noise.fbm(sLush ^ 0xBL, qx / (70.0 * cdet), qz / (70.0 * cdet), 2); // rough walls
                        // lateral moraines: low debris ridges along the trough sides, broken by side streams
                        double mor = gT * Noise.smoothstep(-0.3, 0.2, Noise.fbm(sLush ^ 0xCL, qx / (260.0 * cdet), qz / (260.0 * cdet), 2));
                        if (mor > 0) {
                            double md = (side - (18 + 0.6 * width)) / (6 + 0.15 * width);
                            riseM += mor * (4 + 0.08 * width) * Math.exp(-md * md);
                        }
                        bank = wl + 0.25 + side * slope + (riseM - side * slope) * Math.min(1, m);
                    }
                    if (side > 0 && c > 0.6 && gT + vT < 0.3) { // stepped walls (ledges) only in true gorges, irregular step height
                        double step = 6 + 5 * (0.5 + 0.5 * var);
                        double t = (bank - wl) / step;
                        double fr = t - Math.floor(t);
                        double lc = Noise.smoothstep(0.6, 0.9, c);
                        bank = wl + step * (Math.floor(t) + Noise.smoothstep(0.5, 0.92, fr)) * lc + (bank - wl) * (1 - lc);
                    }
                    if (fj > 0) bank -= fj * (1 - Noise.smoothstep(0, 0.6 * flood + 30, side));
                    if (d - hw < bestD) bestSide = side;
                    if (e > bank) {
                        double kk = 6 * (1 - c); // soft valley shoulders where open, sharp rims in gorges
                        double target;
                        if (kk > 0.5 && e - bank < kk) { double h = (kk - (e - bank)) / kk; target = bank - h * h * kk * 0.25; }
                        else target = bank;
                        // fade the valley's influence out before the segment's reach so there is no seam where it stops
                        double fade = Noise.smoothstep(segReach[s] * 0.7, segReach[s], d);
                        e = target + (e - target) * fade;
                    }
                }
                double dd = d - hw;
                if (dd < bestD) {
                    bestD = dd; bestW = wl; bestHw = hw;
                    bestG = segGA[s] + (segGB[s] - segGA[s]) * tAt;
                    bestFlood = segFA[s] + (segFB[s] - segFA[s]) * tAt;
                }
            }
            // the channel's own cross-section is authoritative: where dendritic valleys or other detail cut below it, the
            // bed is built back up (otherwise a narrow stream becomes a slot of water tens of blocks deep)
            if (k == RIVER && chanBed < 1e17) e = chanBed;
            // no terrain below the nearest river's water outside its channel: dry hollows that dip lower are filled by
            // a gently rising floodplain (prevents rivers perched on embankments across valleys)
            if (k != RIVER && k != LAKE && k != SALT_LAKE && bestD < 1e17 && base > 0.5) { // land only (not the sea at mouths, not lakes)
                double floor = bestW + 0.3 + Math.max(0, bestSide) * 0.035;
                floor = Math.min(floor, base + 30);
                if (e < floor && bestSide < 260) { double e0 = e; e = Noise.lerp(floor, e, Noise.smoothstep(140, 260, bestSide)); fillUp[idx] = (float) (e - e0); }
            }
            // levee containment next to the nearest channel
            if (k != RIVER && k != LAKE && k != SALT_LAKE && base > 1.5 && bestD < 3 + bestHw * 0.5 && bestD >= 0) {
                double lev = Math.floor(bestW) + 0.02;   // flush with the water: holds it without a wall
                if (e < lev) e = lev;
            }
            // braided reaches: glacial valley floors carry more gravel than the river can move - several interlaced
            // channels between bars (Alaska, the Alpine outwash plains, New Zealand)
            if (k == LAND && bestD >= 0 && bestG > 0.25 && bestHw >= 4 && e - bestW < 2.5) {
                double span = Math.min(bestFlood * 0.8, 10 + 5 * bestHw);
                if (bestD < span) {
                    double ch = Math.abs(Noise.fbm(sMeander ^ 0xB2AL, qx / (45.0 * cdet), qz / (45.0 * cdet), 2)
                            + 0.4 * Noise.fbm(sMeander ^ 0xB2BL, qx / (14.0 * cdet), qz / (14.0 * cdet), 1));
                    double f = Noise.smoothstep(span, 0.4 * span, bestD) * Noise.smoothstep(0.25, 0.6, bestG);
                    if (ch < 0.09 * f) { e = Math.min(e, bestW - 1.2); water = (int) Math.floor(bestW); k = RIVER; }
                    else e = Math.min(e, bestW + 0.35 + 1.2 * (1 - f));                       // gravel bars
                }
            }
            // oxbow lakes: cut-off meander loops on the floodplains of big lowland rivers
            if (k == LAND && bestD > 12 && bestHw >= 9 && bestG < 0.2 && e - bestW < 2.2 && bestW < 260) {
                double cell = 170 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1 && k == LAND; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sMeander ^ 0x0B0L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.13 * (0.25 + 0.75 * Noise.smoothstep(0.3, 0.7, oHum))) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double rc = (16 + 0.9 * bestHw * Hash.unit(Hash.mix(hh ^ 2)) + 12) * cdet;
                    double wdt = (3 + 0.25 * bestHw) * cdet;
                    double ddx = qx - px, ddz = qz - pz;
                    double rr = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (Math.abs(rr - rc) > wdt) continue;
                    double ang = StrictMath.atan2(ddz, ddx), gap = 2 * Math.PI * Hash.unit(Hash.mix(hh ^ 3));
                    double da = Math.abs(Math.IEEEremainder(ang - gap, 2 * Math.PI));
                    if (da < 0.9) continue;                                                   // the cut-off neck
                    double prof = 1 - Math.abs(rr - rc) / wdt;
                    e = Math.min(e, bestW - 0.3 - 1.8 * prof);
                    water = (int) Math.floor(bestW);
                    k = LAKE;
                    break;
                }
            }
            if (bestD < 1e17) { rDist = (float) Math.max(0, bestD); rRise = (float) (e - bestW); rWidth = (float) (bestHw * 2); }
        }
        // deltas: big rivers build a lobed fan of marsh and sand islands into the sea, cut by distributaries
        if (dCount > 0 && e < 2 && e > -30 && k != RIVER) {
            for (int q = 0; q < dCount; q++) {
                double rx = (mx - dX[q]) / hs, rz = (mz - dZ[q]) / hs;   // blocks
                double along = rx * dUX[q] + rz * dUZ[q], lat = -rx * dUZ[q] + rz * dUX[q];
                double L = 14 * dW[q];
                if (along < -0.3 * L || along > L) continue;
                double spread = (0.25 * L + Math.max(0, along) * 0.9) ;
                double f = Math.max(0, 1 - Math.abs(lat) / spread) * Noise.smoothstep(L, 0.5 * L, along);
                if (f <= 0) continue;
                double qx = mx * invWs, qz = mz * invWs;
                double lobes = 0.5 + 0.5 * Noise.fbm(sMeander ^ 0xDE1L, qx / (180.0 * cdet), qz / (180.0 * cdet), 3);
                double top = 0.4 + 1.6 * lobes * f;
                // distributary channels: thin zero-crossings of a warped field radiating from the mouth
                double ang = StrictMath.atan2(lat, Math.max(1, along + 0.3 * L));
                double ch = Math.abs(Noise.fbm(sMeander ^ 0xDE2L, ang * 6, Math.sqrt(Math.max(0, along + 0.3 * L)) / 9.0, 2));
                if (ch < 0.06 + 0.03 * f) top = -1.6;
                if (f > 0.15) e = Math.max(e, Noise.lerp(e, top, Noise.smoothstep(0.15, 0.45, f)));
            }
        }
        if (k == RIVER && base < -0.5) { k = OCEAN; water = Math.max(water, 0); } // estuary channel out at sea
        riverDist[idx] = rDist;
        riverRise[idx] = rRise;
        riverWidth[idx] = rWidth;

        fw = water; fk = k;
        e = surfaceForms(idx, mx, mz, base, e);
        water = fw; k = fk;

        // ocean
        if (water == NO_WATER && e < 0.0) {
            water = 0;
            k = OCEAN;
        } else if (k == LAND && e >= 0 && e < 3 && base < 2.5) {
            k = BEACH;
        }
        int y = SEA_Y + (int) Math.floor(e);
        if (y < minY + 6) y = minY + 6;
        if (y > maxY - 48) y = maxY - 48;
        surfaceY[idx] = y;
        waterY[idx] = water == NO_WATER ? NO_WATER : SEA_Y + water;
        if (water != NO_WATER && waterY[idx] <= y) { // water fully displaced by terrain
            waterY[idx] = NO_WATER;
            if (k == OCEAN || k == RIVER || k == LAKE || k == SALT_LAKE || k == POOL) k = LAND;
        }
        kind[idx] = k;
    }

    /**
     * Local relief on top of the L1 surface, driven by geology and climate:
     * <ul>
     * <li>eroded hill massifs (slope-damped noise) whose amplitude follows hill regions, rift flanks, arcs and rock
     *     hardness; rounded where humid/old, sharp-crested where dry/young;</li>
     * <li>a dendritic network of dry valleys and gullies (zero-crossings of warped noise): U-shaped in old or glaciated
     *     terrain, V-shaped in young terrain, flat-floored canyons in karst;</li>
     * <li>flat graben floors and sedimentary basins, tabular karst plateaus and arid mesas;</li>
     * <li>ridged mountains, and sea cliffs measured from the real shoreline distance;</li>
     * <li>gentle player-scale undulation (never vanilla-jagged).</li>
     * </ul>
     */
    // scratch outputs of shapeDetail() used by the finishing steps
    private double oArid, oKarst, oHard, oMtn, oGraben, oLand, oArc, oAge, oHum, oRound, oTopo;

    private double detail(double mx, double mz, double base) {
        geoAt(mx, mz);
        double qx = mx * invWs, qz = mz * invWs;   // detail coordinates (local terrain keeps its size in blocks)
        double d = shapeDetail(qx, qz, base, true);
        double arid = oArid, karst = oKarst, hard = oHard, mtn = oMtn, graben = oGraben, land = oLand, arc = oArc, age = oAge;
        if (base > 0) d = Math.max(d, -0.85 * base); // never drown inland terrain below sea level
        double e = base + d * (0.35 + 0.65 * land);

        // ---- 5b. slope-aligned erosion: gullies and spurs running straight downhill
        if (land > 0.2 && step <= 8) {
            double gx = gradX, gz = gradZ;
            double slope = Math.sqrt(gx * gx + gz * gz) * hs; // per game block
            if (slope > 0.015) {
                double str = (0.55 + 0.35 * erosion) * (0.6 + 0.5 * oHum) * (0.75 + 0.5 * hard) * land;
                double ux = gx / Math.sqrt(gx * gx + gz * gz), uz = gz / Math.sqrt(gx * gx + gz * gz);
                double s1 = Math.min(slope, 0.9);
                double ero = 0;
                if (mtn > 0.05) ero += mtn * 0.12 * 300 * gully(qx, qz, ux, uz, 300, sGorge ^ 0xE0L, hard);
                ero += 0.16 * 120 * gully(qx, qz, ux, uz, 120, sGorge ^ 0xE1L, hard);
                ero += 0.12 * 46 * gully(qx, qz, ux, uz, 46, sGorge ^ 0xE2L, hard);
                if (step <= 2) ero += 0.08 * 18 * gully(qx, qz, ux, uz, 18, sGorge ^ 0xE3L, hard);
                e += ero * s1 * str * Noise.smoothstep(0.015, 0.08, slope);
            }
        }

        // ---- 6. mesa country (only in distinct arid provinces, like the Colorado Plateau or the Moroccan hamada):
        // a flat plain, and one or two resistant cap-rock layers forming tables and buttes bounded by a cliff with a
        // talus apron - not terraces at every height. Karst keeps its flat plateau form from the damped hills above.
        double mesa = mesaFactor(arid, gf[F_MESA], mtn) * Noise.smoothstep(15, 45, e);
        if (mesa > 0.01) e = mesaShape(qx, qz, base, e, mesa);

        // ---- 6a. karst: dolines (sinkhole funnels pitting the limestone plateau) and poljes (large flat-floored
        // closed basins with steep walls - Dinaric Alps, Causses)
        if (karst > 0.25 && base > 20) {
            double cell = 110 * cdet;
            int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sGorge ^ 0xD011L, ci + di, cj + dj);
                if (Hash.unit(hh) > 0.6 * karst) continue;
                double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                double rad = (6 + 16 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                double dd = Math.hypot(qx - px, qz - pz) / rad;
                if (dd >= 1) continue;
                double depth = rad / cdet * (0.35 + 0.3 * Hash.unit(Hash.mix(hh ^ 3)));
                e -= depth * Math.pow(1 - dd * dd, 1.6);
            }
            double pcell = 5200 * cdet;
            int pi = Noise.fastFloor(qx / pcell), pj = Noise.fastFloor(qz / pcell);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sGorge ^ 0x9011EL, pi + di, pj + dj);
                if (Hash.unit(hh) > 0.45 * karst) continue;
                double px = (pi + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * pcell, pz = (pj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * pcell;
                double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 2)), ca = Math.cos(ang), sa = Math.sin(ang);
                double ra = (500 + 900 * Hash.unit(Hash.mix(hh ^ 3))) * cdet, rb = ra * (0.3 + 0.25 * Hash.unit(Hash.mix(hh ^ 4)));
                double ux = qx - px, uz = qz - pz;
                double a = (ux * ca + uz * sa) / ra, b = (-ux * sa + uz * ca) / rb;
                double wob = 1 + 0.15 * Noise.fbm(hh, a * 2, b * 2, 2);
                double dd = Math.sqrt(a * a + b * b) / wob;
                if (dd >= 1.15) continue;
                double floor = base - 22 - 10 * Hash.unit(Hash.mix(hh ^ 5));
                double wall = Noise.smoothstep(1.15, 0.9, dd);
                double target = floor + 0.4 * Noise.fbm(hh ^ 7, qx / (80.0 * cdet), qz / (80.0 * cdet), 2);
                if (e > target) e = Noise.lerp(e, target, wall);
            }
        }

        // ---- 6b. sand seas: dunes from ripples to big ridges in hot, dry, flat country
        double seaT = gf[F_TEMP];
        WorldModel.SandMask sm = model.sandMask;
        double sandy = sm != null ? sm.sand(mx, mz)
                : Noise.smoothstep(0.32, 0.1, oHum) * Noise.smoothstep(14, 22, seaT); // no biome info (tools): climate guess
        double erg = sandy * (1 - mtn) * (1 - 0.8 * karst) * (1 - mesa) * Noise.smoothstep(2, 12, base)
                * (0.35 + 0.65 * Noise.smoothstep(-0.2, 0.3, Noise.fbm(sErg, mx / 60000.0, mz / 60000.0, 2)));
        if (erg > 0.01) e += erg * dunes(qx, qz);

        // ---- 7. sea cliffs: the land rises abruptly within a few blocks of the shoreline
        double cliffF = Noise.smoothstep(-0.05, 0.25, gf[F_CLIFF]) * (0.35 + 0.65 * hard) * (1 - 0.6 * arc) * (1 - mtn) * (1 - graben);
        dbg[9] = cliffF; dbg[10] = base; dbg[11] = 1e9;
        if (cliffF > 0.02 && base > -14 && base < 70) {
            double gxx = (l1Bicubic(mx + 8, mz) - l1Bicubic(mx - 8, mz)) / 16, gzz = (l1Bicubic(mx, mz + 8) - l1Bicubic(mx, mz - 8)) / 16;
            double grad = Math.max(0.004, Math.sqrt(gxx * gxx + gzz * gzz)) * hs;   // per game block
            double dist = base / grad; // signed blocks from the shoreline (+ inland)
            dbg[11] = dist;
            double h = cliffF * (14 + 34 * hard) * (0.7 + 0.6 * (0.5 + 0.5 * Noise.fbm(sCliff ^ 0x33L, qx / 2500.0, qz / 2500.0, 2)));
            if (dist > 0) e += h * Noise.smoothstep(0, 3 + 5 * (1 - hard), dist) * Noise.smoothstep(90, 35, base);
            else if (dist > -30) e = Math.min(e, -1.5 - 0.06 * (-dist)) ; // wave-cut platform at the foot
            // sea stacks: remnants of the retreating cliff standing on the platform offshore
            if (dist < -5 && dist > -110 && cliffF > 0.25) {
                double cell = 34 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sCliff ^ 0x57AL, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.4 * cliffF) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double rad = (2.5 + 4 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                    double dd = Math.hypot(qx - px, qz - pz) / rad;
                    if (dd >= 1) continue;
                    double top = h * (0.5 + 0.5 * Hash.unit(Hash.mix(hh ^ 3))) * Noise.smoothstep(-110, -20, dist);
                    e = Math.max(e, top * (1 - 0.25 * dd * dd) - 2 * Noise.smoothstep(0.8, 1, dd));
                }
            }
        }
        // ---- 7b. low sandy coasts: barrier islands with tidal inlets, shallow lagoons behind them (Landes, Venice,
        // Outer Banks); only on gentle shelves in barrier-coast regions
        if (base > -30 && base < 12 && cliffF < 0.3) {
            double bar = Noise.smoothstep(0.05, 0.45, Noise.fbm(sCoast ^ 0xB1L, mx / 140000.0, mz / 140000.0, 2)) * (1 - cliffF / 0.3);
            if (bar > 0.02) {
                double gxx = (l1Bicubic(mx + 8, mz) - l1Bicubic(mx - 8, mz)) / 16, gzz = (l1Bicubic(mx, mz + 8) - l1Bicubic(mx, mz - 8)) / 16;
                double grad = Math.max(0.004, Math.sqrt(gxx * gxx + gzz * gzz)) * hs;
                if (grad < 0.05) {
                    double dist = base / grad;
                    double D = 160 + 220 * (0.5 + 0.5 * Noise.fbm(sCoast ^ 0xB2L, qx / 9000.0, qz / 9000.0, 2));
                    double W = 14 + 10 * (0.5 + 0.5 * Noise.fbm(sCoast ^ 0xB3L, qx / 2400.0, qz / 2400.0, 2));
                    double ridge = Math.exp(-((dist + D) / W) * ((dist + D) / W));
                    double inlet = Noise.smoothstep(-0.45, -0.3, Noise.fbm(sCoast ^ 0xB4L, qx / 1600.0, qz / 1600.0, 2));
                    double top = (1.5 + 3.5 * (0.5 + 0.5 * Noise.fbm(sCoast ^ 0xB5L, qx / 300.0, qz / 300.0, 2))) * ridge * inlet * bar;
                    if (top > 0.2) e = Math.max(e, top - 0.8 * (1 - ridge));
                    if (dist < 0 && dist > -D) e = Math.max(e, -2.5 - 2 * (1 - bar));   // shallow lagoon
                }
            }
        }
        oSandy = sandy; oCliff = cliffF;
        e = shapeForms(mx, mz, qx, qz, base, e, sandy, mesa);
        return e - base;
    }

    // ------------------------------------------------------------------ landforms (v10)
    private double oSandy, oCliff, drAxis;
    private byte oForm, flowSp;

    /**
     * Small landforms shaped into the terrain, each where its climate and rock allow it: granite tors on old upland
     * crests, inselbergs on dry ancient shields, wind-carved yardangs in hyper-arid basins, pingos in permafrost,
     * landslide scars on steep wet slopes, and in the sea seamounts, atolls, fringing reefs and submarine canyons.
     * Sets {@link #oForm} for the surface pass.
     */
    private double shapeForms(double mx, double mz, double qx, double qz, double base, double e, double sandy, double mesa) {
        oForm = 0;
        double seaT = gf[F_TEMP], hum = oHum, arid = oArid;
        double tAlt = seaT - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
        double gl = Math.sqrt(gradX * gradX + gradZ * gradZ), sl = gl * hs;
        if (base > 3) {
            // ---- inselbergs: steep-sided rock domes standing alone above old, dry shield plains (Uluru, Spitzkoppe)
            double ins = Noise.smoothstep(0.01, 0.15, oAge) * Noise.smoothstep(0.75, 0.35, hum) * (1 - oMtn) * (1 - oKarst)
                    * (1 - mesa) * Noise.smoothstep(0.16, 0.05, sl) * Noise.smoothstep(4, 15, base);
            if (ins > 0.05 && step <= 16) {
                double cell = 1100 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill ^ 0x1B5L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.7 * ins) continue;
                    double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (28 + 55 * Hash.unit(Hash.mix(hh ^ 2))) * cdet, el = 1 + 0.7 * Hash.unit(Hash.mix(hh ^ 3));
                    double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 4)), ca = Math.cos(ang), sa = Math.sin(ang);
                    double ux = qx - px, uz = qz - pz;
                    double a = (ux * ca + uz * sa) / (R * el), b = (-ux * sa + uz * ca) / R;
                    double r = Math.sqrt(a * a + b * b);
                    if (r >= 1.2) continue;
                    double th = StrictMath.atan2(b, a);
                    double d = r / (1 + 0.12 * Noise.fbm(hh, StrictMath.cos(th) * 2, StrictMath.sin(th) * 2, 2));
                    if (d >= 1) continue;
                    double H = 16 + 30 * Hash.unit(Hash.mix(hh ^ 5));
                    // bornhardt profile: near-vertical flanks, a domed top, fluted by runnels
                    double h = H * StrictMath.pow(1 - StrictMath.pow(d, 3.5), 0.45);
                    h *= 1 - 0.08 * Math.abs(Noise.fbm(hh ^ 7, qx / (6.0 * cdet), qz / (6.0 * cdet), 1));
                    e += h * ins / Math.max(ins, 0.35);
                    oForm = SP_INSELBERG;
                }
            }
            // ---- granite tors: stacks of rounded blocks crowning old crystalline uplands (Dartmoor, Bohemia)
            double tor = Noise.smoothstep(0.04, 0.25, oAge) * Noise.smoothstep(0.14, 0.3, oHard) * Noise.smoothstep(25, 80, base)
                    * (1 - oMtn) * (1 - oKarst) * Noise.smoothstep(-0.1, 0.25, oTopo);
            if (tor > 0.05 && step <= 4 && oForm == 0) {
                double cell = 85 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill ^ 0x70EL, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.5 * tor) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (3 + 5 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                    double best = 0;
                    // two or three blocks piled together
                    for (int s = 0; s < 3; s++) {
                        long sh = Hash.mix(hh ^ (0x10L + s));
                        double ox = px + R * 0.8 * Hash.signed(sh), oz = pz + R * 0.8 * Hash.signed(Hash.mix(sh));
                        double rr = R * (0.6 + 0.4 * Hash.unit(Hash.mix(sh ^ 2)));
                        double d = Math.hypot(qx - ox, qz - oz) / rr;
                        if (d >= 1) continue;
                        double H = (3 + 5 * Hash.unit(Hash.mix(sh ^ 3))) * (s == 0 ? 1 : 0.7);
                        best = Math.max(best, H * Math.sqrt(1 - d * d));
                    }
                    if (best > 0.3) { e += best; oForm = SP_TOR; }
                }
            }
            // ---- yardangs: streamlined ridges carved by the wind in soft rock, blunt upwind, tapering downwind
            double yard = Noise.smoothstep(0.78, 0.95, arid) * (1 - sandy) * (1 - mesa) * (1 - oMtn) * (1 - oKarst)
                    * Noise.smoothstep(5, 20, base) * Noise.smoothstep(0.05, 0.4, Noise.fbm(sErg ^ 0x71L, mx / 50000.0, mz / 50000.0, 2));
            if (yard > 0.05 && step <= 8) {
                double R = 60000.0;
                int ri = Noise.fastFloor(qx / R), rj = Noise.fastFloor(qz / R);
                double ang = 2 * Math.PI * Hash.unit(Hash.hash(sErg ^ 0x1L, ri, rj));       // the dune-field wind
                double lx = qx / cdet, lz = qz / cdet, wx = StrictMath.cos(ang), wz = StrictMath.sin(ang);
                double u = lx * wx + lz * wz, v = -lx * wz + lz * wx;
                double L = 90, Wc = 24;
                int ci = Noise.fastFloor(u / L), cj = Noise.fastFloor(v / Wc);
                double best = 0;
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sErg ^ 0x72L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.75) continue;
                    double cu = (ci + di + 0.5 + 0.4 * Hash.signed(Hash.mix(hh))) * L, cv = (cj + dj + 0.5 + 0.3 * Hash.signed(Hash.mix(hh ^ 1))) * Wc;
                    double a = 22 + 30 * Hash.unit(Hash.mix(hh ^ 2)), b = 3 + 4 * Hash.unit(Hash.mix(hh ^ 3));
                    double s = (u - cu) / a;                      // -1 upwind nose .. +1 downwind tail
                    if (s <= -1 || s >= 1) continue;
                    double hw = b * (s < 0 ? Math.sqrt(1 - s * s) : StrictMath.pow(1 - s, 0.8));
                    double q = Math.abs(v - cv) / Math.max(0.5, hw);
                    if (q >= 1) continue;
                    double H = (3 + 5 * Hash.unit(Hash.mix(hh ^ 4))) * (s < 0 ? Math.sqrt(1 - s * s) : 1 - s * s);
                    best = Math.max(best, H * StrictMath.pow(1 - q * q, 0.6));
                }
                if (best > 0) { e += best * yard; if (best * yard > 0.8) oForm = SP_YARDANG; }
            }
            // ---- pingos: ice-cored mounds on flat permafrost plains, some with a collapsed crater
            double ping = Noise.smoothstep(-3, -6, tAlt) * Noise.smoothstep(-18, -13, tAlt) * Noise.smoothstep(0.06, 0.02, sl)
                    * Noise.smoothstep(160, 60, base);
            if (ping > 0.05 && step <= 8) {
                double cell = 170 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill ^ 0x914L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.3 * ping) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (7 + 10 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                    double d = Math.hypot(qx - px, qz - pz) / R;
                    if (d >= 1) continue;
                    double H = 3 + 5 * Hash.unit(Hash.mix(hh ^ 3));
                    double h = H * StrictMath.pow(1 - d, 1.3);
                    if (Hash.unit(Hash.mix(hh ^ 4)) < 0.3 && d < 0.3) h -= 0.6 * H * (1 - d / 0.3);   // collapsed top
                    e += h;
                    oForm = SP_PINGO;
                }
            }
            // ---- landslide scars: a bare scarp torn out of a steep wet slope and the debris lobe below it
            double slide = Noise.smoothstep(0.18, 0.4, sl) * Noise.smoothstep(1.6, 1.2, sl) * Noise.smoothstep(0.3, 0.55, hum)
                    * Noise.smoothstep(30, 100, base);
            if (slide > 0.05 && step <= 8 && gl > 1e-9) {
                double dx0 = -gradX / gl, dz0 = -gradZ / gl;        // downhill
                double cell = 170 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill ^ 0x51DL, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.6 * slide) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double rx = (qx - px) / cdet, rz = (qz - pz) / cdet;
                    double along = rx * dx0 + rz * dz0, across = -rx * dz0 + rz * dx0;
                    double L = 25 + 35 * Hash.unit(Hash.mix(hh ^ 2)), W = 6 + 8 * Hash.unit(Hash.mix(hh ^ 3));
                    double s = along / L;                         // -0.5 head scarp .. 1 toe of the lobe
                    if (s <= -0.5 || s >= 1) continue;
                    double hw = W * StrictMath.sin(Math.PI * (s + 0.5) / 1.5) * (1 + 0.15 * Noise.fbm(hh, s * 4, 0.5, 1));
                    double q = Math.abs(across) / Math.max(0.5, hw);
                    if (q >= 1) continue;
                    double D = 2 + 3 * Hash.unit(Hash.mix(hh ^ 4));
                    if (s < 0.35) e -= D * (1 - q * q) * StrictMath.sin(Math.PI * (s + 0.5) / 0.85);
                    else e += 0.7 * D * (1 - q * q) * StrictMath.sin(Math.PI * (s - 0.35) / 0.65);
                    oForm = SP_SCAR;
                }
            }
        } else {
            // ---- the sea floor
            // submarine canyons cut into the continental slope, running straight down it (Monterey, Cap Breton)
            if (base < -15 && base > -260 && step <= 16) {
                double reg = Noise.smoothstep(-0.1, 0.3, Noise.fbm(sCoast ^ 0xCA0L, mx / 80000.0, mz / 80000.0, 2));
                if (reg > 0.02) {
                    l1Grad(mx, mz);
                    double g = Math.hypot(gbx, gbz);
                    if (g > 1e-9) {
                        double v = gully(qx, qz, -gbx / g, -gbz / g, 240 * cdet, sCoast ^ 0xCA1L, 0.5);
                        double c = Noise.smoothstep(-0.5, -0.9, v);
                        if (c > 0) e -= c * reg * (14 + 40 * Noise.smoothstep(-20, -140, base)) * Noise.smoothstep(-15, -40, base);
                    }
                }
            }
            // seamounts rising from the deep floor; in warm seas the ones that reached the surface became atolls
            if (base < -90) {
                double cell = 2600 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sCoast ^ 0x5EAL, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.22) continue;
                    double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (80 + 140 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                    double r = Math.hypot(qx - px, qz - pz) / R;
                    if (r >= 1) continue;
                    double th = StrictMath.atan2(qz - pz, qx - px);
                    double d = r / (1 + 0.1 * Noise.fbm(hh, StrictMath.cos(th) * 2, StrictMath.sin(th) * 2, 2));
                    if (d >= 1) continue;
                    boolean atoll = seaT > 23 && Hash.unit(Hash.mix(hh ^ 3)) < 0.65;
                    if (!atoll) {
                        double top = Math.min(-18, base + (60 + 160 * Hash.unit(Hash.mix(hh ^ 4))));
                        e = Math.max(e, base + (top - base) * StrictMath.pow(1 - d, 1.4));
                    } else {
                        double ring = Math.abs(d - 0.68) / 0.1;
                        double isl = Noise.fbm(hh ^ 5, qx / (40.0 * cdet), qz / (40.0 * cdet), 2);
                        double pass = Noise.fbm(hh ^ 6, StrictMath.cos(th) * 3, StrictMath.sin(th) * 3, 2);
                        double t;
                        if (d < 0.58) t = -7 + 2 * isl;                                          // lagoon
                        else if (ring < 1) t = pass < -0.45 ? -3 : -1.5 + (isl > 0.05 ? 3.2 : 0.6) * (1 - ring * ring);
                        else t = -1.5 + (base + 1.5) * StrictMath.pow((d - 0.78) / 0.22, 0.6); // steep outer slope
                        e = Math.max(e, t);
                        if (e < 0 && e > -14) oForm = SP_REEF;
                    }
                }
            }
            // fringing reefs along warm coasts: a reef flat just under the surface, cut by surge channels
            if (seaT > 22 && base > -26 && e < -1 && e > -18 && oCliff < 0.5) {
                double n = Noise.fbm(sCoast ^ 0x2EFL, qx / (70.0 * cdet), qz / (70.0 * cdet), 3);
                if (n > -0.15) {
                    double top = -1.5 - 2.5 * (0.5 + 0.5 * Noise.fbm(sCoast ^ 0x2F0L, qx / (12.0 * cdet), qz / (12.0 * cdet), 2));
                    double chan = Math.abs(Noise.fbm(sCoast ^ 0x2F1L, qx / (50.0 * cdet), qz / (50.0 * cdet), 2));
                    if (chan > 0.06) e = Math.max(e, top);
                    oForm = SP_REEF;
                }
            }
        }
        return e;
    }

    /**
     * Surface pass after water is decided: wetlands, burns and windthrow, avalanche tracks, desert pavement and
     * wadis, patterned ground, sea-floor habitats; plus the tree cover factor. May sink small pools (fw/fk).
     */
    private int fw; private byte fk;

    private double surfaceForms(int idx, double mx, double mz, double base, double e) {
        double seaT = gf[F_TEMP], hum = oHum, arid = oArid;
        double tAlt = seaT - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
        double qx = mx * invWs, qz = mz * invWs;
        double bx = (mx - model.spawnX) / hs, bz = (mz - model.spawnZ) / hs;   // game blocks
        double sl = slope[idx];
        byte sp = special[idx];
        boolean dry = fw == NO_WATER && (fk == LAND || fk == BEACH);
        if (sp == 0 && flowSp != 0 && dry) sp = flowSp;
        if (sp == 0 && oForm != 0 && (dry || oForm == SP_REEF)) sp = oForm;
        // stand age: young regrowth is thinner than old forest (patches of a few hundred blocks)
        float tf = (float) (0.62 + 0.38 * Noise.smoothstep(0.15, 0.6, BiomeClassifier.standAge(seed, bx, bz)));
        if (dry && sp == 0) {
            // ---- coastal wetlands: salt marsh (temperate) and mangroves (tropics) on sheltered low shores
            if (e < 2.4 && e > -0.3 && base < 4 && oCliff < 0.25 && seaT > 3 && hum > 0.3) {
                double shelter = Noise.fbm(sCoast ^ 0x5A1L, mx / 30000.0, mz / 30000.0, 2);
                if (shelter > -0.05) {
                    boolean mangrove = seaT > 22 && hum > 0.45;
                    sp = mangrove ? SP_MANGROVE : SP_MARSH;
                    tf = mangrove ? 1 : 0;
                    // dendritic tidal creeks; mangrove flats also hold sheets of standing water
                    double wq = 30 * Noise.fbm(sCoast ^ 0x5A3L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2);
                    double creek = Math.abs(Noise.fbm(sCoast ^ 0x5A2L, (qx + wq * cdet) / (75.0 * cdet), (qz - wq * cdet) / (75.0 * cdet), 3));
                    boolean sheet = mangrove && Noise.fbm(sCoast ^ 0x5A4L, qx / (22.0 * cdet), qz / (22.0 * cdet), 2) > 0.2;
                    if (creek < 0.045 * Noise.smoothstep(2.4, 0.5, e) || sheet) {
                        e = sheet && creek >= 0.045 ? -0.6 : -1.4;
                        fw = 0; fk = POOL;
                    } else if (e < 0) e = 0;
                }
            }
        }
        if (dry && sp == 0 && e >= 0 && fk != POOL) {
            // ---- peat bogs: cool, wet, flat lowland hollows - moss, sedge, pools, a few stunted trees
            if (sp == 0 && seaT > -4 && seaT < 13 && hum > 0.58 && sl < 0.05 && e > 3 && e < 260 && oTopo < 0.15
                    && riverDist[idx] > 6) {
                double n = Noise.fbm(sLake ^ 0xB06L, qx / (520.0 * cdet), qz / (520.0 * cdet), 3)
                        + 0.35 * Noise.fbm(sLake ^ 0xB08L, qx / (110.0 * cdet), qz / (110.0 * cdet), 2);
                if (n > 0.28 - 0.5 * (hum - 0.58) - 0.15 * Noise.smoothstep(0, -0.4, oTopo)) {
                    sp = SP_BOG;
                    tf = 0.12f;
                    double pool = Noise.fbm(sLake ^ 0xB07L, qx / (8.0 * cdet), qz / (8.0 * cdet), 2);
                    if (pool > 0.28 && step <= 2) {             // pools sunk one block below the peat surface
                        int y0 = (int) Math.floor(e);
                        fw = y0 - 1; fk = POOL; e = y0 - 2.5;
                    }
                }
            }
            // ---- wadis: the floors of desert valleys are dry sand and gravel beds
            if (sp == 0 && arid > 0.55 && drAxis > 0.88 && seaT > 8) sp = SP_WADI;
            // ---- desert pavement (reg/serir): wind-swept gravel plains between the sand seas
            if (sp == 0 && arid > 0.62 && seaT > 10 && oSandy < 0.35 && sl < 0.12
                    && Noise.fbm(sErg ^ 0x9E6L, qx / (900.0 * cdet), qz / (900.0 * cdet), 2) > -0.35) sp = SP_PAVEMENT;
            // ---- patterned ground: frost-sorted polygons on flat tundra
            if (sp == 0 && tAlt < -3 && tAlt > -18 && sl < 0.08 && hum > 0.2 && e < 700) sp = SP_POLYGON;
            // ---- fire: burned stands in forests with dry summers (Mediterranean, interior west, boreal)
            if (sp == 0) {
                double fire = Noise.smoothstep(0.18, 0.3, hum) * Noise.smoothstep(0.66, 0.48, hum) * Noise.smoothstep(6, 13, seaT)
                        + 0.7 * Noise.smoothstep(0.3, 0.42, hum) * Noise.smoothstep(0.7, 0.55, hum) * Noise.smoothstep(-6, -2, seaT) * Noise.smoothstep(7, 3, seaT);
                if (fire > 0.05 && step <= 16) {
                    double cell = 700 * cdet;
                    int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                    for (int dj = -1; dj <= 1 && sp == 0; dj++) for (int di = -1; di <= 1; di++) {
                        long hh = Hash.hash(sHill2 ^ 0xF1EL, ci + di, cj + dj);
                        if (Hash.unit(hh) > 0.3 * Math.min(1, fire)) continue;
                        double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                        double R = (60 + 140 * Hash.unit(Hash.mix(hh ^ 2))) * cdet, el = 1.5 + Hash.unit(Hash.mix(hh ^ 3));
                        double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 4)), ca = Math.cos(ang), sa = Math.sin(ang);
                        double ux = qx - px, uz = qz - pz;
                        double a = (ux * ca + uz * sa) / (R * el), b = (-ux * sa + uz * ca) / R;
                        double d = Math.sqrt(a * a + b * b) + 0.35 * Noise.fbm(hh, qx / (45.0 * cdet), qz / (45.0 * cdet), 3);
                        if (d >= 1) continue;
                        if (Noise.fbm(hh ^ 9, qx / (30.0 * cdet), qz / (30.0 * cdet), 2) > 0.5) continue; // unburnt islands
                        sp = SP_BURN;
                        tf = (float) (0.05 + 0.3 * Noise.smoothstep(0.65, 1, d));
                        break;
                    }
                }
            }
            // ---- windthrow: storm-felled patches in wet temperate and boreal forest, on exposed ground
            if (sp == 0 && hum > 0.6 && seaT > -6 && seaT < 16 && oTopo > -0.1 && step <= 16) {
                double cell = 420 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1 && sp == 0; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill2 ^ 0x3E7L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.22) continue;
                    double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (22 + 40 * Hash.unit(Hash.mix(hh ^ 2))) * cdet;
                    double d = Math.hypot((qx - px) / 1.6, qz - pz) / R + 0.3 * Noise.fbm(hh, qx / (25.0 * cdet), qz / (25.0 * cdet), 2);
                    if (d >= 1) continue;
                    sp = SP_WINDTHROW;
                    tf = 0.3f;
                    break;
                }
            }
            // ---- avalanche tracks: treeless strips down the couloirs of snowy forested mountain slopes
            if (sp == 0 && e > 100 && tAlt > -1 && tAlt < 8 && hum > 0.35 && sl > 0.22 && sl < 2.2 && step <= 8) {
                double gl = Math.sqrt(gradX * gradX + gradZ * gradZ);
                double mask = Noise.fbm(sGorge ^ 0xA7BL, qx / (650.0 * cdet), qz / (650.0 * cdet), 2);
                if (gl > 1e-9 && mask > -0.05) {
                    double v = gully(qx, qz, -gradX / gl, -gradZ / gl, 55 * cdet, sGorge ^ 0xA7AL, 0.5);
                    double fan = Noise.smoothstep(0.45, 0.25, sl);      // tracks widen into debris fans at the foot
                    if (v < -0.72 + 0.3 * fan) { sp = SP_AVALANCHE; tf = 0; }
                }
            }
        }
        boolean sea = (fk == OCEAN && fw != NO_WATER) || (fw == NO_WATER && e < 0 && (fk == LAND || fk == BEACH));
        if (sea && (sp == 0 || sp == SP_REEF)) {
            double wd = (fw != NO_WATER ? fw : 0) - e;           // water depth, blocks
            if (sp == SP_REEF) { /* keep */ } else
            if (seaT > 3 && seaT < 17 && wd > 3 && wd < 28 && oHard > 0.35
                    && Noise.fbm(sCoast ^ 0x6E1L, qx / (220.0 * cdet), qz / (220.0 * cdet), 2) > -0.1) sp = SP_KELP;
            else if (seaT > 12 && wd > 1 && wd < 12
                    && Noise.fbm(sCoast ^ 0x6E2L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2) > 0.0) sp = SP_SEAGRASS;
        }
        if (sp == SP_SCAR || sp == SP_TOR || sp == SP_INSELBERG || sp == SP_LAVAFLOW || sp == SP_OBSIDIAN || sp == SP_YARDANG) tf = 0;
        special[idx] = sp;
        treeF[idx] = tf;
        return e;
    }

    private static double mesaFactor(double arid, double fMesa, double mtn) {
        return Geology.mesaOf(arid, fMesa) * (1 - mtn);
    }

    /**
     * Mesa landscape: a flattened pediment plain, cap-rock tables and buttes (cliff + concave talus apron), and on
     * the highest parts a second, smaller tier. f blends it in at the province edge.
     */
    private double mesaShape(double qx, double qz, double base, double e, double f) {
        double plain = base + 0.3 * (e - base);
        double wl = 700.0 * cdet;
        double wx = 140 * cdet * Noise.fbm(sMesa ^ 0x5L, qx / wl, qz / wl, 2), wz = 140 * cdet * Noise.fbm(sMesa ^ 0x6L, qx / wl, qz / wl, 2);
        double T = Noise.fbm(sMesa ^ 0x1L, (qx + wx) / (1000.0 * cdet), (qz + wz) / (1000.0 * cdet), 4)
                + 0.08 * Noise.fbm(sMesa ^ 0x7L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2);     // ragged rims
        double t0 = 0.02 + 0.26 * (0.5 + 0.5 * Noise.fbm(sMesa ^ 0x2L, qx / 20000.0, qz / 20000.0, 2)); // plateau .. lone buttes
        double capH = 26 + 34 * (0.5 + 0.5 * Noise.fbm(sMesa ^ 0x3L, qx / 15000.0, qz / 15000.0, 2));
        double cliff = Noise.smoothstep(t0, t0 + 0.012, T);
        double talus = Noise.smoothstep(t0 - 0.15, t0, T);
        double h = capH * (0.3 * talus * talus + 0.7 * cliff);
        double t1 = t0 + 0.13;                                                                 // second tier
        if (T > t1 - 0.07) {
            double c2 = Noise.smoothstep(t1, t1 + 0.012, T), ta2 = Noise.smoothstep(t1 - 0.07, t1, T);
            h += 0.5 * capH * (0.3 * ta2 * ta2 + 0.7 * c2);
        }
        return e + (plain + h - e) * f;
    }

    /**
     * Dune field height (blocks) at detail coords: transverse ridges across a slowly turning wind, asymmetric (gentle
     * windward, steep slip face), crests broken into crescent segments; big ridges + medium dunes + ripples.
     */
    private double dunes(double qx, double qz) {
        // prevailing wind: one direction per large region (rotation about the region's own origin, so a direction
        // change never smears far-away coordinates); local wandering of the dune lines comes from a domain warp
        double R = 60000.0;
        int ri = Noise.fastFloor(qx / R), rj = Noise.fastFloor(qz / R);
        double ang = 2 * Math.PI * Hash.unit(Hash.hash(sErg ^ 0x1L, ri, rj));
        double lx = (qx - ri * R) / cdet, lz = (qz - rj * R) / cdet;                         // game blocks in region
        lx += 160 * Noise.fbm(sErg ^ 0x9L, qx / (2500.0 * cdet), qz / (2500.0 * cdet), 3);
        lz += 160 * Noise.fbm(sErg ^ 0xAL, qx / (2500.0 * cdet), qz / (2500.0 * cdet), 3);
        double wx = StrictMath.cos(ang), wz = StrictMath.sin(ang);
        double u = lx * wx + lz * wz, v = -lx * wz + lz * wx;                                 // u = downwind
        double size = 0.5 + 0.5 * Noise.fbm(sErg ^ 0x2L, qx / 20000.0, qz / 20000.0, 2);  // small dunes .. big draa
        double dens = 0.45 + 0.5 * Noise.smoothstep(-0.3, 0.3, Noise.fbm(sErg ^ 0x8L, qx / 9000.0, qz / 9000.0, 2));
        double h = 0;
        // megadunes: broad soft-crested ridges across the wind
        h += (4 + 14 * size) * Noise.ridgedSoft(sErg ^ 0x3L, u / 1400.0, v / 3200.0, 2, 0.25);
        // crescent dunes (barchans; dense fields merge into barchanoid ridges), two sizes
        h += crescents(u, v, 120 + 120 * size, 9 + 14 * size, dens, sErg ^ 0x4L);
        h += crescents(u, v, 34, 2.5 + 1.5 * size, dens, sErg ^ 0x5L);
        return h;
    }

    /**
     * Field of crescent dunes on a jittered grid (L = dune length along the wind, H = height): gentle windward
     * back, crest, steep slip face, horns trailing downwind; the highest dune wins where they overlap.
     */
    private static double crescents(double u, double v, double L, double H, double dens, long seed) {
        double cw = 1.35 * L;                      // across-wind spacing
        int ci = Noise.fastFloor(u / L), cj = Noise.fastFloor(v / cw);
        double best = 0;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            long hsh = Hash.hash(seed, ci + di, cj + dj);
            if (Hash.unit(hsh) > dens) continue;
            double s = 0.6 + 0.7 * Hash.unit(Hash.mix(hsh));
            double cu = (ci + di + 0.5 + 0.6 * Hash.signed(Hash.mix(hsh ^ 1))) * L;
            double cv = (cj + dj + 0.5 + 0.5 * Hash.signed(Hash.mix(hsh ^ 2))) * cw;
            double a = (u - cu) / (L * s), b = (v - cv) / (0.75 * L * s);
            if (Math.abs(b) >= 1) continue;
            double crest = 0.45 * b * b;            // horns bend downwind
            double hc = H * s * (1 - b * b);       // lower towards the horns
            double h;
            if (a < crest) { double t = (crest - a) / 0.95; h = t >= 1 ? 0 : hc * (1 - t) * (1 - t) * (1 + 2 * t); } // windward back
            else { double t = (a - crest) / 0.2; h = t >= 1 ? 0 : hc * (1 - t * t); }                                  // slip face
            if (h > best) best = h;
        }
        return best;
    }

    /**
     * Macro elevation with rough coastlines: near the shoreline the macro surface is sampled through a domain warp
     * (bays and headlands of hundreds of blocks everywhere; in "rugged" coast regions also rias, inlets and islets),
     * which reshapes the shoreline itself rather than nudging heights.
     */
    private double coastBase(double mx, double mz) {
        double b0 = l1Bicubic(mx, mz);
        double near = 1 - Noise.smoothstep(15, 130, Math.abs(b0));
        if (near <= 0) return b0;
        double qx = mx * invWs, qz = mz * invWs;
        double rugged = Noise.smoothstep(-0.25, 0.35, Noise.fbm(sCoast, mx / 45000.0, mz / 45000.0, 2));
        // fractal warp (blocks): headlands/gulfs, bays, coves, rocky inlets; smaller octaves mainly on rugged coasts
        double gulfs = Noise.smoothstep(-0.1, 0.45, Noise.fbm(sCoast ^ 0x9L, mx / 90000.0, mz / 90000.0, 2)); // fjord/ria coasts
        double[] amp = {(900 + 2600 * gulfs) * 2, (330 + 400 * rugged) * 2, (50 + 130 * rugged) * 2, (8 + 30 * rugged) * 2};
        double[] wl = {4200, 1300, 380, 90};
        double wx = 0, wz = 0;
        for (int o = 0; o < 4; o++) {
            wx += amp[o] * Noise.fbm(sCoast ^ (0x11L + o), qx / (wl[o] * cdet), qz / (wl[o] * cdet), 2);
            wz += amp[o] * Noise.fbm(sCoast ^ (0x21L + o), qx / (wl[o] * cdet), qz / (wl[o] * cdet), 2);
        }
        // warp through the global macro field (cheap, any distance), keeping the local L1 detail of b0
        double bw = b0 + l0.elevation(mx + wx * hs * near, mz + wz * hs * near) - l0.elevation(mx, mz);
        // islets / skerries off rugged coasts
        bw += rugged * near * 4 * Noise.fbm(sCoast ^ 0x7L, qx / (60.0 * cdet), qz / (60.0 * cdet), 2);
        return bw;
    }

    private double gbx, gbz;   // gradient of the L1 surface (per map unit), set by l1Grad

    /** Analytic gradient of the bicubic L1 surface (no extra nodes needed beyond l1Bicubic's). */
    private void l1Grad(double mx, double mz) {
        int cs = l1cell;
        double gx = mx / cs - 0.5, gz = mz / cs - 0.5;
        int i = Noise.fastFloor(gx), j = Noise.fastFloor(gz);
        double tx = gx - i, tz = gz - j;
        double[] r = dtmp3, rd = dtmp4;
        double[] rdd = dtmp5;
        for (int q = 0; q < 4; q++) {
            double p0 = node(i - 1, j - 1 + q), p1 = node(i, j - 1 + q), p2 = node(i + 1, j - 1 + q), p3 = node(i + 2, j - 1 + q);
            r[q] = Noise.cubic(p0, p1, p2, p3, tx);
            rd[q] = cubicD(p0, p1, p2, p3, tx);
            rdd[q] = cubicDD(p0, p1, p2, p3, tx);
        }
        gbx = Noise.cubic(rd[0], rd[1], rd[2], rd[3], tz) / cs;
        gbz = cubicD(r[0], r[1], r[2], r[3], tz) / cs;
        gLap = (Noise.cubic(rdd[0], rdd[1], rdd[2], rdd[3], tz) + cubicDD(r[0], r[1], r[2], r[3], tz)) / ((double) cs * cs);
    }

    /** Gradient of the macro (L0) surface, central differences over +-128 blocks (smooth, any distance). */
    private void l0Grad(double mx, double mz) {
        double h = 128 * hs;
        gbx = (l0.elevation(mx + h, mz) - l0.elevation(mx - h, mz)) / (2 * h);
        gbz = (l0.elevation(mx, mz + h) - l0.elevation(mx, mz - h)) / (2 * h);
    }

    private double gLap;   // Laplacian of the L1 surface (per map unit^2): > 0 in valleys, < 0 on summits
    private final double[] dtmp5 = new double[4];

    private static double cubicDD(double p0, double p1, double p2, double p3, double t) {
        return 0.5 * (2 * (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) + 6 * t * (3.0 * (p1 - p2) + p3 - p0));
    }

    private final double[] dtmp3 = new double[4], dtmp4 = new double[4], lakeRow = new double[4];
    private final int[] lakeIds = new int[6];

    private static double cubicD(double p0, double p1, double p2, double p3, double t) {
        return 0.5 * ((p2 - p0) + 2 * t * (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) + 3 * t * t * (3.0 * (p1 - p2) + p3 - p0));
    }

    /** Large-scale terrain shape (hills, valleys, mountains) above the L1 base; uses the geology in {@code gf}. */
    private double shapeDetail(double mx, double mz, double base, boolean micro) {
        double arc = gf[F_ARC], age = gf[F_AGE], rift = gf[F_RIFT], hum = gf[F_HUM], seaT = gf[F_TEMP];
        double arid = Noise.clamp(1 - hum / 0.45, 0, 1);
        double frost = Noise.smoothstep(4, -4, seaT - Math.max(0, base) * MacroL0.LAPSE_PER_BLOCK);
        double land = Noise.smoothstep(-20, 10, base);
        double landH = Noise.smoothstep(0.5, 18, base);
        double mtn = Noise.clamp((base - 180) / 500.0, 0, 1);
        double graben = Noise.smoothstep(0.55, 0.85, rift);
        double flank = Noise.clamp(4 * rift * (1 - rift), 0, 1) * (1 - graben);
        double region = gf[F_REGION];
        double hillReg = Noise.smoothstep(0.35, 0.75, region);
        double basin = Noise.smoothstep(0.32, 0.12, region) * (1 - arc);           // sedimentary basin plains
        double karst = Geology.karstOf(gf[F_LITH], arc) * (1 - graben);
        double hard = Noise.clamp(0.15 + 0.5 * age + 0.35 * arc + 0.5 * (gf[F_HARD] - 0.5), 0, 1);
        double relPot = Noise.smoothstep(2, 90, base);                                 // room above base level

        // ---- 1. eroded hills
        double wx = 600 * Noise.fbm(sWarp, mx / 3500.0, mz / 3500.0, 2);
        double wz = 600 * Noise.fbm(sWarp ^ 0x55L, mx / 3500.0, mz / 3500.0, 2);
        double hx = mx + wx, hz = mz + wz;
        double amp = (10 + 42 * hillReg + 55 * flank + 34 * arc * (1 - mtn) + 18 * hard)
                * (1 - 0.88 * graben) * (1 - 0.75 * basin) * (1 - 0.65 * karst) * (0.35 + 0.65 * relPot);
        double round = Noise.clamp(0.35 + 0.5 * hum + 0.4 * age - 0.6 * arid + 0.3 * frost, 0, 1);
        double hills = 0;
        if (amp > 0.5) {
            double er = Noise.erodedFbm(sHill2, hx / 430.0, hz / 430.0, 5, 0.9 + 1.5 * round, dtmp);
            double ridge = Noise.ridgedSoft(sHill2 ^ 0x77L, hx / 520.0, hz / 520.0, 4, 0.08) * 2 - 0.9;
            hills = 0.75 * amp * (round * er + (1 - round) * (0.55 * er + 0.45 * ridge));
            double massif = Noise.erodedFbm(sHill ^ 0xABL, hx / 1700.0, hz / 1700.0, 4, 0.8, dtmp);
            hills += amp * 0.85 * massif;
            hills *= 1 - 0.75 * mtn; // inside ranges the ridges and gullies define the form
        }

        // ---- 2. valley network (dry valleys / gullies / karst canyons), three scales
        double vw = 300 * Noise.fbm(sValW, mx / 2400.0, mz / 2400.0, 2);
        double v1 = Math.abs(Noise.fbm(sVal1, (hx + vw) / 1800.0, (hz - vw) / 1800.0, 3));
        double v2 = Math.abs(Noise.fbm(sVal2, (mx - vw) / 620.0, (mz + vw) / 620.0, 3));
        double v3 = Math.abs(Noise.fbm(sVal2 ^ 0x3L, (hx + vw) / 230.0, (hz + vw) / 230.0, 2));
        // valleys deepen and fade along their length (heads, confluences), so they read as a drainage net
        double m1 = Noise.smoothstep(-0.45, 0.35, Noise.fbm(sValW ^ 0x11L, mx / 3500.0, mz / 3500.0, 2));
        double m2 = Noise.smoothstep(-0.35, 0.45, Noise.fbm(sValW ^ 0x22L, mx / 1300.0, mz / 1300.0, 2));
        double depth1 = (8 + 0.6 * amp + 34 * karst * relPot) * (0.6 + 0.5 * age + 0.3 * hum) * (0.5 + 0.5 * erosion) * landH;
        double uShape = Noise.clamp(0.25 + 0.6 * age + frost, 0, 1);
        double valleys = depth1 * (0.35 + 0.65 * m1) * crease(v1, 0.10 + 0.05 * uShape, uShape, karst)
                + 0.45 * depth1 * m2 * crease(v2, 0.13, uShape * 0.6, karst) * (0.45 + 0.55 * hillReg)
                + 0.16 * depth1 * m2 * crease(v3, 0.16, 0, karst * 0.5) * (0.3 + 0.7 * hillReg) * (1 - basin);
        // ---- 3. player-scale undulation: smooth, a few blocks
        double small = (1.2 + 2.6 * hillReg + 1.4 * arc + 1.2 * hard) * (1 - 0.5 * graben) * (1 - 0.4 * basin);
        double microV = micro ? small * Noise.fbm(sSmall, mx / (85.0 * cdet), mz / (85.0 * cdet), 3) + 0.7 * Noise.fbm(sMicro, mx / (26.0 * cdet), mz / (26.0 * cdet), 2) : 0;

        // ---- 4. broad rolling + basins
        double broad = (2 + 0.025 * Math.max(0, base)) * Noise.fbm(sDetail, mx / 700.0, mz / 700.0, 3) * (1 - 0.6 * graben);

        double alpV = Noise.smoothstep(130, 420, base);  // inside ranges the alpine valley system takes over
        valleys *= 1 - alpV;
        valleys *= 0.3 + 0.7 * karst;   // ordinary valleys come from the drainage network now; karst canyons stay
        double d = (broad + hills * landH - valleys + (micro ? microV * land : 0));
        dbg[0] = amp; dbg[1] = hills; dbg[2] = valleys; dbg[3] = microV; dbg[4] = broad; dbg[5] = hillReg; dbg[6] = relPot; dbg[7] = basin; dbg[8] = karst;

        // ---- 5. mountains: a valley system first, then the massifs between the valleys
        double alp = Noise.smoothstep(130, 420, base);
        double floorS = 1;                       // 0 on a valley floor .. 1 on spurs and crests
        double massR = 0.6;
        if (alp > 0) {
            // valleys follow the slope of the macro surface (consequent valleys running down into the trunk valleys
            // that the drainage creases cut), U-shaped with flat floors where glaciated, V-shaped where warm and
            // dry; sharp aretes between them. Side valleys at about half the spacing notch the spurs.
            // valley direction from the smooth macro (L0) slope, differenced over +-300 blocks: the stripe pattern
            // has a long lever arm, so its direction field must turn slowly. Where it turns quickly anyway (range
            // crests, troughs between ranges) or the slope vanishes, fade to neutral (crest) or a flat floor (trough).
            double px = mx / invWs, pz = mz / invWs, hh = 260 * hs;
            l0Grad(px + hh, pz); double ax = gbx, az = gbz, an = Math.hypot(ax, az) + 1e-12;
            l0Grad(px - hh, pz); double bx = gbx, bz = gbz, bn = Math.hypot(bx, bz) + 1e-12;
            l0Grad(px, pz + hh); double cx = gbx, cz = gbz, cn = Math.hypot(cx, cz) + 1e-12;
            l0Grad(px, pz - hh); double ex = gbx, ez = gbz, en = Math.hypot(ex, ez) + 1e-12;
            gbx = (ax + bx + cx + ex) * 0.25; gbz = (az + bz + cz + ez) * 0.25;
            double gl = Math.sqrt(gbx * gbx + gbz * gbz);
            double rot = Math.max(Math.hypot(ax / an - bx / bn, az / an - bz / bn), Math.hypot(cx / cn - ex / en, cz / cn - ez / en));
            double div = (ax / an - bx / bn) + (cz / cn - ez / en);    // > 0: uphill vectors diverge = trough axis
            double fadeDir = Noise.smoothstep(1.6, 0.3, rot) * Noise.smoothstep(0.015, 0.06, gl * hs);
            double vness = Noise.smoothstep(-0.4, 0.9, div);
            double relief0 = alp * Math.min(330, 0.55 * (base - 80));
            // where the pattern is faded out: a flat trunk-valley floor in troughs; on crests and broad summit
            // areas isotropic ridges (aretes and cirque-notched summits) so high ground never becomes a smooth dome
            double mf = 0.5 + 0.5 * Noise.fbm(sRidge ^ 0x5L, mx / 7000.0, mz / 7000.0, 3);
            massR = 0.35 + 0.9 * mf * mf;          // massif hierarchy: some groups stand far above their neighbours
            double crestR = Noise.ridgedSoft(sRidge ^ 0xCL, mx / 1500.0, mz / 1500.0, 3, 0.05);
            double still = relief0 * (-0.55 * 0.8 * vness + (1 - vness) * 0.75 * (crestR - 0.45) * (0.55 + 0.45 * massR));
            if (gl > 1e-7 && fadeDir > 0) {
                double ux = gbx / gl, uz = gbz / gl;
                double glac = Noise.smoothstep(19, 11, seaT) * (0.4 + 0.6 * Noise.smoothstep(0.15, 0.45, hum));
                double relief = alp * Math.min(330, 0.55 * (base - 80));
                // massif hierarchy: a few groups stand far above their neighbours (Bernese Oberland, Mont Blanc)
                double v = gully(mx, mz, ux, uz, 950.0 * cdet, sRidge ^ 0x9L, 0.7);
                double t = 0.5 + 0.5 * v;
                double fl = 0.14 + 0.2 * glac;                                    // floor width share
                double sv = Noise.clamp((t - fl) / (1 - fl), 0, 1);
                // U walls when glaciated (concave, steep near the crest), smoother V where warm; crests rounded
                // slightly so the skyline is a set of summits, not a saw blade
                double prof = StrictMath.pow(sv, 1.2 + 0.5 * glac);
                prof = prof * (1 - 0.25 * Noise.smoothstep(0.85, 1.0, sv) * (1 - sv) * 4);
                double va2 = gully(mx, mz, ux, uz, 400.0 * cdet, sRidge ^ 0xAL, 0.7);
                double s2 = Noise.clamp((0.5 + 0.5 * va2 - 0.12) / 0.88, 0, 1);
                double full = relief * ((prof - 0.55) * (0.55 + 0.45 * massR) + 0.18 * (s2 - 0.5) * Noise.smoothstep(0.2, 0.7, sv));
                d += still + (full - still) * fadeDir;
                floorS = Noise.smoothstep(0.0, 0.35, sv);
                floorS = (1 - vness) + (floorS - (1 - vness)) * fadeDir;
            } else {
                d += still;
                floorS = 1 - vness;
            }
        }
        if (mtn > 0) {
            // massifs: warped ridged noise for crest lines, eroded noise for bulk; damped on the valley floors
            double mwx = 900 * Noise.fbm(sWarp ^ 0x77L, mx / 6000.0, mz / 6000.0, 2), mwz = 900 * Noise.fbm(sWarp ^ 0x78L, mx / 6000.0, mz / 6000.0, 2);
            double er = Noise.erodedFbm(sRidge, mx / 2600.0, mz / 2600.0, 5, 1.2, dtmp);
            double rg = Noise.ridgedSoft(sRidge ^ 0x1L, (mx + mwx) / 2200.0, (mz + mwz) / 2200.0, 3, 0.06);
            double rg2 = Noise.ridgedSoft(sRidge ^ 0x2L, (mx + mwx) / 800.0, (mz + mwz) / 800.0, 3, 0.08);
            d += mtn * (45.0 * er + 130.0 * (rg - 0.4) * massR + 30.0 * rg2 * rg) * (1 - 0.3 * age) * (0.25 + 0.75 * floorS);
        }
        double scale = 0.75 * amp + 0.85 * amp + 0.6 * (8 + 0.6 * amp) + 6;
        oTopo = Noise.clamp((hills * landH - valleys) / scale * 1.6, -1, 1);
        if (mtn > 0) oTopo = Noise.clamp(oTopo * (1 - mtn) + mtn * (Noise.ridged(sRidge ^ 0x1L, mx / 2200.0, mz / 2200.0, 3) * 2 - 1), -1, 1);
        oArid = arid; oKarst = karst; oHard = hard; oMtn = mtn; oGraben = graben; oLand = land; oArc = arc; oAge = age; oHum = hum; oRound = round;
        return d;
    }

    /**
     * Phasor stripe noise aligned with the downhill direction (u): stripes run downhill, so the result reads as
     * gullies and spurs. Each cell of size L contributes cos/sin of a phase varying across the slope; summing the
     * phasors and normalising keeps full contrast while letting stripes bend and branch between cells. ~[-1,1].
     */
    private static double gully(double mx, double mz, double ux, double uz, double L, long seed, double hard) {
        double px = -uz, pz = ux;
        int ci = Noise.fastFloor(mx / L), cj = Noise.fastFloor(mz / L);
        double c = 0, s = 0, ws = 0;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            int i = ci + di, j = cj + dj;
            long h = Hash.hash(seed, i, j);
            double qx = (i + 0.5 + 0.4 * Hash.signed(h)) * L, qz = (j + 0.5 + 0.4 * Hash.signed(Hash.mix(h))) * L;
            double dx = mx - qx, dz = mz - qz;
            double r2 = (dx * dx + dz * dz) / (L * L);
            if (r2 >= 2.25) continue;
            double w = 1 - r2 / 2.25; w = w * w * w;
            double th = (dx * px + dz * pz) * (2 * Math.PI / L) + 2 * Math.PI * Hash.unit(Hash.mix(h ^ 0x9L));
            c += w * StrictMath.cos(th);
            s += w * StrictMath.sin(th);
            ws += w;
        }
        double mag = Math.sqrt(c * c + s * s);
        if (ws < 1e-9) return 0;
        // normalise for contrast, but never by less than a share of the total weight: where stripes from different
        // cells cancel, the result fades smoothly instead of flipping (no phase-dislocation steps)
        double v = c / Math.max(mag, 0.45 * ws);
        // gullies narrower and deeper than the rounded spurs between them
        return v > 0 ? v * (0.6 + 0.3 * hard) : -StrictMath.pow(-v, 0.65 + 0.3 * (1 - hard));
    }

    /** Valley cross-section from |noise|: 1 at the valley axis, 0 outside. U/V by uShape, canyon walls by karst. */
    private static double crease(double v, double w, double uShape, double karst) {
        if (v >= w) return 0;
        double r = v / w;
        double floor = 0.45 * uShape;                       // flat floor width (fraction)
        double prof = 1 - Noise.smoothstep(floor, 1, r);    // S-shaped walls: soft shoulder, soft toe
        if (karst > 0.01) {
            double canyon = 1 - Noise.smoothstep(0.5, 0.72, r); // flat floor + steep walls
            prof += (canyon - prof) * karst;
        }
        return prof;
    }
}
