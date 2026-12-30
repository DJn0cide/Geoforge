package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.Sea;
import com.geoforge.core.model.Waves;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.client.GeoClientModel;
import com.geoforge.mod.client.GeoforgeClient;
import net.minecraft.client.Minecraft;
import net.vulkanmod.halcyon.api.WaterSource;

/** The waves of a Geoforge overworld, for Halcyon (entrypoint "halcyon:water"; only loaded when Halcyon asks). */
public final class GeoWaterSource implements WaterSource {
    private volatile Sea sea;
    private WorldModel of;
    private int highest;

    @Override
    public boolean ready() {
        WorldModel m = GeoClientModel.current();      // null outside the overworld
        if (m == null) return false;
        int most = GeoforgeClient.worldSettings.highestWaves();        // not the model's: worlds that differ in nothing else share one
        if (m != of || most != highest) { sea = new Sea(m, GeoWeather.of(m), most); of = m; highest = most; }
        return true;
    }

    @Override
    public double seconds() {
        Minecraft mc = Minecraft.getInstance();
        return (mc.level.getGameTime() + (double) mc.getTimer().getGameTimeDeltaPartialTick(false)) / 20;
    }

    @Override
    public double shift() {
        Minecraft mc = Minecraft.getInstance();
        return GeoWeather.seconds(GeoWeather.of(of), mc.level) - mc.level.getGameTime() / 20.0;
    }

    @Override
    public double level() { return ColumnSampler.SEA_Y + 8 / 9.0; }

    @Override
    public void trains(double[] kx, double[] kz, double[] omega, double[] phase) {
        Waves w = sea.waves;
        System.arraycopy(w.kx, 0, kx, 0, TRAINS);
        System.arraycopy(w.kz, 0, kz, 0, TRAINS);
        System.arraycopy(w.omega, 0, omega, 0, TRAINS);
        System.arraycopy(w.phase, 0, phase, 0, TRAINS);
    }

    @Override
    public void strengths(long slot, double shift, int px, int pz, float[] out, int from) { sea.strengths(slot, shift, px, pz, out, from); }

    @Override
    public void strengths(double windX, double windZ, double rough, float[] out, int from) { sea.waves.strengths(windX, windZ, rough, out, from); }

    @Override
    public void limits(double x0, double z0, double step, int across, float[] out) {
        Sea s = sea;
        for (int i = 0; i < across * across; i++) out[i] = (float) s.limit(x0 + i % across * step, z0 + i / across * step);
    }

    @Override
    public double limit(double depth) { return sea.limit(depth); }
}
