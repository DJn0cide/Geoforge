package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.PlanetView;
import com.geoforge.mod.compat.dh.LodSurface;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.GrassColor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The land of the planet's picture as it really is: the biome's top block and the share of ground its trees cover, in the mean colour of their textures (the player's
 * resource packs) with the biome's tint. Needs the world's own generator, so a player's own world.
 */
final class PlanetPainter implements PlanetView.Painter {
    /** Crowns shade themselves and the ground between them. */
    private static final float CROWN = 0.62f;
    /** Block textures are lighter than land is seen from above: sand as bright as snow would leave the picture no room. */
    private static final float LAND = 0.85f;
    /** Dust and shade between the blocks take some of their colour. Most of a red desert's: the violet air before it would make it pink. */
    private static final float COLOUR = 0.82f, RED = 0.5f;

    private enum Tint { NONE, GRASS, FOLIAGE }
    /** Mean colour of a block's upper side (linear), and whose tint it takes. */
    private record Look(float r, float g, float b, Tint tint) {}

    private final GeoChunkGenerator generator;
    private final ConcurrentHashMap<BlockState, Look> looks;
    private final LodSurface land = new LodSurface();
    private final float[] ground = new float[3], crown = new float[3];

    private PlanetPainter(GeoChunkGenerator generator, ConcurrentHashMap<BlockState, Look> looks) {
        this.generator = generator;
        this.looks = looks;
    }

    /** null where the generator is not at hand. */
    static Supplier<PlanetView.Painter> of() {
        var server = Minecraft.getInstance().getSingleplayerServer();       // not through GeoTerrainLodProvider: its interface is only there with the older renderer
        var level = server == null ? null : server.overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof GeoChunkGenerator g)) return null;
        var looks = new ConcurrentHashMap<BlockState, Look>();
        return () -> new PlanetPainter(g, looks);
    }

    @Override
    public void paint(ColumnSampler cs, int x0, int z0, int step, int n, float[] rgb) {
        land.cover(generator, cs, x0, z0, step, n);
        for (int k = 0; k < n * n; k++) {
            Biome b = land.biome[k].value();
            int gx = x0 + k % n * step, gz = z0 + k / n * step;
            colour(land.top[k], b, gx, gz, ground);
            float share = land.share[k];
            if (share > 0 && land.leaves[k] != null) {
                colour(land.leaves[k], b, gx, gz, crown);
                for (int i = 0; i < 3; i++) ground[i] = ground[i] * (1 - share) * (1 - 0.4f * share) + crown[i] * CROWN * share;
            }
            float grey = 0.2126f * ground[0] + 0.7152f * ground[1] + 0.0722f * ground[2];
            float red = Math.clamp((ground[0] / Math.max(ground[1], 1e-3f) - 1.1f) / 1.4f, 0, 1), keep = COLOUR + (RED - COLOUR) * red;
            for (int i = 0; i < 3; i++) rgb[3 * k + i] = (grey + (ground[i] - grey) * keep) * LAND * (1 - 0.15f * red);
        }
    }

    private void colour(BlockState st, Biome b, int gx, int gz, float[] out) {
        Look l = looks.computeIfAbsent(st, PlanetPainter::look);
        int tint = l.tint == Tint.GRASS ? b.getGrassColor(gx, gz) : l.tint == Tint.FOLIAGE ? b.getFoliageColor() : 0xFFFFFF;
        out[0] = l.r * linear(tint >> 16);
        out[1] = l.g * linear(tint >> 8);
        out[2] = l.b * linear(tint);
    }

    private static float linear(int eight) {
        float c = (eight & 255) / 255f;
        return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4f);
    }

    private static Look look(BlockState st) {
        Minecraft mc = Minecraft.getInstance();
        float[] mean = null;
        boolean tinted = false;
        try {
            var model = mc.getBlockRenderer().getBlockModel(st);
            var quads = model.getQuads(st, Direction.UP, RandomSource.create(42));
            TextureAtlasSprite sprite = quads.isEmpty() ? model.getParticleIcon() : quads.getFirst().getSprite();
            tinted = quads.isEmpty() || quads.getFirst().isTinted();
            mean = mean(sprite);
        } catch (Exception ignored) {}      // a mod's model that wants more than this: its colour on maps will do
        if (mean == null) {
            int c = st.getMapColor(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO).col;
            return new Look(linear(c >> 16) * 0.75f, linear(c >> 8) * 0.75f, linear(c) * 0.75f, Tint.NONE);
        }
        int tint = -1;
        if (tinted) try { tint = mc.getBlockColors().getColor(st, null, null, 0); } catch (RuntimeException ignored) {}
        if (tint == -1) return new Look(mean[0], mean[1], mean[2], Tint.NONE);
        if (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || (tint & 0xFFFFFF) == (GrassColor.getDefaultColor() & 0xFFFFFF)) return new Look(mean[0], mean[1], mean[2], Tint.GRASS);
        if ((tint & 0xFFFFFF) == (FoliageColor.getDefaultColor() & 0xFFFFFF)) return new Look(mean[0], mean[1], mean[2], Tint.FOLIAGE);
        return new Look(mean[0] * linear(tint >> 16), mean[1] * linear(tint >> 8), mean[2] * linear(tint), Tint.NONE);
    }

    /** Of the texture's file: the pixels that are no holes. */
    private static float[] mean(TextureAtlasSprite sprite) throws java.io.IOException {
        var file = sprite.contents().name().withPath(p -> "textures/" + p + ".png");
        try (var in = Minecraft.getInstance().getResourceManager().open(file); NativeImage im = NativeImage.read(in)) {
            double r = 0, g = 0, b = 0;
            int n = 0, by = Math.max(1, im.getWidth() / 64);
            for (int y = 0; y < im.getHeight(); y += by) for (int x = 0; x < im.getWidth(); x += by) {
                int c = im.getPixelRGBA(x, y);          // alpha, blue, green, red
                if (c >>> 24 < 128) continue;
                r += linear(c); g += linear(c >> 8); b += linear(c >> 16);
                n++;
            }
            return n == 0 ? null : new float[]{(float) (r / n), (float) (g / n), (float) (b / n)};
        }
    }
}
