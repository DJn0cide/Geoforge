package com.geoforge.core.model;

/**
 * What is in the water of a place, wherever there is some: a pure function of climate, height and weather, so near and far, server and clients agree. Halcyon makes colour, sight and darkness
 * of it (its water.glsl). First values, tuned by eye. Design: docs/superpowers/specs/2026-12-30-water-design.md, section 7.
 */
final class WaterBody {
    private WaterBody() {}

    /**
     * Writes dirt, plants and peat, 0 to 1 each.
     * @param humid the climate's humidity, 0 to 1; mean: degC of the season; height: of the place above the sea (below 0: the bed); land: mean height of the land around; wind: blocks a second
     */
    static void of(double humid, double mean, double height, double land, double rain, double wind, float[] out, int at) {
        double depth = Math.max(0, -height), warm = step(8, 22, mean);
        // fresh water: clear in the mountains, muddy where few plants hold the ground and after rain; low wet land steeps it like tea
        double low = 1 - step(15, 60, land), marsh = step(0.62, 0.78, humid) * (1 - step(8, 32, land)) * step(1, 7, mean), bog = 0.6 * step(0.6, 0.75, humid) * (1 - step(3, 10, mean)) * low;
        double dirt = (0.05 + 0.3 * low + 0.35 * (1 - step(0.15, 0.55, humid))) * (1 - 0.6 * marsh) + 0.2 * rain * (0.3 + 0.7 * low);
        double plants = 0.04 + 0.2 * warm * low + 0.5 * marsh, peat = Math.max(0.6 * marsh, bog);
        // the sea: a little of both at the coast, more plants where it is cool, waves stir up a shallow bed; nearly nothing far out
        double shore = Math.exp(-depth / 25), shelf = Math.exp(-depth / 90), cool = 1 - step(17, 25, mean);
        double seaDirt = shore * (0.03 + 0.07 * humid + 0.08 * step(6, 16, wind)), seaPlants = 0.025 + shelf * (0.03 + 0.16 * cool);
        double fresh = step(-10, 4, height);
        out[at] = (float) Math.min(1, seaDirt + (dirt - seaDirt) * fresh);
        out[at + 1] = (float) Math.min(1, seaPlants + (plants - seaPlants) * fresh);
        out[at + 2] = (float) Math.min(1, peat * fresh);
    }

    private static double step(double a, double b, double x) { double t = Math.max(0, Math.min(1, (x - a) / (b - a))); return t * t * (3 - 2 * t); }
}
