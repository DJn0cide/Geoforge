package com.geoforge.mod.sea;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.mod.Geoforge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Do things stay on the waves, and what does it cost? Without players: -Dgeoforge.seaTest=x,z (the nearest deep sea is taken), best with -Dgeoforge.seaWind=x,z,rough. A hundred things afloat for a minute,
 * then a pier is built among them. Writes "SEATEST" lines and stops the server.
 */
public final class SeaTest {
    private static final int SETTLE = 100, RUN = 1200, PIER = 500, SIDE = 5;
    private static final List<Entity> things = new ArrayList<>();
    private static final long[] cost = new long[RUN], tickNs = new long[RUN];
    private static int tick = -1, cx, cz;
    private static long began;
    private static final java.util.Map<String, double[]> off = new java.util.TreeMap<>();
    private static double high, low, limitWas = 15, jump;

    private SeaTest() {}

    public static void init() {
        String at = System.getProperty("geoforge.seaTest");
        if (at == null) return;
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(s -> began = System.nanoTime());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
            try { step(s, at.split(",")); } catch (Throwable t) { Geoforge.LOG.error("SEATEST failed", t); s.halt(false); }
        });
    }

    private static void step(MinecraftServer server, String[] at) {
        ServerLevel level = server.overworld();
        SeaSurface sea = SeaSurface.of(level);
        if (sea == null) return;
        if (tick < 0) {
            find(sea, Double.parseDouble(at[0]), Double.parseDouble(at[1]));
            for (int j = -SIDE; j <= SIDE; j++) for (int i = -SIDE; i <= SIDE; i++) level.setChunkForced((cx >> 4) + i, (cz >> 4) + j, true);
            level.getChunkSource().addRegionTicket(net.minecraft.server.level.TicketType.FORCED, new ChunkPos(cx >> 4, cz >> 4), SIDE + 2, new ChunkPos(cx >> 4, cz >> 4));
            for (int i = 0; i < 100; i++) {
                double x = cx + (i % 10 - 4.5) * 9, z = cz + (i / 10 - 4.5) * 9;
                Entity e = i % 5 < 2 ? EntityType.BOAT.create(level) : i % 5 == 2 ? new ItemEntity(level, x, 0, z, new ItemStack(Items.OAK_LOG)) : i % 5 == 3 ? EntityType.PIG.create(level) : EntityType.COD.create(level);
                double most = sea.limit(x, z);
                e.setPos(x, SeaSurface.FLAT + sea.now(x, z, most) - (i % 5 == 4 ? 4 : 0.2), z);       // from a height things sink deep, as they do in the game
                level.addFreshEntity(e);
                things.add(e);
            }
            Geoforge.LOG.info("SEATEST at {} {}, limit {}", cx, cz, sea.limit(cx, cz));
        }
        tick++;
        if (tick == SETTLE + PIER) for (int i = -6; i <= 6; i++) for (int k = 0; k < 3; k++) level.setBlockAndUpdate(new BlockPos(cx + i, ColumnSampler.SEA_Y + k, cz), Blocks.STONE.defaultBlockState());
        int n = tick - SETTLE;
        double limit = sea.limit(cx, cz);
        if (n >= 0 && n < RUN) {
            cost[n] = SeaRide.spent;
            tickNs[n] = System.nanoTime() - began;
            jump = Math.max(jump, Math.abs(limit - limitWas));
            double[] s = new double[3];
            for (Entity e : things) if (e.isAlive()) {
                double most = sea.limit(e.getX(), e.getZ());
                sea.surface(e.getX(), e.getZ(), most, s);
                high = Math.max(high, s[0]);
                low = Math.min(low, s[0]);
                double[] o = off.computeIfAbsent(e.getType().toShortString() + (n < PIER ? "" : " (pier)"), k -> new double[]{0, 0, 99, -99, 0, 0});
                double gap = SeaSurface.FLAT + s[0] - e.getY();
                o[0]++;
                o[1] += gap;
                o[2] = Math.min(o[2], gap);
                o[3] = Math.max(o[3], gap);
                if (e instanceof Boat ? gap > 0 && gap < 1 : e.isInWater()) o[4]++;
                o[5] = Math.max(o[5], e.fallDistance);
            }
        }
        limitWas = limit;
        SeaRide.spent = 0;
        if (n % 200 == 0) Geoforge.LOG.info("SEATEST tick {} limit {} things {}", n, String.format("%.1f", limit), things.stream().filter(Entity::isAlive).count());
        if (n < RUN) return;
        off.forEach((k, o) -> Geoforge.LOG.info(String.format("SEATEST %-14s %6.0f looks, under the surface: middle %.2f, least %.2f, most %.2f; afloat %.1f %%; fall %.1f", k, o[0], o[1] / o[0], o[2], o[3], 100 * o[4] / o[0], o[5])));
        Arrays.sort(cost);
        Arrays.sort(tickNs);
        Geoforge.LOG.info(String.format("SEATEST waves %.1f to %.1f, limit changes at most %.3f a tick; cost a tick: middle %.3f ms, 99 %% %.3f, most %.3f; whole tick: middle %.2f ms, 99 %% %.2f", low, high, jump, cost[RUN / 2] * 1e-6,
                cost[RUN * 99 / 100] * 1e-6, cost[RUN - 1] * 1e-6, tickNs[RUN / 2] * 1e-6, tickNs[RUN * 99 / 100] * 1e-6));
        Geoforge.LOG.info("SEATEST done");
        tick = Integer.MIN_VALUE + 1;
        for (int j = -SIDE; j <= SIDE; j++) for (int i = -SIDE; i <= SIDE; i++) level.setChunkForced((cx >> 4) + i, (cz >> 4) + j, false);
        server.halt(false);
    }

    /** The nearest place with waves as high as they get, and 300 blocks of it all around. */
    private static void find(SeaSurface sea, double x, double z) {
        for (int r = 0; r < 400; r++) for (int i = 0; i < Math.max(1, 8 * r); i++) {
            double a = 2 * Math.PI * i / Math.max(1, 8 * r), px = x + 256 * r * Math.cos(a), pz = z + 256 * r * Math.sin(a);
            boolean deep = true;
            for (int k = 0; k < 9 && deep; k++) deep = sea.sea.limit(px + (k % 3 - 1) * 300, pz + (k / 3 - 1) * 300) >= sea.highest;
            if (deep) { cx = (int) px; cz = (int) pz; return; }
        }
        throw new IllegalStateException("no deep sea near");
    }
}
