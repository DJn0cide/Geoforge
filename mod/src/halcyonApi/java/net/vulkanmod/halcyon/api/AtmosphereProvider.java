// Compile-time copy of Halcyon's API (not shipped in the Geoforge jar; Halcyon provides the real class). Keep in sync with
// Halcyon src/main/java/net/vulkanmod/halcyon/api/AtmosphereProvider.java.
package net.vulkanmod.halcyon.api;

/**
 * Source of weather data for Halcyon's volumetric atmosphere (clouds, fog, rain). Register an implementation under
 * the Fabric entrypoint {@code "halcyon:atmosphere"}; the available provider with the highest priority wins, and
 * Halcyon's own vanilla fallback is used when none is available.
 *
 * <p>Called from Halcyon's map worker thread as well as the render thread: implementations must be thread-safe.
 * Results must be a pure function of position and game time (so maps can be refreshed piecemeal without seams).
 */
public interface AtmosphereProvider {
    /** Higher wins among available providers. */
    default int priority() { return 0; }

    /** False while this provider has nothing to say (wrong world or dimension, data still loading). */
    default boolean available() { return true; }

    /** Short name for logs and the debug overlay. */
    default String name() { return getClass().getSimpleName(); }

    /** Planet radius in blocks: Halcyon curves its cloud layers with it. */
    default double planetRadius() { return 6_371_000.0; }

    /** One column at world block coordinates x, z and game time in ticks (fractional, includes partial tick). */
    void sample(double x, double z, double gameTicks, AtmosphereSample out);

    /**
     * Optional terrain heights for fog maps (valley floors, water): an n x n grid (n <= 64) of columns starting at
     * block (x0, z0), {@code step} blocks apart, row-major. Writes the surface block Y into {@code surfaceY} and the
     * water surface Y (or NaN where dry) into {@code waterY}. Returns false when unsupported (Halcyon then uses
     * {@link AtmosphereSample#groundY}). Must be thread-safe like {@link #sample}.
     */
    default boolean fillTerrain(int x0, int z0, int step, int n, float[] surfaceY, float[] waterY) { return false; }

    /**
     * Bulk fill for maps: rows {@code row0 .. row0 + rows - 1} of an n x n grid of square cells of {@code cell}
     * blocks whose corner is at (originX, originZ); cell (i, j) is sampled at its centre. {@code out} holds
     * {@code rows * n} samples, row-major starting at row0. Override to vectorise or share per-row work.
     */
    default void fill(double originX, double originZ, double cell, int n, int row0, int rows, double gameTicks, AtmosphereSample[] out) {
        for (int r = 0; r < rows; r++) {
            double z = originZ + (row0 + r + 0.5) * cell;
            for (int i = 0; i < n; i++) sample(originX + (i + 0.5) * cell, z, gameTicks, out[r * n + i]);
        }
    }
}
