package com.geoforge.core.sim;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.math.Hash;
import com.geoforge.core.math.Noise;
import com.geoforge.core.model.MacroL0;

import java.util.function.IntConsumer;
import java.util.stream.IntStream;

/**
 * L0 macro simulation: plates -> crust/uplift -> stream-power erosion -> sea level -> climate -> datum/provinces.
 * Deterministic: per-cell work may run in parallel (each cell written by exactly one task, no reductions);
 * all order-dependent steps run sequentially.
 */
public final class L0Sim {
    public interface Progress { void update(String stage, double fraction); }

    public static final Progress SILENT = (s, f) -> {};

    private final GeoSettings s;
    private final int cs, w, h, n;
    private final double kmPerCell;
    private final Progress progress;
    private final long seed;

    // working layers
    float[] elev;       // blocks relative to sea level
    float[] uplift;     // positive tectonic uplift (blocks)
    float[] crustC;     // continental crust 0..1
    short[] plateId;
    float[] bdist;      // distance to nearest plate boundary (blocks)
    float[] arcF, riftF, cratonF, geoF;
    float[] tSea, humid, precip;
    Plate[] plates;

    static final class Plate {
        double cx, cz, weight, vx, vz, age;
        boolean continental;
        int parent = -1;     // minor plates: index of the major plate they sit on
        double bias;         // additive distance bias (minor plates): smaller cells with hyperbolic, not circular, edges
        long area;
        boolean odd;         // small plates: of the other type than what surrounds it (an ocean basin in a continent, a fragment in an ocean)
    }

    public L0Sim(GeoSettings s, int cellSize, Progress progress) {
        this.s = s;
        this.cs = cellSize;
        this.w = (s.mapWidth() + cellSize - 1) / cellSize;
        this.h = (s.mapHeight() + cellSize - 1) / cellSize;
        this.n = w * h;
        this.kmPerCell = cellSize * 8.0 / 1000.0;
        this.progress = progress == null ? SILENT : progress;
        this.seed = s.seed();
    }

    private static void par(int count, IntConsumer body) {
        IntStream.range(0, count).parallel().forEach(body);
    }

    private double cx(int i) { return (i + 0.5) * cs; }
    private double cz(int j) { return (j + 0.5) * cs; }

    public MacroL0 run() {
        progress.update("plates", 0.0);
        plates();
        progress.update("crust & uplift", 0.15);
        crustAndUplift();
        progress.update("hotspots", 0.25);
        hotspotsAndOldRanges();
        progress.update("erosion", 0.30);
        erode();
        progress.update("climate", 0.80);
        climate();
        progress.update("provinces", 0.95);
        MacroL0 out = pack();
        progress.update("done", 1.0);
        return out;
    }

