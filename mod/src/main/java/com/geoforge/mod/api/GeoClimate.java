package com.geoforge.mod.api;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Geothermal;
import net.minecraft.server.level.ServerLevel;

/** Read-only climate for other mods. Server side; reads the planet model only, never a chunk. */
public final class GeoClimate {
    private GeoClimate() {}

    /**
     * @param temperature degC today ({@link GeoCalendar}), corrected for altitude, without day and night; the yearly mean when seasons are off
     * @param yearlyMean  degC, corrected for altitude
     * @param humidity    0..1
     * @param magmaY      height where magma starts in the rock
     * @param lavaY       height where the lava zone starts, always below magmaY
     */
    public record Sample(double temperature, double yearlyMean, double humidity, int magmaY, int lavaY) {}

    /** The climate at a position, or null when the level is not a Geoforge planet. */
    public static Sample at(ServerLevel level, double x, double y, double z) {
        if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return null;
        WorldModel m = gen.model();
        double mx = m.toMapX(x), mz = m.toMapZ(z), mean = m.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y);
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        int magma = Geothermal.magmaTop, lava = Geothermal.lavaLine;
        // geothermal strength 0 places no magma and has no usable levels: report the normal ones
        if (m.settings.geothermalStrength() > 0) { magma = Geothermal.magmaY(m, bx, bz); lava = Geothermal.lavaY(m, bx, bz); }
        double now = GeoCalendar.seasonsOn(level) ? m.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y, GeoCalendar.climateTime(level)) : mean;
        return new Sample(now, mean, m.l0.humidity(mx, mz), magma, lava);
    }
}
