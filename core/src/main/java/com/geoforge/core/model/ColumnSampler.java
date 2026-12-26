package com.geoforge.core.model;

import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.math.Trig;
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
            SP_LAVAFLOW = 19, SP_OBSIDIAN = 20, SP_VENT = 21, SP_TOR = 22, SP_INSELBERG = 23, SP_HORN = 24, SP_CRAG = 25,
            SP_DESERT_ROCK = 26, SP_ORANGE_DUNE = 27, SP_FAN = 28,
            SP_FIELD = 29, SP_PASTURE = 30, SP_MOOR = 31, SP_GLEN_ROCK = 32, SP_ALP_ROCK = 33, SP_RED_PLAIN = 34, SP_RED_ROCK = 35, SP_DALE_ROCK = 36;
    public static final int MAX = 64;   // largest grid per prepare (DH LODs sample 64x64 at once)

    private final WorldModel model;
    private final MacroL0 l0;
    private final HydroL1 hy;
    private final long seed, sDetail, sRidge, sMeander, sLake, sHill, sHill2, sWarp, sSmall, sMicro, sMesa, sCliff, sGorge, sLush,
            sLith, sHard, sVal1, sVal2, sValW;
    /** Dev: components of the last detail() call {amp, hills, valleys, micro, broad, hillReg, relPot, basin, karst}. */
    public final double[] dbg = new double[12];

    // geology lattice (slow fields) per prepare(): GN x GN points, bilinear in between
    private static final int GN = 5;
    private static final int F_ARC = Geology.F_ARC, F_AGE = Geology.F_AGE, F_RIFT = Geology.F_RIFT, F_HUM = Geology.F_HUM,
            F_TEMP = Geology.F_TEMP, F_REGION = Geology.F_REGION, F_LITH = Geology.F_LITH, F_HARD = Geology.F_HARD,
            F_CLIFF = Geology.F_CLIFF, F_MESA = Geology.F_MESA, F_GORGE = Geology.F_GORGE, F_HORN = Geology.F_HORN, F_HAJAR = Geology.F_HAJAR,
            F_DALE = Geology.F_DALE, F_GLEN = Geology.F_GLEN, F_ALP = Geology.F_ALP, F_CANYON = Geology.F_CANYON, F_RED = Geology.F_RED, NF = Geology.NF;
    private final Geology geo;
    private final Countries land;
    private final double[] lat = new double[GN * GN * NF];
    private final double[] latG = new double[GN * GN * 2];   // gradient of the terrain shape at lattice nodes
    private double gradX, gradZ;                              // interpolated for the current column
    private final double[] gf = new double[NF];
    private int latN;
    private double latX0, latZ0, latSp;
    /** Vertical extent of Geoforge worlds (game y): bottom ~575 blocks under sea level, top 1568. */
    public static final int WORLD_MIN = -512, WORLD_MAX = 1568;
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
    /** Rock arches: game y range (exclusive bottom, inclusive top) of the opening under the rock, NO_WATER if none. Water
     *  fills it up to waterY (which then lies below surfaceY). */
    public final int[] archLo = new int[MAX * MAX + 1], archHi = new int[MAX * MAX + 1];
    /** Waterfalls: game y of the top of the falling water in this column (it falls onto waterY), NO_WATER if none. */
    public final int[] fallTop = new int[MAX * MAX + 1];
    /** Thickness (blocks) of the ice sheet on top of the rock, 0 outside ice caps. */
    public final float[] iceDepth = new float[MAX * MAX + 1];
    /** Tree cover factor 0..1 on top of the biome's own density: stand age, burns, windthrow, avalanche tracks. */
    public final float[] treeF = new float[MAX * MAX + 1];
    /** Dev: blocks the river floodplain fill raised the column by. */
    public final float[] fillUp = new float[MAX * MAX + 1];
    /** Set on samplers that build erosion tiles (no recursion). */
    public boolean noErosion;
    /** Only {@link #dryE} and {@link #erodibility} are needed (erosion tiles): skip rivers, lakes, volcanoes and surface. */
    boolean dryOnly;
    public int size, step, minX, minZ;

    // L1 node cache
    private int ni0, nj0, nw, nh;
    private double[] nodes = new double[64];

    // river segments: 9 points each
    private static final int PTS = 17;
    private int segCount;
    private double[] segX = new double[PTS * 64], segZ = new double[PTS * 64];
    private double[] segVX = new double[PTS * 64], segVZ = new double[PTS * 64], segL2 = new double[PTS * 64], segHalf = new double[64];
    // pieces that can be nearest to a column of the current grid, and a lower bound of the distance to them (map units)
    private int[] segLo = new int[64], segHi = new int[64], segOrder = new int[64];
    private double[] segFar = new double[64];
    private double[] segMX = new double[PTS * 64], segMZ = new double[PTS * 64];      // midpoints of the pieces
    private double tileX0, tileX1, tileZ0, tileZ1;
    private int[] segNear = new int[64];          // piece nearest to the previous column (start of the next search)
    private double[] segLevelA = new double[64], segLevelB = new double[64], segWA = new double[64], segWB = new double[64];
    private double[] segMinX = new double[64], segMaxX = new double[64], segMinZ = new double[64], segMaxZ = new double[64];
    // valley shape per segment end: incision depth, canyon-ness (0 = open valley, 1 = gorge), floodplain half-width
    private double[] segDA = new double[64], segDB = new double[64], segCA = new double[64], segCB = new double[64],
            segFA = new double[64], segFB = new double[64], segReach = new double[64];
    // mountain valley form per segment end: glacial trough share, V-valley share, cut below the macro surface
    private double[] segGA = new double[64], segGB = new double[64], segVA = new double[64], segVB = new double[64],
            segKA = new double[64], segKB = new double[64], segUA = new double[64], segUB = new double[64];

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
        this.land = new Countries(model, hy, l1cell, hs, sMeander);
        this.minY = minY;
        this.maxY = maxY;
    }

    /** The noise cells of this sampler: every call has slots of its own (one per octave), numbered in the order of the code. A new call takes the next free ones. */
    private final Noise.Cells nz = new Noise.Cells(364);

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
        gatherHorns(mx0, mz0, mx1, mz1);
        if (!dryOnly) {
            gatherRivers(mx0, mz0, mx1, mz1);
            gatherVolcanoes(mx0, mz0, mx1, mz1);
            gatherPonds(mx0, mz0, mx1, mz1);
            gatherLochs(mx0, mz0, mx1, mz1);
        }
        gatherStreams(gx, gz, size, step);
        boundSegments(mx0, mz0, mx1, mz1, ms);
        buildDrainage(mx0, mz0, mx1, mz1);
        maxRaise = 0;
        lakesNear = false;
        {   // one column of margin: containLakes also samples the ring around the grid
            int li0 = Noise.fastFloor((mx0 - ms) / l1cell - 0.5) - 1, li1 = Noise.fastFloor((mx1 + ms) / l1cell - 0.5) + 2;
            int lj0 = Noise.fastFloor((mz0 - ms) / l1cell - 0.5) - 1, lj1 = Noise.fastFloor((mz1 + ms) / l1cell - 0.5) + 2;
            for (int j = lj0; j <= lj1 && !lakesNear; j++) for (int i = li0; i <= li1; i++) if (hy.lake(i, j) >= 0) { lakesNear = true; break; }
        }
        for (int zz = 0; zz < size; zz++) {
            for (int xx = 0; xx < size; xx++) {
                column(zz * size + xx, mx0 + xx * ms, mz0 + zz * ms);
            }
        }
        if (size >= 4 && !NO_CONTAIN && !dryOnly) containLakes(mx0, mz0, ms);
    }

    /** Which pieces of each river reach can be the nearest one anywhere on this grid: the columns only search those. */
    private void boundSegments(double mx0, double mz0, double mx1, double mz1, double ms) {
        double m = RIM * ms + 24 * hs;                              // the ring around the grid, and the channels' squiggle
        tileX0 = mx0 - m; tileX1 = mx1 + m; tileZ0 = mz0 - m; tileZ1 = mz1 + m;
        double cx = 0.5 * (tileX0 + tileX1), cz = 0.5 * (tileZ0 + tileZ1);
        double rad = 0.5 * Math.sqrt((tileX1 - tileX0) * (tileX1 - tileX0) + (tileZ1 - tileZ0) * (tileZ1 - tileZ0));
        double[] d = boundD;
        for (int s = 0; s < segCount; s++) {
            double min = Double.MAX_VALUE;
            for (int p = 0, o = s * PTS; p < PTS - 1; p++, o++) {
                segMX[o] = segX[o] + 0.5 * segVX[o]; segMZ[o] = segZ[o] + 0.5 * segVZ[o];
                double x = segMX[o] - cx, z = segMZ[o] - cz;
                d[p] = Math.sqrt(x * x + z * z);
                min = Math.min(min, d[p]);
            }
            double lim = min + 2 * rad + segHalf[s] + 1e-3;
            int lo = 0, hi = PTS - 2;
            while (d[lo] > lim) lo++;
            while (d[hi] > lim) hi--;
            segLo[s] = lo; segHi[s] = hi;
            segNear[s] = Math.max(lo, Math.min(hi, segNear[s]));
            segFar[s] = min - rad - segHalf[s] - 1e-3;
        }
        // rivers whose valley doesn't reach this grid only matter if they are the nearest one: look at them last, nearest
        // first, so that most can be skipped (the others keep their order: valleys cut into each other one after the other)
        int n = 0;
        for (int s = 0; s < segCount; s++) if (segFar[s] < segReach[s] * hs) segOrder[n++] = s;
        for (int s = 0, first = n; s < segCount; s++) if (segFar[s] >= segReach[s] * hs) {
            int q = n++;
            for (; q > first && segFar[segOrder[q - 1]] > segFar[s]; q--) segOrder[q] = segOrder[q - 1];
            segOrder[q] = s;
        }
    }

    private final double[] boundD = new double[PTS];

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
        // shallow pools on uneven ground: a pool that would need a bank of more than 2 blocks dries out instead (its
        // neighbour, possibly in the next chunk, sees the same pair of columns and does not build the bank)
        for (int zz = 0; zz < n; zz++) for (int xx = 0; xx < n; xx++) {
            int k = zz * n + xx;
            if (kind[k] != POOL || waterY[k] == NO_WATER) continue;
            for (int d = 0; d < 4; d++) {
                int x2 = xx + (d == 0 ? -1 : d == 1 ? 1 : 0), z2 = zz + (d == 2 ? -1 : d == 3 ? 1 : 0);
                int w, y;
                if (x2 >= 0 && z2 >= 0 && x2 < n && z2 < n) { w = waterY[z2 * n + x2]; y = surfaceY[z2 * n + x2]; }
                else { int ri = ringIndex(x2, z2, n); w = ringWater[ri]; y = ringSurf[ri]; }
                if (w == NO_WATER && y < waterY[k] - POOL_BANK) { surfaceY[k] = waterY[k]; waterY[k] = NO_WATER; kind[k] = LAND; break; }
            }
        }
        int[] raise = new int[n * n];
        java.util.Arrays.fill(raise, Integer.MIN_VALUE);      // columns under water are never raised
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
                if (standingWater(kk, w) && (kk != POOL || surfaceY[k] >= w - POOL_BANK)) need = Math.max(need, w);
            }
            raise[k] = need;
        }
        for (int k = 0; k < n * n; k++) if (raise[k] != Integer.MIN_VALUE && surfaceY[k] < raise[k]) {
            if (raise[k] - surfaceY[k] > maxRaise) { maxRaise = raise[k] - surfaceY[k]; maxRaiseAt = k; }
            surfaceY[k] = raise[k];
        }
    }

    /** Dev: highest bank containLakes() had to build in the last prepare (blocks) and its column; more than a few = a wall. */
    public int maxRaise, maxRaiseAt;

    private static final int POOL_BANK = 2;

    private static int ringIndex(int x, int z, int n) {
        if (z == -1) return x + 1;
        if (z == n) return n + 2 + x + 1;
        if (x == -1) return 2 * (n + 2) + z;
        return 2 * (n + 2) + n + z;
    }

    /** Per-column results of one grid, to hand them from one generation step of a chunk to the next. */
    public static final class Snapshot {
        private int size, step, minX, minZ;
        /** {@link #heights} of the grid (set by the caller). */
        public int[] rim;
        private final int[][] ints = new int[5][];
        private final byte[][] bytes = new byte[2][];
        private final float[][] floats = new float[13][];

        /** Of every output, for tests that nothing changed. */
        public long hash() {
            long h = 17;
            for (int[] a : ints) h = h * 31 + java.util.Arrays.hashCode(a);
            for (byte[] a : bytes) h = h * 31 + java.util.Arrays.hashCode(a);
            for (float[] a : floats) for (float v : a) h = h * 31 + Float.floatToIntBits(v + 0f);     // -0 is 0
            return h;
        }
    }

    /** Width of the border of neighbour columns in {@link #heights}. */
    public static final int RIM = 3;

    /**
     * Surface heights of the grid of the last prepare() with a border of RIM columns, (size + 2 RIM)^2: the slope, snow and scree rules of a
     * chunk need its neighbours' heights, or they break off at the chunk border. The first ring is sampled in full
     * (1 block off in about 1% of the columns: the geology lattice starts at each grid's own corner); the two outer ones are only
     * sampled where the ground is uneven, every third column, and interpolated.
     */
    public int[] heights() {
        final int n = size, w = n + 2 * RIM, SP = MAX * MAX;
        int[] h = new int[w * w];
        double mx0 = model.toMapX(minX), mz0 = model.toMapZ(minZ), ms = step * hs;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int z = -1; z <= n; z++) for (int x = -1; x <= n; x++) {
            int y;
            if (x >= 0 && z >= 0 && x < n && z < n) y = surfaceY[z * n + x];
            else { column(SP, mx0 + x * ms, mz0 + z * ms); y = surfaceY[SP]; }
            h[(z + RIM) * w + x + RIM] = y;
            lo = Math.min(lo, y); hi = Math.max(hi, y);
        }
        boolean uneven = hi - lo >= 6;
        for (int side = 0; side < 4; side++) {
            int prev = 0;
            for (int t = -RIM; t < n + RIM; t++) {
                int a = Math.max(-1, Math.min(n, t));                                   // the ring column next to it
                int ring = h[at(side, a, -1, n, w)];
                if (!uneven) { h[at(side, t, -2, n, w)] = h[at(side, t, -3, n, w)] = ring; continue; }
                if (Math.floorMod(t + RIM, 3) != 0 && t != n + RIM - 1) continue;
                int i = at(side, t, -3, n, w);
                column(SP, mx0 + (i % w - RIM) * ms, mz0 + (i / w - RIM) * ms);
                int far = surfaceY[SP], from = t == -RIM ? t : prev;
                int y0 = t == -RIM ? far : h[at(side, prev, -3, n, w)];
                for (int q = from; q <= t; q++) {
                    int v = from == t ? far : y0 + (far - y0) * (q - from) / (t - from);
                    h[at(side, q, -3, n, w)] = v;
                    if (q >= -2 && q <= n + 1) h[at(side, q, -2, n, w)] = (v + h[at(side, Math.max(-1, Math.min(n, q)), -1, n, w)]) / 2;
                }
                prev = t;
            }
        }
        return h;
    }

    /** Index of the column t along a side, d outside the grid (d = -1 is the first ring). */
    private static int at(int side, int t, int d, int n, int w) {
        int x = side < 2 ? t : side == 2 ? d : n - 1 - d, z = side < 2 ? (side == 0 ? d : n - 1 - d) : t;
        return (z + RIM) * w + x + RIM;
    }

    private int[][] intOut() { return new int[][]{surfaceY, waterY, archLo, archHi, fallTop}; }
    private byte[][] byteOut() { return new byte[][]{kind, special}; }
    private float[][] floatOut() {
        return new float[][]{macroElev, riverDist, riverRise, topo, slope, aspect, riverWidth, volcanic, dryE, erodibility, iceDepth, treeF, fillUp};
    }

    public Snapshot save() {
        Snapshot s = new Snapshot();
        s.size = size; s.step = step; s.minX = minX; s.minZ = minZ;
        int n = size * size;
        int[][] i = intOut(); for (int q = 0; q < i.length; q++) s.ints[q] = java.util.Arrays.copyOf(i[q], n);
        byte[][] b = byteOut(); for (int q = 0; q < b.length; q++) s.bytes[q] = java.util.Arrays.copyOf(b[q], n);
        float[][] f = floatOut(); for (int q = 0; q < f.length; q++) s.floats[q] = java.util.Arrays.copyOf(f[q], n);
        return s;
    }

    /** Put a saved grid back into the output arrays (volcano lists and other working state are not restored). */
    public void restore(Snapshot s) {
        size = s.size; step = s.step; minX = s.minX; minZ = s.minZ;
        int[][] i = intOut(); for (int q = 0; q < i.length; q++) System.arraycopy(s.ints[q], 0, i[q], 0, s.ints[q].length);
        byte[][] b = byteOut(); for (int q = 0; q < b.length; q++) System.arraycopy(s.bytes[q], 0, b[q], 0, s.bytes[q].length);
        float[][] f = floatOut(); for (int q = 0; q < f.length; q++) System.arraycopy(s.floats[q], 0, f[q], 0, s.floats[q].length);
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

    private boolean lakesNear;        // some L1 lake close enough to matter for the current grid
    private final ErosionField.Cursor eroCursor = new ErosionField.Cursor();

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
        // pure function of (i, j), asked for over and over by neighbouring grids: small direct-mapped cache
        int slot = (i * 0x9E3779B1 ^ j * 0x85EBCA6B) >>> (32 - NODE_BITS);
        long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
        if (nodeKey[slot] == key && nodeSet[slot]) return nodeVal[slot];
        double v = TerrainFunctions.l1Elevation(l0, seed, i, j) - hy.incision(i, j);
        nodeKey[slot] = key; nodeVal[slot] = v; nodeSet[slot] = true;
        return v;
    }
    private static final int NODE_BITS = 12;
    private final long[] nodeKey = new long[1 << NODE_BITS];
    private final double[] nodeVal = new double[1 << NODE_BITS];
    private final boolean[] nodeSet = new boolean[1 << NODE_BITS];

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
        int a = i - 1 - ni0, b = j - 1 - nj0;
        if (a >= 0 && b >= 0 && a + 3 < nw && b + 3 < nh) {
            double[] v = nodes;
            int o = b * nw + a;
            double q0 = Noise.cubic(v[o], v[o + 1], v[o + 2], v[o + 3], tx); o += nw;
            double q1 = Noise.cubic(v[o], v[o + 1], v[o + 2], v[o + 3], tx); o += nw;
            double q2 = Noise.cubic(v[o], v[o + 1], v[o + 2], v[o + 3], tx); o += nw;
            double q3 = Noise.cubic(v[o], v[o + 1], v[o + 2], v[o + 3], tx);
            return Noise.cubic(q0, q1, q2, q3, tz);
        }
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
                            double len = hypot(PriorityFlood.DX[d], PriorityFlood.DZ[d]);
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

    /** Geometry and valley shape of the river reach that starts in cell (i, j): {bbox culling box, points, parameters}. */
    private double[] segment(int i, int j, int ri, int rj, double la, double lb, double wa, double wb, boolean endLake, int rp) {
        double ax = nodeX(i, j), az = nodeZ(i, j), bx = nodeX(ri, rj), bz = nodeZ(ri, rj);
        if (mouth) { // extend into the sea so the channel always reaches real (L2) open water
            bx += (bx - ax) * 1.3; bz += (bz - az) * 1.3;
        }
        // valley shape at both ends (node-based so neighbouring segments agree exactly)
        double cutA = Math.max(0, l1Node(i, j) - la);
        double cutB = Math.max(0, l1Node(ri, rj) - lb);
        double upA = upland(i, j, la), upB = endLake ? 0 : upland(ri, rj, lb);
        double[] va = valley(ax, az, la, wa, nearLake(i, j), cutA, upA);
        double[] vb = endLake ? new double[]{0, 0, wb * 0.5, 0, 0, 0} : valley(bx, bz, lb, wb, nearLake(ri, rj), cutB, upB);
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
        double[] r = new double[SEG_LEN + X_N];
        r[0] = Math.max(ax, bx) + pad; r[1] = Math.min(ax, bx) - pad; r[2] = Math.max(az, bz) + pad; r[3] = Math.min(az, bz) - pad;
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
        double ard = ardeche(0.5 * (ax + bx), 0.5 * (az + bz), Math.max(upA, upB));
        // entrenched meanders: the river kept its loops while cutting down into the plateau (Ardeche, Tarn, Doubs)
        double amp = len * 0.16 / (1.0 + slope * 60.0) * (1 + 2.4 * ard);
        long hsh = Hash.hash(sMeander, i, j);
        double h1 = Hash.signed(hsh), h2 = Hash.signed(Hash.mix(hsh)), h3 = Hash.signed(Hash.mix(hsh ^ 0x3L));
        double nx = -(bz - az) / Math.max(1, len), nz = (bx - ax) / Math.max(1, len);
        for (int q = 0; q < PTS; q++) {
            double t = q / (double) (PTS - 1), t2 = t * t, t3 = t2 * t;
            double cx = 0.5 * ((2 * ax) + (-p0x + bx) * t + (2 * p0x - 5 * ax + 4 * bx - p3x) * t2 + (-p0x + 3 * ax - 3 * bx + p3x) * t3);
            double cz = 0.5 * ((2 * az) + (-p0z + bz) * t + (2 * p0z - 5 * az + 4 * bz - p3z) * t2 + (-p0z + 3 * az - 3 * bz + p3z) * t3);
            double sn = Trig.sin(Math.PI * t);
            double off = amp * (h1 * sn * sn + 0.6 * h2 * sn * Trig.sin(2 * Math.PI * t) + 0.7 * ard * h3 * sn * Trig.sin(3 * Math.PI * t)); // zero offset + slope at nodes
            r[SEG_PTS + q] = cx + nx * off;
            r[SEG_PTS + PTS + q] = cz + nz * off;
        }
        double minx = 1e18, maxx = -1e18, minz = 1e18, maxz = -1e18;
        for (int p = 0; p < PTS; p++) {
            double x = r[SEG_PTS + p], z = r[SEG_PTS + PTS + p];
            minx = Math.min(minx, x); maxx = Math.max(maxx, x);
            minz = Math.min(minz, z); maxz = Math.max(maxz, z);
        }
        double reachM = (reach + 16) * hs;    // reach is in blocks; bbox in map units (+ squiggle margin)
        double[] v = {minx - reachM, maxx + reachM, minz - reachM, maxz + reachM, la, lb, wa, wb, va[0], vb[0], va[1], vb[1],
                va[2], vb[2], reach, va[3], vb[3], va[4], vb[4], cutA, cutB, upA, upB};
        System.arraycopy(v, 0, r, 4, v.length);
        double lenB = 0;
        for (int p = 0; p < PTS - 1; p++) lenB += hypot(r[SEG_PTS + p + 1] - r[SEG_PTS + p], r[SEG_PTS + PTS + p + 1] - r[SEG_PTS + PTS + p]);
        lenB /= hs;
        double cn = 0.5 * (va[5] + vb[5]), gorge = 0.5 * (va[1] + vb[1]);
        r[SEG_LEN + X_CN] = cn;
        r[SEG_LEN + X_LENB] = Math.max(1, lenB);
        // waterfalls: steep reaches drop in steps (a resistant ledge, a pool below it); slot canyons nearly always
        double drop = la - lb, steep = drop / Math.max(1, lenB);
        double pFall = Math.max(0.75 * Noise.smoothstep(0.006, 0.025, steep), 0.9 * cn) * (endLake || mouth ? 0 : 1);
        if (drop >= 4 && Hash.unit(Hash.mix(hsh ^ 0xFA11L)) < pFall) {
            int k = (int) Noise.clamp(Math.round(drop / (5 + 7 * Hash.unit(Hash.mix(hsh ^ 0xFA12L)))), 1, 4);
            r[SEG_LEN + X_NF] = k;
            for (int q = 0; q < k; q++)
                r[SEG_LEN + X_FT + q] = 0.15 + 0.7 * (q + 0.5 + 0.6 * (Hash.unit(Hash.mix(hsh ^ (0xFA20L + q))) - 0.5)) / k;
        }
        // a rock arch where an entrenched river cut through a meander spur (Pont d'Arc)
        r[SEG_LEN + X_ARCHT] = -1;
        if (ard > 0.35 && gorge > 0.4 && Math.min(wa, wb) >= 10 && Math.max(wa, wb) <= 45 && r[SEG_LEN + X_NF] == 0 && Hash.unit(Hash.mix(hsh ^ 0xA2CL)) < 0.1 * ard) {
            double ta = 0.3 + 0.4 * Hash.unit(Hash.mix(hsh ^ 0xA2DL)), pq = ta * (PTS - 1);
            int p = Math.min(PTS - 2, (int) pq);
            double f = pq - p;
            r[SEG_LEN + X_ARCHT] = ta;
            r[SEG_LEN + X_ARCHH] = 22 + 16 * Hash.unit(Hash.mix(hsh ^ 0xA2EL));
            r[SEG_LEN + X_AX] = r[SEG_PTS + p] + (r[SEG_PTS + p + 1] - r[SEG_PTS + p]) * f;
            r[SEG_LEN + X_AZ] = r[SEG_PTS + PTS + p] + (r[SEG_PTS + PTS + p + 1] - r[SEG_PTS + PTS + p]) * f;
            double ux = r[SEG_PTS + p + 1] - r[SEG_PTS + p], uz = r[SEG_PTS + PTS + p + 1] - r[SEG_PTS + PTS + p], ul = Math.max(1e-9, hypot(ux, uz));
            r[SEG_LEN + X_AUX] = ux / ul; r[SEG_LEN + X_AUZ] = uz / ul;
        }
        return r;
    }

    /**
     * A side channel that leaves the river and joins it again further down (an anabranch around a big island), or null.
     * Only for slow rivers on their own plain; it stays inside the plain.
     */
    private double[] branch(double[] r, int i, int j) {
        long h = Hash.hash(sMeander ^ 0xB4A7L, i, j);
        double w = Math.min(r[10], r[11]), c = Math.max(r[14], r[15]), flood = Math.min(r[16], r[17]);
        if (w < 8 || c > 0.3 || r[19] + r[21] > 0.1 || r[20] + r[22] > 0.1 || Hash.unit(h) > 0.3) return null;
        double D = Math.min(0.7 * flood, 25 + 3.5 * w);
        if (D < 1.6 * w + 8) return null;
        double t0 = 0.08 + 0.25 * Hash.unit(Hash.mix(h ^ 1)), t1 = Math.min(0.92, t0 + 0.35 + 0.3 * Hash.unit(Hash.mix(h ^ 2)));
        double side = (Hash.mix(h ^ 3) & 1) == 0 ? 1 : -1;
        double[] b = r.clone();
        double minx = 1e18, maxx = -1e18, minz = 1e18, maxz = -1e18;
        for (int q = 0; q < PTS; q++) {
            double t = q / (double) (PTS - 1);
            int qa = Math.max(0, q - 1), qb = Math.min(PTS - 1, q + 1);
            double tx = r[SEG_PTS + qb] - r[SEG_PTS + qa], tz = r[SEG_PTS + PTS + qb] - r[SEG_PTS + PTS + qa], tl = Math.max(1e-9, hypot(tx, tz));
            double o = t <= t0 || t >= t1 ? 0 : side * D * hs * StrictMath.pow(Trig.sin(Math.PI * (t - t0) / (t1 - t0)), 0.8);
            b[SEG_PTS + q] = r[SEG_PTS + q] - tz / tl * o;
            b[SEG_PTS + PTS + q] = r[SEG_PTS + PTS + q] + tx / tl * o;
            minx = Math.min(minx, b[SEG_PTS + q]); maxx = Math.max(maxx, b[SEG_PTS + q]);
            minz = Math.min(minz, b[SEG_PTS + PTS + q]); maxz = Math.max(maxz, b[SEG_PTS + PTS + q]);
        }
        b[10] = Math.max(3, 0.45 * r[10]); b[11] = Math.max(3, 0.45 * r[11]);
        b[16] = Math.max(3, r[16] - D); b[17] = Math.max(3, r[17] - D);
        b[18] = Math.max(0.5 * w + 40, r[18] - D);
        double reachM = (b[18] + 16) * hs;
        b[4] = minx - reachM; b[5] = maxx + reachM; b[6] = minz - reachM; b[7] = maxz + reachM;
        b[SEG_LEN + X_NF] = 0; b[SEG_LEN + X_ARCHT] = -1; b[SEG_LEN + X_CN] = 0;
        return b;
    }

    /** Turning of the course at vertex q of a reach (sine of the angle between the pieces meeting there). */
    private double turn(int base0, int q) {
        if (q <= 0 || q >= PTS - 1) return 0;
        int a = base0 + q - 1, b = base0 + q;
        return (segVX[a] * segVZ[b] - segVZ[a] * segVX[b]) / Math.sqrt(segL2[a] * segL2[b] + 1e-30);
    }

    /** Water level of reach s at t (before incision): straight between the nodes, or in steps where it has waterfalls. */
    private double levelAt(int s, double t) {
        double[] x = segExt[s];
        int nf = (int) x[SEG_LEN + X_NF];
        if (nf == 0) return segLevelA[s] + (segLevelB[s] - segLevelA[s]) * t;
        double w = 0.7 / x[SEG_LEN + X_LENB], f = 0;
        for (int q = 0; q < nf; q++) { double ft = x[SEG_LEN + X_FT + q]; f += Noise.smoothstep(ft - w, ft + w, t); }
        return segLevelA[s] + (segLevelB[s] - segLevelA[s]) * f / nf;
    }

    private static final int SEG_PTS = 4 + 23, SEG_LEN = SEG_PTS + 2 * PTS, SEG_BITS = 10;
    // extra values after the points: canyon share, length in blocks, waterfalls (count, positions), arch (position, height, place, direction)
    private static final int X_CN = 0, X_LENB = 1, X_NF = 2, X_FT = 3, X_ARCHT = 7, X_ARCHH = 8, X_AX = 9, X_AZ = 10, X_AUX = 11, X_AUZ = 12, X_N = 13;
    private final double[][] segBr = new double[1 << SEG_BITS][];
    private double[][] segExt = new double[64][];
    // river reaches by cell: the same ones surround every grid of a region
    private final int[] segKey = new int[1 << SEG_BITS];
    private final double[][] segVal = new double[1 << SEG_BITS][];

    private void addSegment(int i, int j, int ri, int rj, double la, double lb, double wa, double wb, boolean endLake, int rp,
                            double mx0, double mz0, double mx1, double mz1) {
        int key = j * hy.w + i, slot = (key * 0x9E3779B1) >>> (32 - SEG_BITS);
        double[] r = segVal[slot];
        if (r == null || segKey[slot] != key) {
            r = segment(i, j, ri, rj, la, lb, wa, wb, endLake, rp); segKey[slot] = key; segVal[slot] = r;
            segBr[slot] = endLake || mouth ? null : branch(r, i, j);
        }
        if (r[0] < mx0 || r[1] > mx1 || r[2] < mz0 || r[3] > mz1) return;
        pushSeg(r);
        if (segBr[slot] != null) pushSeg(segBr[slot]);
    }

    private void pushSeg(double[] r) {
        if (segCount == segLevelA.length) growSegs();
        int s = segCount++, o = s * PTS;
        System.arraycopy(r, SEG_PTS, segX, o, PTS);
        System.arraycopy(r, SEG_PTS + PTS, segZ, o, PTS);
        double half = 0;
        for (int p = 0; p < PTS - 1; p++) {
            double vx = segX[o + p + 1] - segX[o + p], vz = segZ[o + p + 1] - segZ[o + p];
            segVX[o + p] = vx; segVZ[o + p] = vz; segL2[o + p] = vx * vx + vz * vz;
            half = Math.max(half, segL2[o + p]);
        }
        segHalf[s] = Math.sqrt(half) * 0.5000001 + 1e-6;
        segMinX[s] = r[4]; segMaxX[s] = r[5]; segMinZ[s] = r[6]; segMaxZ[s] = r[7];
        segLevelA[s] = r[8]; segLevelB[s] = r[9]; segWA[s] = r[10]; segWB[s] = r[11];
        segDA[s] = r[12]; segDB[s] = r[13]; segCA[s] = r[14]; segCB[s] = r[15]; segFA[s] = r[16]; segFB[s] = r[17];
        segReach[s] = r[18];
        segGA[s] = r[19]; segGB[s] = r[20]; segVA[s] = r[21]; segVB[s] = r[22];
        segKA[s] = r[23]; segKB[s] = r[24]; segUA[s] = r[25]; segUB[s] = r[26];
        segExt[s] = r;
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
    private final double[][] drCX = new double[DRL][], drCZ = new double[DRL][], drR2 = new double[DRL][];   // circle around a link, plus the valley's half-width
    private static final int DR_BITS = 11;
    private final long[][] drKey = new long[DRL][1 << DR_BITS];
    private final double[][][] drVal = new double[DRL][1 << DR_BITS][];
    private final int[][] drList = new int[DRL][25];            // the links near the cell of the last column, see carveLevel
    private final int[] drLI = new int[DRL], drLJ = new int[DRL], drLN = new int[DRL];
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
            drLI[L] = Integer.MIN_VALUE;
            if (c < 2.5 * step) { drN[L] = 0; drM[L] = 0; continue; }   // finer than the sampling: invisible, skip
            int i0 = Noise.fastFloor((bx0 - margin[L]) / c), i1 = Noise.fastFloor((bx1 + margin[L]) / c);
            int j0 = Noise.fastFloor((bz0 - margin[L]) / c), j1 = Noise.fastFloor((bz1 + margin[L]) / c);
            int n = i1 - i0 + 1, m = j1 - j0 + 1;
            drI0[L] = i0; drJ0[L] = j0; drN[L] = n; drM[L] = m;
            int sz = n * m;
            if (drPX[L] == null || drPX[L].length < sz) {
                drPX[L] = new double[sz]; drPZ[L] = new double[sz]; drQX[L] = new double[sz]; drQZ[L] = new double[sz];
                drMX[L] = new double[sz]; drMZ[L] = new double[sz]; drH[L] = new double[sz]; drSeg[L] = new boolean[sz];
                drCX[L] = new double[sz]; drCZ[L] = new double[sz]; drR2[L] = new double[sz];
            }
            double[] PX = drPX[L], PZ = drPZ[L], H = drH[L];
            long[] CK = drKey[L];
            double[][] CV = drVal[L];
            for (int jj = 0; jj < m; jj++) for (int ii = 0; ii < n; ii++) {
                int k = jj * n + ii;
                // points depend only on their cell: kept between grids (with their link once it is known)
                long key = ((long) (i0 + ii) << 32) ^ ((j0 + jj) & 0xFFFFFFFFL);
                int slot = ((i0 + ii) * 0x9E3779B1 ^ (j0 + jj) * 0x85EBCA6B) >>> (32 - DR_BITS);
                double[] cv = CV[slot];
                if (cv != null && CK[slot] == key) { PX[k] = cv[0]; PZ[k] = cv[1]; H[k] = cv[2]; continue; }
                long h = Hash.hash(sDrain + L * 0x9E3779B97F4A7C15L, i0 + ii, j0 + jj);
                PX[k] = (i0 + ii + 0.12 + 0.76 * Hash.unit(h)) * c;
                PZ[k] = (j0 + jj + 0.12 + 0.76 * Hash.unit(Hash.mix(h))) * c;
                double hh = drainBase(PX[k], PZ[k]);
                for (int C = 0; C < L; C++) hh -= DR_DEPTH[C] * 1.6 * carveLevel(C, PX[k], PZ[k]);
                H[k] = hh;
                if (cv == null) CV[slot] = cv = new double[11];
                CK[slot] = key;
                cv[0] = PX[k]; cv[1] = PZ[k]; cv[2] = hh; cv[3] = 0;          // cv[3]: 0 link unknown, 1 sink, 2 linked
            }
            double[] QX = drQX[L], QZ = drQZ[L], MX = drMX[L], MZ = drMZ[L];
            boolean[] SEG = drSeg[L];
            double[] CX = drCX[L], CZ = drCZ[L], R2 = drR2[L];
            for (int jj = 0; jj < m; jj++) for (int ii = 0; ii < n; ii++) {
                int k = jj * n + ii;
                SEG[k] = false;
                if (ii == 0 || jj == 0 || ii == n - 1 || jj == m - 1) continue;
                int slot = ((i0 + ii) * 0x9E3779B1 ^ (j0 + jj) * 0x85EBCA6B) >>> (32 - DR_BITS);
                double[] cv = CV[slot];
                boolean own = CK[slot] == (((long) (i0 + ii) << 32) ^ ((j0 + jj) & 0xFFFFFFFFL));
                if (own && cv[3] != 0) {
                    if (cv[3] == 2) { SEG[k] = true; QX[k] = cv[4]; QZ[k] = cv[5]; MX[k] = cv[6]; MZ[k] = cv[7]; CX[k] = cv[8]; CZ[k] = cv[9]; R2[k] = cv[10]; }
                    continue;
                }
                int best = -1;
                double bh = H[k];
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    if (di == 0 && dj == 0) continue;
                    int q = (jj + dj) * n + ii + di;
                    // slight preference for the closer (orthogonal) neighbours keeps the network from zig-zagging
                    double hq = H[q] + ((di != 0 && dj != 0) ? 0.15 : 0);
                    if (hq < bh) { bh = hq; best = q; }
                }
                if (best < 0) { if (own) cv[3] = 1; continue; }
                SEG[k] = true;
                QX[k] = PX[best]; QZ[k] = PZ[best];
                double dx = QX[k] - PX[k], dz = QZ[k] - PZ[k];
                double off = (Hash.unit(Hash.hash(sDrain ^ 0x51L, i0 + ii, j0 + jj)) - 0.5) * 0.5;   // meander
                MX[k] = (PX[k] + QX[k]) * 0.5 - dz * off;
                MZ[k] = (PZ[k] + QZ[k]) * 0.5 + dx * off;
                CX[k] = (PX[k] + QX[k]) * 0.5; CZ[k] = (PZ[k] + QZ[k]) * 0.5;
                double rad = Math.max(Math.sqrt(dx * dx + dz * dz) * 0.5, Math.sqrt((MX[k] - CX[k]) * (MX[k] - CX[k]) + (MZ[k] - CZ[k]) * (MZ[k] - CZ[k])))
                        + DR_WIDTH[L] * c + 0.01;
                R2[k] = rad * rad;
                if (own) { cv[3] = 2; cv[4] = QX[k]; cv[5] = QZ[k]; cv[6] = MX[k]; cv[7] = MZ[k]; cv[8] = CX[k]; cv[9] = CZ[k]; cv[10] = R2[k]; }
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
        double[] CX = drCX[L], CZ = drCZ[L], R2 = drR2[L];
        int[] list = drList[L];
        if (c < 3 * step) {                                            // hardly two columns in a cell: no list
            boolean[] SEG = drSeg[L];
            int cnt = 0;
            for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
                int ii = ci + di - drI0[L], jj = cj + dj - drJ0[L];
                if (ii < 0 || jj < 0 || ii >= n || jj >= m) continue;
                int k = jj * n + ii;
                double ex = bx - CX[k], ez = bz - CZ[k];
                if (SEG[k] && ex * ex + ez * ez <= R2[k]) list[cnt++] = k;
            }
            drLI[L] = Integer.MIN_VALUE; drLN[L] = cnt;
        } else if (ci != drLI[L] || cj != drLJ[L]) {                          // another cell: the links around it whose circle touches it
            boolean[] SEG = drSeg[L];
            double x0 = ci * c - 1e-6, x1 = x0 + c + 2e-6, z0 = cj * c - 1e-6, z1 = z0 + c + 2e-6;
            int cnt = 0;
            for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
                int ii = ci + di - drI0[L], jj = cj + dj - drJ0[L];
                if (ii < 0 || jj < 0 || ii >= n || jj >= m) continue;
                int k = jj * n + ii;
                if (!SEG[k]) continue;
                double ex = Noise.clamp(CX[k], x0, x1) - CX[k], ez = Noise.clamp(CZ[k], z0, z1) - CZ[k];
                if (ex * ex + ez * ez <= R2[k] + 1e-3) list[cnt++] = k;
            }
            drLI[L] = ci; drLJ[L] = cj; drLN[L] = cnt;
        }
        for (int q = 0, cnt = drLN[L]; q < cnt; q++) {
            int k = list[q];
            double ex = bx - CX[k], ez = bz - CZ[k];
            if (ex * ex + ez * ez > R2[k]) continue;                   // further than the valley is wide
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

    /** Plain sqrt(x^2 + z^2): no overflow care needed at map scale, many times faster than Math.hypot. */
    private static double hypot(double x, double z) { return Math.sqrt(x * x + z * z); }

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
    private ColumnSampler siteProbe;
    private ColumnSampler probe() {
        if (siteProbe == null) { siteProbe = new ColumnSampler(model, minY, maxY); siteProbe.dryOnly = siteProbe.noErosion = true; }
        return siteProbe;
    }

    /** Ready for single points of the land (coastBase, detail, drainageCarve) in this square, as blocks see it. */
    private void aim(double mx0, double mz0, double mx1, double mz1) {
        step = 1;
        double cm = 16 * hs + 16;
        cacheNodes(mx0 - cm, mz0 - cm, mx1 + cm, mz1 + cm);
        buildLattice(mx0, mz0, Math.max(mx1 - mx0, mz1 - mz0));
        gatherHorns(mx0, mz0, mx1, mz1);
        buildDrainage(mx0, mz0, mx1, mz1);
    }

    private double[] pondSite(int i, int j, double cell, double dens) {
        {
            long h = Hash.hash(sLake ^ 0x90DL, i, j);
            double cx = (i + 0.1 + 0.8 * Hash.unit(h)) * cell, cz = (j + 0.1 + 0.8 * Hash.unit(Hash.mix(h))) * cell;
            double hum = l0.humidity(cx, cz), t = l0.seaTemperature(cx, cz);
            // wet climates, and the cool humid belt that was ice-sheet country (Finland, Canada: lake districts)
            // clustered into lake districts rather than sprinkled evenly
            // (lake districts are regions - Finland, the Canadian Shield, Masuria - not the whole boreal belt)
            double district = Noise.smoothstep(0.1, 0.55, nz.fbm(0, sLake ^ 0x91L, cx / (60000.0 * hs), cz / (60000.0 * hs), 2));
            double p = (0.09 * Noise.smoothstep(0.45, 0.9, hum) + 0.22 * Noise.smoothstep(12, 3, t) * Noise.smoothstep(0.45, 0.7, hum)) * district;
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
            // horn country: ice gouged basins at the foot of the peaks
            double hornP = geo.horn(cx, cz);
            p = Math.max(p, 0.16 * hornP);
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
            double R = tarn > 0.3 ? 14 + 40 * u : hornP > 0.4 ? 30 + (P_MAXR - 30) * u : 15 + (P_MAXR - 15) * u * u * u;   // mostly small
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
            // level: lowest ground on the rim - the real ground (hills, valleys and drainage cuts included), not the
            // smooth macro surface, else a pond in a valley floor would be held up at the macro level on a raised
            // platform; reject sloping sites (the hollow would become a pit)
            // (asked of a sampler of its own, set up around this site: the level must not depend on the grid that comes across the lake first)
            probe();
            double ext = 1.25 * R * el * hs;
            siteProbe.aim(cx - ext, cz - ext, cx + ext, cz + ext);
            double lo = 1e9, hi = -1e9;
            for (int q = 0; q < 12; q++) {
                double a = q * Math.PI / 6;
                double rr = R * hs * (q % 2 == 0 ? 1.0 : 1.2) * (1 + (el - 1) * Math.abs(Trig.cos(a)));
                double px = cx + Trig.cos(a + ang) * rr, pz = cz + Trig.sin(a + ang) * rr;
                double g = siteProbe.dryGround(px, pz);
                lo = Math.min(lo, g); hi = Math.max(hi, g);
            }
            // sloping sites are fine for cirques: the bowl is cut into the slope (steep headwall on the uphill side)
            if (hi - lo > 3 + 0.04 * R + 70 * tarn) return NO_SITE;
            boolean isHot = hot > 0.3 && Hash.unit(Hash.mix(h ^ 0x7L)) < 0.8;
            if (isHot) R = Math.min(R, 10 + 30 * u);
            double depth = isThaw ? 1.5 + 0.03 * R : 2 + R * (0.06 + 0.08 * Hash.unit(Hash.mix(h ^ 0x5L)));
            return new double[]{cx, cz, R, Math.floor(lo - 0.6), Trig.cos(ang), Trig.sin(ang), el,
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
    /**
     * How high the country around a river node stands above the river: the higher half of the two rings of L1 cells
     * around it (the node's own cell is the valley floor). This is what a gorge is cut through.
     */
    private double upland(int i, int j, double level) {
        double[] h = new double[24];
        int n = 0;
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) if (di != 0 || dj != 0) h[n++] = node(i + di, j + dj);
        java.util.Arrays.sort(h, 0, n);
        double sum = 0;
        for (int q = n / 2; q < n; q++) sum += h[q];
        double mx = (i + 0.5) * l1cell, mz = (j + 0.5) * l1cell;
        geo.sample(mx, mz, upTmp, 0);
        return Math.max(0, sum / (n - n / 2) + canyonRise(mx, mz, node(i, j), upTmp[F_CANYON]) - level);
    }

    private double[] valley(double mx, double mz, double level, double width, boolean lake, double cut, double above) {
        if (lake) return new double[]{0, 0, width * 0.5, 0, 0, 0};
        double age = l0.craton(mx, mz), hum = l0.humidity(mx, mz);
        double arid = Noise.clamp(1 - hum / 0.45, 0, 1);
        double plateau = Noise.smoothstep(30, 180, level);
        double gorge = Noise.smoothstep(0.05, 0.4, nz.fbm(2, sGorge, mx / 30000.0, mz / 30000.0, 3));
        double karst = karst(mx, mz);
        double hilly = Noise.smoothstep(12, 60, level);
        // what makes a gorge is not the river's own height but the land standing above it: a river that kept its
        // course while the country around rose (or while its base level dropped) cuts down instead of sideways - the
        // Ardeche, Verdon and Tarn run barely above sea level, 200-400 m below their limestone plateaus
        double relief = Noise.smoothstep(8, 50, above);
        double upland = Math.max(plateau, relief), hill2 = Math.max(hilly, relief);
        // incision and gorges grow with the river: creeks run in shallow ravines, big rivers cut the canyons
        double size = 0.08 + 0.92 * StrictMath.pow(Noise.smoothstep(2, 60, width), 1.3);
        // old crust: long-lived rivers have cut deep, wide meander valleys even into low plains
        double d = (6 + 38 * age * (0.4 + 0.6 * hill2) + 30 * arid * upland + 16 * upland
                + 40 * gorge * upland + 55 * karst * hill2) * size;
        d *= Noise.smoothstep(1, 22, Math.max(level, cut)) * (0.4 + 0.6 * erosion);
        d = Math.min(d, Math.max(0, level - 1) * 0.9);      // never below sea level
        d = Math.min(d, 3 + 1.6 * width);
        double c = Noise.clamp(1.1 * arid * upland + 0.9 * gorge * upland + 0.45 * age * hill2 + 1.2 * karst * hill2, 0, 1);
        c *= Noise.smoothstep(4, 14, Math.max(d, 0.5 * above)) * Noise.smoothstep(5, 24, width);
        // aggradation: where the ground subsides or the river is fed more sediment than it can carry, it builds a
        // wide flat plain instead of cutting down - rift grabens (Upper Rhine plain), foreland basins at the foot of
        // high ranges (Danube, Po), always on low ground and only for big rivers
        double sink = Noise.smoothstep(0.3, 0.7, l0.rift(mx, mz)) + foreland(mx, mz);
        double aggr = Math.min(1.5, sink) * Noise.smoothstep(90, 25, level) * (1 - relief) * Noise.smoothstep(12, 45, width);
        c *= 1 - Math.min(1, aggr);
        // slot canyons of hard-rock uplands (granite, gneiss, basalt: the Ardeche's Cevennes side): small torrents kept cutting
        // down as the land rose and left narrow, smooth-walled gorges full of boulders, pools and falls
        double cn = 0;
        if (width < 30 && above > 10) {
            geo.sample(mx, mz, cnTmp, 0);
            double hard = Noise.clamp(0.15 + 0.5 * age + 0.35 * cnTmp[F_ARC] + 0.5 * (cnTmp[F_HARD] - 0.5), 0, 1);
            cn = Noise.smoothstep(0.38, 0.6, Math.max(hard, cnTmp[F_ARC])) * Noise.smoothstep(0.28, 0.42, hum) * Noise.smoothstep(12, 40, above)
                    * Noise.smoothstep(30, 12, width) * (1 - karst) * Noise.smoothstep(-0.3, 0.1, nz.fbm(5, sGorge ^ 0xCA9L, mx / 22000.0, mz / 22000.0, 2));
            if (cn > 0) {
                c = Math.max(c, 0.9 * cn);
                d = Math.max(d, cn * Math.min(Math.min(30, 0.55 * above), Math.max(0, level - 1) * 0.9));
            }
        }
        // limestone plateaus: the river is held in a cliff-walled gorge cut through all of the plateau
        double ard = ardeche(mx, mz, above);
        if (ard > 0) {
            c = Math.max(c, 0.95 * ard * Noise.smoothstep(4, 12, width));
            d = Math.max(d, ard * Math.min(0.5 * above, Math.max(0, level - 1) * 0.9));
        }
        double flood = (1 - c) * width * 0.5 * (1.5 + 5 * age * Noise.clamp(hum, 0, 1) + 2 * (1 - plateau) + 9 * aggr);
        flood = Noise.lerp(flood, 1 + 0.2 * width, cn);
        // island reaches spread over a low plain of their own
        flood = Math.max(flood, (1 - c) * (1 - relief) * (24 + 3.4 * width) * islands(mx, mz)
                * Noise.smoothstep(7, 12, width) * Noise.smoothstep(200, 120, level));
        flood = Math.min(flood, 0.6 * MAX_REACH);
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
            return new double[]{d, c, flood, g, v, cn * (1 - mtnV)};
        }
        return new double[]{d, c, flood, 0, 0, cn};
    }

    private double karst(double mx, double mz) { return geo.karst(mx, mz); }
    private final double[] cnTmp = new double[NF], upTmp = new double[NF];

    /** Ardeche country 0..1: limestone plateaus whose rivers cut deep, entrenched meanders (and sometimes an arch). */
    private double ardeche(double mx, double mz, double above) {
        if (above < 8) return 0;
        geo.sample(mx, mz, ardTmp, 0);
        double red = Noise.smoothstep(0.1, 0.7, ardTmp[F_CANYON]) * Noise.smoothstep(25, 70, above);      // Glen Canyon and its Horseshoe Bend
        return red > 0.5 ? red : Noise.smoothstep(0.52, 0.64, ardTmp[F_LITH]) * (1 - Noise.smoothstep(0.3, 0.6, ardTmp[F_ARC])) * Noise.smoothstep(0.22, 0.35, ardTmp[F_HUM])
                * Noise.smoothstep(-0.1, 0.25, ardTmp[F_GORGE]) * Noise.smoothstep(8, 30, above);
    }
    private final double[] ardTmp = new double[NF];

    // foreland basin factor per L1 cell (river nodes ask for it every prepare)
    private final java.util.HashMap<Long, Double> forelandCache = new java.util.HashMap<>();

    /**
     * Foreland basin 0..1: low ground within ~100 km of a high range (sediment shed by the mountains fills it: the
     * Danube and Po plains, the Ganges). Measured on the macro elevation around the point.
     */
    private double foreland(double mx, double mz) {
        long key = ((long) Noise.fastFloor(mx / l1cell) << 32) ^ (Noise.fastFloor(mz / l1cell) & 0xFFFFFFFFL);
        Double v = forelandCache.get(key);
        if (v != null) return v;
        if (forelandCache.size() > 20_000) forelandCache.clear();
        double here = l0.elevation(mx, mz), hi = -1e9;
        for (int r = 1; r <= 3; r++) for (int a = 0; a < 8; a++) {
            double ang = (a + 0.5 * r) * Math.PI / 4, rad = 35_000.0 * r;
            hi = Math.max(hi, l0.elevation(mx + Trig.cos(ang) * rad, mz + Trig.sin(ang) * rad));
        }
        double f = Noise.smoothstep(220, 500, hi) * Noise.smoothstep(80, 20, here);
        forelandCache.put(key, f);
        return f;
    }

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
        segVX = java.util.Arrays.copyOf(segVX, c * PTS); segVZ = java.util.Arrays.copyOf(segVZ, c * PTS);
        segL2 = java.util.Arrays.copyOf(segL2, c * PTS); segHalf = java.util.Arrays.copyOf(segHalf, c); segNear = java.util.Arrays.copyOf(segNear, c);
        segLo = java.util.Arrays.copyOf(segLo, c); segHi = java.util.Arrays.copyOf(segHi, c); segFar = java.util.Arrays.copyOf(segFar, c); segOrder = java.util.Arrays.copyOf(segOrder, c);
        segMX = java.util.Arrays.copyOf(segMX, c * PTS); segMZ = java.util.Arrays.copyOf(segMZ, c * PTS);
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
        segUA = java.util.Arrays.copyOf(segUA, c); segUB = java.util.Arrays.copyOf(segUB, c);
        segExt = java.util.Arrays.copyOf(segExt, c);
    }

    // ------------------------------------------------------------------ small streams (StreamField)
    private boolean noStreams;
    private int stCount;
    private double[] stS = new double[64 * 8];     // x0, z0, x1, z1, level 0, level 1, half-width 0, 1 (game blocks)
    private static final int ST_BANK = 9;          // blocks beside the channel that a stream shapes

    /**
     * The one column a village or road site is judged by: the land before erosion and without the mountain streams. A stream is a block or two wide,
     * and looking for them traces 36 spring cells around the column: over the hundreds of sites Roads judges that froze the server for a minute.
     */
    public void prepareSite(int gx, int gz) {
        boolean erosion = noErosion, streams = noStreams;
        noErosion = noStreams = true;
        try { prepare(gx, gz, 1, 1); } finally { noErosion = erosion; noStreams = streams; }
    }

    /** This sampler is the one StreamField traces on: the land without its streams and without erosion. */
    ColumnSampler forStreams() { noStreams = noErosion = true; return this; }

    private void gatherStreams(int gx, int gz, int size, int step) {
        stCount = 0;
        if (noStreams || dryOnly || NO_STREAMS || step > 4) return;     // further away they are too narrow to see
        StreamField f = model.streams();
        int m = RIM * step + ST_BANK + 12, C = StreamField.CELL, R = StreamField.REACH + 2 * StreamField.STEP;
        int x0 = gx - m, z0 = gz - m, x1 = gx + (size - 1) * step + m, z1 = gz + (size - 1) * step + m;
        double at = model.l0.elevation(model.toMapX(gx), model.toMapZ(gz));
        if (at < -60) return;                                         // open sea
        for (int cj = Math.floorDiv(z0 - R, C); cj <= Math.floorDiv(z1 + R, C); cj++) for (int ci = Math.floorDiv(x0 - R, C); ci <= Math.floorDiv(x1 + R, C); ci++) {
            StreamField.Course c = f.course(ci, cj);
            if (!c.near(x0, z0, x1, z1)) continue;
            StreamField.Stream s = f.stream(c);
            if (s.n == 0 || s.maxX < x0 || s.minX > x1 || s.maxZ < z0 || s.minZ > z1) continue;
            for (int q = 0; q + 1 < s.n; q++) {
                if (Math.max(s.x[q], s.x[q + 1]) < x0 || Math.min(s.x[q], s.x[q + 1]) > x1 || Math.max(s.z[q], s.z[q + 1]) < z0 || Math.min(s.z[q], s.z[q + 1]) > z1) continue;
                int o = stCount++ * 8;
                if (o + 8 > stS.length) stS = java.util.Arrays.copyOf(stS, stS.length * 2);
                stS[o] = s.x[q]; stS[o + 1] = s.z[q]; stS[o + 2] = s.x[q + 1]; stS[o + 3] = s.z[q + 1];
                stS[o + 4] = s.level[q]; stS[o + 5] = s.level[q + 1]; stS[o + 6] = s.half[q]; stS[o + 7] = s.half[q + 1];
            }
        }
    }

    private static final boolean NO_STREAMS = Boolean.getBoolean("geoforge.dev.noStreams");   // dev comparison only

    /**
     * A narrow channel a block or two deep, cut into the ground or banked where the ground dips, with steps and small falls. Its water lies
     * on whole blocks and never above its banks. Out: fw, fk.
     */
    private double streams(int idx, double x, double z, double e) {
        fw = NO_WATER; fk = LAND;
        double near = 1e18, nearLv = 0, nearHw = 1, chan = 1e18, fall = -1e18, touch = -1e18;
        for (int s = 0, o = 0; s < stCount; s++, o += 8) {
            double ax = stS[o], az = stS[o + 1], vx = stS[o + 2] - ax, vz = stS[o + 3] - az, l2 = vx * vx + vz * vz;
            double t = l2 > 0 ? ((x - ax) * vx + (z - az) * vz) / l2 : 0;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double dx = ax + vx * t - x, dz = az + vz * t - z, d2 = dx * dx + dz * dz;
            if (d2 > 400) continue;
            double hw = stS[o + 6] + (stS[o + 7] - stS[o + 6]) * t;
            if (hw > 3) hw *= 0.9 + 0.3 * nz.fbm(348, sSquig ^ 0x7L, x / 11, z / 11, 2);        // a tarn: ragged shore
            double lv = Math.floor(stS[o + 4] + (stS[o + 5] - stS[o + 4]) * t), d = Math.sqrt(d2) - hw;
            if (d < 0) chan = Math.min(chan, lv);
            if (d < 1) fall = Math.max(fall, lv);
            if (d < (hw > 3 ? 2 : 1.1))      // the water beside this column may lie a block further up the stream
                touch = Math.max(touch, Math.floor(stS[o + 4] + (stS[o + 5] - stS[o + 4]) * t + (l2 > 0 ? Math.abs(stS[o + 4] - stS[o + 5]) * Math.min(t, 1.1 / Math.sqrt(l2)) : 0)));
            // at a step the bank follows the upper water
            if (d < near - 1e-9 || (d < near + 0.75 && lv > nearLv)) { near = Math.min(near, d); nearLv = lv; nearHw = hw; }
        }
        if (near > ST_BANK) return e;
        if (chan < 1e17) {
            special[idx] = 0;
            fw = (int) chan; fk = RIVER;
            if (fall >= chan + 2) fallTop[idx] = SEA_Y + (int) fall;
            e = chan - (nearHw > 3 ? 0.5 + Math.min(3, -0.6 * near) : nearHw > 1.3 && near < -0.9 ? 1.5 : 0.5);
        } else {
            if (touch > nearLv) nearLv = touch;                       // beside a step: as high as the highest water it touches
            double top = nearLv + 1.02 + 1.1 * Math.max(0, near - 0.6), low = nearLv + 0.02 - 0.9 * Math.max(0, near - 1.5);
            if (e > top) e = top + (e - top) * Noise.smoothstep(2, ST_BANK, near);
            else if (e < low) e = low + (e - low) * Noise.smoothstep(4, ST_BANK, near);
        }
        if (near < riverDist[idx]) { riverDist[idx] = (float) Math.max(0, near); riverRise[idx] = (float) (e - nearLv); riverWidth[idx] = (float) (2 * nearHw); }
        return e;
    }

    // ------------------------------------------------------------------ column
    private void column(int idx, double mx, double mz) {
        special[idx] = 0;
        archLo[idx] = archHi[idx] = fallTop[idx] = NO_WATER;
        archH = 0;
        treeF[idx] = 1;
        fillUp[idx] = 0;
        flowSp = 0;
        double base = coastBase(mx, mz);   // macro elevation with fractal, regionally rugged shorelines
        macroElev[idx] = (float) base;
        double e = base + detail(mx, mz, base);
        // dendritic valleys: applied after the lakes, and not inside lake and pond basins (they would cut the rims)
        drAxis = 0;
        double carve = base > -8 ? drainageCarve(mx / hs, mz / hs, base) * (0.35 + 0.65 * oLand) * (1 - oShoulder) * (1 - oBare) : 0, carveKeep = 1;
        dryE[idx] = (float) (e - carve);
        erodibility[idx] = (float) ((0.45 + 0.75 * oHum) * (0.55 + 0.5 * erosion) * (1 - 0.6 * oKarst) * (1 - 0.5 * oArid)
                * (0.7 + 0.5 * oMtn) * (1 - 0.75 * oShoulder) * (1 - 0.9 * oBare));     // the peaks are what erosion left standing
        if (dryOnly) return;
        double ero = 0;
        if (!noErosion && step <= 4 && base > -8) ero = model.erosion().delta((mx - model.spawnX) / hs, (mz - model.spawnZ) / hs, eroCursor);
        ero *= (1 - 0.85 * oShoulder) * (1 - 0.8 * oMas) * (1 - 0.9 * oBare);       // hard rock: keeps its height, so distant land (sampled without erosion) shows the same peak
        topo[idx] = (float) oTopo;
        slope[idx] = (float) (Math.sqrt(gradX * gradX + gradZ * gradZ) * hs); // per game block
        {
            double gl = Math.sqrt(gradX * gradX + gradZ * gradZ);
            double hemi = mz < model.settings.mapHeight() / 2.0 ? 1 : -1;    // northern hemisphere: north faces are shaded
            aspect[idx] = gl > 1e-9 ? (float) (hemi * gradZ / gl * Noise.smoothstep(0.02, 0.12, slope[idx])) : 0f;
        }
        int water = NO_WATER;
        byte k = LAND;

        // lakes and small lakes
        fw = water; fk = k; fKeep = carveKeep;
        if (lochs.size() > 0) e = lochs(mx, mz, e);
        if (lakesNear || pCount > 0) e = lakes(idx, mx, mz, base, e);
        water = fw; k = fk; carveKeep = fKeep;

        // near the L1 rivers, side valleys bottom out a few blocks under the river's level: a tributary valley cannot be
        // cut deeper than the river it drains into (else the river ends up perched above filled-in valley floors)
        if (carve > 0 && !NO_TRIB_CAP && hy.rivers.size() > 0) {
            double gx2 = mx / l1cell - 0.5, gz2 = mz / l1cell - 0.5;
            int i2 = Noise.fastFloor(gx2), j2 = Noise.fastFloor(gz2);
            double tx2 = gx2 - i2, tz2 = gz2 - j2, near = 0, lvl = 1e9;
            if (i2 != capI || j2 != capJ) {
                capI = i2; capJ = j2;
                for (int q = 0; q < 4; q++) capR[q] = hy.river(i2 + (q & 1), j2 + (q >> 1));
            }
            for (int dj = 0; dj <= 1; dj++) for (int di = 0; di <= 1; di++) {
                int rp = capR[2 * dj + di];
                if (rp == 0) continue;
                near += (di == 0 ? 1 - tx2 : tx2) * (dj == 0 ? 1 - tz2 : tz2);
                lvl = Math.min(lvl, HydroL1.level(rp));
            }
            if (near > 0) {
                double allowed = Math.max(0, e - (lvl - 4));
                if (carve > allowed) carve -= (carve - allowed) * Noise.smoothstep(0, 0.5, near);
            }
        }
        if (carveKeep > 0) {
            double e1 = e + (ero - carve) * carveKeep;
            // a dry valley drains to a river or the coast: inland its floor never sinks below sea level (it would be
            // flooded as sea - dendritic "lakes" all over low country). Only right at the coast may valleys drown (rias).
            double floor = 1.2 * Noise.smoothstep(1.5, 8, base);
            if (e1 < floor && e > e1) e1 = Math.min(e, floor);
            e = e1;
        }

        // volcanoes (before rivers; placement keeps them clear of large rivers)
        volcanic[idx] = 0;
        fw = water; fk = k;
        if (vCount > 0) e = volcanoes(idx, mx, mz, base, e);

        // rivers
        fDist = 1e6f; fRise = fWidth = 0;
        if (segCount > 0) e = rivers(idx, mx, mz, base, e);
        water = fw; k = fk;
        final float rDist = fDist, rRise = fRise, rWidth = fWidth;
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
                double lobes = 0.5 + 0.5 * nz.fbm(78, sMeander ^ 0xDE1L, qx / (180.0 * cdet), qz / (180.0 * cdet), 3);
                double top = 0.4 + 1.6 * lobes * f;
                // distributary channels: thin zero-crossings of a warped field radiating from the mouth
                double ang = StrictMath.atan2(lat, Math.max(1, along + 0.3 * L));
                double ch = Math.abs(nz.fbm(81, sMeander ^ 0xDE2L, ang * 6, Math.sqrt(Math.max(0, along + 0.3 * L)) / 9.0, 2));
                if (ch < 0.06 + 0.03 * f) top = -1.6;
                if (f > 0.15) e = Math.max(e, Noise.lerp(e, top, Noise.smoothstep(0.15, 0.45, f)));
            }
        }
        if (k == RIVER && base < -0.5) { k = OCEAN; water = Math.max(water, 0); } // estuary channel out at sea
        riverDist[idx] = rDist;
        riverRise[idx] = rRise;
        riverWidth[idx] = rWidth;

        iceDepth[idx] = 0;
        if (gf[F_TEMP] < 2 && base > 1.5 && k != LAVA && volcanic[idx] == 0) {
            double e1 = iceSheet(idx, mx, mz, base, e);
            if (water != NO_WATER && e1 > e) {
                if (e1 >= water + 1) { water = NO_WATER; k = LAND; riverDist[idx] = 1e6f; special[idx] = 0; }   // buried
                else { e1 = e; iceDepth[idx] = 0; }                                                           // still open
            }
            e = e1;
        }
        fw = water; fk = k;
        if (iceDepth[idx] < 1) e = surfaceForms(idx, mx, mz, base, e);
        else { special[idx] = 0; treeF[idx] = 0; }
        water = fw; k = fk;

        if (stCount > 0 && k == LAND && water == NO_WATER && iceDepth[idx] < 1 && volcanic[idx] == 0 && base > 0.5) {
            e = streams(idx, (mx - model.spawnX) / hs, (mz - model.spawnZ) / hs, e);
            water = fw; k = fk;
        }

        // the arch: a fin of rock across the gorge, the river running through the opening at its foot
        boolean arch = false;
        if (archH > 0) {
            // the rib runs out from the gorge wall on one side, its crest falling towards the other bank where it ends in a
            // rounded spur; ridge-shaped in section (steep sides, a narrow crest); the river cut the opening at its foot
            // a wall of rock across the gorge, vertical-sided, with a vault over the river and the beach beside it and a thin
            // lintel; on one side it rises into the gorge wall, on the other it runs down to the bank as a spur
            double vS = archV * archSide, A = archA + 6;
            double rough = nz.fbm(83, sGorge ^ 0xA2FL, mx * invWs / (11.0 * cdet), mz * invWs / (11.0 * cdet), 2);
            double v0 = Math.abs(archV + 0.15 * A * archSide);
            double open = v0 < A ? archW + 0.8 * archH * Math.sqrt(1 - (v0 / A) * (v0 / A)) : -1e9;     // the vault
            double leg = vS > 0 ? archW + archH * (0.9 + 0.6 * Noise.smoothstep(A, A + 40, vS))           // into the wall
                    : archW + archH * 0.9 - Math.max(0, -vS - A) * 1.1;                                     // the spur
            double crest = Math.max(leg, open + 5.5) + 1.5 * rough;
            double halfT = (7 + 2 * nz.fbm(85, sGorge ^ 0xA30L, vS / 25, 0.5, 1)) * (vS < -A ? 0.75 : 1);
            double du = Math.abs(archU + 1.5 * rough) / halfT;
            double top = crest - (du > 0.7 ? 4 * (du - 0.7) / 0.3 : 0);
            if (du < 1 && top > e + 1) {
                double floorE = e;
                e = top;
                treeF[idx] = 0.45f;
                if (open > -1e8) {
                    double ceil = Math.min(open, top - 4);
                    if (ceil > floorE + 1.5) {
                        archLo[idx] = SEA_Y + (int) Math.floor(floorE);
                        archHi[idx] = SEA_Y + (int) Math.floor(ceil);
                        arch = true;
                    }
                }
                if (!arch) { water = NO_WATER; }
                if (k == RIVER || k == LAND) k = LAND;
                fallTop[idx] = NO_WATER;
            }
        }

        // ocean: the deep floor flattens out towards DEEPEST instead of running into the bottom of the world
        if (e < DEEP) { double over = DEEP - e, room = DEEP - DEEPEST; e = DEEP - room * over / (over + room); }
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
        if (water != NO_WATER && waterY[idx] <= y && !arch) { // water fully displaced by terrain
            waterY[idx] = NO_WATER;
            if (k == OCEAN || k == RIVER || k == LAKE || k == SALT_LAKE || k == POOL) k = LAND;
        }
        kind[idx] = k;
    }

    /** Height of the deepest possible sea floor: 90 % of the way from the sea's surface to the bottom of the world; from DEEP on the floor bends towards it. */
    static final double DEEPEST = 0.9 * (WORLD_MIN - 63), DEEP = -360;

    // The parts of column(), each a method: Java never compiles one of more than 8000 bytes of bytecode ("huge method"), it stays in the
    // interpreter for good. They take the height and return the new one; water level, kind and the rest travel in these fields.
    private double fKeep, fNear;
    private int capI = Integer.MIN_VALUE, capJ;               // the rivers of the four L1 cells around the last column
    private final int[] capR = new int[4];
    private float fDist, fRise, fWidth;

    /** L1 lakes, then small lakes and springs. In and out: fw, fk, fKeep (how much of the side valleys' carving stays). */
    private double lakes(int idx, double mx, double mz, double base, double e) {
        int water = fw;
        byte k = fk;
        double carveKeep = fKeep;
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
        if (lakesNear) for (int dj = -1; dj <= 2; dj++) for (int di = -1; di <= 2; di++) {
            int id = hy.lake(i + di, j + dj);
            if (id < 0) continue;
            boolean seen = false;
            for (int q = 0; q < nIds; q++) if (ids[q] == id) { seen = true; break; }
            if (!seen && nIds < ids.length) ids[nIds++] = id;
        }
        double rimE = -1e9;
        for (int q = 0; q < nIds && k == LAND; q++) {
            int lake = ids[q];
            double wgt = 0, near = 0;
            for (int dj = -1; dj <= 2; dj++) for (int di = -1; di <= 2; di++) {
                if (hy.lake(i + di, j + dj) != lake) continue;
                near += Noise.smoothstep(2, 0, Math.abs(tx - di)) * Noise.smoothstep(2, 0, Math.abs(tz - dj));   // no creases at the cell borders
                if (di >= 0 && di <= 1 && dj >= 0 && dj <= 1) wgt += (di == 0 ? 1 - tx : tx) * (dj == 0 ? 1 - tz : tz);
            }
            double wob = 0.12 * nz.fbm(7, sLake, mx * invWs / (90.0 * cdet), mz * invWs / (90.0 * cdet), 3);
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
            double shore = (7 * nz.fbm(10, sLake ^ 0x5L, mx * invWs / (160.0 * cdet), mz * invWs / (160.0 * cdet), 3)
                    + 3 * nz.fbm(13, sLake ^ 0x6L, mx * invWs / (45.0 * cdet), mz * invWs / (45.0 * cdet), 2)) * inner;
            double basin = clamped + Noise.clamp((e - base) * 0.3, -5, 5) + shore + 6 * (1 - Noise.smoothstep(0.0, 0.3, lk));
            if (flags == HydroL1.FLAG_SALT_FLAT && lk > 0 && basin < lvl) {
                // salt pan: a dead-flat white crust; in its lowest parts a sheet of water one block deep (the
                // wet-season mirror), patchy towards the edges
                e = lvl;
                k = SALT_FLAT;
                double sheet = nz.fbm(15, sLake ^ 0x7L, mx * invWs / (260.0 * cdet), mz * invWs / (260.0 * cdet), 3)
                        + 0.35 * nz.fbm(18, sLake ^ 0x8L, mx * invWs / (40.0 * cdet), mz * invWs / (40.0 * cdet), 2);
                if (sheet + 0.04 * (lvl - basin) > 0.25) water = (int) lvl + 1;
            } else if (lk > 0 && basin < lvl) {
                double depthMax = Math.min(40, Math.max(3, hy.lakeDepth[lake]));
                e = Math.min(e, lvl - 1 - Math.min(depthMax, (lvl - basin) * 1.4));
                water = (int) lvl;
                k = flags == HydroL1.FLAG_SALT_LAKE ? SALT_LAKE : LAKE;
            } else {
                double f = Noise.smoothstep(lvl + 10, lvl + 1, basin) * Noise.smoothstep(0.0, 0.25, near);
                // each lake on its own: a common target would jump where a second, higher lake comes into range
                if (f > 0 && e < lvl + 1) rimE = Math.max(rimE, Noise.lerp(e, lvl + 1, f));
            }
        }
        // dry ground right next to a lake stays above its level (no leaks through the rim)
        if (k == LAND && rimE > e) e = rimE;

        // small lakes: flatten the hollow towards the smooth macro surface, carve a bowl below the level
        if (pCount > 0 && k == LAND) {
            for (int q = 0; q < pCount; q++) {
                double dx = (mx - pX[q]) / hs, dz = (mz - pZ[q]) / hs;
                double ax = dx * pCos[q] + dz * pSin[q], az = -dx * pSin[q] + dz * pCos[q];
                double rr = Math.sqrt(ax * ax / (pEl[q] * pEl[q]) + az * az) / pR[q];
                double lim = pOasis[q] ? 2.4 : 1.7;
                if (rr >= lim) continue;
                double th = StrictMath.atan2(az, ax);
                double wob = 1 + 0.18 * nz.fbm(20, pSeed[q], Trig.cos(th) * 1.6, Trig.sin(th) * 1.6, 2);
                double d = rr / wob;
                if (d >= lim) continue;
                double W = pW[q];
                carveKeep = Math.min(carveKeep, Noise.smoothstep(1.1, 1.7, d));
                // hollow: local relief damped towards a surface just above the level (never raised above the ground)
                double floorE = Math.max(W + 1, Math.min(Math.max(e, W + 1), W + 1 + 6 * Noise.smoothstep(1.0, 1.7, d)));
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
        fw = water; fk = k; fKeep = carveKeep;
        return e;
    }

    /** Volcanic cones, lava flows and craters. In and out: fw, fk. */
    private double volcanoes(int idx, double mx, double mz, double base, double e) {
        int water = fw;
        byte k = fk;
        double qx0 = mx * invWs, qz0 = mz * invWs;
        for (int v = 0; v < vCount; v++) {
            double dx = (mx - vX[v]) / hs, dz = (mz - vZ[v]) / hs;           // blocks
            double r = Math.sqrt(dx * dx + dz * dz);
            if (r >= vR[v] * 1.15) continue;
            // irregular outline and radial ribs
            double th = StrictMath.atan2(dz, dx);
            double wob = 1 + 0.12 * nz.fbm(22, vSeed[v], Trig.cos(th) * 2.5, Trig.sin(th) * 2.5, 3);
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
                h += gully(0, qx0, qz0, ux, uz, 40 * cdet, vSeed[v] ^ 0x77L, 0.6) * sl * 6 * Noise.smoothstep(rc, rc * 2.5, d) * (1 - d);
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
                double tongue = gully(1, qx0, qz0, ux, uz, 260 * cdet, vSeed[v] ^ 0xF10L, 0.5)
                        + 0.25 * nz.fbm(25, vSeed[v] ^ 0xF14L, qx0 / (60.0 * cdet), qz0 / (60.0 * cdet), 2);
                double reach = 0.4 + 0.6 * (0.5 + 0.5 * nz.fbm(27, vSeed[v] ^ 0xF12L, qx0 / (700.0 * cdet), qz0 / (700.0 * cdet), 2));
                double lobe = nz.fbm(29, vSeed[v] ^ 0xF11L, qx0 / (28.0 * cdet), qz0 / (28.0 * cdet), 2);
                double inF = Noise.smoothstep(0.62, 0.72, tongue) * Noise.smoothstep(reach + 0.06 * lobe, reach - 0.02 + 0.06 * lobe, d);
                if (inF > 0.02) {
                    e += inF * (1.2 + 1.4 * Noise.smoothstep(0.72, 0.95, tongue));
                    if (inF > 0.5) flowSp = vType[v] == 0 && d < 0.4 && tongue > 0.9 ? SP_OBSIDIAN : SP_LAVAFLOW;
                }
                // fumarole fields high on active cones
                if (vActive[v] && d < 0.4 && flowSp == 0
                        && nz.fbm(31, vSeed[v] ^ 0xF13L, qx0 / (18.0 * cdet), qz0 / (18.0 * cdet), 2) > 0.45) flowSp = SP_VENT;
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
        fw = water; fk = k;
        return e;
    }

    /** River channels, valleys and gorges (geometry in game blocks: map distances are divided by hs). In and out: fw, fk; out: fDist, fRise, fWidth. */
    private double rivers(int idx, double mx, double mz, double base, double e) {
        boolean any = false;
        for (int s = 0; s < segCount && !any; s++) any = mx >= segMinX[s] && mx <= segMaxX[s] && mz >= segMinZ[s] && mz <= segMaxZ[s];
        if (!any) { archH = 0; fNear = 1e18; return e; }
        int water = fw;
        byte k = fk;
        double qx = mx * invWs, qz = mz * invWs;  // detail coordinates
        // squiggle warp (blocks): channels wander around the spline; strongest for small streams
        double sqx = nz.fbm(33, sSquig, qx / (60.0 * cdet), qz / (60.0 * cdet), 3) + 0.4 * nz.fbm(36, sSquig ^ 0x2L, qx / (24.0 * cdet), qz / (24.0 * cdet), 2);
        double sqz = nz.fbm(38, sSquig ^ 0x1L, qx / (60.0 * cdet), qz / (60.0 * cdet), 3) + 0.4 * nz.fbm(41, sSquig ^ 0x3L, qx / (24.0 * cdet), qz / (24.0 * cdet), 2);
        double bestD = 1e18, bestW = 0, bestHw = 0, bestSide = 0, bestG = 0, bestFlood = 0, bestC = 0, bestT = 0, chanBed = 1e18;
        int bestS = -1;
        double gorgeE = -1e18, bankCap = 1e18;
        // a lake beside a river valley is held by the valley's side: where that wall lies below the lake's level there
        // is no lake (it would stand there as a bucket of water behind a thin wall). Follow the ground the rivers leave
        // of a surface just above the lake (lakeTop) and give up the water where it sinks below the level.
        final boolean standing = k == LAKE || k == SALT_LAKE || k == SALT_FLAT;
        final double lakeLvl = k == SALT_FLAT ? Math.floor(e) : water;
        double lakeTop = lakeLvl + 8;
        int chanW = NO_WATER;
        double fallUp = -1e9;
        archH = 0;
        boolean banksKnown = false;
        double varN = 0, jagN = 0, slopeN = 0;
        for (int so = 0; so < segCount; so++) {
            int s = segOrder[so];
            double fallW = -1e9;
            if (mx < segMinX[s] || mx > segMaxX[s] || mz < segMinZ[s] || mz > segMaxZ[s]) continue;
            // out of reach everywhere on this grid, and a nearer river is known: nothing to add
            if (bestD < 1e17 && segFar[s] >= segReach[s] * hs && segFar[s] - 0.5 * hs * Math.max(segWA[s], segWB[s]) >= bestD * hs
                    && Math.abs(sqx) <= 1 && Math.abs(sqz) <= 1) continue;
            double wsq = Math.min(segWA[s], segWB[s]);
            double amp = (4 + 20 * (1 - Noise.smoothstep(4, 50, wsq))) * hs;
            double px0 = mx + amp * sqx, pz0 = mz + amp * sqz;
            int base0 = s * PTS;
            // nearest point of the reach: start at the piece nearest to the last column; pieces whose midpoint is
            // further away than the best distance plus half a piece cannot win
            int near = segNear[s];
            double ax = segX[base0 + near], az = segZ[base0 + near], l2 = segL2[base0 + near];
            double t = l2 > 0 ? ((px0 - ax) * segVX[base0 + near] + (pz0 - az) * segVZ[base0 + near]) / l2 : 0;
            t = t < 0 ? 0 : (t > 1 ? 1 : t);
            double px = ax + segVX[base0 + near] * t - px0, pz = az + segVZ[base0 + near] * t - pz0;
            double dmin = px * px + pz * pz, tAt = (near + t) / (PTS - 1);
            double lim = Math.sqrt(dmin) + segHalf[s], lim2 = lim * lim;
            int lo = 0, hi = PTS - 2;
            if (px0 >= tileX0 && px0 <= tileX1 && pz0 >= tileZ0 && pz0 <= tileZ1) { lo = segLo[s]; hi = segHi[s]; }
            for (int p = lo; p <= hi; p++) {
                double qmx = segMX[base0 + p] - px0, qmz = segMZ[base0 + p] - pz0;
                if (qmx * qmx + qmz * qmz > lim2 || p == segNear[s]) continue;
                ax = segX[base0 + p]; az = segZ[base0 + p];
                double vx = segVX[base0 + p], vz = segVZ[base0 + p];
                l2 = segL2[base0 + p];
                t = l2 > 0 ? ((px0 - ax) * vx + (pz0 - az) * vz) / l2 : 0;
                t = t < 0 ? 0 : (t > 1 ? 1 : t);
                px = ax + vx * t - px0; pz = az + vz * t - pz0;
                double d2 = px * px + pz * pz;
                if (d2 < dmin) { dmin = d2; tAt = (p + t) / (PTS - 1); near = p; lim = Math.sqrt(dmin) + segHalf[s]; lim2 = lim * lim; }
            }
            segNear[s] = near;
            double d = Math.sqrt(dmin) / hs;           // blocks
            double inc = segDA[s] + (segDB[s] - segDA[s]) * tAt;
            double wl = levelAt(s, tAt) - inc;
            double width = segWA[s] + (segWB[s] - segWA[s]) * tAt;
            double hw = width * 0.5;
            if (d >= segReach[s] && d - hw >= bestD) continue;      // beyond its valley, and not the nearest river
            double[] xa = segExt[s];
            if (xa[SEG_LEN + X_ARCHT] >= 0) {
                double rx = (px0 - xa[SEG_LEN + X_AX]) / hs, rz = (pz0 - xa[SEG_LEN + X_AZ]) / hs;
                double au = rx * xa[SEG_LEN + X_AUX] + rz * xa[SEG_LEN + X_AUZ], av = -rx * xa[SEG_LEN + X_AUZ] + rz * xa[SEG_LEN + X_AUX];
                double ta = xa[SEG_LEN + X_ARCHT];
                if (Math.abs(au) < 34 && Math.abs(av) < 0.5 * (segWA[s] + (segWB[s] - segWA[s]) * ta) + 40) {
                    archU = au; archV = av; archH = xa[SEG_LEN + X_ARCHH];
                    archW = levelAt(s, ta) - (segDA[s] + (segDB[s] - segDA[s]) * ta);
                    archA = 0.5 * (segWA[s] + (segWB[s] - segWA[s]) * ta) + 4;
                    archSide = ((long) (ta * 1e6) & 1) == 0 ? 1 : -1;
                }
            }
            // fjords: where a glacial trough reaches the sea its floor was scoured far below sea level - the sea
            // floods in (Norway, Patagonia, New Zealand); deepest at the mouth, fading up-valley
            double gTf = segGA[s] + (segGB[s] - segGA[s]) * tAt;
            // only between high walls: a glacial river reaching a low, flat coast has no trough to drown (it would
            // leave a 70-block slot in a shallow bay)
            double cutAt = Math.max(segKA[s], segKB[s]);
            double fj = gTf > 0.15 && wl < 3 ? Noise.smoothstep(0.15, 0.6, gTf) * Noise.smoothstep(3, 0.5, wl)
                    * Noise.smoothstep(30, 80, cutAt) * 70 : 0;
            if (d < hw) {
                double maxDepth = 1.5 + Math.sqrt(width) * 0.6;
                double r = d / hw;
                // channel cross-section shoaling to nothing at the edge: natural banks, no 1-block step
                double bed = wl - 0.2 - maxDepth * Noise.powUnit(1 - r * r, 0.8) - fj;
                double[] xs = segExt[s];
                for (int q = 0, nf = (int) xs[SEG_LEN + X_NF]; q < nf; q++) {
                    double ft = xs[SEG_LEN + X_FT + q], dl = (tAt - ft) * xs[SEG_LEN + X_LENB];
                    if (dl >= 0 && dl < 8) {
                        bed -= (1.2 + 0.1 * width) * (1 - dl / 8) * (1 - r * r);            // plunge pool
                        if (dl < 1.7) fallW = Math.max(fallW, levelAt(s, ft - 3 / xs[SEG_LEN + X_LENB]) - inc);
                    }
                }
                e = Math.min(e, bed);
                chanBed = Math.min(chanBed, bed);
                if (standing) { lakeTop = Math.min(lakeTop, wl); chanW = Math.max(chanW, (int) Math.floor(wl)); }
                if (k == LAND || k == RIVER) {
                    if (fallW > wl + 1.5 && (water == NO_WATER || (int) Math.floor(wl) >= water)) fallUp = Math.max(fallUp, fallW);
                    int wy = (int) Math.floor(wl);
                    if (water == NO_WATER || wy > water) water = wy;
                    k = RIVER;
                }
            } else {
                double c = segCA[s] + (segCB[s] - segCA[s]) * tAt;
                double flood = segFA[s] + (segFB[s] - segFA[s]) * tAt;
                double bendIn = 0;
                if (c > 0.35 && d - hw < 90) {
                    // in a gorge the outside of a bend is a cliff, the inside a slip-off slope and a beach (turning measured
                    // at the vertices and interpolated, so it changes smoothly along the river; fades out away from it)
                    double tp = tAt * (PTS - 1);
                    int pn = Math.min(PTS - 2, (int) tp), op = base0 + pn;
                    double kap = turn(base0, pn) + (turn(base0, pn + 1) - turn(base0, pn)) * (tp - pn);
                    double sd = segVX[op] * (pz0 - segZ[op]) - segVZ[op] * (px0 - segX[op]);
                    double in = Math.signum(kap * sd) * Noise.smoothstep(0.04, 0.3, Math.abs(kap)) * Noise.smoothstep(0.35, 0.6, c)
                            * Noise.smoothstep(90, 40, d - hw) * Noise.smoothstep(0, 0.6 * hw, Math.abs(sd) / Math.sqrt(segL2[op] + 1e-30) / hs);
                    bendIn = in;
                    if (in > 0) { c *= 1 - 0.75 * in; flood *= 1 + 1.4 * in; }
                    else { c += (1 - c) * -in; flood *= 1 + 0.75 * in; }
                }
                if (!banksKnown) {       // the same for every river near this column
                    banksKnown = true;
                    varN = nz.fbm(43, sLush, qx / (350.0 * cdet), qz / (350.0 * cdet), 2);
                    jagN = nz.fbm(45, sLush ^ 0x9L, qx / (85.0 * cdet), qz / (85.0 * cdet), 3);
                    slopeN = nz.fbm(48, sLush ^ 0x5L, qx / (225.0 * cdet), qz / (225.0 * cdet), 2);
                }
                double var = varN;          // varies along the river
                flood *= 0.55 + 0.9 * (0.5 + 0.5 * var);
                // irregular valley edge: spurs and side gullies instead of a perfect offset of the river line
                double jag = (flood + 20) * 0.9 * jagN;
                double side = d - hw - flood + jag;
                double slope = sideSlope(c, width) * (0.7 + 0.6 * (0.5 + 0.5 * slopeN));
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
                    riseM *= 1 + 0.12 * nz.fbm(50, sLush ^ 0xBL, qx / (70.0 * cdet), qz / (70.0 * cdet), 2); // rough walls
                    // lateral moraines: low debris ridges along the trough sides, broken by side streams
                    double mor = gT * Noise.smoothstep(-0.3, 0.2, nz.fbm(52, sLush ^ 0xCL, qx / (260.0 * cdet), qz / (260.0 * cdet), 2));
                    if (mor > 0) {
                        double md = (side - (18 + 0.6 * width)) / (6 + 0.15 * width);
                        riseM += mor * (4 + 0.08 * width) * StrictMath.exp(-md * md);
                    }
                    bank = wl + 0.25 + side * slope + (riseM - side * slope) * Math.min(1, m);
                }
                if (side > 0 && c > 0.5 && gT + vT < 0.3 && segExt[s][SEG_LEN + X_CN] < 0.3) {
                    // gorge walls (Ardeche, Verdon): a wooded slope, a band of cliff, wooded again up to the rim; how much of
                    // the height each takes wanders along the river, and on the outside of a bend the cliff drops into the
                    // water. Not a staircase of ledges.
                    double inc2 = segDA[s] + (segDB[s] - segDA[s]) * tAt;
                    double P = Math.max(8, inc2 + (segUA[s] + (segUB[s] - segUA[s]) * tAt) * 0.92);
                    double n1 = 0.5 + 0.5 * nz.fbm(54, sLush ^ 0xE1L, qx / (260.0 * cdet), qz / (260.0 * cdet), 2);
                    double n2 = 0.5 + 0.5 * nz.fbm(56, sLush ^ 0xE2L, qx / (190.0 * cdet), qz / (190.0 * cdet), 2);
                    double n3 = nz.fbm(58, sLush ^ 0xE4L, qx / (140.0 * cdet), qz / (140.0 * cdet), 2);
                    double sd = side + 4 * nz.fbm(60, sLush ^ 0xE3L, qx / (16.0 * cdet), qz / (16.0 * cdet), 2);   // buttresses and gullies
                    double f1 = (0.25 + 0.45 * n1) * (1 - 0.7 * Math.max(0, -bendIn));
                    double red = Noise.smoothstep(0.3, 0.7, gf[F_CANYON]);      // red canyons: one sheer wall over a short foot
                    f1 *= 1 - 0.65 * red;
                    double hc = P * Math.min(0.12 + 0.36 * n2 + 0.45 * red, 1 - f1), h1 = P * f1;
                    double sL = 0.8 + 0.6 * (0.5 + 0.5 * slopeN), sC = 4.5 + 4 * n2, sU = 0.75;
                    double s1 = h1 / sL, s2 = s1 + hc / sC;
                    double rise = sd < s1 ? sd * sL : sd < s2 ? h1 + (sd - s1) * sC : h1 + hc + (sd - s2) * sU;
                    if (n3 > 0.25 && sd < s1) {                 // a lower, smaller band in the wooded slope
                        double bp = 0.5 * s1, bh = 0.35 * h1 * Noise.smoothstep(0.25, 0.5, n3);
                        rise += Noise.clamp((sd - bp) * sC, 0, bh) - Noise.clamp((sd - bp) * sL, 0, bh);
                    }
                    double lc = Noise.smoothstep(0.5, 0.8, c);
                    bank = wl + 0.25 + Math.max(0, rise) * lc + (bank - wl - 0.25) * (1 - lc);
                }
                if (fj > 0) bank -= fj * (1 - Noise.smoothstep(0, 0.6 * flood + 30, side));
                // gorges: the plateau the river cut into stays up to the rim (the smooth macro surface would slope
                // gently down into the valley instead), the wall drops to the river - Ardeche, Verdon, Tarn
                if (side > 0 && c > 0.45 && gT + vT < 0.3) {
                    double inc2 = segDA[s] + (segDB[s] - segDA[s]) * tAt;
                    double plateauTop = wl + inc2 + (segUA[s] + (segUB[s] - segUA[s]) * tAt) * 0.92;
                    double rim = Math.min(bank, plateauTop + 4 * nz.fbm(62, sLush ^ 0xD1L, qx / (40.0 * cdet), qz / (40.0 * cdet), 2));
                    double gw = Noise.smoothstep(0.45, 0.8, c) * (1 - Noise.smoothstep(0.45 * segReach[s], 0.85 * segReach[s], d));
                    if (gw > 0.01 && rim > e) gorgeE = Math.max(gorgeE, e + (rim - e) * gw);   // applied after all valleys
                }
                // every valley close by caps how high the gorge plateau may stand here (tributaries keep their valleys)
                if (Noise.smoothstep(segReach[s] * 0.7, segReach[s], d) < 0.5) bankCap = Math.min(bankCap, bank);
                if (d - hw < bestD) bestSide = side;
                if (standing && lakeTop > bank)
                    lakeTop = bank + (lakeTop - bank) * Noise.smoothstep(segReach[s] * 0.7, segReach[s], d);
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
                bestC = segCA[s] + (segCB[s] - segCA[s]) * tAt;
                bestS = s; bestT = tAt;
            }
        }
        if (standing && lakeTop < lakeLvl - 1) {
            special[idx] = 0;
            if (chanW != NO_WATER) { k = RIVER; water = chanW; }
            else { k = LAND; water = NO_WATER; e = lakeTop; }
        }
        // the channel's own cross-section is authoritative: where dendritic valleys or other detail cut below it, the
        // bed is built back up (otherwise a narrow stream becomes a slot of water tens of blocks deep)
        if (k == RIVER && chanBed < 1e17) e = chanBed;
        // gorge plateau held up to the rim (not inside any channel, never above a nearby valley's own wall)
        if (k == LAND && gorgeE > e) e = Math.max(e, Math.min(gorgeE, bankCap));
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
        fw = water; fk = k; fNear = bestD;
        if (bestS >= 0) e = riverForms(mx, mz, qx, qz, base, e, bestS, bestT, bestW, bestHw, bestG, bestC, bestFlood);
        water = fw; k = fk; bestD = fNear;
        if (k == RIVER && fallUp > water + 1.5) fallTop[idx] = SEA_Y + (int) Math.floor(fallUp);
        if (bestD < 1e17) { fDist = (float) Math.max(0, bestD); fRise = (float) (e - bestW); fWidth = (float) (bestHw * 2); }
        fw = water; fk = k;
        return e;
    }

    /** What the nearest river builds along its course: braided reaches, islands, oxbow lakes, boulders. In and out: fw, fk, fNear (distance to its bank). */
    private double riverForms(double mx, double mz, double qx, double qz, double base, double e, int bestS, double bestT, double bestW, double bestHw,
                              double bestG, double bestC, double bestFlood) {
        int water = fw;
        byte k = fk;
        double bestD = fNear;
        // braided reaches: glacial valley floors carry more gravel than the river can move - several interlaced
        // channels between bars (Alaska, the Alpine outwash plains, New Zealand)
        if (k == LAND && bestD >= 0 && bestG > 0.25 && bestHw >= 4 && e - bestW < 2.5) {
            double span = Math.min(bestFlood * 0.8, 10 + 5 * bestHw);
            if (bestD < span) {
                double ch = Math.abs(nz.fbm(64, sMeander ^ 0xB2AL, qx / (45.0 * cdet), qz / (45.0 * cdet), 2)
                        + 0.4 * nz.fbm(66, sMeander ^ 0xB2BL, qx / (14.0 * cdet), qz / (14.0 * cdet), 1));
                double f = Noise.smoothstep(span, 0.4 * span, bestD) * Noise.smoothstep(0.25, 0.6, bestG);
                if (ch < 0.09 * f) { e = Math.min(e, bestW - 1.2); water = (int) Math.floor(bestW); k = RIVER; }
                else e = Math.min(e, bestW + 0.35 + 1.2 * (1 - f));                       // gravel bars
            }
        }
        // island reaches: on its low plain a slow river splits into wide, shallow arms around wooded islands and
        // sand bars (the upper Rhine before it was tamed, the Danube wetlands, the Loire)
        if (bestS >= 0 && bestG < 0.2 && bestHw >= 4 && base > 1.5 && e - bestW < 3 && bestC < 0.5 && step <= 16
                && (k == LAND || (k == RIVER && water == (int) Math.floor(bestW)))) {
            double f = islands(mx, mz) * Noise.smoothstep(7, 12, 2 * bestHw)
                    * Noise.smoothstep(200, 120, bestW) * (1 - bestC / 0.5) * (1 - bestG / 0.2);
            double ext = f * Math.min(0.5 * bestFlood, 10 + 2.2 * bestHw)
                    * (0.75 + 0.8 * nz.fbm(67, sMeander ^ 0xA7BL, qx / (70.0 * cdet), qz / (70.0 * cdet), 3));
            if (ext > 2) {
                if (bestD < ext) {
                    // the current's direction, smoothed over neighbouring pieces of the course
                    double tp = Noise.clamp(bestT * (PTS - 1) - 0.5, 0, PTS - 2.001);
                    int pi = (int) tp, o = bestS * PTS + pi;
                    double ux = segVX[o] + (segVX[o + 1 - (pi == PTS - 2 ? 1 : 0)] - segVX[o]) * (tp - pi);
                    double uz = segVZ[o] + (segVZ[o + 1 - (pi == PTS - 2 ? 1 : 0)] - segVZ[o]) * (tp - pi);
                    double ul = Math.max(1e-9, hypot(ux, uz));
                    ux /= ul; uz /= ul;
                    double isl = island(qx, qz, ux, uz, 52, sMeander ^ 0xA7CL);
                    if (bestHw > 7) isl = Math.max(isl, island(qx, qz, ux, uz, 120, sMeander ^ 0xA7DL) - 1.5 * Noise.smoothstep(12, 7, bestHw));
                    isl -= 1.2 * (1 - Noise.smoothstep(0.1, 0.6, f));
                    if (isl > 0) {
                        e = bestW + 0.3 + Math.min(1.7, 5 * isl);
                        k = LAND; water = NO_WATER;
                    } else {
                        double deep = 1.3 + 1.5 * (0.5 + 0.5 * nz.fbm(70, sMeander ^ 0xA7EL, qx / (34.0 * cdet), qz / (34.0 * cdet), 2));
                        double bed = bestW - 1.05 - deep * Noise.smoothstep(0, -0.35, isl) * Noise.smoothstep(ext, ext - 7, bestD);
                        e = k == RIVER ? Math.max(Math.min(e, bed), bed - 2.5) : bed;
                        k = RIVER; water = (int) Math.floor(bestW);
                    }
                    bestD = Math.min(bestD, 0);
                } else {
                    bestD -= ext;
                    if (bestD < 4) e = Math.max(e, Math.floor(bestW) + 0.02);
                }
            }
        }
        // oxbow lakes: cut-off meander loops on the floodplains of big lowland rivers
        // (only on the floodplain itself, at the river's level: ground well below the nearest river - another
        // valley, or land the river is perched over - would hold the loop up on a ring of rock)
        if (k == LAND && bestD > 12 && bestHw >= 9 && bestG < 0.2 && e - bestW < 2.2 && e - bestW > -1.0 && bestW < 260) {
            double cell = 170 * cdet;
            int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
            for (int dj = -1; dj <= 1 && k == LAND; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sMeander ^ 0x0B0L, ci + di, cj + dj);
                if (Hash.unit(hh) > 0.13 * (0.25 + 0.75 * Noise.smoothstep(0.3, 0.7, oHum))) continue;
                double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                double rc = (16 + 0.9 * bestHw * Hash.unit(Hash.mix(hh ^ 2)) + 12) * cdet;
                double wdt = (3 + 0.25 * bestHw) * cdet;
                // a real cut-off loop is no circle: an elongated, lopsided meander bend with a ragged bank
                double warp = 3.5 * cdet;
                double wqx = qx + warp * nz.fbm(72, hh ^ 0x11L, qx / (28.0 * cdet), qz / (28.0 * cdet), 2);
                double wqz = qz + warp * nz.fbm(74, hh ^ 0x12L, qx / (28.0 * cdet), qz / (28.0 * cdet), 2);
                double el = 1.15 + 0.7 * Hash.unit(Hash.mix(hh ^ 5)), rot = Math.PI * Hash.unit(Hash.mix(hh ^ 6));
                double ca = Trig.cos(rot), sa = Trig.sin(rot);
                double ux = wqx - px, uz = wqz - pz;
                double ddx = (ux * ca + uz * sa) / el, ddz = -ux * sa + uz * ca;
                double ang = StrictMath.atan2(ddz, ddx);
                // low harmonics bulge the loop out on one side and flatten it on another
                double ph2 = 2 * Math.PI * Hash.unit(Hash.mix(hh ^ 7)), ph3 = 2 * Math.PI * Hash.unit(Hash.mix(hh ^ 8));
                double rLoc = rc * (1 + 0.16 * Trig.cos(2 * ang + ph2) + 0.09 * Trig.cos(3 * ang + ph3));
                double rr = Math.sqrt(ddx * ddx + ddz * ddz) * (1 + (el - 1) * 0.5);
                double gap = 2 * Math.PI * Hash.unit(Hash.mix(hh ^ 3));
                double da = Math.abs(Math.IEEEremainder(ang - gap, 2 * Math.PI));
                double neck = 0.6 + 0.8 * Hash.unit(Hash.mix(hh ^ 9));                  // the cut-off neck
                if (da < neck) continue;
                // width varies along the arc and the ends pinch out where silt sealed them off; partly silted
                // stretches break the loop into separate pools
                double along = nz.fbm(76, hh ^ 0x13L, 1.4 * Trig.cos(ang), 1.4 * Trig.sin(ang), 2);
                double wf = (0.75 + 0.6 * along) * Noise.smoothstep(neck, neck + 0.9, da);
                if (wf < 0.3) continue;
                double w2 = wdt * wf;
                if (Math.abs(rr - rLoc) > w2) continue;
                double prof = 1 - Math.abs(rr - rLoc) / w2;
                e = Math.min(e, bestW - 0.3 - (0.8 + 1.2 * Math.min(1, wf)) * prof);
                water = (int) Math.floor(bestW);
                k = LAKE;
                break;
            }
        }
        // slot canyons: rounded boulders choke the stream, pools between them
        if (bestS >= 0 && segExt[bestS][SEG_LEN + X_CN] > 0.25 && bestD < 3 + 0.5 * bestHw && e - bestW < 4 && step <= 4) {
            double cn = segExt[bestS][SEG_LEN + X_CN], cell = 7 * cdet;
            int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sGorge ^ 0xB01DL, ci + di, cj + dj);
                if (Hash.unit(hh) > 0.55 * cn) continue;
                double R = 1.4 + 2.2 * Hash.unit(Hash.mix(hh ^ 1));
                double dd = hypot(qx - (ci + di + Hash.unit(Hash.mix(hh ^ 2))) * cell, qz - (cj + dj + Hash.unit(Hash.mix(hh ^ 3))) * cell) / cdet;
                if (dd >= R) continue;
                double top = bestW - 0.6 + (0.8 + 2.6 * Hash.unit(Hash.mix(hh ^ 4))) * Math.sqrt(1 - (dd / R) * (dd / R));
                if (top > e) e = top;
            }
        }
        fw = water; fk = k; fNear = bestD;
        return e;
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
                if (mtn > 0.05) ero += mtn * 0.12 * 300 * gully(2, qx, qz, ux, uz, 300, sGorge ^ 0xE0L, hard);
                ero += 0.16 * 120 * gully(3, qx, qz, ux, uz, 120, sGorge ^ 0xE1L, hard);
                ero += 0.12 * 46 * gully(4, qx, qz, ux, uz, 46, sGorge ^ 0xE2L, hard);
                if (step <= 2) ero += 0.08 * 18 * gully(5, qx, qz, ux, uz, 18, sGorge ^ 0xE3L, hard);
                e += ero * s1 * str * Noise.smoothstep(0.015, 0.08, slope);
            }
        }

        // ---- 5c. horns: lone peaks on green shoulders
        double hornH = 0;
        oCore = 0; oFoot = 0; oShoulder = 0; oNearHorn = 0;
        if (!hornsNear.isEmpty() && base > 0) { hornH = horns(mx, mz, qx, qz); e += hornH * Noise.smoothstep(0, 12, base); }

        // ---- 5d. limestone massifs: forested slopes crowned by a band of cliffs, a tilted table on top (Vercors,
        // Chartreuse, the edge of the Ardeche plateau over the Rhone plain)
        oMas = 0;
        double masF = Noise.smoothstep(0.52, 0.64, gf[F_LITH]) * Noise.smoothstep(0.34, 0.48, oHum) * Noise.smoothstep(4, 9, gf[F_TEMP])
                * (1 - Noise.smoothstep(250, 450, base)) * Noise.smoothstep(8, 30, base) * (1 - 0.8 * arc);
        double isles = gf[F_DALE] + gf[F_GLEN] + gf[F_ALP];
        masF *= 1 - isles;
        if (masF > 0.01) masF *= Noise.smoothstep(-0.25, 0.1, nz.fbm(86, sMesa ^ 0x24L, mx / 45000.0, mz / 45000.0, 2));
        if (masF > 0.01) e = massif(qx, qz, base, e, masF);

        // ---- 6. mesa country (only in distinct arid provinces, like the Colorado Plateau or the Moroccan hamada):
        // a flat plain, and one or two resistant cap-rock layers forming tables and buttes bounded by a cliff with a
        // talus apron - not terraces at every height. Karst keeps its flat plateau form from the damped hills above.
        double mesa = Math.max(mesaFactor(arid, gf[F_MESA], mtn) * (1 - gf[F_HAJAR]), gf[F_RED] * (1 - mtn)) * Noise.smoothstep(15, 45, e);
        if (mesa > 0.01) e = mesaShape(qx, qz, base, e, mesa);

        // ---- 6'. desert ranges (Hajar): bare, sharply cut mountains, flat gravel wadis, fans at their foot
        oHajar = 0; oFan = 0; oWadi = 0;
        if (gf[F_HAJAR] > 0.02 && base > 1) e = hajar(mx, mz, qx, qz, base, e, gf[F_HAJAR]);

        // ---- 6''. countries after real places: dales, glens, meadows under rock walls, buttes and canyon plateaus
        oCalm = 0; oLand2 = 0; oWoods = 1;
        if (base > 1 && (isles > 0.02 || mesa > 0.02)) e = countries(mx, mz, qx, qz, base, e, mesa);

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
                double dd = hypot(qx - px, qz - pz) / rad;
                if (dd >= 1) continue;
                double depth = rad / cdet * (0.35 + 0.3 * Hash.unit(Hash.mix(hh ^ 3)));
                e -= depth * StrictMath.pow(1 - dd * dd, 1.6);
            }
            double pcell = 5200 * cdet;
            int pi = Noise.fastFloor(qx / pcell), pj = Noise.fastFloor(qz / pcell);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sGorge ^ 0x9011EL, pi + di, pj + dj);
                if (Hash.unit(hh) > 0.45 * karst) continue;
                double px = (pi + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * pcell, pz = (pj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * pcell;
                double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 2)), ca = Trig.cos(ang), sa = Trig.sin(ang);
                double ra = (500 + 900 * Hash.unit(Hash.mix(hh ^ 3))) * cdet, rb = ra * (0.3 + 0.25 * Hash.unit(Hash.mix(hh ^ 4)));
                double ux = qx - px, uz = qz - pz;
                double a = (ux * ca + uz * sa) / ra, b = (-ux * sa + uz * ca) / rb;
                double wob = 1 + 0.15 * nz.fbm(88, hh, a * 2, b * 2, 2);
                double dd = Math.sqrt(a * a + b * b) / wob;
                if (dd >= 1.15) continue;
                double floor = base - 22 - 10 * Hash.unit(Hash.mix(hh ^ 5));
                double wall = Noise.smoothstep(1.15, 0.9, dd);
                double target = floor + 0.4 * nz.fbm(90, hh ^ 7, qx / (80.0 * cdet), qz / (80.0 * cdet), 2);
                if (e > target) e = Noise.lerp(e, target, wall);
            }
        }

        // ---- 6b. sand seas: dunes from ripples to big ridges in hot, dry, flat country
        double seaT = gf[F_TEMP];
        WorldModel.SandMask sm = model.sandMask;
        double sandy = sm != null ? sm.sand(mx, mz)
                : Noise.smoothstep(0.32, 0.1, oHum) * Noise.smoothstep(14, 22, seaT); // no biome info (tools): climate guess
        double erg = sandy * (1 - mtn) * (1 - 0.8 * karst) * (1 - mesa) * Noise.smoothstep(2, 12, base) * (1 - Noise.smoothstep(0.02, 0.25, Math.max(oHajar, 0.6 * oFan)));
        if (erg > 0.01) erg *= 0.35 + 0.65 * Noise.smoothstep(-0.2, 0.3, nz.fbm(92, sErg, mx / 60000.0, mz / 60000.0, 2));
        if (erg > 0.01) {
            double hj = gf[F_HAJAR];
            if (hj > 0.02) e = base + (e - base) * (1 - 0.6 * hj * erg) + erg * hj * linearDunes(qx, qz);     // the sands before a desert range
            e += erg * (1 - 0.5 * hj) * dunes(qx, qz);
        }

        // ---- 7. sea cliffs: the land rises abruptly within a few blocks of the shoreline
        double cliffF = Noise.smoothstep(-0.05, 0.25, gf[F_CLIFF]) * (0.35 + 0.65 * hard) * (1 - 0.6 * arc) * (1 - mtn) * (1 - graben);
        dbg[9] = cliffF; dbg[10] = base; dbg[11] = 1e9;
        if (cliffF > 0.02 && base > -14 && base < 70) {
            double gxx = (l1Bicubic(mx + 8, mz) - l1Bicubic(mx - 8, mz)) / 16, gzz = (l1Bicubic(mx, mz + 8) - l1Bicubic(mx, mz - 8)) / 16;
            double grad = Math.max(0.004, Math.sqrt(gxx * gxx + gzz * gzz)) * hs;   // per game block
            double dist = base / grad; // signed blocks from the shoreline (+ inland)
            dbg[11] = dist;
            double h = cliffF * (14 + 34 * hard) * (0.7 + 0.6 * (0.5 + 0.5 * nz.fbm(94, sCliff ^ 0x33L, qx / 2500.0, qz / 2500.0, 2)));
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
                    double dd = hypot(qx - px, qz - pz) / rad;
                    if (dd >= 1) continue;
                    double top = h * (0.5 + 0.5 * Hash.unit(Hash.mix(hh ^ 3))) * Noise.smoothstep(-110, -20, dist);
                    e = Math.max(e, top * (1 - 0.25 * dd * dd) - 2 * Noise.smoothstep(0.8, 1, dd));
                }
            }
        }
        // ---- 7b. low sandy coasts: barrier islands with tidal inlets, shallow lagoons behind them (Landes, Venice,
        // Outer Banks); only on gentle shelves in barrier-coast regions
        if (base > -30 && base < 12 && cliffF < 0.3) {
            double bar = Noise.smoothstep(0.05, 0.45, nz.fbm(96, sCoast ^ 0xB1L, mx / 140000.0, mz / 140000.0, 2)) * (1 - cliffF / 0.3);
            if (bar > 0.02) {
                double gxx = (l1Bicubic(mx + 8, mz) - l1Bicubic(mx - 8, mz)) / 16, gzz = (l1Bicubic(mx, mz + 8) - l1Bicubic(mx, mz - 8)) / 16;
                double grad = Math.max(0.004, Math.sqrt(gxx * gxx + gzz * gzz)) * hs;
                if (grad < 0.05) {
                    double dist = base / grad;
                    double D = 160 + 220 * (0.5 + 0.5 * nz.fbm(98, sCoast ^ 0xB2L, qx / 9000.0, qz / 9000.0, 2));
                    double W = 14 + 10 * (0.5 + 0.5 * nz.fbm(100, sCoast ^ 0xB3L, qx / 2400.0, qz / 2400.0, 2));
                    double ridge = StrictMath.exp(-((dist + D) / W) * ((dist + D) / W));
                    double inlet = Noise.smoothstep(-0.45, -0.3, nz.fbm(102, sCoast ^ 0xB4L, qx / 1600.0, qz / 1600.0, 2));
                    double top = (1.5 + 3.5 * (0.5 + 0.5 * nz.fbm(104, sCoast ^ 0xB5L, qx / 300.0, qz / 300.0, 2))) * ridge * inlet * bar;
                    if (top > 0.2) e = Math.max(e, top - 0.8 * (1 - ridge));
                    if (dist < 0 && dist > -D) e = Math.max(e, -2.5 - 2 * (1 - bar));   // shallow lagoon
                }
            }
        }
        oSandy = sandy; oCliff = cliffF;
        if (isles > 0.05 && base > -8 && base < 0 && cliffF < 0.35) e = tidalFlats(qx, qz, base, e, (gf[F_DALE] + gf[F_GLEN]) * (1 - cliffF / 0.35));
        oBare = Math.max(0.8 * Math.max(oHajar, oWadi), gf[F_HAJAR] * Math.max(0.8 * erg, 0.6 * oFan));
        oBare = Math.max(oBare, oCalm);
        e = shapeForms(mx, mz, qx, qz, base, e, sandy, mesa);
        return e - base;
    }

    // ------------------------------------------------------------------ countries (v22, shapes in Countries)
    private double oCalm, oWoods;            // valleys and erosion held back, trees left
    private byte oLand2;                     // surface of the country at the last column (SP_*), 0 none

    /** Blends the country the column lies in over the ordinary land; they share borders only where both are weak. */
    private double countries(double mx, double mz, double qx, double qz, double base, double e, double mesa) {
        double x = qx / cdet, z = qz / cdet;
        double room = land.room(mx + 110 * hs * nz.fbm(357, sLush ^ 0x52L, x / 300, z / 300, 2), mz + 110 * hs * nz.fbm(359, sLush ^ 0x53L, x / 300, z / 300, 2)), rise = Noise.smoothstep(2, 22, base), e0 = e;
        double low = rise * Noise.smoothstep(520, 330, base);        // real mountain ranges keep their own shape
        double fd = gf[F_DALE] * low, fg = gf[F_GLEN] * low, fa = gf[F_ALP] * low * Noise.smoothstep(1, 4, gf[F_TEMP] - base * MacroL0.LAPSE_PER_BLOCK);
        mesa = Math.min(mesa, gf[F_RED]);
        double edge = 0.5 + 0.35 * nz.fbm(353, sLush ^ 0x51L, x / 60, z / 60, 2);
        if (fd > 0.01) {
            e += fd * (land.dales(x, z, base, e0, room) - e0);
            if (fd > edge) { oLand2 = land.rock ? SP_DALE_ROCK : land.woods > 0.5 ? 0 : SP_FIELD; oWoods = land.woods; }
            oCalm = Math.max(oCalm, fd * land.calm);
        }
        if (fg > 0.01) {
            e += fg * (land.glens(x, z, base, e0, room) - e0);
            if (fg > edge) { oLand2 = land.rock ? SP_GLEN_ROCK : land.woods > 0.5 ? 0 : SP_MOOR; oWoods = land.woods; }
            oCalm = Math.max(oCalm, fg * land.calm);
        }
        if (fa > 0.01) {
            e += fa * (land.alp(x, z, base, e0, room) - e0);
            if (fa > edge) { oLand2 = land.rock ? SP_ALP_ROCK : land.woods > 0.5 ? 0 : SP_PASTURE; oWoods = land.woods; }
            oCalm = Math.max(oCalm, fa * land.calm);
        }
        if (mesa > 0.02) {
            double can = Noise.smoothstep(0.2, 0.6, gf[F_CANYON]);
            double b = land.buttes(x, z, (1 - can) * Noise.smoothstep(0.4, 0.8, mesa) * Noise.smoothstep(140, 420, room));
            boolean wall = land.rock;
            e = Math.max(e, base + 0.3 * (e0 - base) + b * mesa + 0.12 * (e - base)) + canyonRise(mx, mz, base, gf[F_CANYON]);
            if (mesa > 0.45 * edge) { oLand2 = wall ? SP_RED_ROCK : SP_RED_PLAIN; oWoods = 0.15; }
            oCalm = Math.max(oCalm, 0.85 * mesa);
        }
        return e;
    }

    /** How far a canyon plateau was lifted: its rivers stayed where they were ({@link #valley} cuts the gorge). Not around lakes: they would lie in pits. */
    private double canyonRise(double mx, double mz, double base, double f) {
        if (f <= 0) return 0;
        int i = Noise.fastFloor(mx / l1cell), j = Noise.fastFloor(mz / l1cell);
        double lake = 1e18;
        for (int dj = -3; dj <= 3; dj++) for (int di = -3; di <= 3; di++) if (hy.lake(i + di, j + dj) >= 0)
            lake = Math.min(lake, hypot((i + di + 0.5) * l1cell - mx, (j + dj + 0.5) * l1cell - mz));
        return 105 * Noise.smoothstep(0.1, 0.7, f) * Noise.smoothstep(15, 45, base) * Noise.smoothstep(1.1 * l1cell, 2.5 * l1cell, lake);
    }

    /** Estuaries and sheltered bays: sand that falls dry between winding channels. */
    private double tidalFlats(double qx, double qz, double base, double e, double f) {
        double x = qx / cdet, z = qz / cdet;
        // from the shore out to about 7 blocks of water, highest at the shore
        double s = f * land.sheltered(x, z) * Noise.smoothstep(-8, -6, base);
        if (s <= 0.02) return e;
        double t = land.flats(x, z) + 0.5 + 0.16 * base - 4 * (1 - Noise.smoothstep(0.1, 0.6, s));
        return e < t ? t : Noise.lerp(e, Math.min(e, Math.max(t, -0.6)), Noise.smoothstep(0.3, 0.8, s) * Noise.smoothstep(0, -1.5, base));
    }

    // ---- lochs: long narrow lakes on the floors of the side glens (those with a river keep their river)
    private static final double LOCH_CELL = 1700, LOCH_MAX = 620, LOCH_BANK = 180;       // blocks
    private final java.util.HashMap<Long, double[]> lochCache = new java.util.HashMap<>();
    private final java.util.ArrayList<double[]> lochs = new java.util.ArrayList<>();

    private void gatherLochs(double mx0, double mz0, double mx1, double mz1) {
        lochs.clear();
        double dens = model.settings.lakeDensity();
        if (step > 32 || dens <= 0) return;
        if (lochCache.size() > 4096) lochCache.clear();
        double cell = LOCH_CELL * hs, pad = (1.2 * LOCH_MAX + LOCH_BANK) * hs;
        for (int j = Noise.fastFloor((mz0 - pad) / cell); j <= Noise.fastFloor((mz1 + pad) / cell); j++)
            for (int i = Noise.fastFloor((mx0 - pad) / cell); i <= Noise.fastFloor((mx1 + pad) / cell); i++) {
                long ck = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
                double[] l = lochCache.get(ck);
                if (l == null) lochCache.put(ck, l = lochSite(i, j, cell, dens));
                if (l.length == 0) continue;
                double r = (1.2 * l[2] + LOCH_BANK) * hs;
                if (l[0] + r >= mx0 && l[0] - r <= mx1 && l[1] + r >= mz0 && l[1] - r <= mz1) lochs.add(l);
            }
    }

    /** {map x, map z, half-length, half-width, cos, sin, level, depth, seed}, or empty. */
    private double[] lochSite(int i, int j, double cell, double dens) {
        long h = Hash.hash(sLake ^ 0x10C4L, i, j);
        double cx = (i + 0.2 + 0.6 * Hash.unit(h)) * cell, cz = (j + 0.2 + 0.6 * Hash.unit(Hash.mix(h))) * cell;
        double[] g = new double[NF];
        geo.sample(cx, cz, g, 0);
        if (g[F_GLEN] < 0.6 || Hash.unit(Hash.mix(h ^ 0x1L)) > 0.8 * dens) return NO_SITE;
        // down to the floor of the nearest side glen (its middle is where side() is 0), and along it
        double x = cx / hs, z = cz / hs, ux = 0, uz = 0;
        for (int q = 0; q < 14; q++) {
            double v = land.side(x, z), gx = (land.side(x + 6, z) - land.side(x - 6, z)) / 12, gz = (land.side(x, z + 6) - land.side(x, z - 6)) / 12;
            double l = Math.sqrt(gx * gx + gz * gz);
            if (l < 1e-6) return NO_SITE;
            ux = -gz / l; uz = gx / l;
            double go = Noise.clamp(-v / l, -90, 90);
            x += gx / l * go; z += gz / l * go;
        }
        if (Math.abs(land.side(x, z)) > 0.01) return NO_SITE;
        cx = x * hs; cz = z * hs;
        double L = 260 + (LOCH_MAX - 260) * Hash.unit(Hash.mix(h ^ 0x2L)), B = 62 + 45 * Hash.unit(Hash.mix(h ^ 0x3L));
        geo.sample(cx, cz, g, 0);
        double baseC = coastBase(cx, cz);
        if (g[F_GLEN] < 0.75 || baseC < 14 || baseC > 320 || l0.temperature(cx, cz, baseC) < -5) return NO_SITE;
        for (int q = -4; q <= 4; q++) if (land.room(cx + ux * L * hs * q / 4, cz + uz * L * hs * q / 4) < 230) return NO_SITE;
        ColumnSampler probe = probe();
        double ext = 1.1 * L * hs;
        probe.aim(cx - ext, cz - ext, cx + ext, cz + ext);
        // the level: the lowest ground at its rim; no loch where the floor falls too much along it
        double lo = 1e9, hi = -1e9;
        for (int q = 0; q < 28; q++) {
            double a = q * Math.PI / 14, u = 1.04 * L * Trig.cos(a), v = 1.04 * B * Trig.sin(a);
            double y = probe.dryGround(cx + (u * ux - v * uz) * hs, cz + (u * uz + v * ux) * hs);
            lo = Math.min(lo, y);
            if (q % 14 == 0) hi = Math.max(hi, y);
        }
        int flat = 0;
        for (int q = -3; q <= 3; q++) if (probe.dryGround(cx + ux * L * hs * q / 4, cz + uz * L * hs * q / 4) < lo + 18) flat++;
        if (lo < 4 || hi - lo > 60 || flat < 6) return NO_SITE;
        return new double[]{cx, cz, L, B, ux, uz, Math.floor(lo + 2), 9 + 12 * Hash.unit(Hash.mix(h ^ 0x5L)), (double) (Hash.mix(h ^ 0x6L) >>> 11)};
    }

    /** Ground at a point after {@link #aim}, side valleys cut, without water. */
    private double dryGround(double px, double pz) {
        double b = coastBase(px, pz), g = b + detail(px, pz, b);
        if (b <= -8) return g;
        double g1 = g - drainageCarve(px / hs, pz / hs, b) * (0.35 + 0.65 * oLand) * (1 - oShoulder) * (1 - oBare), fl = 1.2 * Noise.smoothstep(1.5, 8, b);
        return g1 < fl ? Math.min(g, fl) : g1;
    }

    /** In and out: fw, fk, fKeep. The water fills the floor; the sides of the glen run down into it as they are. */
    private double lochs(double mx, double mz, double e) {
        for (double[] l : lochs) {
            double dx = (mx - l[0]) / hs, dz = (mz - l[1]) / hs, u = (dx * l[4] + dz * l[5]) / l[2], v = (-dx * l[5] + dz * l[4]) / l[3];
            double d2 = u * u + v * v;
            if (dx * dx + dz * dz > (1.2 * l[2] + LOCH_BANK) * (1.2 * l[2] + LOCH_BANK)) continue;
            double d = Math.sqrt(d2) / (1 + 0.16 * nz.fbm(355, (long) l[8], dx / 95, dz / 95, 3)), w = l[6];
            double out = d <= 1 ? 0 : Math.sqrt(dx * dx + dz * dz) * (1 - 1 / d);           // blocks from the shore
            if (out >= LOCH_BANK) continue;
            fKeep = Math.min(fKeep, Noise.smoothstep(6, 40, out));
            if (d < 1) {
                double bowl = w - 0.6 - l[7] * Math.sqrt(1 - d * d);
                e = Math.min(e, bowl);
                if (e < w) { fw = (int) w; fk = LAKE; } else e = Math.max(e, w + 1);
            } else if (e < w + 1) e = Noise.lerp(w + 1, e, Noise.smoothstep(14, 70, out));        // held by a low moraine
            else e = Math.min(e, w + 1 + 0.4 * out + 0.007 * out * out);                      // the slope above runs down to the shore
            break;
        }
        return e;
    }

    // ------------------------------------------------------------------ desert ranges (v20)
    private double oHajar, oFan, oWadi, oBare;       // on the rock of a range, on the gravel fan at its foot, on a wadi's floor; share the valleys and the erosion of wetter country are held back by

    /**
     * The Hajar of Oman and the Emirates: a range rises straight out of the plain as a maze of knife-edged ridges 100 to 260 blocks high,
     * cut to its foot by winding wadis with flat gravel floors; around it a smooth fan of gravel slopes down to the sand.
     */
    private double hajar(double mx, double mz, double qx, double qz, double base, double e, double f) {
        double r = geo.hajarRange(mx, mz);
        if (r <= 0) return e;
        double fan = Noise.smoothstep(0.02, 0.32, r) * Noise.smoothstep(0.3, 0.7, f) * Noise.smoothstep(3, 12, base);
        // the fan: local relief smoothed out, a long gentle ramp towards the mountain, shallow dry channels running down it
        double ch = Math.abs(nz.fbm(320, sGorge ^ 0x4A1L, qx / (130.0 * cdet), qz / (130.0 * cdet), 2));
        double ramp = base + 0.35 * (e - base) + 16 * fan * fan - 1.6 * Noise.smoothstep(0.09, 0.02, ch);
        e = Noise.lerp(e, ramp, fan * 0.9);
        oFan = fan;
        // the foot of the range is ragged: spurs run out into the fan, gravel bays reach in, small hills stand alone before it
        double foot = r + 0.20 * nz.fbm(340, sGorge ^ 0x4AAL, qx / (650.0 * cdet), qz / (650.0 * cdet), 4);
        double env = Noise.smoothstep(0.30, 0.44, foot) * Noise.smoothstep(0.35, 0.8, f) * Noise.smoothstep(3, 14, base);
        if (env <= 0) return e;
        double wl = 900.0 * cdet;
        double wx = qx + 190 * cdet * nz.fbm(322, sGorge ^ 0x4A2L, qx / wl, qz / wl, 3), wz = qz + 190 * cdet * nz.fbm(325, sGorge ^ 0x4A3L, qx / wl, qz / wl, 3);
        // wadis: zero lines of smooth fields, the main ones wide and flat, side valleys narrower
        double v1 = Math.abs(nz.fbm(328, sGorge ^ 0x4A4L, wx / (1700.0 * cdet), wz / (1700.0 * cdet), 2));
        double v2 = Math.abs(nz.fbm(330, sGorge ^ 0x4A5L, wx / (620.0 * cdet), wz / (620.0 * cdet), 2));
        double w1 = Math.max(0, v1 - 0.022), w2 = Math.max(0, v2 - 0.012);
        double wall = Math.min(1, w1 / 0.16) * (0.30 + 0.70 * Math.min(1, w2 / 0.20));      // room beside the wadis, steep from the floor up
        double high = 130 + 150 * (0.5 + 0.5 * nz.fbm(336, sGorge ^ 0x4A8L, qx / 9000.0, qz / 9000.0, 2));
        // straight-sided, sharp-topped mountains between V-shaped ravines, longer than wide; smaller ones cut into their flanks
        double ca = Trig.cos(0.9), sa = Trig.sin(0.9), sx = qx + 0.6 * (wx - qx), sz = qz + 0.6 * (wz - qz);
        double u = (sx * ca + sz * sa) / 1.7, w = -sx * sa + sz * ca;
        double p1 = peaks(u / (330.0 * cdet), w / (330.0 * cdet), sGorge ^ 0x4A6L), p2 = peaks(wx / (125.0 * cdet), wz / (125.0 * cdet), sGorge ^ 0x4A7L);
        double p3 = peaks(qx / (44.0 * cdet), qz / (44.0 * cdet), sGorge ^ 0x4ABL);
        double h = wall * (high * (0.10 + 0.95 * p1 + 0.30 * p2 * (0.45 + p1)) + 13 * (p3 - 0.35) + 2 * nz.fbm(338, sGorge ^ 0x4A9L, qx / (17.0 * cdet), qz / (17.0 * cdet), 2));
        double crag = Math.min(1, 2 * wall);
        // tilted strata break the slopes into low ledges
        double tilt = h + 0.10 * (qx * 0.8 + qz * 0.6) / cdet, bed = 9.0;
        double step13 = tilt / bed, fr = step13 - Math.floor(step13);
        h += crag * 0.3 * bed * (Noise.smoothstep(0.35, 0.75, fr) - fr);
        double floor = ramp + 2;
        oWadi = env * Noise.smoothstep(9, 4, env * h);
        oHajar = Noise.smoothstep(4, 11, env * h);
        return Noise.lerp(e, floor + Math.max(0, h), env);
    }

    /** Pointed hills on a jittered grid of cell 1: how much nearer the closest point is than the next; 0 along the V-shaped lines between them, ~1 on a top. */
    static double peaks(double x, double z, long seed) {
        int ci = Noise.fastFloor(x), cj = Noise.fastFloor(z);
        double a = 1e9, b = 1e9;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            long h = Hash.hash(seed, ci + di, cj + dj);
            double dx = ci + di + 0.5 + 0.42 * Hash.signed(h) - x, dz = cj + dj + 0.5 + 0.42 * Hash.signed(Hash.mix(h)) - z, d = dx * dx + dz * dz;
            if (d < a) { b = a; a = d; } else if (d < b) b = d;
        }
        return Math.min(1.2, Math.sqrt(b) - Math.sqrt(a));
    }

    /** The long parallel dune ridges of the Wahiba and the Empty Quarter: along the wind, 10 to 26 blocks high, joining in Y forks. */
    private double linearDunes(double qx, double qz) {
        double wl = 1800.0 * cdet;
        double x = qx / cdet + 170 * nz.fbm(349, sErg ^ 0x21L, qx / wl, qz / wl, 2), z = qz / cdet;
        double u = (x * 0.94 + z * 0.34) / 210, v = (-x * 0.34 + z * 0.94) / 1900;
        double r = 1 - Math.min(1, 2.4 * Math.abs(nz.fbm(351, sErg ^ 0x22L, u, v, 1)));
        return (10 + 16 * Noise.smoothstep(-0.4, 0.4, nz.fbm(352, sErg ^ 0x23L, qx / 8000.0, qz / 8000.0, 2))) * r * r * (1.6 - 0.6 * r);
    }

    // ------------------------------------------------------------------ limestone massifs (v15)
    private double oMas;
    private double archU, archV, archH, archW, archA, archSide;     // the arch near the current column, if any (archH 0: none)

    private double massif(double qx, double qz, double base, double e, double f) {
        double wl = 900.0 * cdet;
        double wx = 220 * cdet * nz.fbm(106, sMesa ^ 0x25L, qx / wl, qz / wl, 2), wz = 220 * cdet * nz.fbm(108, sMesa ^ 0x26L, qx / wl, qz / wl, 2);
        double T = nz.fbm(110, sMesa ^ 0x21L, (qx + wx) / (4200.0 * cdet), (qz + wz) / (4200.0 * cdet), 4)
                + 0.025 * nz.fbm(114, sMesa ^ 0x27L, qx / (60.0 * cdet), qz / (60.0 * cdet), 2);         // ragged cliff edge
        double t0 = 0.06 + 0.16 * (0.5 + 0.5 * nz.fbm(116, sMesa ^ 0x22L, qx / 15000.0, qz / 15000.0, 2));
        if (T < t0 - 0.16) return e;
        double H = 95 + 95 * (0.5 + 0.5 * nz.fbm(118, sMesa ^ 0x23L, qx / 12000.0, qz / 12000.0, 2));
        double ramp = Noise.smoothstep(t0 - 0.16, t0 - 0.005, T);                  // the wooded slope, concave
        double band = Noise.smoothstep(t0 - 0.0025, t0 + 0.0025, T);               // the crowning cliff
        double t1 = t0 - 0.075;
        double band2 = Noise.smoothstep(t1 - 0.002, t1 + 0.002, T) * Noise.smoothstep(-0.2, 0.2, nz.fbm(120, sMesa ^ 0x28L, qx / (900.0 * cdet), qz / (900.0 * cdet), 2));
        double table = Noise.clamp((T - t0) * 3, 0, 1) * 0.12;                       // the top rises gently away from the edge
        oMas = f * Noise.smoothstep(t0 - 0.05, t0, T);
        double calm = base + (e - base) * (1 - 0.65 * ramp);                       // the table and its slopes are smoother than the hills around
        return e + f * (calm - e + H * (0.4 * ramp * ramp + 0.12 * band2 + 0.48 * band + table));
    }

    // ------------------------------------------------------------------ horns (v15)
    // Lone peaks of hard rock on broad green shoulders. A massif has one to four summits; each is a pyramid of five
    // uneven faces (ice cut it from several sides), so it has real aretes, a steep and a gentle side and a sharp top.
    private static final double H_CELL = 1050, H_MAXR = 1250;    // blocks
    private static final int H_FACES = 5, H_PEAK = 5 + 3 * H_FACES;
    private final java.util.ArrayList<double[]> hornsNear = new java.util.ArrayList<>();
    // direct-mapped (a HashMap<Long, ..> boxed a key per lookup: far LOD grids span ~20k cells, ~20 GB of garbage a minute);
    // hornSite is deterministic, so a collision only costs a recompute
    private static final int H_CACHE = 1 << 16;
    private final long[] hornKeys = new long[H_CACHE];
    private final double[][] hornVals = new double[H_CACHE][];
    private double oCore, oFoot, oShoulder, oNearHorn;                      // last column: bare rock share (ragged edge), peak share (smooth), shoulder share

    private void gatherHorns(double mx0, double mz0, double mx1, double mz1) {
        hornsNear.clear();
        double cell = H_CELL * hs, pad = (H_MAXR + 2 * P_CELL) * hs;    // ponds look at the ground around their sites
        int i0 = Noise.fastFloor((mx0 - pad) / cell), i1 = Noise.fastFloor((mx1 + pad) / cell);
        int j0 = Noise.fastFloor((mz0 - pad) / cell), j1 = Noise.fastFloor((mz1 + pad) / cell);
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long key = ((long) i << 32) ^ (j & 0xFFFFFFFFL);
            int slot = (int) Hash.mix(key) & (H_CACHE - 1);
            double[] m = hornVals[slot];
            if (m == null || hornKeys[slot] != key) { m = hornSite(i, j, cell); hornKeys[slot] = key; hornVals[slot] = m; }
            if (m.length == 0) continue;
            double r = m[2] * hs + pad - H_MAXR * hs;
            if (m[0] + r < mx0 || m[0] - r > mx1 || m[1] + r < mz0 || m[1] - r > mz1) continue;
            hornsNear.add(m);
        }
    }

    /** {map x, map z, radius in blocks, seed, summits, then per summit: dx, dz, height, shoulder height, radius, faces (nx, nz, 1/reach)}. */
    private double[] hornSite(int i, int j, double cell) {
        long h = Hash.hash(sRidge ^ 0x40A1L, i, j);
        double cx = (i + 0.5) * cell, cz = (j + 0.5) * cell;
        if (geo.horn(cx, cz) < 0.02) return NO_SITE;
        // peaks come in small groups (a massif of 2-4 horns, Torres del Paine, the Drei Zinnen and their neighbours), the
        // groups far apart: one group cell of ~10 km, a third of them used, the group ~2.4 km across
        {
            double gc = 10000 * hs;
            int gi = Noise.fastFloor(cx / gc), gj = Noise.fastFloor(cz / gc);
            boolean in = false;
            for (int dj = -1; dj <= 1 && !in; dj++) for (int di = -1; di <= 1; di++) {
                long hg = Hash.hash(sRidge ^ 0x40A9L, gi + di, gj + dj);
                if (Hash.unit(hg) > 0.35 * geo.horn((gi + di + 0.5) * gc, (gj + dj + 0.5) * gc)) continue;
                double gx = (gi + di + 0.25 + 0.5 * Hash.unit(Hash.mix(hg))) * gc, gz = (gj + dj + 0.25 + 0.5 * Hash.unit(Hash.mix(hg ^ 1))) * gc;
                if (hypot(cx - gx, cz - gz) < 1300 * hs) { in = true; break; }
            }
            if (!in) return NO_SITE;
        }
        // only in country that already has relief: a lone horn on a plain reads as a mistake
        {
            double lo = 1e9, hi = -1e9;
            for (int q = 0; q < 8; q++) {
                double a = q * Math.PI / 4, r = 2500 * hs;
                double e = l1Node(Noise.fastFloor((cx + Trig.cos(a) * r) / l1cell), Noise.fastFloor((cz + Trig.sin(a) * r) / l1cell));
                lo = Math.min(lo, e); hi = Math.max(hi, e);
            }
            if (hi - lo < 45) return NO_SITE;
        }
        // hard rock ends up as the high ground between the valleys: the highest of a few spots in the cell
        double best = -1e9, bx = 0, bz = 0;
        for (int q = 0; q < 7; q++) {
            long hq = Hash.hash(h, q);
            double x = (i + 0.12 + 0.76 * Hash.unit(hq)) * cell, z = (j + 0.12 + 0.76 * Hash.unit(Hash.mix(hq))) * cell;
            double e = Math.min(l0.elevation(x, z), l1Node(Noise.fastFloor(x / l1cell), Noise.fastFloor(z / l1cell))) + 14 * Hash.unit(Hash.mix(hq ^ 5));
            if (nearRiver(x, z, 260)) e -= 500;
            if (e > best) { best = e; bx = x; bz = z; }
        }
        if (best < 14 || best > 620) return NO_SITE;
        double f = geo.horn(bx, bz);
        if (Hash.unit(Hash.mix(h ^ 1)) > 0.8 + 0.2 * f) return NO_SITE;
        double u = Hash.unit(Hash.mix(h ^ 2));
        // a few giants, more middling ones; inside high ranges they only sharpen the crests
        double H = (95 + 165 * u * Math.sqrt(u)) * (0.6 + 0.4 * f) * (1 - 0.5 * Noise.smoothstep(250, 600, best));
        int n = 1 + (int) (Hash.unit(Hash.mix(h ^ 3)) * 3.99);
        double ridge = 2 * Math.PI * Hash.unit(Hash.mix(h ^ 4)), px = 0, pz = 0, reach = 0;
        double[] m = new double[5 + n * H_PEAK];
        m[0] = bx; m[1] = bz; m[3] = (double) (Hash.mix(h ^ 6) >>> 12); m[4] = n;
        double prevR = 0;
        for (int p = 0; p < n; p++) {
            long hp = Hash.hash(h ^ 0x9EAL, p);
            double ph = p == 0 ? H : H * (0.4 + 0.42 * Hash.unit(hp));
            double R = ph * (0.6 + 0.3 * Hash.unit(Hash.mix(hp ^ 1)));
            if (p > 0) {      // the summits follow a bent ridge to both sides of the main one
                double side = p == 2 ? Math.PI : 0, a = ridge + side + 0.6 * Hash.signed(Hash.mix(hp ^ 2));
                double gap = (p == 3 ? 1.3 : 0.85) * (prevR + R) * (0.75 + 0.4 * Hash.unit(Hash.mix(hp ^ 3)));
                if (p == 2) { px = 0; pz = 0; }
                px += gap * Trig.cos(a); pz += gap * Trig.sin(a);
            }
            prevR = p == 1 ? m[5 + 4] : R;
            int o = 5 + p * H_PEAK;
            m[o] = px; m[o + 1] = pz; m[o + 2] = ph; m[o + 3] = ph * (0.4 + 0.3 * Hash.unit(Hash.mix(hp ^ 4))); m[o + 4] = R;
            double a0 = 2 * Math.PI * Hash.unit(Hash.mix(hp ^ 5));
            for (int q = 0; q < H_FACES; q++) {
                long hf = Hash.hash(hp ^ 0xFACEL, q);
                double a = a0 + (q + 0.28 * Hash.signed(hf)) * 2 * Math.PI / H_FACES;
                m[o + 5 + 3 * q] = Trig.cos(a);
                m[o + 6 + 3 * q] = Trig.sin(a);
                m[o + 7 + 3 * q] = 1 / (R * (0.62 + 0.75 * Hash.unit(Hash.mix(hf))));
            }
            reach = Math.max(reach, hypot(px, pz) + 5.6 * R);
        }
        m[2] = Math.min(H_MAXR, reach);
        return m;
    }

    private boolean nearRiver(double mx, double mz, double blocks) {
        int r = (int) Math.ceil(blocks * hs / l1cell), ci = Noise.fastFloor(mx / l1cell), cj = Noise.fastFloor(mz / l1cell);
        for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++)
            if (hy.river(ci + di, cj + dj) != 0 || hy.lake(ci + di, cj + dj) >= 0) return true;
        return false;
    }

    /** Height of the peaks above the country around them (blocks); adds their slope to the column's gradient. */
    private double horns(double mx, double mz, double qx, double qz) {
        double best = 0, bgx = 0, bgz = 0, shoulder = 0, near = 0;
        oCore = 0; oFoot = 0; oShoulder = 0;
        for (int s = 0; s < hornsNear.size(); s++) {
            double[] m = hornsNear.get(s);
            double dx0 = (mx - m[0]) / hs, dz0 = (mz - m[1]) / hs;
            if (dx0 * dx0 + dz0 * dz0 > m[2] * m[2]) continue;
            long sd = (long) m[3];
            near = Math.max(near, Noise.smoothstep(1.0, 0.6, hypot(dx0, dz0) / m[2]));
            double fade = Noise.smoothstep(1, 0.8, hypot(dx0, dz0) / m[2]);
            // bend the faces and fray the aretes
            double w1x = nz.fbm(122, sd, dx0 / 130, dz0 / 130, 3), w1z = nz.fbm(125, sd ^ 1, dx0 / 130, dz0 / 130, 3);
            double w2x = nz.fbm(128, sd ^ 2, dx0 / 38, dz0 / 38, 2), w2z = nz.fbm(130, sd ^ 3, dx0 / 38, dz0 / 38, 2);
            for (int p = 0; p < (int) m[4]; p++) {
                int o = 5 + p * H_PEAK;
                double H = m[o + 2], P = m[o + 3], R = m[o + 4];
                double bend = Math.max(45, 0.42 * R), dx = dx0 - m[o] + bend * w1x + 14 * w2x, dz = dz0 - m[o + 1] + bend * w1z + 14 * w2z;
                double d = 0, fx = 0, fz = 0;
                for (int q = 0; q < H_FACES; q++) {
                    double t = (dx * m[o + 5 + 3 * q] + dz * m[o + 6 + 3 * q]) * m[o + 7 + 3 * q];
                    if (t > d) { d = t; fx = m[o + 5 + 3 * q] * m[o + 7 + 3 * q]; fz = m[o + 6 + 3 * q] * m[o + 7 + 3 * q]; }
                }
                // the green shoulder: a broad rounder swell under woods and meadows, sweeping up to the foot of the faces
                double ds = 0.35 * d + 0.65 * hypot(dx, dz) / R;
                if (ds >= 4.2) continue;
                double sh = Noise.smoothstep(4.2, 1.1, ds) * fade, sw = 1 - ds / 4.2;
                double h = P * sw * sw * 1.25 * fade, g = 0;
                if (d < 1.45) {      // scree and rubble at the foot of the faces
                    double t = 1 - d / 1.45;
                    h += 0.2 * H * t * t * fade; g += 0.4 * H * t / 1.45;
                }
                if (d < 1) {
                    double t = 1 - d, c = 0.8 * H * t * (0.55 + 0.45 * t);      // steepening towards the top
                    // flutes and chutes down the faces: ribs of sound rock between gullies, ending at aprons and summit
                    double r = Math.max(1, hypot(dx, dz)), ux = dx / r, uz = dz / r, fl = Noise.smoothstep(0, 0.22, t) * Noise.smoothstep(1, 0.75, t);
                    double v = fl * (Math.max(11, 0.13 * R) * (1 + 0.8 * w1x) * gully(6, qx, qz, ux, uz, 44 * cdet, sd ^ 0x11L, 0.75)
                            + (step <= 8 ? 4.5 * gully(7, qx, qz, ux, uz, 17 * cdet, sd ^ 0x12L, 0.75) : 0));
                    h += (c + v) * fade; g += 0.8 * H * (0.55 + 0.9 * t);
                }
                if (h > best) { best = h; bgx = -g * fx; bgz = -g * fz; oCore = Noise.smoothstep(1.02, 0.7, d + 0.45 * w2x + 0.12 * w1z); }
                shoulder = Math.max(shoulder, sh);
                oFoot = Math.max(oFoot, Noise.smoothstep(1.35, 1.0, d));
            }
        }
        if (best > 0) { gradX += bgx / hs; gradZ += bgz / hs; }
        oShoulder = shoulder;
        oNearHorn = near;
        return best;
    }

    /**
     * Crags of horn country: low cliff bands that start and die out along the slopes (streams fall over them in the
     * woods), and rows of castle-like rock towers on the shoulders and crests.
     */
    private double crags(double qx, double qz, double base, double e, double f) {
        double b = Noise.smoothstep(10, 30, base) * f;
        if (b <= 0.02) return e;
        double n = nz.fbm(132, sCliff ^ 0xC4A6L, qx / (380.0 * cdet), qz / (380.0 * cdet), 3)
                + 0.035 * nz.fbm(135, sCliff ^ 0xC4A8L, qx / (19.0 * cdet), qz / (19.0 * cdet), 2);
        if (Math.abs(n) < 0.16 && oMtn < 0.5) {
            double on = Noise.smoothstep(0.08, 0.35, nz.fbm(137, sCliff ^ 0xC4A7L, qx / (130.0 * cdet), qz / (130.0 * cdet), 2)) * (1 - 2 * oMtn);
            double t = n / 0.16;
            e += b * on * 15 * (Noise.smoothstep(-0.006, 0.006, n) - 0.5) * (1 - t * t) * (1 - t * t);
        }
        double place = Math.max(Noise.smoothstep(0.25, 0.5, oShoulder), 0.3 * Noise.smoothstep(0.3, 0.6, oTopo)) * b;
        if (place > 0.05 && step <= 8) {
            double cell = 260 * cdet;
            int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                long hh = Hash.hash(sCliff ^ 0xCA57L, ci + di, cj + dj);
                double rare = Hash.unit(hh) / 0.28;
                if (rare >= place) continue;
                double px = (ci + di + Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell;
                double x = (qx - px) / cdet, z = (qz - pz) / cdet, a = Math.PI * Hash.unit(Hash.mix(hh ^ 2));
                double ca = Trig.cos(a), sa = Trig.sin(a);
                double L = 24 + 40 * Hash.unit(Hash.mix(hh ^ 3)), W = 8 + 8 * Hash.unit(Hash.mix(hh ^ 4));
                double u = x * ca + z * sa, v = -x * sa + z * ca + 5 * nz.fbm(139, hh, u / 30, 0.5, 1);
                double r = Math.sqrt(u * u / (L * L) + v * v / (W * W));
                if (r >= 1.5) continue;
                // joints split the wall into pillars: each block has its own top, clefts stay open between them
                double js = 11, ju = u / js, jv = v / js;
                int ji = Noise.fastFloor(ju), jj = Noise.fastFloor(jv);
                double d1 = 9, d2 = 9;
                long id = 0;
                for (int q = -1; q <= 1; q++) for (int w = -1; w <= 1; w++) {
                    long hj = Hash.hash(hh ^ 0x101L, ji + w, jj + q);
                    double d = hypot(ju - (ji + w + 0.2 + 0.6 * Hash.unit(hj)), jv - (jj + q + 0.2 + 0.6 * Hash.unit(Hash.mix(hj))));
                    if (d < d1) { d2 = d1; d1 = d; id = hj; } else if (d < d2) d2 = d;
                }
                double H = (18 + 26 * Hash.unit(Hash.mix(hh ^ 5))) * Noise.smoothstep(rare, rare + 0.2, place);
                double apron = 0.22 * H * Noise.smoothstep(1.5, 0.8, r);
                // (from afar one solid crag: single pillars would be picked out as spikes)
                double top = r < 1 ? H * (0.35 + 0.65 * (step > 2 ? 0.5 : Hash.unit(Hash.mix(id ^ 3)))) * (1 - 0.2 * r * r) : 0;
                double wall = (step > 2 ? 0.85 : Noise.smoothstep(0.1, 0.2, d2 - d1)) * Noise.smoothstep(1, 0.93, r);
                e += apron + Math.max(0, top - apron) * wall;
                if (wall > 0.3 && top > 3) oForm = SP_CRAG;
                break;
            }
        }
        return e;
    }

    /** Stretches where a lowland river splits around islands, 0..1. */
    private double islands(double mx, double mz) {
        return Noise.smoothstep(0.0, 0.2, nz.fbm(140, sMeander ^ 0xA7AL, mx / 26000.0, mz / 26000.0, 2));
    }

    /** Signed distance-like value of the river islands at a column (> 0 inside one): lenses drawn out along the current. */
    private double island(double qx, double qz, double ux, double uz, double cellB, long sd) {
        double cell = cellB * cdet, best = -1;
        int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            long hh = Hash.hash(sd, ci + di, cj + dj);
            if (Hash.unit(hh) > 0.62) continue;
            double x = (qx - (ci + di + Hash.unit(Hash.mix(hh))) * cell) / cdet, z = (qz - (cj + dj + Hash.unit(Hash.mix(hh ^ 1))) * cell) / cdet;
            double a = cellB * (0.32 + 0.4 * Hash.unit(Hash.mix(hh ^ 2))), b = a * (0.26 + 0.2 * Hash.unit(Hash.mix(hh ^ 3)));
            double u = (x * ux + z * uz) / a, v = (-x * uz + z * ux) / b;
            best = Math.max(best, 1 - Math.sqrt(u * u + v * v));
        }
        return best + 0.28 * nz.fbm(142, sd ^ 0x77L, qx / (13.0 * cdet), qz / (13.0 * cdet), 2);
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
        if (oNearHorn > 0.02 && base > 10 && oFoot < 1) e = crags(qx, qz, base, e, oNearHorn * (1 - oFoot));     // only around the groups of peaks
        if (oCore > 0.5) oForm = SP_HORN;
        double seaT = gf[F_TEMP], hum = oHum, arid = oArid;
        double tAlt = seaT - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
        double gl = Math.sqrt(gradX * gradX + gradZ * gradZ), sl = gl * hs;
        if (base > 3) {
            // ---- inselbergs: steep-sided rock domes standing alone above old, dry shield plains (Uluru, Spitzkoppe)
            double ins = Noise.smoothstep(0.01, 0.15, oAge) * Noise.smoothstep(0.75, 0.35, hum) * (1 - oMtn) * (1 - oKarst)
                    * Math.max(0, 1 - 3 * mesa) * Noise.smoothstep(0.16, 0.05, sl) * Noise.smoothstep(4, 15, base);
            if (ins > 0.05 && step <= 16) {
                double cell = 1100 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sHill ^ 0x1B5L, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.7 * ins) continue;
                    double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double R = (28 + 55 * Hash.unit(Hash.mix(hh ^ 2))) * cdet, el = 1 + 0.7 * Hash.unit(Hash.mix(hh ^ 3));
                    double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 4)), ca = Trig.cos(ang), sa = Trig.sin(ang);
                    double ux = qx - px, uz = qz - pz;
                    double a = (ux * ca + uz * sa) / (R * el), b = (-ux * sa + uz * ca) / R;
                    double r = Math.sqrt(a * a + b * b);
                    if (r >= 1.2) continue;
                    double th = StrictMath.atan2(b, a);
                    double d = r / (1 + 0.12 * nz.fbm(144, hh, Trig.cos(th) * 2, Trig.sin(th) * 2, 2));
                    if (d >= 1) continue;
                    double H = 16 + 30 * Hash.unit(Hash.mix(hh ^ 5));
                    // bornhardt profile: near-vertical flanks, a domed top, fluted by runnels
                    double h = H * StrictMath.pow(1 - StrictMath.pow(d, 3.5), 0.45);
                    h *= 1 - 0.08 * Math.abs(nz.fbm(146, hh ^ 7, qx / (6.0 * cdet), qz / (6.0 * cdet), 1));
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
                        double d = hypot(qx - ox, qz - oz) / rr;
                        if (d >= 1) continue;
                        double H = (3 + 5 * Hash.unit(Hash.mix(sh ^ 3))) * (s == 0 ? 1 : 0.7);
                        best = Math.max(best, H * Math.sqrt(1 - d * d));
                    }
                    if (best > 0.3) { e += best; oForm = SP_TOR; }
                }
            }
            // ---- yardangs: streamlined ridges carved by the wind in soft rock, blunt upwind, tapering downwind
            double yard = Noise.smoothstep(0.78, 0.95, arid) * (1 - sandy) * Math.max(0, 1 - 3 * mesa) * (1 - oMtn) * (1 - oKarst)
                    * Noise.smoothstep(5, 20, base);
            if (yard > 0.05) yard *= Noise.smoothstep(0.05, 0.4, nz.fbm(147, sErg ^ 0x71L, mx / 50000.0, mz / 50000.0, 2));
            if (yard > 0.05 && step <= 8) {
                double R = 60000.0;
                int ri = Noise.fastFloor(qx / R), rj = Noise.fastFloor(qz / R);
                double ang = 2 * Math.PI * Hash.unit(Hash.hash(sErg ^ 0x1L, ri, rj));       // the dune-field wind
                double lx = qx / cdet, lz = qz / cdet, wx = Trig.cos(ang), wz = Trig.sin(ang);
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
                    double d = hypot(qx - px, qz - pz) / R;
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
                    double hw = W * Trig.sin(Math.PI * (s + 0.5) / 1.5) * (1 + 0.15 * nz.fbm(149, hh, s * 4, 0.5, 1));
                    double q = Math.abs(across) / Math.max(0.5, hw);
                    if (q >= 1) continue;
                    double D = 2 + 3 * Hash.unit(Hash.mix(hh ^ 4));
                    if (s < 0.35) e -= D * (1 - q * q) * Trig.sin(Math.PI * (s + 0.5) / 0.85);
                    else e += 0.7 * D * (1 - q * q) * Trig.sin(Math.PI * (s - 0.35) / 0.65);
                    oForm = SP_SCAR;
                }
            }
        } else {
            // ---- the sea floor
            // submarine canyons cut into the continental slope, running straight down it (Monterey, Cap Breton)
            if (base < -15 && base > -260 && step <= 16) {
                double reg = Noise.smoothstep(-0.1, 0.3, nz.fbm(150, sCoast ^ 0xCA0L, mx / 80000.0, mz / 80000.0, 2));
                if (reg > 0.02) {
                    l1Grad(mx, mz);
                    double g = hypot(gbx, gbz);
                    if (g > 1e-9) {
                        double v = gully(8, qx, qz, -gbx / g, -gbz / g, 240 * cdet, sCoast ^ 0xCA1L, 0.5);
                        double c = Noise.smoothstep(-0.5, -0.9, v);
                        if (c > 0) e -= c * reg * (14 + 40 * Noise.smoothstep(-20, -140, base)) * Noise.smoothstep(-15, -40, base);
                    }
                }
            }
            // seamounts rising from the deep floor; in warm seas the ones that reached the surface became atolls. Both
            // stand on a broad volcanic cone: steep (about 45 degrees) under the top, flattening out towards the floor
            {
                double cell = 2600 * cdet;
                int ci = Noise.fastFloor(qx / cell), cj = Noise.fastFloor(qz / cell);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    long hh = Hash.hash(sCoast ^ 0x5EAL, ci + di, cj + dj);
                    if (Hash.unit(hh) > 0.22) continue;
                    double px = (ci + di + 0.2 + 0.6 * Hash.unit(Hash.mix(hh))) * cell, pz = (cj + dj + 0.2 + 0.6 * Hash.unit(Hash.mix(hh ^ 1))) * cell;
                    double dist = hypot(qx - px, qz - pz) / cdet;           // blocks
                    if (dist > 1600) continue;
                    double floorC = seamountFloor(hh, px / invWs, pz / invWs);   // depth of the sea at its centre
                    if (floorC > -90) continue;
                    double R = 80 + 140 * Hash.unit(Hash.mix(hh ^ 2));
                    boolean atoll = seaT > 23 && Hash.unit(Hash.mix(hh ^ 3)) < 0.65;
                    double top = atoll ? -1.5 : Math.min(-18, floorC + (60 + 160 * Hash.unit(Hash.mix(hh ^ 4))));
                    double H = top - floorC, rTop = atoll ? 0.78 * R : 0.18 * R, flank = 60 + 2.3 * H;
                    if (dist > (rTop + flank) * 1.45) continue;
                    double cth = (qx - px) / cdet / Math.max(1e-6, dist), sth = (qz - pz) / cdet / Math.max(1e-6, dist);
                    double d = dist / (R * (1 + 0.16 * nz.fbm(152, hh, cth * 2, sth * 2, 2)));
                    double edge = rTop * dist / (d * R);                         // radius of the top in this direction
                    if (dist > edge || !atoll) {
                        // rift ridges and slump hollows: the cone reaches further out in some directions
                        double ridges = 1 + 0.3 * nz.fbm(154, hh ^ 7, cth * 1.7, sth * 1.7, 3);
                        double u = Math.max(0, dist - edge) / (flank * ridges);
                        if (u >= 1) continue;
                        double f = StrictMath.pow(1 - u, 2.3);
                        double rough = 7 * nz.fbm(157, hh ^ 8, qx / (55.0 * cdet), qz / (55.0 * cdet), 3) * Noise.smoothstep(0, 0.12, u) * Noise.smoothstep(1, 0.7, u);
                        double t = base + (top - base) * f + rough;
                        if (atoll) t = Math.min(t, -1.5);
                        if (t > e) e = t;
                    } else {
                        double ring = Math.abs(d - 0.68) / 0.1;
                        double isl = nz.fbm(160, hh ^ 5, qx / (40.0 * cdet), qz / (40.0 * cdet), 2);
                        double pass = nz.fbm(162, hh ^ 6, cth * 3, sth * 3, 2);
                        double t;
                        if (d < 0.58) t = -7 + 2 * isl;                                          // lagoon
                        else t = pass < -0.45 ? -3 : -1.5 + (isl > 0.05 ? 3.2 : 0.6) * (1 - ring * ring);
                        e = Math.max(e, t);
                    }
                    if (atoll && e < 0 && e > -14) oForm = SP_REEF;
                }
            }
            // fringing reefs along warm coasts: a reef flat just under the surface, cut by surge channels
            if (seaT > 22 && base > -26 && e < -1 && e > -18 && oCliff < 0.5) {
                double n = nz.fbm(164, sCoast ^ 0x2EFL, qx / (70.0 * cdet), qz / (70.0 * cdet), 3);
                if (n > -0.15) {
                    double top = -1.5 - 2.5 * (0.5 + 0.5 * nz.fbm(167, sCoast ^ 0x2F0L, qx / (12.0 * cdet), qz / (12.0 * cdet), 2));
                    double chan = Math.abs(nz.fbm(169, sCoast ^ 0x2F1L, qx / (50.0 * cdet), qz / (50.0 * cdet), 2));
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

    /** Depth of the smooth sea floor under a seamount's centre (cached per seamount). */
    private double seamountFloor(long id, double mx, double mz) {
        Float v = seaFloorCache.get(id);
        if (v == null) {
            if (seaFloorCache.size() > 4096) seaFloorCache.clear();
            v = (float) l1Bicubic(mx, mz);
            seaFloorCache.put(id, v);
        }
        return v;
    }
    private final java.util.HashMap<Long, Float> seaFloorCache = new java.util.HashMap<>();

    /**
     * Ice sheets (Antarctica, Greenland): where even the warmest month stays below freezing, snow never melts away and
     * builds an ice cap tens of blocks thick. It buries valleys, rivers and lakes under a smooth, gently rolling
     * surface; higher peaks stick out (nunataks). It thins out over the last degrees and towards the coast.
     * Returns the new ground height; the ice thickness goes to {@link #iceDepth}.
     */
    private double iceSheet(int idx, double mx, double mz, double base, double e) {
        double t = gf[F_TEMP] - Math.max(0, Math.min(base, 120)) * MacroL0.LAPSE_PER_BLOCK;
        double warm = l0.warmestMonth(mx, mz, t);
        if (warm > 2.5) return e;
        double qx = mx * invWs, qz = mz * invWs;
        double f = Noise.smoothstep(1, -3, warm + 1.5 * nz.fbm(171, sLake ^ 0x1CEL, qx / (2600.0 * cdet), qz / (2600.0 * cdet), 3))
                * Noise.smoothstep(1.5, 30, base);
        if (f <= 0.001) return e;
        double top = base + 14 + 34 * Noise.smoothstep(0, -12, warm) + 9 * nz.fbm(174, sLake ^ 0x1CFL, qx / (700.0 * cdet), qz / (700.0 * cdet), 2)
                + 0.8 * nz.fbm(176, sLake ^ 0x1D0L, qx / (34.0 * cdet), qz / (12.0 * cdet), 2);          // wind ridges (sastrugi)
        double d = top - e;
        if (d <= -8) return e;
        d = d > 8 ? d : (d + 8) * (d + 8) / 32;                // smooth contact with the rock that sticks out
        d *= f;
        iceDepth[idx] = (float) d;
        return e + d;
    }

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
                double shelter = nz.fbm(178, sCoast ^ 0x5A1L, mx / 30000.0, mz / 30000.0, 2);
                if (shelter > -0.05) {
                    boolean mangrove = seaT > 22 && hum > 0.45;
                    sp = mangrove ? SP_MANGROVE : SP_MARSH;
                    tf = mangrove ? 1 : 0;
                    // dendritic tidal creeks; mangrove flats also hold sheets of standing water
                    double wq = 30 * nz.fbm(180, sCoast ^ 0x5A3L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2);
                    double creek = Math.abs(nz.fbm(182, sCoast ^ 0x5A2L, (qx + wq * cdet) / (75.0 * cdet), (qz - wq * cdet) / (75.0 * cdet), 3));
                    boolean sheet = mangrove && nz.fbm(185, sCoast ^ 0x5A4L, qx / (22.0 * cdet), qz / (22.0 * cdet), 2) > 0.2;
                    if (creek < 0.045 * Noise.smoothstep(2.4, 0.5, e) || sheet) {
                        e = sheet && creek >= 0.045 ? -0.6 : -1.4;
                        fw = 0; fk = POOL;
                    } else if (e < 0) e = 0;
                }
            }
        }
        if (dry && sp == 0 && base > 1 && (oLand2 == SP_FIELD || oLand2 == SP_PASTURE || oLand2 == SP_ALP_ROCK || oLand2 == SP_DALE_ROCK)) sp = oLand2;      // drained and grazed: no bogs
        if (dry && (sp == 0 || sp == oLand2) && e >= 0 && fk != POOL) {
            // ---- peat bogs: cool, wet, flat lowland hollows - moss, sedge, pools, a few stunted trees
            if (sp == 0 && seaT > -4 && seaT < 13 && hum > 0.58 && sl < 0.05 && e > 3 && e < 260 && oTopo < 0.15
                    && riverDist[idx] > 6) {
                double n = nz.fbm(187, sLake ^ 0xB06L, qx / (520.0 * cdet), qz / (520.0 * cdet), 3)
                        + 0.35 * nz.fbm(190, sLake ^ 0xB08L, qx / (110.0 * cdet), qz / (110.0 * cdet), 2);
                if (n > 0.28 - 0.5 * (hum - 0.58) - 0.15 * Noise.smoothstep(0, -0.4, oTopo)) {
                    sp = SP_BOG;
                    tf = 0.12f;
                    double pool = nz.fbm(192, sLake ^ 0xB07L, qx / (8.0 * cdet), qz / (8.0 * cdet), 2);
                    if (pool > 0.28 && step <= 2) {             // pools sunk one block below the peat surface
                        int y0 = (int) Math.floor(e);
                        fw = y0 - 1; fk = POOL; e = y0 - 2.5;
                    }
                }
            }
            // ---- desert ranges: bare rock, gravel in the wadis and on the fans, orange sand around them
            if (sp == 0 && gf[F_HAJAR] > 0.1) {
                double edge = 0.35 + 0.5 * nz.fbm(345, sErg ^ 0x9E7L, qx / (55.0 * cdet), qz / (55.0 * cdet), 3);
                if (oWadi > 0.5) sp = SP_WADI;
                else if (oHajar > 0.5 || (oMtn > 0.12 && arid > 0.5 && sl > 0.25)) { sp = SP_DESERT_ROCK; tf = Math.min(tf, 0.1f); }
                else if (oFan > edge + 0.15) { sp = SP_FAN; tf = Math.min(tf, 0.4f); }
                else if (gf[F_HAJAR] > edge && oSandy > 0.3) sp = SP_ORANGE_DUNE;
            }
            // ---- countries: fields, moor, red sand; the woods between them keep the surface of their biome
            if (sp == 0 && base > 1 && oLand2 != 0) sp = oLand2;
            if (base > 1 && oWoods < 1) tf = Math.min(tf, (float) (riverDist[idx] < 16 && oLand2 != SP_RED_PLAIN && oLand2 != SP_RED_ROCK ? Math.max(0.3, oWoods) : oWoods));
            // ---- wadis: the floors of desert valleys are dry sand and gravel beds
            if (sp == 0 && arid > 0.55 && drAxis > 0.88 && seaT > 8) sp = SP_WADI;
            // ---- desert pavement (reg/serir): wind-swept gravel plains between the sand seas
            if (sp == 0 && arid > 0.62 && seaT > 10 && oSandy < 0.35 && sl < 0.12
                    && nz.fbm(194, sErg ^ 0x9E6L, qx / (900.0 * cdet), qz / (900.0 * cdet), 2) > -0.35) sp = SP_PAVEMENT;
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
                        double ang = Math.PI * Hash.unit(Hash.mix(hh ^ 4)), ca = Trig.cos(ang), sa = Trig.sin(ang);
                        double ux = qx - px, uz = qz - pz;
                        double a = (ux * ca + uz * sa) / (R * el), b = (-ux * sa + uz * ca) / R;
                        double d = Math.sqrt(a * a + b * b) + 0.35 * nz.fbm(196, hh, qx / (45.0 * cdet), qz / (45.0 * cdet), 3);
                        if (d >= 1) continue;
                        if (nz.fbm(199, hh ^ 9, qx / (30.0 * cdet), qz / (30.0 * cdet), 2) > 0.5) continue; // unburnt islands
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
                    double d = hypot((qx - px) / 1.6, qz - pz) / R + 0.3 * nz.fbm(201, hh, qx / (25.0 * cdet), qz / (25.0 * cdet), 2);
                    if (d >= 1) continue;
                    sp = SP_WINDTHROW;
                    tf = 0.3f;
                    break;
                }
            }
            // ---- avalanche tracks: treeless strips down the couloirs of snowy forested mountain slopes
            if (sp == 0 && e > 100 && tAlt > -1 && tAlt < 8 && hum > 0.35 && sl > 0.22 && sl < 2.2 && step <= 8) {
                double gl = Math.sqrt(gradX * gradX + gradZ * gradZ);
                double mask = nz.fbm(203, sGorge ^ 0xA7BL, qx / (650.0 * cdet), qz / (650.0 * cdet), 2);
                if (gl > 1e-9 && mask > -0.05) {
                    double v = gully(9, qx, qz, -gradX / gl, -gradZ / gl, 55 * cdet, sGorge ^ 0xA7AL, 0.5);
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
                    && nz.fbm(205, sCoast ^ 0x6E1L, qx / (220.0 * cdet), qz / (220.0 * cdet), 2) > -0.1) sp = SP_KELP;
            else if (seaT > 12 && wd > 1 && wd < 12
                    && nz.fbm(207, sCoast ^ 0x6E2L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2) > 0.0) sp = SP_SEAGRASS;
        }
        if (sp == SP_SCAR || sp == SP_TOR || sp == SP_INSELBERG || sp == SP_LAVAFLOW || sp == SP_OBSIDIAN || sp == SP_YARDANG || sp == SP_HORN || sp == SP_CRAG) tf = 0;
        // climatic treeline (warmest month ~10 degC): shared by real chunks (tree mixin) and LODs
        if (tf > 0) tf *= (float) model.l0.treeline(mx, mz, tAlt);
        if (sp == 0 && fk == RIVER && (oLand2 == SP_MOOR || oLand2 == SP_GLEN_ROCK || oLand2 == SP_RED_PLAIN || oLand2 == SP_RED_ROCK)) sp = oLand2;       // the bed: cobbles, red sand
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
        double wx = 140 * cdet * nz.fbm(209, sMesa ^ 0x5L, qx / wl, qz / wl, 2), wz = 140 * cdet * nz.fbm(211, sMesa ^ 0x6L, qx / wl, qz / wl, 2);
        double T = nz.fbm(213, sMesa ^ 0x1L, (qx + wx) / (1000.0 * cdet), (qz + wz) / (1000.0 * cdet), 4)
                + 0.08 * nz.fbm(217, sMesa ^ 0x7L, qx / (90.0 * cdet), qz / (90.0 * cdet), 2);     // ragged rims
        double t0 = 0.02 + 0.26 * (0.5 + 0.5 * nz.fbm(219, sMesa ^ 0x2L, qx / 20000.0, qz / 20000.0, 2)); // plateau .. lone buttes
        double capH = 55 + 55 * (0.5 + 0.5 * nz.fbm(221, sMesa ^ 0x3L, qx / 15000.0, qz / 15000.0, 2));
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
        lx += 160 * nz.fbm(223, sErg ^ 0x9L, qx / (2500.0 * cdet), qz / (2500.0 * cdet), 3);
        lz += 160 * nz.fbm(226, sErg ^ 0xAL, qx / (2500.0 * cdet), qz / (2500.0 * cdet), 3);
        double wx = Trig.cos(ang), wz = Trig.sin(ang);
        double u = lx * wx + lz * wz, v = -lx * wz + lz * wx;                                 // u = downwind
        double size = 0.5 + 0.5 * nz.fbm(229, sErg ^ 0x2L, qx / 20000.0, qz / 20000.0, 2);  // small dunes .. big draa
        double dens = 0.45 + 0.5 * Noise.smoothstep(-0.3, 0.3, nz.fbm(231, sErg ^ 0x8L, qx / 9000.0, qz / 9000.0, 2));
        double h = 0;
        // megadunes: broad soft-crested ridges across the wind
        h += (4 + 14 * size) * nz.ridgedSoft(233, sErg ^ 0x3L, u / 1400.0, v / 3200.0, 2, 0.25);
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
        double rugged = Noise.smoothstep(-0.25, 0.35, nz.fbm(235, sCoast, mx / 45000.0, mz / 45000.0, 2));
        // fractal warp (blocks): headlands/gulfs, bays, coves, rocky inlets; smaller octaves mainly on rugged coasts
        double gulfs = Noise.smoothstep(-0.1, 0.45, nz.fbm(237, sCoast ^ 0x9L, mx / 90000.0, mz / 90000.0, 2)); // fjord/ria coasts
        double[] amp = coastAmp, wl = COAST_WL;
        amp[0] = (900 + 2600 * gulfs) * 2; amp[1] = (330 + 400 * rugged) * 2; amp[2] = (50 + 130 * rugged) * 2; amp[3] = (8 + 30 * rugged) * 2;
        double wx = 0, wz = 0;
        for (int o = 0; o < 4; o++) {
            wx += amp[o] * nz.fbm(239 + 2 * o, sCoast ^ (0x11L + o), qx / (wl[o] * cdet), qz / (wl[o] * cdet), 2);
            wz += amp[o] * nz.fbm(247 + 2 * o, sCoast ^ (0x21L + o), qx / (wl[o] * cdet), qz / (wl[o] * cdet), 2);
        }
        // warp through the global macro field (cheap, any distance), keeping the local L1 detail of b0
        double bw = b0 + l0.elevation(mx + wx * hs * near, mz + wz * hs * near) - l0.elevation(mx, mz);
        // islets / skerries off rugged coasts
        bw += rugged * near * 4 * nz.fbm(255, sCoast ^ 0x7L, qx / (60.0 * cdet), qz / (60.0 * cdet), 2);
        return bw;
    }

    private final double[] l0Two = new double[2];
    private static final double[] COAST_WL = {4200, 1300, 380, 90};
    private final double[] coastAmp = new double[4];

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
        l0.elevations(mx, mz + h, mz - h, l0Two);
        gbz = (l0Two[0] - l0Two[1]) / (2 * h);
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
        double alp = Noise.smoothstep(130, 420, base);  // inside ranges the alpine valley system takes over the ordinary valleys
        boolean onLand = landH > 0;                      // hills and valleys end at the shore: not worked out under the sea
        double hx = mx, hz = mz;
        if (onLand) {
            hx = mx + 600 * nz.fbm(257, sWarp, mx / 3500.0, mz / 3500.0, 2);
            hz = mz + 600 * nz.fbm(259, sWarp ^ 0x55L, mx / 3500.0, mz / 3500.0, 2);
        }
        double amp = (10 + 42 * hillReg + 55 * flank + 34 * arc * (1 - mtn) + 18 * hard)
                * (1 - 0.88 * graben) * (1 - 0.75 * basin) * (1 - 0.65 * karst) * (0.35 + 0.65 * relPot);
        double round = Noise.clamp(0.35 + 0.5 * hum + 0.4 * age - 0.6 * arid + 0.3 * frost, 0, 1);
        double hills = 0;
        if (onLand && amp > 0.5) {
            double er = nz.erodedFbm(261, sHill2, hx / 430.0, hz / 430.0, 5, 0.9 + 1.5 * round);
            double ridge = nz.ridgedSoft(266, sHill2 ^ 0x77L, hx / 520.0, hz / 520.0, 4, 0.08) * 2 - 0.9;
            hills = 0.75 * amp * (round * er + (1 - round) * (0.55 * er + 0.45 * ridge));
            double massif = nz.erodedFbm(270, sHill ^ 0xABL, hx / 1700.0, hz / 1700.0, 4, 0.8);
            hills += amp * 0.85 * massif;
            hills *= 1 - 0.75 * mtn; // inside ranges the ridges and gullies define the form
        }

        // ---- 2. valley network (dry valleys / gullies / karst canyons), three scales
        double depth1 = (8 + 0.6 * amp + 34 * karst * relPot) * (0.6 + 0.5 * age + 0.3 * hum) * (0.5 + 0.5 * erosion) * landH;
        double uShape = Noise.clamp(0.25 + 0.6 * age + frost, 0, 1);
        double valleys = 0;
        if (onLand && alp < 1) {
            double vw = 300 * nz.fbm(274, sValW, mx / 2400.0, mz / 2400.0, 2);
            double c1 = crease(Math.abs(nz.fbm(276, sVal1, (hx + vw) / 1800.0, (hz - vw) / 1800.0, 3)), 0.10 + 0.05 * uShape, uShape, karst);
            double c2 = crease(Math.abs(nz.fbm(279, sVal2, (mx - vw) / 620.0, (mz + vw) / 620.0, 3)), 0.13, uShape * 0.6, karst);
            double c3 = basin < 1 ? crease(Math.abs(nz.fbm(282, sVal2 ^ 0x3L, (hx + vw) / 230.0, (hz + vw) / 230.0, 2)), 0.16, 0, karst * 0.5) : 0;
            // valleys deepen and fade along their length (heads, confluences), so they read as a drainage net
            if (c1 != 0) {
                double m1 = Noise.smoothstep(-0.45, 0.35, nz.fbm(284, sValW ^ 0x11L, mx / 3500.0, mz / 3500.0, 2));
                valleys = depth1 * (0.35 + 0.65 * m1) * c1;
            }
            if (c2 != 0 || c3 != 0) {
                double m2 = Noise.smoothstep(-0.35, 0.45, nz.fbm(286, sValW ^ 0x22L, mx / 1300.0, mz / 1300.0, 2));
                valleys = valleys + 0.45 * depth1 * m2 * c2 * (0.45 + 0.55 * hillReg)
                        + 0.16 * depth1 * m2 * c3 * (0.3 + 0.7 * hillReg) * (1 - basin);
            }
        }
        // ---- 3. player-scale undulation: smooth, a few blocks
        double small = (1.2 + 2.6 * hillReg + 1.4 * arc + 1.2 * hard) * (1 - 0.5 * graben) * (1 - 0.4 * basin);
        double microV = micro && land > 0 ? small * nz.fbm(288, sSmall, mx / (85.0 * cdet), mz / (85.0 * cdet), 3) + 0.7 * nz.fbm(291, sMicro, mx / (26.0 * cdet), mz / (26.0 * cdet), 2) : 0;

        // ---- 4. broad rolling + basins
        double broad = (2 + 0.025 * Math.max(0, base)) * nz.fbm(293, sDetail, mx / 700.0, mz / 700.0, 3) * (1 - 0.6 * graben);

        valleys *= 1 - alp;
        valleys *= 0.3 + 0.7 * karst;   // ordinary valleys come from the drainage network now; karst canyons stay
        double d = (broad + hills * landH - valleys + (micro ? microV * land : 0));
        dbg[0] = amp; dbg[1] = hills; dbg[2] = valleys; dbg[3] = microV; dbg[4] = broad; dbg[5] = hillReg; dbg[6] = relPot; dbg[7] = basin; dbg[8] = karst;

        // ---- 5. mountains: a valley system first, then the massifs between the valleys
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
            l0Grad(px + hh, pz); double ax = gbx, az = gbz, an = hypot(ax, az) + 1e-12;
            l0Grad(px - hh, pz); double bx = gbx, bz = gbz, bn = hypot(bx, bz) + 1e-12;
            l0Grad(px, pz + hh); double cx = gbx, cz = gbz, cn = hypot(cx, cz) + 1e-12;
            l0Grad(px, pz - hh); double ex = gbx, ez = gbz, en = hypot(ex, ez) + 1e-12;
            gbx = (ax + bx + cx + ex) * 0.25; gbz = (az + bz + cz + ez) * 0.25;
            double gl = Math.sqrt(gbx * gbx + gbz * gbz);
            double rot = Math.max(hypot(ax / an - bx / bn, az / an - bz / bn), hypot(cx / cn - ex / en, cz / cn - ez / en));
            double div = (ax / an - bx / bn) + (cz / cn - ez / en);    // > 0: uphill vectors diverge = trough axis
            double fadeDir = Noise.smoothstep(1.6, 0.3, rot) * Noise.smoothstep(0.015, 0.06, gl * hs);
            double vness = Noise.smoothstep(-0.4, 0.9, div);
            double relief0 = alp * Math.min(330, 0.55 * (base - 80));
            // where the pattern is faded out: a flat trunk-valley floor in troughs; on crests and broad summit
            // areas isotropic ridges (aretes and cirque-notched summits) so high ground never becomes a smooth dome
            double mf = 0.5 + 0.5 * nz.fbm(296, sRidge ^ 0x5L, mx / 7000.0, mz / 7000.0, 3);
            massR = 0.35 + 0.9 * mf * mf;          // massif hierarchy: some groups stand far above their neighbours
            double crestR = nz.ridgedSoft(299, sRidge ^ 0xCL, mx / 1500.0, mz / 1500.0, 3, 0.05);
            double still = relief0 * (-0.55 * 0.8 * vness + (1 - vness) * 0.75 * (crestR - 0.45) * (0.55 + 0.45 * massR));
            if (gl > 1e-7 && fadeDir > 0) {
                double ux = gbx / gl, uz = gbz / gl;
                double glac = Noise.smoothstep(19, 11, seaT) * (0.4 + 0.6 * Noise.smoothstep(0.15, 0.45, hum));
                double relief = alp * Math.min(330, 0.55 * (base - 80));
                // massif hierarchy: a few groups stand far above their neighbours (Bernese Oberland, Mont Blanc)
                double v = gully(10, mx, mz, ux, uz, 950.0 * cdet, sRidge ^ 0x9L, 0.7);
                double t = 0.5 + 0.5 * v;
                double fl = 0.14 + 0.2 * glac;                                    // floor width share
                double sv = Noise.clamp((t - fl) / (1 - fl), 0, 1);
                // U walls when glaciated (concave, steep near the crest), smoother V where warm; crests rounded
                // slightly so the skyline is a set of summits, not a saw blade
                double prof = sv <= 1 ? Noise.powUnit(sv, 1.2 + 0.5 * glac) : StrictMath.pow(sv, 1.2 + 0.5 * glac);
                prof = prof * (1 - 0.25 * Noise.smoothstep(0.85, 1.0, sv) * (1 - sv) * 4);
                double va2 = gully(11, mx, mz, ux, uz, 400.0 * cdet, sRidge ^ 0xAL, 0.7);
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
            double mwx = 900 * nz.fbm(302, sWarp ^ 0x77L, mx / 6000.0, mz / 6000.0, 2), mwz = 900 * nz.fbm(304, sWarp ^ 0x78L, mx / 6000.0, mz / 6000.0, 2);
            double er = nz.erodedFbm(306, sRidge, mx / 2600.0, mz / 2600.0, 5, 1.2);
            double rg = nz.ridgedSoft(311, sRidge ^ 0x1L, (mx + mwx) / 2200.0, (mz + mwz) / 2200.0, 3, 0.06);
            double rg2 = nz.ridgedSoft(314, sRidge ^ 0x2L, (mx + mwx) / 800.0, (mz + mwz) / 800.0, 3, 0.08);
            d += mtn * (45.0 * er + 130.0 * (rg - 0.4) * massR + 30.0 * rg2 * rg) * (1 - 0.3 * age) * (0.25 + 0.75 * floorS);
        }
        double scale = 0.75 * amp + 0.85 * amp + 0.6 * (8 + 0.6 * amp) + 6;
        oTopo = Noise.clamp((hills * landH - valleys) / scale * 1.6, -1, 1);
        if (mtn > 0 && micro) oTopo = Noise.clamp(oTopo * (1 - mtn) + mtn * (nz.ridged(317, sRidge ^ 0x1L, mx / 2200.0, mz / 2200.0, 3) * 2 - 1), -1, 1);
        oArid = arid; oKarst = karst; oHard = hard; oMtn = mtn; oGraben = graben; oLand = land; oArc = arc; oAge = age; oHum = hum; oRound = round;
        return d;
    }

    /**
     * Phasor stripe noise aligned with the downhill direction (u): stripes run downhill, so the result reads as
     * gullies and spurs. Each cell of size L contributes cos/sin of a phase varying across the slope; summing the
     * phasors and normalising keeps full contrast while letting stripes bend and branch between cells. ~[-1,1].
     */
    private double gully(int slot, double mx, double mz, double ux, double uz, double L, long seed, double hard) {
        double px = -uz, pz = ux, invL = 1 / L;
        int ci = Noise.fastFloor(mx / L), cj = Noise.fastFloor(mz / L);
        double[] g = gulP[slot];
        if (gulI[slot] != ci || gulJ[slot] != cj || gulS[slot] != seed || gulL[slot] != L) {    // another cell: its nine points and phases
            gulI[slot] = ci; gulJ[slot] = cj; gulS[slot] = seed; gulL[slot] = L;
            for (int dj = -1, o = 0; dj <= 1; dj++) for (int di = -1; di <= 1; di++, o += 3) {
                int i = ci + di, j = cj + dj;
                long h = Hash.hash(seed, i, j);
                g[o] = (i + 0.5 + 0.4 * Hash.signed(h)) * L;
                g[o + 1] = (j + 0.5 + 0.4 * Hash.signed(Hash.mix(h))) * L;
                g[o + 2] = Hash.unit(Hash.mix(h ^ 0x9L));
            }
        }
        double c = 0, s = 0, ws = 0;
        for (int o = 0; o < 27; o += 3) {
            double dx = mx - g[o], dz = mz - g[o + 1];
            double r2 = (dx * dx + dz * dz) / (L * L);
            if (r2 >= 2.25) continue;
            double w = 1 - r2 / 2.25; w = w * w * w;
            double th = (dx * px + dz * pz) * invL + g[o + 2];          // phase in turns
            c += w * Noise.cosTurn(th);
            s += w * Noise.sinTurn(th);
            ws += w;
        }
        double mag = Math.sqrt(c * c + s * s);
        if (ws < 1e-9) return 0;
        // normalise for contrast, but never by less than a share of the total weight: where stripes from different
        // cells cancel, the result fades smoothly instead of flipping (no phase-dislocation steps)
        double v = c / Math.max(mag, 0.45 * ws);
        // gullies narrower and deeper than the rounded spurs between them
        return v > 0 ? v * (0.6 + 0.3 * hard) : -Noise.powUnit(-v, 0.65 + 0.3 * (1 - hard));
    }

    /** The points of the last cell of every place in the code that asks for gullies (see {@link #gully}). */
    private static final int GULLIES = 12;
    private final int[] gulI = new int[GULLIES], gulJ = new int[GULLIES];
    private final long[] gulS = new long[GULLIES];
    private final double[] gulL = new double[GULLIES];
    private final double[][] gulP = new double[GULLIES][27];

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
