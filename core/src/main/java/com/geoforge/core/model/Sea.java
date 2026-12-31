package com.geoforge.core.model;

/** How high the waves of a planet's sea are at a place and time: {@link Waves} with the wind of {@link Weather} and the depth of the land's model. Nothing is kept, any thread. */
public final class Sea {
    /** Strengths are worked out for places and moments so far apart, blocks and seconds; between them they blend. */
    public static final double PLACE = 2048, SLOT = 60;
    /** What raises a sea is the wind of the last ten minutes. */
    private static final int LOOKS = 5;
    private static final double BACK = 150;
    /** For tests: -Dgeoforge.seaWind=x,z,rough holds this wind over every sea, for the picture and for what floats. */
    private static final double[] HELD = held(System.getProperty("geoforge.seaWind"));
    private static double[] held(String s) { return s == null ? null : java.util.Arrays.stream(s.split(",")).mapToDouble(Double::parseDouble).toArray(); }

    public final Waves waves;
    private final Weather weather;
    private final WorldModel model;
    private final int highest;

    /** highest: the world's own limit (GeoSettings.highestWaves), blocks. */
    public Sea(WorldModel model, Weather weather, int highest) {
        this.highest = highest;
        this.model = model;
        this.weather = weather;
        waves = new Waves(model.settings.seed());
    }

    /** At place (px, pz) * PLACE and moment slot * SLOT of the waves' clock; shift: the weather's clock less that one. */
    public void strengths(long slot, double shift, int px, int pz, float[] out, int from) {
        if (HELD != null) { waves.strengths(HELD[0], HELD[1], HELD[2], out, from); return; }
        float[] w = new float[Weather.VALUES];
        double x = 0, z = 0, speed = 0, rough = 0;
        for (int i = 0; i < LOOKS; i++) {
            weather.at(px * PLACE, pz * PLACE, slot * SLOT + shift - i * BACK, w, 0);
            x += w[Weather.WIND_X];
            z += w[Weather.WIND_Z];
            speed += Math.hypot(w[Weather.WIND_X], w[Weather.WIND_Z]);
            rough += rough(w[Weather.STORM], w[Weather.INSTABILITY]);
        }
        double along = Math.max(Math.hypot(x, z), 1e-6);
        waves.strengths(x / along * speed / LOOKS, z / along * speed / LOOKS, rough / LOOKS, out, from);
    }

    /** From how many directions the wind blows, 0 to 1. */
    static double rough(double storm, double instability) { return Math.min(1, 0.2 + 0.6 * storm + 0.2 * instability); }

    /** How high waves may get at a place of the planet, trough to crest; what stands in the water there is not known here. */
    public double limit(double x, double z) { return limit(-model.l0.elevation(model.toMapX(x), model.toMapZ(z))); }

    /** The same over so many blocks of water. */
    public double limit(double depth) { return Math.min(highest, Waves.limit(depth)); }
}
