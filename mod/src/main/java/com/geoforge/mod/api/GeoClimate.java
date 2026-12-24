package com.geoforge.mod.api;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.PlantSeason;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.season.PlantKinds;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Geothermal;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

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
    public static Sample at(ServerLevel level, double x, double y, double z) { return at(level, x, y, z, level.getDayTime()); }

    /** The same at another day time, past or coming. */
    public static Sample at(ServerLevel level, double x, double y, double z, long dayTime) {
        if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return null;
        WorldModel m = gen.model();
        double mx = m.toMapX(x), mz = m.toMapZ(z), mean = m.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y);
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        int magma = Geothermal.magmaTop, lava = Geothermal.lavaLine;
        // geothermal strength 0 places no magma and has no usable levels: report the normal ones
        if (m.settings.geothermalStrength() > 0) { magma = Geothermal.magmaY(m, bx, bz); lava = Geothermal.lavaY(m, bx, bz); }
        double now = GeoCalendar.seasonsOn(level) ? m.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y, GeoCalendar.climateTime(dayTime)) : mean;
        return new Sample(now, mean, m.l0.humidity(mx, mz), magma, lava);
    }

    /**
     * What the season does to plant colours at {@code across} x {@code across} x {@code high} points, for far land ({@link PlantSeason#grid}). Any thread.
     * False: plants keep their plain colours here.
     */
    public static boolean plants(ServerLevel level, double x0, double z0, double step, int across, double y0, double yStep, int high, byte[] out) {
        if (!GeoCalendar.seasonsOn(level) || !(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen)) return false;
        WorldModel m = gen.model();
        PlantSeason.grid((x, z) -> m.l0.seaTemperature(m.toMapX(x), m.toMapZ(z)), (x, z) -> m.l0.seasonalSwing(m.toMapX(x), m.toMapZ(z)),
            GeoCalendar.plantTime(level), x0, z0, step, across, y0, yStep, high, out);
        return true;
    }

    /** How a block takes the season's colour: 0 not at all, 1 autumn, 2 evergreen, 3 grass; its autumn colour from bit 8 on. */
    public static int plant(BlockState state) {
        PlantKinds.Plant p = PlantKinds.of(state);
        return p == null ? 0 : p.kind().ordinal() + 1 | p.autumn() << 8;
    }
}
