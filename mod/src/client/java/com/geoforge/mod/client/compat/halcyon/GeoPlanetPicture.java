package com.geoforge.mod.client.compat.halcyon;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.io.PlanetViewIO;
import com.geoforge.core.model.PlanetView;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.client.GeoforgeClient;
import com.geoforge.mod.world.ModelCache;
import net.minecraft.client.Minecraft;
import net.vulkanmod.halcyon.api.PlanetPicture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * The world's own planet from above, for the End's sky (entrypoint "halcyon:planet"; only loaded when Halcyon asks). Made once a world in the background, after the
 * model, and kept beside it in geoforge-cache; also for players on a server, whose game knows the world's settings.
 */
public final class GeoPlanetPicture implements PlanetPicture {
    private String asked;
    private CompletableFuture<Path> file;

    @Override
    public void prepare(View v) { file(v); }

    @Override
    public CompletableFuture<Ground> ground(View v) {
        CompletableFuture<Path> f = file(v);
        return f == null ? null : f.thenApplyAsync(p -> {
            try {
                PlanetView.Picture g = PlanetViewIO.read(p);
                return new Ground(g.size(), g.latitude(), g.rgba());
            } catch (Exception e) {
                throw new IllegalStateException("unreadable: " + p, e);
            }
        });
    }

    private synchronized CompletableFuture<Path> file(View w) {
        GeoSettings s = GeoforgeClient.worldSettings;
        if (s == null) return null;
        PlanetView.View v = new PlanetView.View(w.size(), w.away(), w.half(), w.sunEast(), w.sunUp(), w.sunSouth());
        boolean real = Minecraft.getInstance().getSingleplayerServer() != null;       // only its own game knows a world's biomes
        String name = PlanetViewIO.fileName(s, v, real);
        if (name.equals(asked)) return file;
        asked = name;
        Path p = ModelCache.cacheDir().resolve(name);
        if (readable(p)) return file = CompletableFuture.completedFuture(p);
        CompletableFuture<Path> made = new CompletableFuture<>();
        ModelCache.request(s).whenComplete((m, broken) -> {
            if (m == null) { made.completeExceptionally(broken); return; }
            Thread t = new Thread(() -> {
                try {
                    long t0 = System.nanoTime();
                    PlanetViewIO.write(PlanetView.paint(m, v, Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 1, 4), PlanetPainter.of()), p);
                    ModelCache.prunePictures();
                    Geoforge.LOG.info("Picture of the planet made in {} s ({} kB)", String.format("%.1f", (System.nanoTime() - t0) / 1e9), Files.size(p) >> 10);
                    made.complete(p);
                } catch (Throwable e) {
                    Geoforge.LOG.warn("Geoforge: no picture of the planet: {}", e.toString());
                    made.completeExceptionally(e);
                }
            }, "Geoforge planet picture");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        });
        return file = made;
    }

    private static boolean readable(Path p) {
        try {
            if (!Files.exists(p)) return false;
            Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));      // pruning keeps what was used last
            PlanetViewIO.check(p);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