    // ------------------------------------------------------------------ plates
    private void plates() {
        int np = Math.max(4, Math.min(30, s.plateCount()));   // majors; 2x minors and 4x microplates come on top
        Hash.Rng rng = new Hash.Rng(Hash.hash(seed, 0x91A7E5L));
        plates = new Plate[np];
        double W = s.mapWidth(), H = s.mapHeight();
        for (int p = 0; p < np; p++) {
            // best-candidate sampling for even-ish distribution
            double bx = 0, bz = 0, best = -1;
            for (int c = 0; c < 12; c++) {
                double x = rng.range(0.02, 0.98) * W, z = rng.range(0.04, 0.96) * H;
                double md = Double.MAX_VALUE;
                for (int q = 0; q < p; q++) {
                    double dx = x - plates[q].cx, dz = z - plates[q].cz;
                    md = Math.min(md, dx * dx + dz * dz);
                }
                if (md > best) { best = md; bx = x; bz = z; }
            }
            Plate pl = new Plate();
            pl.cx = bx; pl.cz = bz;
            pl.weight = rng.range(0.70, 1.35);
            double a = rng.nextDouble() * 2 * StrictMath.PI;
            double sp = rng.range(0.3, 1.0);
            pl.vx = StrictMath.cos(a) * sp; pl.vz = StrictMath.sin(a) * sp;
            pl.age = rng.nextDouble();
            plates[p] = pl;
        }
        // like Earth (7 majors, ~10 minors, dozens of microplates): 2x minor plates and 4x microplates, smaller cells cut
        // out of the majors by an additive distance bias (hyperbolic, not circular, edges)
        int nMinor = 2 * np, nMicro = 4 * np;
        Plate[] all = java.util.Arrays.copyOf(plates, np + nMinor + nMicro);
        for (int q = 0; q < nMinor + nMicro; q++) {
            Plate pl = new Plate();
            pl.cx = rng.range(0.02, 0.98) * W; pl.cz = rng.range(0.05, 0.95) * H;
            if (q < nMinor) { pl.weight = 1.0; pl.bias = rng.range(0.18, 0.32) * Math.sqrt(W * H / np); }
            else { pl.weight = rng.range(0.1, 0.2); pl.bias = 0; }        // microplates: small, roundish cells
            pl.age = rng.nextDouble();
            all[np + q] = pl;
        }
        majors = np;
        minors = np + nMinor;
        plates = all;
        final double spacing = Math.sqrt(W * H / np);
        final double wl = 0.35 * spacing, wa = 0.12 * spacing;
        final long sw1 = Hash.hash(seed, 0xA1L), sw2 = Hash.hash(seed, 0xA2L);
        plateId = new short[n];
        bdist = new float[n];
        final short[] nbId = new short[n];
        final double[] inv = new double[plates.length];                          // a shade below 1 / weight: for a lower bound of the distance
        for (int p = 0; p < plates.length; p++) inv[p] = (1 - 1e-12) / plates[p].weight;
        par(h, j -> {
            Noise.Cells cells = new Noise.Cells(10);
            double z = cz(j);
            for (int i = 0; i < w; i++) {
                double x = cx(i);
                double wx = x + wa * cells.fbm(0, sw1, x / wl, z / wl, 5);
                double wz = z + wa * cells.fbm(5, sw2, x / wl, z / wl, 5);
                double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
                int p1 = 0, p2 = 0;
                for (int p = 0; p < plates.length; p++) {
                    Plate pl = plates[p];
                    double dx = wx - pl.cx, dz = wz - pl.cz;
                    if (Math.max(Math.abs(dx), Math.abs(dz)) * inv[p] + pl.bias > d2 + 1e-6 * Math.abs(d2)) continue;          // no nearer than the two found
                    double d = Math.sqrt(dx * dx + dz * dz) / pl.weight + pl.bias;
                    if (d < d1) { d2 = d1; p2 = p1; d1 = d; p1 = p; }
                    else if (d < d2) { d2 = d; p2 = p; }
                }
                int k = j * w + i;
                plateId[k] = (short) p1;
                nbId[k] = (short) p2;
                double wavg = 0.5 * (plates[p1].weight + plates[p2].weight);
                bdist[k] = (float) ((d2 - d1) * 0.5 * wavg);
            }
        });
        for (int q = majors; q < plates.length; q++) {
            Plate pl = plates[q];
            double bd = Double.MAX_VALUE;
            for (int p = 0; p < majors; p++) {
                double dx = pl.cx - plates[p].cx, dz = pl.cz - plates[p].cz;
                double d = Math.sqrt(dx * dx + dz * dz) / plates[p].weight;
                if (d < bd) { bd = d; pl.parent = p; }
            }
            Plate par = plates[pl.parent];
            double a = rng.nextDouble() * 2 * StrictMath.PI, sp = rng.range(0.25, 0.7);
            pl.vx = par.vx + StrictMath.cos(a) * sp; pl.vz = par.vz + StrictMath.sin(a) * sp;
        }
        for (int k = 0; k < n; k++) plates[plateId[k]].area++;
        // a plate is continental when a continent covers a good part of it
        continents = new Continents(seed, W, H, s.landFraction(), s.effectivePolarLayout());
        double[] tmp = new double[continents.count()];
        int[] seen = new int[plates.length], dry = new int[plates.length];
        for (int j = 0; j < h; j += 4) for (int i = 0; i < w; i += 4) {
            int p = plateId[j * w + i];
            seen[p]++;
            if (continents.at(cx(i), cz(j), featureScale(), tmp) > 0) dry[p]++;
        }
        for (int p = 0; p < plates.length; p++) plates[p].continental = dry[p] > 0.3 * seen[p];
        // microplates are not just slices of their parent: some are continental fragments in an ocean (Madagascar, New
        // Zealand, the terranes accreted to North America), some oceanic basins inside a continent (back-arc and marginal seas)
        for (int q = np; q < plates.length; q++) {
            boolean pc = plates[q].continental;
            double u = Hash.unit(Hash.hash(seed ^ 0xC5L, q));
            plates[q].continental = q < minors ? (pc ? u > 0.12 : u < 0.2) : (pc ? u > 0.3 : u < 0.3);
            plates[q].odd = plates[q].continental != pc;
        }
        this.nb = nbId;
    }

    private int majors, minors;
    private Continents continents;

    private short[] nb;

