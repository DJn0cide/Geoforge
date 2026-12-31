package com.geoforge.mod.sea;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.Level;

/**
 * Whatever is in open sea rises and falls with it. The game's own physics stay as they are, in a frame that moves with the water: before an entity ticks it is moved by what the surface did, and
 * the places where the game asks the blocks for water (mixin/sea) get the wave's answer. Both sides; each moves what it moves anyway. Design: docs/files/Sea.md.
 */
public final class SeaRide {
    /** Blocks down to where waves are felt; how deep a boat may be under a wave and still floats; blocks a tick along a slope of one (gravity). */
    private static final double DEEP = 24, SUNK = 4, SLIDE = 9.81 / 400;
    /** Where a boat lies still: its floor under the surface. */
    private static final double DRAUGHT = 0.366;
    /** No wave moves anything farther in a tick: a teleport or a change of the weather. */
    private static final double MOST = 1.5;

    /** Test only (-Dgeoforge.seaTest): what all this costs. */
    private static final boolean MEASURE = System.getProperty("geoforge.seaTest") != null;
    public static long spent, asked;

    private SeaRide() {}

    /** The share of a wave's rise and fall so many blocks under the surface. */
    static double share(double depth) {
        double f = 1 - Math.max(0, depth) / DEEP;
        return f <= 0 ? 0 : f * f;
    }

    /** Before an entity that rides on nothing ticks. */
    public static void before(Entity e) {
        SeaSurface sea = SeaSurface.of(e.level());
        Afloat a = ((Afloat.Holder) e).geoforge$afloat();
        if (sea == null) { if (a != null) a.on = false; return; }
        long t = MEASURE ? System.nanoTime() : 0;
        go(e, sea, a);
        if (MEASURE) spent += System.nanoTime() - t;
    }

    private static void go(Entity e, SeaSurface sea, Afloat a) {
        double x = e.getX(), y = e.getY(), z = e.getZ(), limit;
        long tick = e.level().getGameTime();
        boolean was = a != null && a.on && tick - a.tick < 3;
        if (a != null) a.on = false;
        if (y > SeaSurface.FLAT + sea.highest / 2.0 + 2 || y < SeaSurface.FLAT - sea.highest / 2.0 - DEEP || !feels(e) || (limit = sea.limit(x, z)) < 0.05) return;
        if (a == null) a = ((Afloat.Holder) e).geoforge$makeAfloat();
        if (e instanceof FishingHook hook) { hook(hook, sea, a, limit); return; }
        double before = a.over;
        look(sea, a, x, z, limit);
        a.on = true;
        a.tick = tick;
        a.bottom = SeaSurface.FLAT - limit / 2 - 2;
        if (!movesHere(e) || e.noPhysics || e instanceof Player p && p.getAbilities().flying) return;
        double down = SeaSurface.FLAT + before - y;
        if (e instanceof Boat) {
            if (e.tickCount <= 1 && !was && Math.abs(y - SeaSurface.FLAT) < limit / 2 + 1) { e.setPos(x, a.surface - DRAUGHT, z); return; }      // put onto the flat sea, or saved on another wave
            if (a.surface > y - 1) e.resetFallDistance();
            if (down < 0 || down > SUNK) return;
        } else if (!e.isInWater()) return;
        double share = share(down), up = (a.over - before) * share;
        if (was && Math.abs(up) < MOST) e.setPos(x, y + up, z);
        if (!(e instanceof Boat) && e.isPushedByFluid()) e.setDeltaMovement(e.getDeltaMovement().add(-a.slopeX * SLIDE * share, 0, -a.slopeZ * SLIDE * share));
    }

    private static void look(SeaSurface sea, Afloat a, double x, double z, double limit) {
        sea.surface(x, z, limit, a.at);
        if (MEASURE) asked++;
        a.over = a.at[0];
        a.surface = SeaSurface.FLAT + a.at[0];
        a.slopeX = a.at[1];
        a.slopeZ = a.at[2];
    }

    /** Whose client draws a flat sea swims and rows on one. */
    private static boolean feels(Entity e) {
        if (e.level().isClientSide) return true;
        ServerPlayer p = e instanceof ServerPlayer own ? own : e.getControllingPassenger() instanceof ServerPlayer rows ? rows : null;
        return p == null || SeaSurface.sees(p);
    }

    /** Does this side say where it is? Players and what they steer: their client; other creatures and boats: the server; the rest: both, each for itself. */
    static boolean movesHere(Entity e) {
        if (e.level().isClientSide) return e.isControlledByLocalInstance() || !(e instanceof LivingEntity || e instanceof Boat);
        return !(e instanceof ServerPlayer) && !(e.getControllingPassenger() instanceof Player);
    }

