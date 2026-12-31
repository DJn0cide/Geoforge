package com.geoforge.mod.client.sea;

import com.geoforge.mod.Geoforge;
import com.geoforge.mod.sea.SeaSurface;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Does the player's boat lie on the wave the picture shows, frame by frame? -Dgeoforge.seaRide=x,z,world,folder: opens the world, sits in a boat at x, z, waits, rows, swims, sinks, takes pictures
 * into the folder, writes "SEARIDE" lines and closes the game. For two players: the first with -Dgeoforge.seaRide.port=n opens its world to others and waits for one, the second has @localhost:n for
 * a world and -Dgeoforge.seaRide.watch=true: it only looks at the first.
 */
public final class SeaRideTest {
    private static final String[] AT = System.getProperty("geoforge.seaRide", "").split(",");
    private static final boolean WATCH = Boolean.getBoolean("geoforge.seaRide.watch");
    private static final int LOAD = 400, PORT = Integer.getInteger("geoforge.seaRide.port", 0);
    private static final Set<String> GO_ON = Set.of("selectWorld.backupJoinSkipButton", "gui.proceed", "gui.yes");
    private static int tick;
    private static boolean opened;
    private static final Map<String, double[]> seen = new TreeMap<>();
    private static final Map<Integer, double[]> before = new TreeMap<>();

    private SeaRideTest() {}

    public static void init() { if (AT.length > 3) ClientTickEvents.END_CLIENT_TICK.register(mc -> { try { step(mc); } catch (Throwable t) { Geoforge.LOG.error("SEARIDE failed", t); mc.stop(); } }); }

    private static void say(Minecraft mc, String command) { mc.player.connection.sendCommand(command); }