    // ------------------------------------------------------------------ crust + boundary uplift
    private void crustAndUplift() {
        crustC = new float[n];
        uplift = new float[n];
        elev = new float[n];
        arcF = new float[n];
        riftF = new float[n];
        // the size of continental features is a property of the planet, not of the plate count (Earth's coasts are not
        // smoother for having only 7 major plates): the scale of a 24-plate world
        final double spacing = featureScale();
        final long sc = Hash.hash(seed, 0xC1L), sseg = Hash.hash(seed, 0xC2L), srel = Hash.hash(seed, 0xC3L);
        final int polar = s.effectivePolarLayout();
        final double polarN = (polar == 1 || polar == 3) ? 1 : -1; // north cap: +1 land, -1 ocean
        final double polarS = (polar == 0 || polar == 3) ? 1 : -1;
        final double mh = s.mountainHeight();
        final long swid = Hash.hash(seed, 0xC4L), scw = Hash.hash(seed, 0xC6L), srag = Hash.hash(seed, 0xC9L), sfree = Hash.hash(seed, 0xC7L), sarc = Hash.hash(seed, 0xC8L), spole = Hash.hash(seed, 0xCAL);
        // pass 1: the crust field; its threshold is set so that continental crust covers ~1.15x the land share - the
        // lowest platforms then lie under shallow seas, as about a quarter of Earth's continental crust does
        final float[] rawA = new float[n], freeA = new float[n], capA = new float[n];
        // the pull of each plate's type (continental up, oceanic down), blurred over a few hundred km so coasts never
        // follow a plate border
        final float[] pull = new float[n];
        for (int k = 0; k < n; k++) pull[k] = (float) plateBias(plateId[k]);
        int pr = Math.max(1, (int) Math.round(0.22 * spacing / cs));
        boxBlur(pull, pr); boxBlur(pull, pr);
        par(h, j -> {
            Noise.Cells cells = new Noise.Cells(42);
            double[] tmp = new double[continents.count()];
            double z = cz(j);
            double lat = 90.0 - 180.0 * z / s.mapHeight();
            for (int i = 0; i < w; i++) {
                double x = cx(i);
                int k = j * w + i;
                Plate p1 = plates[plateId[k]];
                // continents: stretched and torn by two levels of domain warp (no round blobs), with energy at the scale of
                // peninsulas, gulfs and inland seas, a tectonic grain (long capes, island strings) and the plates' own type
                double wx1 = 0.4 * spacing * cells.fbm(0, scw, x / (1.5 * spacing), z / (1.5 * spacing), 3);
                double wz1 = 0.4 * spacing * cells.fbm(3, scw ^ 0x1L, x / (1.5 * spacing), z / (1.5 * spacing), 3);
                double xa = x + wx1, za = z + wz1;
                // raggedness varies by region: compact continents (Africa, Australia) and torn ones (Europe, Indonesia)
                double rg = Noise.smoothstep(-0.35, 0.35, cells.fbm(6, srag, x / (2.2 * spacing), z / (2.2 * spacing), 2));
                double wa2 = (0.03 + 0.13 * rg) * spacing;
                double xb = xa + wa2 * cells.fbm(8, scw ^ 0x2L, xa / (0.4 * spacing), za / (0.4 * spacing), 3);
                double zb = za + wa2 * cells.fbm(11, scw ^ 0x3L, xa / (0.4 * spacing), za / (0.4 * spacing), 3);
                // the plate's own type pulls the crust up or down, fading towards its edges (coasts follow the noise, never the
                // outline of a plate cell)
                // which plates carry continents sets the big picture (a few large landmasses, open oceans); towards a border
                // the pull blends with the neighbour's, so two continental plates join and a fragment's outline never shows
                double bias = pull[k];
                double raw = 0.5 + bias + 0.9 * continents.at(xb, zb, spacing, tmp)
                        + 0.2 * cells.fbm(14, sc, xb / (1.1 * spacing), zb / (1.1 * spacing), 4)
                        + (0.14 + 0.28 * rg) * cells.fbm(18, sc + 2, xb / (0.32 * spacing), zb / (0.32 * spacing), 4)
                        + (0.06 + 0.12 * rg) * cells.fbm(22, sc + 1, xb / (0.09 * spacing), zb / (0.09 * spacing), 4)
                        + (0.04 + 0.08 * rg) * (cells.ridged(26, sc + 3, xb / (0.2 * spacing), zb / (0.2 * spacing), 3) - 0.5);
                // the map's east and west edges are open ocean: land tapers off into it instead of being cut by the edge
                double ex = Math.min(x, s.mapWidth() - x) / s.mapWidth()
                        + 0.09 * cells.fbm(29, scw ^ 0xED6EL, x / (0.5 * spacing), z / (0.5 * spacing), 3);   // a ragged, not straight, margin
                // a gentle pull over a wide band: the coast near the edge comes from the continents' own noise, not from a line
                raw -= 0.7 * Noise.smoothstep(0.09, 0.0, ex);
                // the poles: a continent of its own behind a ring of sea (Antarctica), or open ocean; ragged, never along a parallel
                double al = Math.abs(lat);
                if (al > 45) {
                    double pl = al + 16 * cells.fbm(35, spole, x / (1.1 * spacing), lat > 0 ? 0.5 : 9.5, 3)
                            + 9 * cells.fbm(38, spole ^ 0x1L, xb / (0.3 * spacing), zb / (0.3 * spacing), 4);
                    if ((lat > 0 ? polarN : polarS) > 0) {
                        double cap = Noise.smoothstep(68, 75, pl);
                        capA[k] = (float) cap;
                        raw = Noise.lerp(raw - 0.6 * Noise.smoothstep(54, 68, pl), 0.95 + 0.35 * (raw - 0.5), cap);
                    } else raw -= 0.7 * Noise.smoothstep(70, 82, pl);
                }
                rawA[k] = (float) raw;
                // freeboard: continental crust does not all stand above the sea - low platforms are flooded as shallow seas
                // (Hudson Bay, the Baltic, the North Sea, the Sunda shelf)
                freeA[k] = (float) cells.fbm(32, sfree, xb / (0.45 * spacing), zb / (0.45 * spacing), 3);
            }
        });
        final float crustT = percentileLevel(java.util.Arrays.copyOfRange(rawA, h / 8 * w, (h - h / 8) * w), Math.min(0.95, s.landFraction() * 1.18));
        par(h, j -> {
            Noise.Cells cells = new Noise.Cells(17);
            double z = cz(j);
            double lat = 90.0 - 180.0 * z / s.mapHeight();
            for (int i = 0; i < w; i++) {
                double x = cx(i);
                int k = j * w + i;
                Plate p1 = plates[plateId[k]], p2 = plates[nb[k]];
                // continental crust field
                double c = Noise.smoothstep(crustT - 0.05, crustT + 0.05, rawA[k]);
                // freeboard rises inland: the shelf seas lie along the margins (North Sea, Sunda shelf), inland seas are
                // rarer (Hudson Bay, the Baltic) where the platform dips
                double free = 18 + 120 * Noise.smoothstep(0.0, 0.12, rawA[k] - crustT) + 22 * freeA[k] + 160 * capA[k];   // a polar continent carries its ice: high and closed
                crustC[k] = (float) c;
                double base = Noise.lerp(-560.0, free, c);
                base += c * 70.0 * cells.fbm(0, srel, x / (0.18 * spacing), z / (0.18 * spacing), 5);
                // boundary interaction
                double dkm = bdist[k] * 0.008;
                // orogen width along strike: narrow sharp ranges (Pyrenees) .. broad ones with internal valleys (Alps)
                double wv = 0.6 + 0.8 * Noise.smoothstep(-0.45, 0.45, cells.fbm(5, swid, x / (0.22 * spacing), z / (0.22 * spacing), 3));
                double nx = p2.cx - p1.cx, nz = p2.cz - p1.cz;
                double nl = Math.sqrt(nx * nx + nz * nz);
                if (nl > 0) { nx /= nl; nz /= nl; }
                double dvx = p1.vx - p2.vx, dvz = p1.vz - p2.vz;
                double conv = dvx * nx + dvz * nz;
                double shear = Math.abs(dvx * nz - dvz * nx);
                double seg = 0.55 + 0.45 * cells.fbm(8, sseg, x / (0.10 * spacing), z / (0.10 * spacing), 4);
                seg = Math.max(0.15, seg);
                boolean c1 = p1.continental, c2 = p2.continental;
                double u = 0, up = 0, arc = 0, rift = 0;
                if (conv > 0.05) {
                    double cv = Math.min(1.5, conv);
                    // ranges build up the same whether plates meet fast or slow (their height is set by the crust, not by the
                    // speed): a moderate collision makes a full range
                    double cvF = 1.15 * Noise.smoothstep(0.05, 0.55, conv);
                    if (c1 && c2) {
                        // collision orogen (Alps, Himalaya): a high core with steep fronts (super-Gaussian, so the
                        // range rises out of its foreland instead of a long taper), steeper on the older plate's side,
                        // its width varying along strike; a low foreland apron (Swiss plateau, Prealps)
                        boolean older = p1.age > p2.age;
                        double side = older ? 0.8 : 1.2;
                        double core = superGauss(dkm, 72 * wv * side);
                        // longitudinal furrow splitting broad ranges into parallel chains (the Valais / Rhone-Rhine
                        // trough between the Bernese and Pennine Alps); present along parts of the strike only
                        if (older && wv > 0.9) {
                            double fz = Noise.smoothstep(0.0, 0.35, cells.fbm(12, swid ^ 0x5L, x / (0.15 * spacing), z / (0.15 * spacing), 2));
                            core *= 1 - 0.42 * fz * Noise.smoothstep(0.9, 1.2, wv) * Noise.gauss(dkm - 30 * wv, 11 * wv);
                        }
                        // a broad apron (foothills, forelands rising over hundreds of km) under the steep core
                        up = cvF * seg * (540.0 * core + 230.0 * Noise.gauss(dkm, 170 * wv));
                        arc = 0.6 * cv * Noise.gauss(dkm, 220);
                    } else if (!c1 && c2) {
                        u = -cv * 650.0 * Noise.gauss(dkm, 45);
                        arc = 0.4 * cv * Noise.gauss(dkm, 120);
                    } else if (c1) {
                        // Andean margin: a cordillera set back from the trench, steep towards the ocean
                        double dd = dkm - 120;
                        up = cvF * seg * (480.0 * superGauss(dd, (dd < 0 ? 45 : 70) * wv) + 200.0 * Noise.gauss(dd, (dd < 0 ? 90 : 170) * wv));
                        arc = cv * Noise.gauss(dkm - 130, 120);
                    } else {
                        boolean subducting = p1.age > p2.age;
                        if (subducting) u = -cv * 620.0 * Noise.gauss(dkm, 40);
                        else {
                            up = cv * seg * 560.0 * Noise.gauss(dkm - 110, 45); arc = cv * Noise.gauss(dkm - 110, 90);
                            // island arcs (Japan, the Aleutians, the Lesser Antilles): the arc builds crust of its own, a
                            // string of volcanic islands broken by straits
                            double isl = cv * Noise.gauss(dkm - 110, 35) * Noise.smoothstep(-0.1, 0.35, cells.fbm(14, sarc, x / (0.06 * spacing), z / (0.06 * spacing), 3));
                            if (isl > 0.05) { c = Math.max(c, Noise.smoothstep(0.1, 0.5, isl)); crustC[k] = (float) c; base = Noise.lerp(-560.0, free, c); }
                        }
                    }
                } else if (conv < -0.05) {
                    double dv = Math.min(1.5, -conv);
                    if (!c1) {
                        u = dv * 330.0 * Noise.gauss(dkm, 380) - dv * 70.0 * Noise.gauss(dkm, 12);
                        rift = dv * Noise.gauss(dkm, 200);
                    } else if (c2) {
                        u = -dv * 230.0 * Noise.gauss(dkm, 35);
                        up = dv * seg * 170.0 * Noise.gauss(dkm - 75, 45);
                        rift = dv * Noise.gauss(dkm, 150);
                    } else {
                        u = -dv * 60.0 * Noise.gauss(dkm, 220);
                        rift = 0.3 * dv * Noise.gauss(dkm, 150);
                    }
                }
                u += -shear * 45.0 * Noise.gauss(dkm, 12) * (1.0 - Math.min(1, Math.abs(conv)));
                // trench/ridge features belong on oceanic crust; uplift on continental-ish crust
                up *= 0.25 + 0.75 * c;
                if (u < 0 && conv > 0.05) u *= 1.0 - 0.8 * c;
                if (u > 0) u *= 1.0 - 0.9 * c;  // mid-ocean ridge swell: oceanic crust only (was raising broad plateaus on land)
                uplift[k] = (float) (up * mh);
                elev[k] = (float) (base + u * Math.sqrt(mh) + up * mh);
                arcF[k] = (float) Math.min(1, arc);
                riftF[k] = (float) Math.min(1, rift);
            }
        });
    }