    /** A hook asks for the blocks all the time: it ticks on the flat sea. */
    private static void hook(FishingHook e, SeaSurface sea, Afloat a, double limit) {
        double before = a.hook;
        look(sea, a, e.getX(), e.getZ(), limit);
        if (e.getHookedIn() != null) { a.hooked = false; a.hook = 0; return; }
        double off = a.hooked && Math.abs(before - a.over) < MOST ? before : a.over;
        a.hooked = e.getY() - off < SeaSurface.FLAT + 0.5;
        if (!a.hooked) return;
        a.hook = off;
        e.setPos(e.getX(), e.getY() - off, e.getZ());
    }

    /** After it ticked. */
    public static void after(Entity e) {
        if (!(e instanceof FishingHook hook)) return;
        Afloat a = ((Afloat.Holder) e).geoforge$afloat();
        if (a == null || !a.hooked) return;
        if (hook.getHookedIn() != null) { a.hooked = false; return; }
        a.hook = e.getY() < SeaSurface.FLAT + 0.5 ? a.over : a.hook;
        e.setPos(e.getX(), e.getY() + a.hook, e.getZ());
    }

    /** The server throws out who hangs in the air for some seconds: not on a wave. */
    public static boolean carried(Entity e) {
        Afloat a = Afloat.of(e);
        return a != null && e.getBoundingBox().minY - 0.55 < a.surface + 1.5;
    }

    // ---- the client: others' boats and creatures, whose places come some ticks late ----

    /** Where to put an entity the server says is at x, y, z: as far over this client's wave as it was over the server's. */
    public static double arrives(Entity e, double x, double y, double z) {
        Level level = e.level();
        SeaSurface sea = SeaSurface.known(level);
        if (sea == null || y > SeaSurface.FLAT + sea.highest / 2.0 + 2 || y < SeaSurface.FLAT - sea.highest / 2.0 - DEEP || e instanceof Player p && p.getAbilities().flying) { forget(e); return y; }
        double limit = sea.limit(x, z);
        if (limit < 0.05) { forget(e); return y; }
        double here = sea.told(x, z, limit), down = SeaSurface.FLAT + here - y, share = down < -1 ? 0 : share(down), low = y - share * here;
        Afloat a = ((Afloat.Holder) e).geoforge$makeAfloat();
        double shown = a.on ? a.over : 0;
        if (!a.told || a.share != share) a.low = e.getY() - share * shown;
        a.told = true;
        a.share = share;
        a.lowTo = e instanceof Boat && Math.abs(low - SeaSurface.FLAT + DRAUGHT) < 1 ? SeaSurface.FLAT - DRAUGHT : low;       // the clocks differ by a tick now and then: a boat does not tremble for it
        return low + share * (SeaSurface.of(level) == null ? 0 : sea.now(x, z, limit));
    }

    private static void forget(Entity e) {
        Afloat a = ((Afloat.Holder) e).geoforge$afloat();
        if (a != null) a.told = false;
    }

    /** After it ticked, on the client: put onto the wave, and the hull laid along it. */
    public static void drawn(Entity e) {
        after(e);
        Afloat a = ((Afloat.Holder) e).geoforge$afloat();
        if (a == null) return;
        if (a.told && (e instanceof LivingEntity || e instanceof Boat) && !e.isControlledByLocalInstance()) {
            a.low += (a.lowTo - a.low) * (Math.abs(a.lowTo - a.low) > 4 ? 1 : 0.35);
            double over = 0;
            SeaSurface sea = a.on ? SeaSurface.of(e.level()) : null;
            if (sea != null) {
                double limit = sea.limit(e.getX(), e.getZ());
                over = limit < 0.05 ? 0 : sea.now(e.getX(), e.getZ(), limit);
                a.over = over;
                a.surface = SeaSurface.FLAT + over;
            }
            e.setPos(e.getX(), a.low + a.share * over, e.getZ());
        }
        if (e instanceof Boat) {
            boolean lies = a.on && Math.abs(a.surface - DRAUGHT - e.getY()) < 1;
            a.leanXO = a.leanX;
            a.leanZO = a.leanZ;
            a.leanX += ((float) (lies ? a.slopeX : 0) - a.leanX) * 0.35f;
            a.leanZ += ((float) (lies ? a.slopeZ : 0) - a.leanZ) * 0.35f;
        }
    }

    /** Down the slope, and round to lie along the wave: how much a boat turns a tick, degrees. */
    public static float slide(Boat boat, Afloat a) {
        boat.setDeltaMovement(boat.getDeltaMovement().add(-a.slopeX * SLIDE, 0, -a.slopeZ * SLIDE));
        double yaw = Math.toRadians(boat.getYRot()), sin = Math.sin(yaw), cos = Math.cos(yaw), ahead = -sin * a.slopeX + cos * a.slopeZ, right = -cos * a.slopeX - sin * a.slopeZ;
        return (float) (-ahead * right * 0.8);
    }
}
