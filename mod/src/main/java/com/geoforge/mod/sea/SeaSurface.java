package com.geoforge.mod.sea;

import com.geoforge.core.model.CalmGrid;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.Sea;
import com.geoforge.core.model.SeaField;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoWeather;
import com.geoforge.mod.net.GeoNetwork;
import com.geoforge.mod.world.GeoChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * The surface of a Geoforge overworld's sea, as high as it stands now: what floats asks here, on both sides, and Halcyon draws the same (docs/files/Sea.md). One thread: the level's own.
 */
public final class SeaSurface {
    /** y of the flat sea's surface. */
    public static final double FLAT = ColumnSampler.SEA_Y + 8 / 9.0;
    /** From so little water on nothing gets higher. */
    private static final int DEEP = 113;
    /** A frame shows the way to an entity's last place, and its waves two ticks after the one that place was worked out in. */
    private static final int AHEAD = 2;

    /** The client's sea if its player sees waves and the server counts them, else null; and the sea whoever sees it. Set by the client. */
    public static volatile Function<Level, SeaSurface> client = level -> null, clientKnown = level -> null;

    private static SeaSurface server;
    private static boolean counts;
    private static final Set<UUID> watchers = new HashSet<>();

    public final Sea sea;
    public final int highest;
    private final Level level;
    private final WorldModel model;
    private final SeaField field;
    private final CalmGrid calm;
    private long tick = Long.MIN_VALUE;

    public SeaSurface(Level level, WorldModel model, int highest) {
        this.level = level;
        this.model = model;
        this.highest = highest;
        sea = new Sea(model, GeoWeather.of(model), highest);
        field = new SeaField(sea);
        calm = new CalmGrid(new CalmGrid.Ground() {
            @Override public boolean look(int x, int z, float[] own) { return SeaSurface.this.look(x, z, own); }
            @Override public void planet(int x, int z, float[] own) {
                for (int q = 0; q < 4; q++) own[q] = (float) sea.limit(x * 16 + (q & 1) * 8 + 4, z * 16 + (q >> 1) * 8 + 4);
            }
        });
    }

    public boolean is(Level level, WorldModel model, int highest) { return this.level == level && this.model == model && this.highest == highest; }

    /** The sea whose waves count for entities of this level, ready for this tick; null: the game's flat one. */
    public static SeaSurface of(Level level) {
        SeaSurface s = level.isClientSide ? client.apply(level) : counts && server != null && server.level == level ? server : null;
        if (s != null) s.moment();
        return s;
    }

    /** On the client: the sea as the server counts it, though this player sees none. */
    public static SeaSurface known(Level level) {
        SeaSurface s = clientKnown.apply(level);
        if (s != null) s.moment();
        return s;
    }

    private void moment() {
        long t = level.getGameTime();
        if (t == tick) return;
        tick = t;
        field.moment((t + (level.isClientSide ? AHEAD : 0)) / 20.0, GeoWeather.seconds(GeoWeather.of(model), level) - t / 20.0);
        calm.moment(System.nanoTime() * 1e-9);
    }

    /** How high waves may get at a place, trough to crest. */
    public double limit(double x, double z) { return calm.at(x, z); }

    /** Height over the flat sea, and how much it rises a block along x and z. */
    public void surface(double x, double z, double limit, double[] out) { field.surface(x, z, limit, out); }

    private final double[] at = new double[3];
    /** Only the height; {@link #told}: as it was when what just came from the server was sent. */
    public double now(double x, double z, double limit) { return at(x, z, limit, 0); }
    public double told(double x, double z, double limit) { return at(x, z, limit, -AHEAD / 20.0); }
    public double at(double x, double z, double limit, double later) { field.surface(x, z, limit, later, at); return at[0]; }

    /** For the picture: limits of cells of 8 blocks from cell x, z on, across x across. */
    public void calm(int x, int z, int across, float[] out) {
        calm.moment(System.nanoTime() * 1e-9);
        calm.area(x, z, across, out);
    }

    private boolean look(int cx, int cz, float[] own) {
        LevelChunk c = level.getChunkSource().getChunkNow(cx, cz);
        if (c == null || c.isEmpty()) return false;
        var top = c.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE);
        var at = new BlockPos.MutableBlockPos();
        int y = ColumnSampler.SEA_Y, known = 0, full = 0;
        for (int q = 0; q < 4; q++) {
            int bx = (q & 1) * 8, bz = (q >> 1) * 8, depth = DEEP;
            for (int i = 0; i < 64 && depth > 0; i++) if (top.getFirstAvailable(bx + (i & 7), bz + (i >> 3)) != y + 1) depth = 0;       // it stands above the water, or there is none
            for (int i = 0; i < 4 && depth > 0; i++) {
                int px = c.getPos().getMinBlockX() + bx + 2 + (i & 1) * 4, pz = c.getPos().getMinBlockZ() + bz + 2 + (i >> 1) * 4, d = 0;
                while (d < depth) {
                    int here = y - d;
                    if ((here & 15) == 15 && here - 15 >= c.getMinBuildHeight()) {            // all of a section at once: most of a deep sea is nothing but water
                        int k = c.getSectionIndex(here), bit = c.getSectionIndex(y) - k;
                        if ((known >> bit & 1) == 0) {
                            known |= 1 << bit;
                            if (!c.getSection(k).getStates().maybeHas(v -> !v.getFluidState().is(FluidTags.WATER))) full |= 1 << bit;
                        }
                        if ((full >> bit & 1) != 0) { d += 16; continue; }
                    }
                    if (!c.getFluidState(at.set(px, here, pz)).is(FluidTags.WATER)) break;
                    d++;
                }
                depth = Math.min(d, depth);
            }
            own[q] = (float) sea.limit(depth);
        }
        return true;
    }

    // ---- the server: waves count while somebody sees them ----

    /** Tests without players: -Dgeoforge.seaTest. */
    private static final boolean ALWAYS = System.getProperty("geoforge.seaTest") != null;

    /** Before a level ticks. */
    public static void tick(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        boolean now = (ALWAYS || !watchers.isEmpty()) && level.getChunkSource().getGenerator() instanceof GeoChunkGenerator gen && gen.effectiveSettings().highestWaves() > 0;
        if (now) {
            var gen = (GeoChunkGenerator) level.getChunkSource().getGenerator();
            if (server == null || !server.is(level, gen.model(), gen.effectiveSettings().highestWaves())) server = new SeaSurface(level, gen.model(), gen.effectiveSettings().highestWaves());
        }
        if (now == counts) return;
        counts = now;
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) GeoNetwork.sendWaves(p, counts);
    }

    public static boolean counts() { return counts; }

    /** A player's client draws waves, or stopped. */
    public static void sees(ServerPlayer player, boolean sees) { if (sees) watchers.add(player.getUUID()); else watchers.remove(player.getUUID()); }

    public static boolean sees(ServerPlayer player) { return watchers.contains(player.getUUID()); }

    public static void onStop() { server = null; counts = false; watchers.clear(); }
}