    // ------------------------------------------------------------------ hotspots, cratons, old ranges, detail
    private void hotspotsAndOldRanges() {
        geoF = new float[n];
        cratonF = new float[n];
        final double spacing = featureScale();
        final long sk = Hash.hash(seed, 0xD1L), so = Hash.hash(seed, 0xD2L), sd = Hash.hash(seed, 0xD3L);
        final double mh = s.mountainHeight();
        final double widen = Math.sqrt(Math.max(1, s.worldScale()));
        par(h, j -> {
            Noise.Cells cells = new Noise.Cells(12);
            double z = cz(j);
            for (int i = 0; i < w; i++) {
                double x = cx(i);
                int k = j * w + i;
                double c = crustC[k];
                double dkm = bdist[k] * 0.008 / widen; // ranges widen with the world scale so they do not become walls
                double cr = c * Noise.smoothstep(0.05, 0.35, cells.fbm(0, sk, x / (0.5 * spacing), z / (0.5 * spacing), 3))
                        * Noise.smoothstep(350, 900, dkm);
                cratonF[k] = (float) cr;
                double ridge = cells.ridged(3, so, x / (0.32 * spacing), z / (0.32 * spacing), 4);
                double old = c * (1 - cr) * Math.max(0, ridge - 0.66) / 0.34;
                double oldU = 300.0 * old * mh;
                double detail = 55.0 * cells.fbm(7, sd, x / (0.05 * spacing), z / (0.05 * spacing), 5) * c * (1 - 0.7 * cr);
                elev[k] += (float) (oldU + detail);
                uplift[k] += (float) (oldU * 0.5);
                double g = 0.85 * arcF[k] + 0.9 * riftF[k] + 0.35 * Noise.gauss(dkm, 250) - 0.5 * cr;
                geoF[k] = (float) Noise.clamp(g + 0.15, 0, 1);
            }
        });
        // hotspot chains (sequential: overlapping writes)
        Hash.Rng rng = new Hash.Rng(Hash.hash(seed, 0x407L));
        int count = 9;
        for (int hs = 0; hs < count; hs++) {
            double x0 = rng.range(0.03, 0.97) * s.mapWidth(), z0 = rng.range(0.08, 0.92) * s.mapHeight();
            int pi = Math.min(w - 1, (int) (x0 / cs)), pj = Math.min(h - 1, (int) (z0 / cs));
            Plate pl = plates[plateId[pj * w + pi]];
            double vl = Math.sqrt(pl.vx * pl.vx + pl.vz * pl.vz) + 1e-9;
            double stepBlocks = 15000;
            double amp0 = rng.range(450, 750);
            for (int b = 0; b < 7; b++) {
                double bx = x0 - pl.vx / vl * stepBlocks * b, bz = z0 - pl.vz / vl * stepBlocks * b;
                double amp = amp0 * StrictMath.pow(0.78, b);
                double rad = 9000 * (1 + 0.15 * b);
                stamp(bx, bz, rad, amp, b == 0 ? 1.0 : 0.4 * StrictMath.pow(0.7, b));
            }
        }
    }

