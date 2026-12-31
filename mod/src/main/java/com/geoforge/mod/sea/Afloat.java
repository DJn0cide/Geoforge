package com.geoforge.mod.sea;

import net.minecraft.world.entity.Entity;

/** What the sea is for one entity this tick; every entity that ever was in open sea has one (SeaEntityMixin). */
public final class Afloat {
    /** Among waves, and the numbers below hold; else the game's flat sea. */
    public boolean on;
    /** y of the surface over or under it, how far that is above the flat sea, how it rises a block along x and z. */
    public double surface, over, slopeX, slopeZ;
    /** y from which down there is water in any wave. */
    public double bottom;

    final double[] at = new double[3];

    /** A fishing hook is over the flat sea while it ticks, and so much higher after. */
    double hook;
    boolean hooked;

    /** Client, others' boats and creatures: where they are over the flat sea, where the server says they are, and which share of the wave is theirs. */
    double low, lowTo, share;
    boolean told;
    /** The tick the numbers are of. */
    long tick;
    /** Client, boats: how the hull lies, as a slope; this tick and the one before. */
    public float leanX, leanZ, leanXO, leanZO;

    public interface Holder {
        Afloat geoforge$afloat();
        Afloat geoforge$makeAfloat();
    }

    /** Null: the flat sea. Who rides is where the lowest of all it rides on is. */
    public static Afloat of(Entity e) {
        Afloat a = ((Holder) e.getRootVehicle()).geoforge$afloat();
        return a != null && a.on ? a : null;
    }

    /** Is there water at this height, for a place at most a wave away from the surface? */
    public boolean water(double y) { return y < surface; }
}
