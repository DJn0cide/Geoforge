package com.geoforge.mod.world;

import com.geoforge.mod.Geoforge;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps fast travel (elytra, vehicles, modded aircraft at up to 100+ blocks/s) inside what chunk generation can
 * supply, so a player never outruns the world and the server never piles up half-generated chunks until it runs out
 * of memory. Each tick, for every player (or the vehicle they ride) in a Geoforge world:
 * <ul>
 * <li>speed above {@code maxSpeed} is slowed down to it;</li>
 * <li>if the chunks where they will be in ~1.5 s are not generated yet, they are slowed proportionally;</li>
 * <li>if the chunk they are entering is not generated, they are held at their last safe position;</li>
 * <li>when the server heap is nearly full, everyone is capped to {@code lowMemorySpeed} until it recovers.</li>
 * </ul>
 * Config: config/geoforge/travel.json.
 */
public final class TravelGovernor {
    private TravelGovernor() {}

    public static volatile double maxSpeed = 100, lowMemorySpeed = 30, lookAheadSeconds = 1.5;
    public static volatile boolean enabled = true;

    private record Track(Vec3 pos, Vec3 safe, long tick) {}
    private static final Map<UUID, Track> TRACK = new HashMap<>();
    private static long tick;

    public static void load() {
        Path p = FabricLoader.getInstance().getConfigDir().resolve("geoforge/travel.json");
        try {
            if (!Files.exists(p)) {
                JsonObject o = new JsonObject();
                o.addProperty("_comment", "Fast-travel governor for Geoforge worlds. maxSpeed: blocks/s cap for players and their vehicles "
                        + "(generation on an 8-core CPU keeps up to ~100-120 at view distance 8). lowMemorySpeed: cap while the heap is nearly "
                        + "full. lookAheadSeconds: how far ahead chunks must already exist.");
                o.addProperty("enabled", true);
                o.addProperty("maxSpeed", maxSpeed);
                o.addProperty("lowMemorySpeed", lowMemorySpeed);
                o.addProperty("lookAheadSeconds", lookAheadSeconds);
                Files.createDirectories(p.getParent());
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(o));
                return;
            }
            JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
            if (o.has("enabled")) enabled = o.get("enabled").getAsBoolean();
            if (o.has("maxSpeed")) maxSpeed = Math.max(5, o.get("maxSpeed").getAsDouble());
            if (o.has("lowMemorySpeed")) lowMemorySpeed = Math.max(5, o.get("lowMemorySpeed").getAsDouble());
            if (o.has("lookAheadSeconds")) lookAheadSeconds = Math.max(0.5, o.get("lookAheadSeconds").getAsDouble());
        } catch (Exception e) {
            Geoforge.LOG.warn("Geoforge: could not read {}: {}", p, e.toString());
        }
    }

    public static void reset() { TRACK.clear(); }

    private static boolean lowMemory() {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        return used > 0.85 * rt.maxMemory();
    }

    public static void tick(MinecraftServer server) {
        tick++;
        if (!enabled || GeoChunkGenerator.ACTIVE == null) return;
        boolean lowMem = (tick % 20 == 0) ? (memFlag = lowMemory()) : memFlag;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            ServerLevel level = p.serverLevel();
            if (!(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator)) continue;
            if (p.isSpectator()) continue;
            Entity mover = p.getRootVehicle();
            Vec3 pos = mover.position();
            Track tr = TRACK.get(p.getUUID());
            if (tr == null || tr.tick != tick - 1 || pos.distanceToSqr(tr.pos) > 400 * 400) {   // new, or teleported
                TRACK.put(p.getUUID(), new Track(pos, pos, tick));
                continue;
            }
            Vec3 step = pos.subtract(tr.pos);
            double speed = Math.hypot(step.x, step.z) * 20;                                    // blocks/s, horizontal
            ServerChunkCache cache = level.getChunkSource();
            Vec3 safe = tr.safe;
            // never enter a chunk that is not generated: hold at the last safe position
            if (cache.getChunkNow((int) Math.floor(pos.x) >> 4, (int) Math.floor(pos.z) >> 4) == null) {
                hold(p, mover, safe);
                TRACK.put(p.getUUID(), new Track(safe, safe, tick));
                continue;
            }
            safe = pos;
            double cap = lowMem ? lowMemorySpeed : maxSpeed;
            if (speed > 8) {
                // how much of the path ahead is ready?
                double ux = step.x / Math.max(1e-6, Math.hypot(step.x, step.z)), uz = step.z / Math.max(1e-6, Math.hypot(step.x, step.z));
                double reach = speed * lookAheadSeconds;
                int missing = 0, probes = 0;
                for (double d = 16; d <= reach + 16; d += 16) {
                    for (int side = -1; side <= 1; side++) {
                        double x = pos.x + ux * d - uz * side * 16, z = pos.z + uz * d + ux * side * 16;
                        probes++;
                        if (cache.getChunkNow((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4) == null) missing++;
                    }
                }
                if (probes > 0 && missing > 0) {
                    double ready = 1 - (double) missing / probes;
                    cap = Math.min(cap, Math.max(10, speed * (0.35 + 0.6 * ready)));
                }
            }
            if (speed > cap) slow(p, mover, cap / speed);
            TRACK.put(p.getUUID(), new Track(pos, safe, tick));
        }
        if (tick % 1200 == 0) TRACK.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }

    private static boolean memFlag;

    private static void slow(ServerPlayer p, Entity mover, double factor) {
        Vec3 v = mover.getDeltaMovement();
        Vec3 nv = new Vec3(v.x * factor, v.y, v.z * factor);
        mover.setDeltaMovement(nv);
        mover.hurtMarked = true;
        p.connection.send(new ClientboundSetEntityMotionPacket(mover.getId(), nv));
        if (mover != p) p.connection.send(new ClientboundSetEntityMotionPacket(p.getId(), new Vec3(p.getDeltaMovement().x * factor, p.getDeltaMovement().y, p.getDeltaMovement().z * factor)));
    }

    private static void hold(ServerPlayer p, Entity mover, Vec3 safe) {
        mover.setDeltaMovement(Vec3.ZERO);
        if (mover == p) p.connection.teleport(safe.x, safe.y, safe.z, p.getYRot(), p.getXRot());
        else {
            mover.teleportTo(safe.x, safe.y, safe.z);
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket(mover));
        }
        p.connection.send(new ClientboundSetEntityMotionPacket(mover.getId(), Vec3.ZERO));
    }
}
