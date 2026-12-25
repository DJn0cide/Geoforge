package com.geoforge.core.model;

/** Formulas of moist air. Temperatures in degC, relative humidity 0 to 1. */
public final class AirPhysics {
    private AirPhysics() {}

    private static final double A = 17.62, B = 243.12;             // Magnus, over water
    /** How far the day moves the temperature: this much in damp air, SWING_DRY more in dry air (as Equilibrium's Air). */
    private static final double SWING = 4, SWING_DRY = 9, WARMEST_HOUR = 15;

    /** The temperature at which air of this temperature and humidity begins to let its water go. */
    public static double dewPoint(double t, double rh) {
        double g = Math.log(Math.max(rh, 1e-4)) + A * t / (B + t);
        return B * g / (A - g);
    }

    /** Relative humidity of air of temperature t with this dew point. */
    public static double relative(double t, double dewPoint) { return Math.exp(A * dewPoint / (B + dewPoint) - A * t / (B + t)); }

    /** What the hour (0 to 24, 6 = sunrise) adds to the day's mean temperature. */
    public static double daySwing(double hour, double humidity) {
        return swing(humidity) * dayWave(hour);
    }
    /** How far that goes in air of this humidity, and how much of it at an hour: 1 when it is warmest, -1 when coldest. */
    static double swing(double humidity) { return SWING + SWING_DRY * (1 - humidity); }
    /** How far a clear night has cooled the ground, 0 to 1, by the hour (6 to 30): from sunset on, most at sunrise, gone when the sun has warmed the land. */
    static double cooled(double hour) {
        double h = hour < 14 ? hour + 24 : hour, on = Math.clamp((h - 18) / 11, 0, 1), off = Math.clamp((h - 30.5) / 4.5, 0, 1);
        return on * on * (3 - 2 * on) * (1 - off * off * (3 - 2 * off));
    }
    /** How much of what plants breathe out stays between them, 0 to 1, by the hour: most when the evening calms the air and again before the sun stirs it. */
    static double breathed(double hour) {
        return 0.25 + 0.75 * (1 - (1 - near(hour, 20, 5.5)) * (1 - near(hour, 6.5, 5.5)));
    }
    private static double near(double hour, double at, double wide) {
        double d = Math.abs(hour % 24 - at), c = Math.cos(Math.min(Math.min(d, 24 - d) / wide, 1) * Math.PI / 2);
        return c * c;
    }
    static double dayWave(double hour) { return Math.cos(2 * Math.PI * (hour - WARMEST_HOUR) / 24); }
}
