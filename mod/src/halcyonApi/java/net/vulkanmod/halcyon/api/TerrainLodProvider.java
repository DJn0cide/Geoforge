// Compile-time copy of Halcyon's API (not shipped in the Geoforge jar; Halcyon provides the real class). Keep in sync with
// Halcyon src/main/java/net/vulkanmod/halcyon/api/TerrainLodProvider.java.
package net.vulkanmod.halcyon.api;

/**
 * Source of far terrain for Halcyon's LODs (see docs/LOD_PLAN.md). Register an implementation under the Fabric
 * entrypoint {@code "halcyon:terrain"}; the available provider with the highest priority wins. Without one, Halcyon
 * draws no far terrain.
 *
 * <p>Called from Halcyon's LOD worker threads: implementations must be thread-safe, and results must be a pure
 * function of position (tiles are generated piecemeal and must meet without seams).
 */
public interface TerrainLodProvider {
    /** Higher wins among available providers. */
    default int priority() { return 0; }

    /** False while this provider has nothing to say (wrong world or dimension, data still loading). Render thread. */
    default boolean available() { return true; }

    /** Short name for logs. */
    default String name() { return getClass().getSimpleName(); }

    /** Identity of the current world: when it changes, every LOD tile is rebuilt. Render thread. */
    default Object worldKey() { return this; }

    /** Planet radius in blocks (far terrain sinks below the horizon with it); 0 = flat. */
    default double planetRadius() { return 0.0; }

    /**
     * Tier 1: an n x n grid (n <= {@link HeightfieldGrid#MAX}) of columns at block (x0 + i * step, z0 + j * step),
     * row-major (j = row). Fills every array of {@code out} for those n * n entries.
     */
    void heightfield(int x0, int z0, int step, int n, HeightfieldGrid out);

    /** Whether {@link #columns} can be called now (tier 2). Render thread. */
    default boolean hasColumns() { return false; }

    /**
     * Tier 2: an n x n grid (n <= {@link ColumnGrid#MAX}) of block columns covering [x0 + i * step, x0 + (i + 1) * step)
     * (same for z), row-major. Each column lists its solid and liquid segments bottom to top, as the chunks will look
     * from afar (terrain layers, water, trees, structures, buildings). Returns false if it can't (Halcyon then keeps
     * tier 1 there).
     */
    default boolean columns(int x0, int z0, int step, int n, ColumnGrid out) { return false; }
}
