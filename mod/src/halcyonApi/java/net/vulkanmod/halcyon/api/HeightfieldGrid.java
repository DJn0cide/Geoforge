// Compile-time copy of Halcyon's API (not shipped in the Geoforge jar; Halcyon provides the real class). Keep in sync with
// Halcyon src/main/java/net/vulkanmod/halcyon/api/HeightfieldGrid.java.
package net.vulkanmod.halcyon.api;

/** Output of {@link TerrainLodProvider#heightfield}: row-major n x n columns. Colours are sRGB 0xRRGGBB. */
public final class HeightfieldGrid {
    public static final int MAX = 64;
    public static final byte DRY = 0, WATER = 1, LAVA = 2, ICE = 3;

    /** Top of the ground (block y + 1, i.e. the walkable surface). */
    public final float[] ground = new float[MAX * MAX];
    /** Ground colour (top face as seen from above). */
    public final int[] groundColor = new int[MAX * MAX];
    /** Water (or lava / ice) surface y; only meaningful where {@link #liquid} != DRY. */
    public final float[] water = new float[MAX * MAX];
    public final byte[] liquid = new byte[MAX * MAX];
    /** Water colour (biome water tint) where {@link #liquid} is WATER or ICE. */
    public final int[] waterColor = new int[MAX * MAX];
    /** Height of the tree canopy above the ground (0 = open ground) and its colour. */
    public final float[] canopy = new float[MAX * MAX];
    public final int[] canopyColor = new int[MAX * MAX];
}
