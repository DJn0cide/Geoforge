package com.geoforge.mod.client.season;

import com.geoforge.core.model.Calendar;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.PlantSeason;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.season.PlantKinds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The colour of the season on leaves and grass, put on top of the colour the game (or the plant's mod) gives them. Every renderer asks through
 * {@link net.minecraft.client.color.block.BlockColors}, whose entries are wrapped here. Called by all chunk building threads: no locks, a cache per thread.
 */
public final class SeasonTint {
    private SeasonTint() {}

    /** One date on one planet. Colours follow it in steps ({@link SeasonRefresh}), so what is built within a step matches. */
    record Date(WorldModel model, long time, double wave, double trend) {
        Date(WorldModel model, long time) { this(model, time, Calendar.wave(time), Calendar.trend(time)); }
        PlantSeason at(double x, double y, double z) {
            double mx = model.toMapX(x), mz = model.toMapZ(z);
            return PlantSeason.of(model.l0.temperature(mx, mz, y - ColumnSampler.SEA_Y), model.l0.seasonalSwing(mx, mz), wave, trend);
        }
    }

    /** Null: plants keep their plain colours (no Geoforge world, seasons off, another dimension, the planet model not ready). */
    static volatile Date date;

    public static BlockColor wrap(BlockColor base) {
        return (state, getter, pos, index) -> {
            int c = base.getColor(state, getter, pos, index);
            Date d = date;
            return d == null || c == -1 || getter == null || pos == null ? c : tint(d, c, state, getter, pos);
        };
    }

    private static int tint(Date d, int c, BlockState state, BlockAndTintGetter getter, BlockPos pos) {
        PlantKinds.Plant plant = PlantKinds.of(state);
        if (plant == null) return c;
        // only what stands in the world: Halcyon2 asks for the plain colour through a world of air, others draw blocks in their screens
        if (getter instanceof Level ? getter != Minecraft.getInstance().level : getter.getBlockState(pos).getBlock() != state.getBlock()) return c;
        return CACHE.get().mix(d, c, plant, pos);
    }

    private static final int STEP = 16, SLOTS = 256;
    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    /** Yearly mean at sea level and swing at the corners of 16 x 16 columns, and the answer given last: a block's faces ask one after the other. */
    private static final class Cache {
        private WorldModel of;
        private final long[] keys = new long[SLOTS];
        private final boolean[] filled = new boolean[SLOTS];
        private final double[] mean = new double[SLOTS], swing = new double[SLOTS];
        private Date lastDate;
        private long lastPos;
        private int lastIn, lastOut;
        private PlantKinds.Plant lastPlant;

        private int corner(MacroL0 l0, int i, int j) {
            long key = (long) i << 32 | j & 0xFFFFFFFFL;
            int slot = (i & 15) << 4 | j & 15;
            if (!filled[slot] || keys[slot] != key) {
                double mx = of.toMapX(i * (double) STEP), mz = of.toMapZ(j * (double) STEP);
                mean[slot] = l0.seaTemperature(mx, mz);
                swing[slot] = l0.seasonalSwing(mx, mz);
                keys[slot] = key;
                filled[slot] = true;
            }
            return slot;
        }

        int mix(Date d, int c, PlantKinds.Plant plant, BlockPos pos) {
            long p = pos.asLong();
            if (d == lastDate && p == lastPos && c == lastIn && plant == lastPlant) return lastOut;
            if (of != d.model) { of = d.model; java.util.Arrays.fill(filled, false); }
            MacroL0 l0 = of.l0;
            int x = pos.getX(), z = pos.getZ(), i = Math.floorDiv(x, STEP), j = Math.floorDiv(z, STEP);
            double fx = (x - i * STEP) / (double) STEP, fz = (z - j * STEP) / (double) STEP;
            int a = corner(l0, i, j), b = corner(l0, i + 1, j), e = corner(l0, i, j + 1), f = corner(l0, i + 1, j + 1);
            double m = (mean[a] * (1 - fx) + mean[b] * fx) * (1 - fz) + (mean[e] * (1 - fx) + mean[f] * fx) * fz;
            double s = (swing[a] * (1 - fx) + swing[b] * fx) * (1 - fz) + (swing[e] * (1 - fx) + swing[f] * fx) * fz;
            m -= Math.max(0, pos.getY() - ColumnSampler.SEA_Y) * MacroL0.LAPSE_PER_BLOCK;
            // neighbours are a little earlier or later than each other, smoothly, so a crown has no seams
            double vary = Math.sin(x * 0.31 + 1.7 * Math.sin(z * 0.17)) * Math.sin(z * 0.29 + 1.3 * Math.sin(x * 0.13));
            lastDate = d; lastPos = p; lastIn = c; lastPlant = plant;
            return lastOut = PlantSeason.mix(c, plant.kind(), plant.autumn(), PlantSeason.of(m, s, d.wave, d.trend), vary);
        }
    }
}