    private double plateBias(int p) {
        // the continents are laid out already: a plate only leans its coasts towards its borders (mountains beside the sea), but a
        // fragment in an ocean or a basin in a continent has to win against them
        double b = plates[p].odd ? (plates[p].continental ? 0.5 : 0.35) : 0.05;
        return plates[p].continental ? b : -b;
    }

    private double featureScale() { return Math.sqrt((double) s.mapWidth() * s.mapHeight() / 24.0); }

    /** Flat-topped bell: ~1 across the core, then a steep front (exp(-|d/w|^3)). */
    static double superGauss(double d, double w) {
        double r = Math.abs(d) / w;
        return StrictMath.exp(-r * r * r);
    }

    private void stamp(double bx, double bz, double radius, double amp, double geo) {
        int r = (int) Math.ceil(radius * 2.5 / cs);
        int ci = (int) Math.floor(bx / cs), cj = (int) Math.floor(bz / cs);
        for (int j = Math.max(0, cj - r); j <= Math.min(h - 1, cj + r); j++) {
            for (int i = Math.max(0, ci - r); i <= Math.min(w - 1, ci + r); i++) {
                double dx = cx(i) - bx, dz = cz(j) - bz;
                double d = Math.sqrt(dx * dx + dz * dz);
                double g = Noise.gauss(d, radius);
                int k = j * w + i;
                double a = amp * g * (1 - 0.6 * crustC[k]); // on continents a hotspot is a volcanic swell (Hoggar), not a range
                elev[k] += (float) a;
                uplift[k] += (float) (a * 0.5);
                geoF[k] = (float) Math.min(1, geoF[k] + geo * g);
            }
        }
    }

