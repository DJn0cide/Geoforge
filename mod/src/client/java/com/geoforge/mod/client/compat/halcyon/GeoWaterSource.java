package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.Sea;
import com.geoforge.core.model.Waves;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.client.GeoClientModel;
import com.geoforge.mod.client.sea.SeaClient;
import com.geoforge.mod.sea.SeaSurface;
import net.minecraft.client.Minecraft;
import net.vulkanmod.halcyon.api.WaterSource;

/** The waves of a Geoforge overworld, for Halcyon (entrypoint "halcyon:water"; only loaded when Halcyon asks). */
public final class GeoWaterSource implements WaterSource {
    private volatile Sea sea;
    private SeaSurface surface;
    private WorldModel of;

    @Override
    public boolean ready() {
        SeaSurface s = SeaClient.surface(Minecraft.getInstance().level);      // null outside the overworld
        if (s == null) return false;
        surface = s;
        sea = s.sea;
        of = GeoClientModel.current();
        return of != null;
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
    public double level() { return SeaSurface.FLAT; }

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

    @Override
    public boolean calm(int x, int z, int across, float[] out) {
        SeaClient.draws();
        surface.calm(x, z, across, out);
        return true;
    }
}
