package com.geoforge.core.model;

import java.util.HashMap;
import java.util.Map;

/**
 * The surface of a sea for whoever asks for many points of one moment: keeps how high the trains are at the places around them (see {@link Sea#strengths}) and blends as the picture does.
 * One thread.
 */
public final class SeaField {
    private static final int TRAINS = Waves.TRAINS;
    /** Seconds in which most of a change is through, when the weather itself was changed. */
    private static final double EASE = 4, FORGET = 60;

    private static final class Place {
        final float[] first = new float[TRAINS], second = new float[TRAINS], shown = new float[TRAINS];
        long slot;
        double shift, at = Double.NaN;
    }

    private final Sea sea;
    private final Map<Long, Place> places = new HashMap<>();
    private final float[] strong = new float[TRAINS];
    private double now, shift, swept;

    public SeaField(Sea sea) { this.sea = sea; }

    /** The moment of all questions from now on: the waves' clock, and what the weather's clock is ahead of it. */
    public void moment(double seconds, double shift) {
        now = seconds;
        this.shift = shift;
        if (Math.abs(now - swept) < FORGET) return;
        swept = now;
        places.values().removeIf(p -> Math.abs(now - p.at) > FORGET);
    }

    private Place place(int x, int z) {
        Place p = places.computeIfAbsent((long) x << 32 | z & 0xFFFFFFFFL, k -> new Place());
        if (p.at == now) return p;
        double t = now / Sea.SLOT, past = now - p.at;
        long slot = (long) Math.floor(t);
        boolean fresh = !(Math.abs(past) < FORGET), moved = fresh || Math.abs(shift - p.shift) > 5;
        if (moved || slot != p.slot) {
            if (!moved && slot == p.slot + 1) System.arraycopy(p.second, 0, p.first, 0, TRAINS); else sea.strengths(slot, shift, x, z, p.first, 0);
            sea.strengths(slot + 1, shift, x, z, p.second, 0);
            p.slot = slot;
            p.shift = shift;
        }
        float f = (float) (t - slot), k = fresh ? 1 : (float) (1 - Math.exp(-Math.abs(past) / EASE));
        for (int i = 0; i < TRAINS; i++) p.shown[i] += (p.first[i] + (p.second[i] - p.first[i]) * f - p.shown[i]) * k;
        p.at = now;
        return p;
    }

    public void surface(double x, double z, double limit, double[] out) { surface(x, z, limit, 0, out); }

    /** Height over the flat sea and how steep it is along x and z, where waves may get as high as limit; later: some seconds after the moment, or before it. */
    public void surface(double x, double z, double limit, double later, double[] out) {
        double u = x / Sea.PLACE, v = z / Sea.PLACE;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        float fu = (float) (u - i), fv = (float) (v - j), a = (1 - fu) * (1 - fv), b = fu * (1 - fv), c = (1 - fu) * fv, d = fu * fv;
        float[] p = place(i, j).shown, q = place(i + 1, j).shown, r = place(i, j + 1).shown, s = place(i + 1, j + 1).shown;
        for (int n = 0; n < TRAINS; n++) strong[n] = p[n] * a + q[n] * b + r[n] * c + s[n] * d;
        sea.waves.surface(x, z, now + later, strong, 0, limit, out);
    }
}
