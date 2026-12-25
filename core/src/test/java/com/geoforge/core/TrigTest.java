package com.geoforge.core;

import com.geoforge.core.math.Trig;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The world hangs on these: every bit must be the one of StrictMath. */
class TrigTest {
    private static void same(double x) {
        assertEquals(Double.doubleToLongBits(StrictMath.sin(x)), Double.doubleToLongBits(Trig.sin(x)), () -> "sin " + Double.toHexString(x));
        assertEquals(Double.doubleToLongBits(StrictMath.cos(x)), Double.doubleToLongBits(Trig.cos(x)), () -> "cos " + Double.toHexString(x));
    }

    @Test
    void sameBitsAsStrictMath() {
        for (double x : new double[]{0, -0.0, Double.MIN_VALUE, 1e18, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) same(x);
        for (int k = -20000; k <= 20000; k++) {
            double x = k * (Math.PI / 4);
            same(x);
            same(Math.nextUp(x));
            same(Math.nextDown(x));
        }
        var r = new SplittableRandom(5);
        for (int i = 0; i < 1_000_000; i++) same(switch (i & 3) {
            case 0 -> r.nextDouble(-7, 7);
            case 1 -> r.nextDouble(-1e6, 1e6);
            case 2 -> Double.longBitsToDouble(r.nextLong());
            default -> r.nextDouble(-1, 1) * Math.pow(2, r.nextInt(-30, 20));
        });
    }
}