    // ------------------------------------------------------------------ erosion
    private void erode() {
        // initial sea level
        float sea = seaLevel();
        for (int k = 0; k < n; k++) elev[k] -= sea;
        int iters = s.erosion() <= 0 ? 0 : 8;
        double kEro = 0.010 * s.erosion() * Math.sqrt(1024.0 / cs);
        float[] area = new float[n];
        float[] tmp = new float[n];
        int[] key = new int[n];
        for (int it = 0; it < iters; it++) {
            progress.update("erosion " + (it + 1) + "/" + iters, 0.30 + 0.5 * it / Math.max(1, iters));
            for (int k = 0; k < n; k++) key[k] = Math.round(elev[k] * 16f);
            PriorityFlood pf = PriorityFlood.run(w, h, key, (idx, kv) -> kv < 0);
            // drainage area (reverse topological order)
            java.util.Arrays.fill(area, 1f);
            int[] order = pf.order;
            for (int o = n - 1; o >= 0; o--) {
                int c = order[o];
                int r = pf.receiver(c);
                if (r >= 0) area[r] += area[c];
            }
            // implicit stream power (n=1, m=0.5), downstream first
            for (int o = 0; o < n; o++) {
                int c = order[o];
                if (elev[c] <= 0) continue;
                int r = pf.receiver(c);
                if (r < 0) continue;
                float hr = elev[r];
                if (elev[c] <= hr) continue;
                double dist = (pf.rcvDir[c] & 1) == 1 ? 1.41421356 : 1.0;
                double f = kEro * Math.sqrt(area[c]) / dist;
                elev[c] = (float) ((elev[c] + f * hr) / (1 + f));
            }
            // hillslope diffusion on land + re-uplift
            final float[] src = elev;
            par(h, j -> {
                for (int i = 0; i < w; i++) {
                    int k = j * w + i;
                    float v = src[k];
                    if (v > 0 && i > 0 && j > 0 && i < w - 1 && j < h - 1) {
                        float lap = src[k - 1] + src[k + 1] + src[k - w] + src[k + w] - 4 * v;
                        v += 0.06f * lap;
                    }
                    tmp[k] = v + uplift[k] * 0.07f;
                }
            });
            System.arraycopy(tmp, 0, elev, 0, n);
        }
        sea = seaLevel();
        for (int k = 0; k < n; k++) {
            float v = elev[k] - sea;
            // soft ceiling: the highest ranges approach ~1250 blocks smoothly (no clipped, flat-topped summits)
            // the highest summits approach ~y 950 in the game (the detail adds ~150-200 blocks on top of this surface)
            if (v > 450) v = (float) (450 + 290 * StrictMath.tanh((v - 450) / 290.0));
            elev[k] = Math.max(-990f, v);
        }
        // inland basins below sea level (not connected to the ocean) become low land
        boolean[] ocean = oceanMask(w, h, elev);
        // enclosed seas: big ones stay seas (Caspian, Black Sea - or a sea shut in by a polar ice cap), joining the ocean;
        // small hollows below sea level become low land
        {
            int big = Math.max(200, (int) (1500.0 * (1024.0 * 1024.0) / ((double) cs * cs)));
            enclosedSeas(ocean, w, h, k -> elev[k] <= 0, k -> elev[k] < -80, big);
        }
        for (int k = 0; k < n; k++) if (!ocean[k] && elev[k] <= 0) elev[k] = 1f;
        // sediment-fill depressions; only deep tectonic basins keep a residual depth (future lakes)
        for (int k = 0; k < n; k++) key[k] = Math.round(elev[k] * 16f);
        final boolean[] oc = ocean;
        PriorityFlood pf = PriorityFlood.run(w, h, key, (idx, kv) -> oc[idx], true);
        float keep = (float) (35.0 / Math.max(0.05, s.lakeDensity()));
        for (int k = 0; k < n; k++) {
            if (oc[k]) continue;
            float f = pf.fill[k] / 16f;
            if (f > elev[k]) elev[k] = Math.max(elev[k], f - keep);
        }
    }

    /** Cells at or below sea level connected (4-way) to the map border. */
    /** Adds the enclosed seas to an ocean mask: pools of at least big wet cells, a quarter of them deep. */
    static void enclosedSeas(boolean[] ocean, int w, int h, java.util.function.IntPredicate wet, java.util.function.IntPredicate deepCell, int big) {
        int n = w * h;
        int[] q = new int[n];
        boolean[] seen = new boolean[n];
        for (int st = 0; st < n; st++) {
            if (ocean[st] || seen[st] || !wet.test(st)) continue;
            int qt = 0, qh = 0, deep = 0;
            q[qt++] = st; seen[st] = true;
            while (qh < qt) {
                int c = q[qh++], x = c % w, z = c / w;
                if (deepCell.test(c)) deep++;
                if (x > 0 && !seen[c - 1] && wet.test(c - 1)) { seen[c - 1] = true; q[qt++] = c - 1; }
                if (x < w - 1 && !seen[c + 1] && wet.test(c + 1)) { seen[c + 1] = true; q[qt++] = c + 1; }
                if (z > 0 && !seen[c - w] && wet.test(c - w)) { seen[c - w] = true; q[qt++] = c - w; }
                if (z < h - 1 && !seen[c + w] && wet.test(c + w)) { seen[c + w] = true; q[qt++] = c + w; }
            }
            if (qt >= big && deep >= big / 4) for (int i = 0; i < qt; i++) ocean[q[i]] = true;
        }
    }

    public static boolean[] oceanMask(int w, int h, float[] e) {
        return oceanMask(w, h, k -> e[k] <= 0);
    }

    public static boolean[] oceanMask(int w, int h, java.util.function.IntPredicate wet) {
        int n = w * h;
        boolean[] m = new boolean[n];
        int[] q = new int[n];
        int qh = 0, qt = 0;
        for (int i = 0; i < n; i++) {
            int x = i % w, z = i / w;
            if ((x == 0 || z == 0 || x == w - 1 || z == h - 1) && wet.test(i)) { m[i] = true; q[qt++] = i; }
        }
        while (qh < qt) {
            int c = q[qh++];
            int x = c % w, z = c / w;
            if (x > 0 && !m[c - 1] && wet.test(c - 1)) { m[c - 1] = true; q[qt++] = c - 1; }
            if (x < w - 1 && !m[c + 1] && wet.test(c + 1)) { m[c + 1] = true; q[qt++] = c + 1; }
            if (z > 0 && !m[c - w] && wet.test(c - w)) { m[c - w] = true; q[qt++] = c - w; }
            if (z < h - 1 && !m[c + w] && wet.test(c + w)) { m[c + w] = true; q[qt++] = c + w; }
        }
        return m;
    }

    /**
     * Sea level: the land share is counted outside the polar ice caps (latitudes above ~70 degrees), so a world with land at
     * the poles doesn't take that land from the other continents.
     */
    private float seaLevel() {
        int jn = 0, js = h;
        for (int j = 0; j < h; j++) { double lat = 90.0 - 180.0 * cz(j) / s.mapHeight(); if (lat > 70) jn = j + 1; if (lat < -70 && js == h) js = j; }
        float[] mid = java.util.Arrays.copyOfRange(elev, jn * w, js * w);
        return percentileLevel(mid, s.landFraction());
    }

