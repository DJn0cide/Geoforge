package com.geoforge.mod.client.sea;

import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.client.GeoClientModel;
import com.geoforge.mod.client.GeoforgeClient;
import com.geoforge.mod.net.GeoNetwork;
import com.geoforge.mod.sea.Afloat;
import com.geoforge.mod.sea.SeaSurface;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The client's side of the waves one feels: they count when this player sees them and the server says so. Render thread. */
public final class SeaClient {
    private static SeaSurface surface;
    /** When the renderer last asked how high waves may get: only who draws them does. */
    private static long drawn = Long.MIN_VALUE;
    private static boolean sees, counts;
    private static long asked;
    private static Level askedOf;

    private SeaClient() {}

    public static void init() {
        SeaSurface.client = level -> sees && counts ? surface(level) : null;
        SeaSurface.clientKnown = level -> counts ? surface(level) : null;
        ClientPlayNetworking.registerGlobalReceiver(GeoNetwork.Waves.TYPE, (p, ctx) -> counts = p.on());
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> { sees = counts = false; surface = null; askedOf = null; });
        ClientTickEvents.START_CLIENT_TICK.register(SeaClient::tick);
    }

    /** The sea of the overworld the player is in; null: elsewhere, or not known yet. */
    public static SeaSurface surface(Level level) {
        if (surface != null && level.getGameTime() == asked && level == askedOf) return surface;       // every entity asks
        WorldModel m = GeoClientModel.current();
        if (m == null || level != Minecraft.getInstance().level) return null;
        int highest = GeoforgeClient.worldSettings.highestWaves();        // not the model's: worlds that differ in nothing else share one
        if (surface == null || !surface.is(level, m, highest)) surface = new SeaSurface(level, m, highest);
        asked = level.getGameTime();
        askedOf = level;
        return surface;
    }

    /** The renderer draws waves this frame. */
    public static void draws() { drawn = System.nanoTime(); }

    private static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        boolean now = drawn != Long.MIN_VALUE && System.nanoTime() - drawn < 3_000_000_000L && GeoforgeClient.worldSettings != null;
        if (now == sees || mc.isPaused() || !ClientPlayNetworking.canSend(GeoNetwork.Waves.TYPE)) return;
        sees = now;
        ClientPlayNetworking.send(new GeoNetwork.Waves(now));
    }

    private static final Vector3f UP = new Vector3f(0, 1, 0);

    /** Lays what is drawn at the boat's own place along the wave under it; null: it lies flat. */
    public static Quaternionf lean(Entity boat, float partial) {
        Afloat a = ((Afloat.Holder) boat).geoforge$afloat();
        if (a == null) return null;
        float x = Mth.lerp(partial, a.leanXO, a.leanX), z = Mth.lerp(partial, a.leanZO, a.leanZ);
        return x * x + z * z < 1e-6f ? null : new Quaternionf().rotationTo(UP, new Vector3f(-x, 1, -z).normalize());
    }

    /** The same for who sits in it. */
    public static void leanRider(Entity rider, Entity boat, float partial, PoseStack pose) {
        Quaternionf q = lean(boat, partial);
        if (q == null) return;
        double x = Mth.lerp(partial, boat.xOld, boat.getX()) - Mth.lerp(partial, rider.xOld, rider.getX()), y = Mth.lerp(partial, boat.yOld, boat.getY()) - Mth.lerp(partial, rider.yOld, rider.getY()),
                z = Mth.lerp(partial, boat.zOld, boat.getZ()) - Mth.lerp(partial, rider.zOld, rider.getZ());
        pose.translate(x, y, z);
        pose.mulPose(q);
        pose.translate(-x, -y, -z);
    }
}
