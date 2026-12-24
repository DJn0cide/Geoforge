package com.geoforge.core.model;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.sim.Hydrology;
import com.geoforge.core.sim.L0Sim;

/** The complete, immutable macro model of a world (L0 + L1 hydrology). Thread-safe. */
public final class WorldModel {
    public final GeoSettings settings;
    public final MacroL0 l0;
    public final HydroL1 hydro;
    /** Spawn in map coordinates (game (0,0) == map (spawnX, spawnZ)). */
    public final int spawnX, spawnZ;

    /** Where sand seas (dunes) may form: 0..1 at a map point. Set by the mod (sandy biomes); null = climate guess. */
    public interface SandMask { double sand(double mx, double mz); }
    public volatile SandMask sandMask;

    private volatile ErosionField erosionField;
    /** Fine-grid hydraulic erosion (lazy, cached tiles). */
    public ErosionField erosion() {
        ErosionField e = erosionField;
        if (e == null) synchronized (this) { if (erosionField == null) erosionField = new ErosionField(this); e = erosionField; }
        return e;
    }

    private volatile StreamField streamField;
    /** Small mountain streams (lazy, cached). */
    public StreamField streams() {
        StreamField f = streamField;
        if (f == null) synchronized (this) { if (streamField == null) streamField = new StreamField(this); f = streamField; }
        return f;
    }

    public WorldModel(GeoSettings settings, MacroL0 l0, HydroL1 hydro) {
        this.settings = settings;
        this.l0 = l0;
        this.hydro = hydro;
        if (settings.spawnX() == GeoSettings.AUTO || settings.spawnZ() == GeoSettings.AUTO) {
            int[] sp = SpawnFinder.autoSpawn(l0);
            spawnX = sp[0];
            spawnZ = sp[1];
        } else {
            spawnX = settings.spawnX();
            spawnZ = settings.spawnZ();
        }
        l0.continentality(0, 0);      // build its grid now, not while every worker thread waits for it
    }

    public static WorldModel build(GeoSettings s, L0Sim.Progress p) {
        L0Sim.Progress pr = p == null ? L0Sim.SILENT : p;
        MacroL0 l0 = new L0Sim(s, 1024, (st, f) -> pr.update(st, f * 0.55)).run();
        HydroL1 hy = Hydrology.run(l0, (st, f) -> pr.update(st, 0.55 + f * 0.45));
        return new WorldModel(s, l0, hy);
    }

    /** Game block -> map units (horizontal compression {@link GeoSettings#horizontalScale()}; spawn = game 0,0). */
    public double toMapX(double gameX) { return gameX * hScale() + spawnX; }
    public double toMapZ(double gameZ) { return gameZ * hScale() + spawnZ; }
    public int toGameX(double mapX) { return (int) Math.floor((mapX - spawnX) / hScale()); }
    public int toGameZ(double mapZ) { return (int) Math.floor((mapZ - spawnZ) / hScale()); }
    /** Map units per game block = compression x world scale. */
    public double hScale() { return settings.horizontalScale() * settings.worldScale(); }

    public long contentHash() {
        return com.geoforge.core.math.Hash.hash(l0.contentHash(), hydro.contentHash());
    }
}