    /** Elevation t such that the fraction of cells with elev > t equals landFraction (1/8-block histogram). */
    static float percentileLevel(float[] e, double landFraction) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (float v : e) { int q = (int) Math.floor(v * 8); if (q < min) min = q; if (q > max) max = q; }
        int[] hist = new int[max - min + 1];
        for (float v : e) hist[(int) Math.floor(v * 8) - min]++;
        long target = Math.round(e.length * Noise.clamp(landFraction, 0.01, 0.99));
        long above = 0;
        for (int b = hist.length - 1; b >= 0; b--) {
            above += hist[b];
            if (above >= target) return (b + min) / 8f;
        }
        return min / 8f;
    }

    // ------------------------------------------------------------------ climate
    private void climate() {
        tSea = new float[n];
        humid = new float[n];
        precip = new float[n];
        // distance to ocean (km), chamfer 3-4
        float[] dist = new float[n];
        final float INF = 1e9f;
        for (int k = 0; k < n; k++) dist[k] = elev[k] <= 0 ? 0 : INF;
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int k = j * w + i; float d = dist[k];
            if (i > 0) d = Math.min(d, dist[k - 1] + 1f);
            if (j > 0) { d = Math.min(d, dist[k - w] + 1f);
                if (i > 0) d = Math.min(d, dist[k - w - 1] + 1.41421f);
                if (i < w - 1) d = Math.min(d, dist[k - w + 1] + 1.41421f); }
            dist[k] = d;
        }
        for (int j = h - 1; j >= 0; j--) for (int i = w - 1; i >= 0; i--) {
            int k = j * w + i; float d = dist[k];
            if (i < w - 1) d = Math.min(d, dist[k + 1] + 1f);
            if (j < h - 1) { d = Math.min(d, dist[k + w] + 1f);
                if (i < w - 1) d = Math.min(d, dist[k + w + 1] + 1.41421f);
                if (i > 0) d = Math.min(d, dist[k + w - 1] + 1.41421f); }
            dist[k] = d;
        }
                final double toff = s.temperatureOffset();
        par(h, j -> {
            double lat = 90.0 - 180.0 * cz(j) / s.mapHeight();
            double phi = Math.toRadians(lat);
            double cosl = StrictMath.cos(phi);
            double sinl = Math.abs(StrictMath.sin(phi));
            double tLat = -25.0 + 53.0 * StrictMath.pow(Math.max(0, cosl), 1.1 * s.polarExtent());
            for (int i = 0; i < w; i++) {
                int k = j * w + i;
                double cont = Math.min(1.0, dist[k] * kmPerCell / 1500.0);
                double t = tLat - cont * 9.0 * sinl * sinl + cont * 2.5 * (1 - sinl);
                tSea[k] = (float) (t + toff);
            }
        });
        // moisture advection along prevailing wind bands
        final float[] pE = new float[n], pW = new float[n], pN = new float[n], pS = new float[n];
        par(h, j -> {
            sweepLine(j * w, 1, w, pE);
            sweepLine(j * w + w - 1, -1, w, pW);
        });
        // meridional transport (fronts, monsoon surges): without it each row only sees its own coast and the
        // climate bands into east-west stripes
        par(w, i -> {
            sweepLine(i, w, h, pS);
            sweepLine((h - 1) * w + i, -w, h, pN);
        });
        // distance (cells) to the nearest ocean to the east along each row: the western flank of a subtropical high blows
        // warm, moist ocean air onto east coasts (Florida, south China, eastern Australia, southern Brazil), so the desert
        // belts only take the west sides and the interiors of continents
        final float[] eastSea = new float[n];
        par(h, j -> {
            float d = 1e6f;
            for (int i = w - 1; i >= 0; i--) { int k = j * w + i; d = elev[k] <= 0 ? 0 : d + 1; eastSea[k] = d; }
        });
        par(h, j -> {
            double lat = Math.abs(90.0 - 180.0 * cz(j) / s.mapHeight());
            // wind band weights: easterlies (westward flow) in tropics & polar, westerlies 30-60
            double west = Noise.smoothstep(24, 36, lat) * (1 - Noise.smoothstep(55, 67, lat)); // flow toward +x
            double sub = Noise.gauss(lat - 27, 8);
            double conv = 0.85 * Noise.gauss(lat, 9.5);
            for (int i = 0; i < w; i++) {
                int k = j * w + i;
                double t = tSea[k] - Math.max(0, elev[k]) * MacroL0.LAPSE_PER_BLOCK;
                double zonal = pE[k] * west + pW[k] * (1 - west), merid = 0.5 * (pN[k] + pS[k]);
                double ek = eastSea[k] * kmPerCell;
                double dryness = Noise.smoothstep(500, 2400, ek);                  // 0 on an east coast, 1 far inland or west
                // the subtropical high's western flank: the dry belt is cancelled and then some (monsoon coasts)
                double band = Math.max(0.12, latPrecip(lat) + 1.1 * sub * (1 - dryness));
                precip[k] = (float) ((0.7 * zonal + 0.3 * merid) * band + conv * Noise.smoothstep(14, 24, t));
            }
        });
        // smooth (mixing / N-S transport), separable box blur radius ~ 120 km
        int rad = Math.max(1, (int) Math.round(120.0 / kmPerCell));
        boxBlur(precip, rad);
        boxBlur(precip, rad);
        final double hoff = s.humidityOffset();
        par(h, j -> {
            for (int i = 0; i < w; i++) {
                int k = j * w + i;
                double t = tSea[k] - Math.max(0, elev[k]) * MacroL0.LAPSE_PER_BLOCK;
                double pet = 0.25 + Math.max(0, t + 5) / 25.0;
                double ai = precip[k] / pet;
                double hu = 1 - StrictMath.exp(-1.3 * ai);
                humid[k] = (float) Noise.clamp(hu + hoff, 0, 1);
            }
        });
    }

    private static double latPrecip(double absLat) {
        double itcz = Noise.gauss(absLat, 11);
        double subtrop = Noise.gauss(absLat - 27, 8);
        double midlat = Noise.gauss(absLat - 52, 14);
        double polar = Noise.smoothstep(65, 88, absLat);
        return Math.max(0.12, 0.55 + 0.9 * itcz - 0.55 * subtrop + 0.35 * midlat - 0.35 * polar);
    }

    /**
     * One-directional moisture transport along a line of cells (start index, index stride, length); result =
     * precipitation per cell. Over land air loses moisture as rain (more where it is forced up slopes) and regains most
     * of it by evapotranspiration, so the interior dries gradually (continentality) rather than abruptly.
     */
    private void sweepLine(int start, int stride, int len, float[] out) {
        double m = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int s2 = 0; s2 < len; s2++) {
                int k = start + stride * s2;
                double e = elev[k];
                double t = tSea[k] - Math.max(0, e) * MacroL0.LAPSE_PER_BLOCK;
                double cap = Noise.clamp(0.15 + 0.85 * (t + 12) / 42.0, 0.08, 1.2);
                double p;
                double baseRate = 0.25 * kmPerCell / 1000.0;
                if (e <= 0) {
                    m += (cap - m) * 0.25;
                    p = m * baseRate;
                } else {
                    int kn = s2 + 1 < len ? k + stride : -1;
                    double eNext = kn >= 0 ? Math.max(0, elev[kn]) : 0;
                    double slope = Math.max(0, eNext - e) * 8.0 / (kmPerCell * 1000.0); // dimensionless
                    double rate = Math.min(0.85, baseRate + 2.0 * slope);
                    p = m * rate;
                    m -= p;
                    m += p * (0.66 + 0.26 * Noise.smoothstep(5, 26, t)); // evapotranspiration recycling
                    if (m > cap) { p += m - cap; m = cap; }
                }
                if (pass == 1) out[k] = (float) (p / baseRate);
            }
        }
    }

    private void boxBlur(float[] a, int r) {
        float[] tmp = new float[n];
        par(h, j -> {
            double acc = 0; int cnt = 0;
            for (int i = -r; i <= r; i++) if (i >= 0 && i < w) { acc += a[j * w + i]; cnt++; }
            for (int i = 0; i < w; i++) {
                tmp[j * w + i] = (float) (acc / cnt);
                int out = i - r, in = i + r + 1;
                if (out >= 0) { acc -= a[j * w + out]; cnt--; }
                if (in < w) { acc += a[j * w + in]; cnt++; }
            }
        });
        par(w, i -> {
            double acc = 0; int cnt = 0;
            for (int j = -r; j <= r; j++) if (j >= 0 && j < h) { acc += tmp[j * w + i]; cnt++; }
            for (int j = 0; j < h; j++) {
                a[j * w + i] = (float) (acc / cnt);
                int out = j - r, in = j + r + 1;
                if (out >= 0) { acc -= tmp[out * w + i]; cnt--; }
                if (in < h) { acc += tmp[in * w + i]; cnt++; }
            }
        });
    }

    // ------------------------------------------------------------------ datum + pack
    private MacroL0 pack() {
        short[] e = new short[n], t = new short[n], d = new short[n], pid = new short[n];
        byte[] hu = new byte[n], g = new byte[n], ar = new byte[n], cr = new byte[n], ri = new byte[n], cc = new byte[n];
        // datum: min over ~20 km radius, then 3x3 mean, clamp >= 0
        int r = Math.max(1, (int) Math.round(20.0 / kmPerCell));
        float[] mn = new float[n];
        float[] tmp = new float[n];
        par(h, j -> { for (int i = 0; i < w; i++) { float m = Float.MAX_VALUE;
            for (int a = Math.max(0, i - r); a <= Math.min(w - 1, i + r); a++) m = Math.min(m, elev[j * w + a]);
            tmp[j * w + i] = m; } });
        par(w, i -> { for (int j = 0; j < h; j++) { float m = Float.MAX_VALUE;
            for (int b = Math.max(0, j - r); b <= Math.min(h - 1, j + r); b++) m = Math.min(m, tmp[b * w + i]);
            mn[j * w + i] = Math.max(0, m); } });
        par(h, j -> {
            for (int i = 0; i < w; i++) {
                int k = j * w + i;
                float acc = 0; int c = 0;
                for (int b = Math.max(0, j - 1); b <= Math.min(h - 1, j + 1); b++)
                    for (int a = Math.max(0, i - 1); a <= Math.min(w - 1, i + 1); a++) { acc += mn[b * w + a]; c++; }
                d[k] = (short) Math.round(acc / c);
                e[k] = (short) Math.round(elev[k]);
                t[k] = (short) Math.round(Noise.clamp(tSea[k], -300, 300) * 100);
                hu[k] = (byte) Math.round(humid[k] * 255);
                g[k] = (byte) Math.round(Noise.clamp(geoF[k], 0, 1) * 255);
                ar[k] = (byte) Math.round(Noise.clamp(arcF[k], 0, 1) * 255);
                cr[k] = (byte) Math.round(Noise.clamp(cratonF[k], 0, 1) * 255);
                ri[k] = (byte) Math.round(Noise.clamp(riftF[k], 0, 1) * 255);
                cc[k] = (byte) Math.round(Noise.clamp(crustC[k], 0, 1) * 255);
                pid[k] = plateId[k];
            }
        });
        return new MacroL0(s, cs, w, h, e, t, hu, d, g, ar, cr, ri, cc, pid);
    }

    /** Debug access to the raw precipitation layer. */
    public float[] precipitation() { return precip; }
}
