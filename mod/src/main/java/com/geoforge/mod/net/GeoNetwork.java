package com.geoforge.mod.net;

import com.geoforge.core.GeoSettings;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.sea.SeaSurface;
import com.geoforge.mod.world.LocalRain;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Client/server messages:
 * <ul><li>S2C {@code geoforge:world_info}: the Geoforge settings of the overworld, sent on join, so the client can
 * build (or reuse, in singleplayer) the same macro model for the in-game map;</li>
 * <li>C2S {@code geoforge:teleport}: teleport request from the map (needs permission level 2, like /tp).</li></ul>
 */
public final class GeoNetwork {
    private GeoNetwork() {}

    public record WorldInfo(GeoSettings settings) implements CustomPacketPayload {
        public static final Type<WorldInfo> TYPE = new Type<>(Geoforge.id("world_info"));
        public static final StreamCodec<FriendlyByteBuf, WorldInfo> CODEC = StreamCodec.of((buf, p) -> writeSettings(buf, p.settings), buf -> new WorldInfo(readSettings(buf)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Whether a command holds the weather in a world with local weather, and then what it says: the client stops asking the air. */
    public record HeldWeather(boolean held, float rain, float thunder) implements CustomPacketPayload {
        public static final Type<HeldWeather> TYPE = new Type<>(Geoforge.id("held_weather"));
        public static final StreamCodec<FriendlyByteBuf, HeldWeather> CODEC = StreamCodec.of((buf, p) -> { buf.writeBoolean(p.held); buf.writeFloat(p.rain); buf.writeFloat(p.thunder); },
                buf -> new HeldWeather(buf.readBoolean(), buf.readFloat(), buf.readFloat()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void sendWeather(ServerPlayer player, ServerLevel level) {
        if (ServerPlayNetworking.canSend(player, HeldWeather.TYPE))
            ServerPlayNetworking.send(player, new HeldWeather(LocalRain.held(level), level.getRainLevel(1), level.getThunderLevel(1)));
    }

    /** C2S: this player sees waves, so they count for them; S2C: somebody does, so things float on them. */
    public record Waves(boolean on) implements CustomPacketPayload {
        public static final Type<Waves> TYPE = new Type<>(Geoforge.id("waves"));
        public static final StreamCodec<FriendlyByteBuf, Waves> CODEC = StreamCodec.of((buf, p) -> buf.writeBoolean(p.on), buf -> new Waves(buf.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void sendWaves(ServerPlayer player, boolean on) { if (ServerPlayNetworking.canSend(player, Waves.TYPE)) ServerPlayNetworking.send(player, new Waves(on)); }

    public record Teleport(int x, int z) implements CustomPacketPayload {
        public static final Type<Teleport> TYPE = new Type<>(Geoforge.id("teleport"));
        public static final StreamCodec<FriendlyByteBuf, Teleport> CODEC = StreamCodec.of((buf, p) -> { buf.writeVarInt(p.x); buf.writeVarInt(p.z); },
                buf -> new Teleport(buf.readVarInt(), buf.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void init() {
        PayloadTypeRegistry.playS2C().register(WorldInfo.TYPE, WorldInfo.CODEC);
        PayloadTypeRegistry.playS2C().register(HeldWeather.TYPE, HeldWeather.CODEC);
        PayloadTypeRegistry.playC2S().register(Teleport.TYPE, Teleport.CODEC);
        PayloadTypeRegistry.playS2C().register(Waves.TYPE, Waves.CODEC);
        PayloadTypeRegistry.playC2S().register(Waves.TYPE, Waves.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Waves.TYPE, (p, ctx) -> SeaSurface.sees(ctx.player(), p.on));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SeaSurface.sees(handler.player, false));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            GeoChunkGenerator gen = Geoforge.overworldGenerator(server);
            if (gen != null && ServerPlayNetworking.canSend(handler.player, WorldInfo.TYPE))
                ServerPlayNetworking.send(handler.player, new WorldInfo(gen.effectiveSettings()));
            if (gen != null) { sendWeather(handler.player, server.overworld()); sendWaves(handler.player, SeaSurface.counts()); }
        });
        ServerPlayNetworking.registerGlobalReceiver(Teleport.TYPE, (p, ctx) -> ctx.server().execute(() -> teleport(ctx.player(), p.x, p.z)));
    }

    private static void teleport(ServerPlayer player, int x, int z) {
        if (!player.hasPermissions(2)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("Geoforge map: teleporting needs operator permission (cheats)."), false);
            return;
        }
        ServerLevel level = player.server.overworld();
        if (Math.abs(x) > 29_999_000 || Math.abs(z) > 29_999_000) return;
        level.getChunk(x >> 4, z >> 4); // generate/load the target chunk so the heightmap is real
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1;
        player.teleportTo(level, x + 0.5, y, z + 0.5, player.getYRot(), player.getXRot());
    }

    static void writeSettings(FriendlyByteBuf b, GeoSettings s) {
        b.writeLong(s.seed()); b.writeVarInt(s.mapWidth()); b.writeVarInt(s.mapHeight());
        b.writeDouble(s.landFraction()); b.writeVarInt(s.plateCount()); b.writeDouble(s.mountainHeight()); b.writeDouble(s.erosion());
        b.writeDouble(s.riverDensity()); b.writeDouble(s.lakeDensity()); b.writeDouble(s.temperatureOffset()); b.writeDouble(s.humidityOffset());
        b.writeDouble(s.polarExtent()); b.writeInt(s.polarLayout()); b.writeVarInt(s.biomeSize()); b.writeDouble(s.structureSpacing());
        b.writeDouble(s.oreStrength()); b.writeDouble(s.geothermalStrength()); b.writeInt(s.spawnX()); b.writeInt(s.spawnZ()); b.writeDouble(s.horizontalScale()); b.writeDouble(s.worldScale()); b.writeVarInt(s.dayMinutes()); b.writeBoolean(s.seasons()); b.writeBoolean(s.localWeather()); b.writeVarInt(s.highestWaves());
    }

    static GeoSettings readSettings(FriendlyByteBuf b) {
        return new GeoSettings(b.readLong(), b.readVarInt(), b.readVarInt(), b.readDouble(), b.readVarInt(), b.readDouble(), b.readDouble(),
                b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readInt(), b.readVarInt(), b.readDouble(),
                b.readDouble(), b.readDouble(), b.readInt(), b.readInt(), b.readDouble(), b.readDouble(), b.readVarInt(), b.readBoolean(), b.readBoolean(), b.readVarInt());
    }
}