    private static void step(Minecraft mc) {
        if (!opened && mc.screen instanceof TitleScreen title) {
            opened = true;
            if (AT[2].startsWith("@")) ConnectScreen.startConnecting(title, mc, ServerAddress.parseString(AT[2].substring(1)), new ServerData("sea", AT[2].substring(1), ServerData.Type.OTHER), false, null);
            else mc.createWorldOpenFlows().openWorld(AT[2], mc::stop);
            return;
        }
        if (mc.level == null && mc.screen != null) for (var b : mc.screen.children())        // "experimental settings": as Halcyon's bench does with its own test worlds
            if (b instanceof Button button && button.active && button.getMessage().getContents() instanceof TranslatableContents c && GO_ON.contains(c.getKey())) { button.onPress(); return; }
        if (mc.level == null || mc.player == null) { if (WATCH && tick > LOAD) done(mc); return; }
        if (mc.player.isDeadOrDying()) { if (tick % 20 == 0) mc.player.respawn(); tick = Math.min(tick + 1, 39); return; }        // the last ride ends under water, and the world keeps that
        if (mc.screen != null) mc.setScreen(null);
        if (PORT > 0 && tick == 60 && !mc.getSingleplayerServer().isPublished()) {
            mc.getSingleplayerServer().setUsesAuthentication(false);        // test players have no accounts
            Geoforge.LOG.info("SEARIDE open: {}", mc.getSingleplayerServer().publishServer(net.minecraft.world.level.GameType.CREATIVE, true, PORT));
        }
        if (PORT > 0 && tick == LOAD - 100 && mc.player.connection.getOnlinePlayers().size() < 2) return;
        int t = tick++ - LOAD;
        if (tick == 40) {
            say(mc, "tick unfreeze");
            say(mc, "effect give @s minecraft:instant_health 1 10");
            say(mc, "gamemode creative");
            say(mc, "time set 3000");
            say(mc, "tp @s " + AT[0] + " " + (WATCH ? 72 : 75) + " " + AT[1] + (WATCH ? " 0 15" : ""));
            mc.player.getAbilities().flying = true;
            mc.player.onUpdateAbilities();
            mc.options.hideGui = true;
        }
        if (WATCH) {
            if (t > 0) look(mc, "others");
            for (Entity e : mc.level.entitiesForRendering()) if (e instanceof Boat && e.distanceTo(mc.player) < 60) mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, e.position());
            if (t > 0 && t % 150 == 0) shoot(mc, "watch" + t);
            return;
        }
        if (t == 0) {
            mc.player.getAbilities().flying = false;
            mc.player.onUpdateAbilities();
            say(mc, "kill @e[type=boat]");
            say(mc, "summon boat " + AT[0] + " 63 " + AT[1]);
        }
        if (t == 20) say(mc, "ride @s mount @e[type=boat,limit=1,sort=nearest]");
        if (t == 30) say(mc, "gamemode survival");
        if (t > 80 && t < 380) look(mc, "boat, still");
        if (t == 200) mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        if (t == 380) { mc.options.setCameraType(CameraType.FIRST_PERSON); mc.options.keyUp.setDown(true); }
        if (t == 500) mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);          // over the trail it leaves
        if (t > 380 && t < 680) look(mc, "boat, rowed");
        if (t == 680) { mc.options.setCameraType(CameraType.FIRST_PERSON); mc.options.keyUp.setDown(false); say(mc, "ride @s dismount"); }
        if (t == 700) { say(mc, "tp @s ~4 ~ ~4"); mc.options.keyJump.setDown(true); }
        if (t > 760 && t < 1000) look(mc, "swimming");
        if (t == 1000) mc.options.keyJump.setDown(false);
        if (t > 1000 && t < 1200) look(mc, "sinking");
        if (t > 80 && t < 1200 && t % 60 == 0) shoot(mc, "ride" + t);
        if (t > 0 && t % 100 == 0) Geoforge.LOG.info(String.format("SEARIDE %d: at %.1f %.2f %.1f, in %s, in water %b, under %b, air %d, health %.0f, fps %d", t, mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getVehicle(),
                mc.player.isInWater(), mc.player.isUnderWater(), mc.player.getAirSupply(), mc.player.getHealth(), mc.getFps()));
        if (t == 1200) done(mc);
    }

    /** What the frames until the next tick show: how far things are under the wave of the same frame, and how unevenly they move. */
    private static void look(Minecraft mc, String part) {
        SeaSurface sea = SeaSurface.of(mc.level);
        String name = sea == null ? part + ", flat sea" : part;
        Entity own = mc.player.getRootVehicle();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (WATCH ? e == own || !(e instanceof Boat || e instanceof Player && !e.isPassenger()) : e != own) continue;
            if (e.distanceTo(mc.player) > 60) continue;
            double[] o = seen.computeIfAbsent(name + ", " + e.getType().toShortString(), k -> new double[]{0, 0, 99, -99, 0, 0, 0});
            for (int i = 0; i < 4; i++) {
                double p = i / 4.0, x = e.xo + (e.getX() - e.xo) * p, y = e.yo + (e.getY() - e.yo) * p, z = e.zo + (e.getZ() - e.zo) * p, limit = sea == null ? 0 : sea.limit(x, z), over = limit < 0.05 ? 0 : sea.at(x, z, limit, (p - 2) / 20), gap = SeaSurface.FLAT + over - y;
                o[0]++;
                o[1] += gap;
                o[2] = Math.min(o[2], gap);
                o[3] = Math.max(o[3], gap);
                o[6] = Math.max(o[6], Math.abs(over));
            }
            double[] b = before.computeIfAbsent(e.getId(), k -> new double[]{e.getY(), 0});
            double step = e.getY() - b[0];
            o[4] = Math.max(o[4], Math.abs(step - b[1]));
            o[5] += Math.abs(step - b[1]);
            b[0] = e.getY();
            b[1] = step;
        }
    }

    private static void shoot(Minecraft mc, String name) {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            Files.createDirectories(Path.of(AT[3]));
            image.writeToFile(Path.of(AT[3], name + ".png"));
        } catch (Exception e) { Geoforge.LOG.error("SEARIDE picture failed", e); }
    }

    private static void done(Minecraft mc) {
        seen.forEach((k, o) -> Geoforge.LOG.info(String.format("SEARIDE %-24s %6.0f looks, under the wave drawn: middle %.2f, least %.2f, most %.2f; changes of speed a tick: middle %.4f, most %.3f; highest wave there %.1f",
                k, o[0], o[1] / o[0], o[2], o[3], o[5] / (o[0] / 4), o[4], o[6])));
        Geoforge.LOG.info("SEARIDE done");
        mc.options.hideGui = false;
        mc.stop();
    }
}
