package com.geoforge.mod.world;

import com.geoforge.core.model.RainCells;
import com.geoforge.core.model.Weather;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.Geoforge;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.api.GeoWeather;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Debug (-Pselftest=1,0,0 -Prain): the game's own rain questions at a rainy and a dry place, and what answering them costs a tick. */
final class RainCheck {
    private RainCheck() {}

    static void run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        long before = level.getDayTime();
        try {
            places(server, level);
            Geoforge.LOG.info("SELFTEST rain OK");
        } catch (Throwable t) {
            Geoforge.LOG.error("SELFTEST rain FAILED: {}", t.toString(), t);
        } finally {
            level.setDayTime(before);
        }
    }

    private static void places(MinecraftServer server, ServerLevel level) {
        WorldModel m = LocalRain.model(level);
        SeasonCheck.check(m != null, "local weather is on");
        SeasonCheck.check(!level.isRaining(), "no command holds the weather");

        BlockPos wet = find(level, m, "rain", (cells, x, z, t) -> cells.rain(x, z, t) > 0.3f);
        BlockPos dry = find(level, m, "dry", (cells, x, z, t) -> cells.rain(x, z, t) == 0);
        BlockPos stormy = find(level, m, "storm", (cells, x, z, t) -> cells.storm(x, z, t) > LocalRain.STORMS && cells.rain(x, z, t) > LocalRain.RAINS);

        // the finds were made at different hours: each place is judged at its own
        farm(level, m, wet, true);
        farm(level, m, dry, false);
        level.setDayTime(HOUR[2]);
        SeasonCheck.check(LocalRain.thundering(level, stormy, false), "thunder over the storm");
        SeasonCheck.check(LocalRain.raining(level, stormy, false), "rain under the storm");
        Geoforge.LOG.info("SELFTEST rain: storm at {} thunders", stormy.toShortString());

        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        SeasonCheck.check(LocalRain.model(level) == null, "a command takes the weather");

        cost(level, wet);
    }

    private interface Want { boolean at(RainCells cells, int x, int z, double seconds); }

    private static final long[] HOUR = new long[3];
    private static int finds;

    /** A place with what is wanted, in a biome that knows rain (not snow, not none), three blocks above the ground. */
    private static BlockPos find(ServerLevel level, WorldModel m, String what, Want want) {
        Weather weather = GeoWeather.of(m);
        RainCells cells = new RainCells(weather);
        RandomSource random = RandomSource.create(7 + finds);
        int looked = 0;
        for (long hour = 6000; hour < 6000 + 24000 * 40; hour += 7000) {
            level.setDayTime(hour);
            double t = weather.seconds(GeoCalendar.climateTime(level));
            for (int i = 0; i < 4000; i++) {
                int x = random.nextIntBetweenInclusive(-120_000, 120_000), z = random.nextIntBetweenInclusive(-120_000, 120_000);
                if (!want.at(cells, x, z, t)) continue;
                if (++looked > 80) break;                  // a chunk is made for each look: change the hour
                level.getChunk(x >> 4, z >> 4);
                BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, new BlockPos(x, 0, z)).above(3);
                if (level.getBiome(at).value().getPrecipitationAt(at.above()) != Biome.Precipitation.RAIN) continue;
                HOUR[finds++] = hour;
                Geoforge.LOG.info("SELFTEST rain: {} place {} at day time {}", what, at.toShortString(), hour);
                return at;
            }
            looked = 0;
        }
        throw new IllegalStateException("no " + what + " place found");
    }

    private static void farm(ServerLevel level, WorldModel m, BlockPos at, boolean rain) {
        level.setDayTime(HOUR[rain ? 0 : 1]);
        BlockState farmland = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 3);
        BlockState was = level.getBlockState(at);
        level.setBlock(at, farmland, 2);
        SeasonCheck.check(level.isRainingAt(at.above()) == rain, "isRainingAt " + rain + " at " + at.toShortString() + " (rain " + LocalRain.at(level, m, at, false) + ")");
        level.getBlockState(at).randomTick(level, at, level.random);
        int moisture = level.getBlockState(at).getValue(FarmBlock.MOISTURE);
        SeasonCheck.check(moisture == (rain ? 7 : 2), "farmland moisture " + moisture + (rain ? " in the rain" : " in the dry"));
        level.tickPrecipitation(at);                        // cauldrons and snow: the mixin must take
        level.tickChunk(level.getChunkAt(at), 3);           // lightning: likewise
        level.setBlock(at, was, 2);
        Geoforge.LOG.info("SELFTEST rain: farmland {} under a {} sky", rain ? "wet" : "drying", rain ? "rainy" : "dry");
    }

    /** What a tick asks of 625 loaded chunks (view distance 12): the chunk's rain and thunder and one block's precipitation. */
    private static void cost(ServerLevel level, BlockPos around) {
        level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(), "weather clear 1t");
        net.minecraft.world.level.storage.ServerLevelData data = (net.minecraft.world.level.storage.ServerLevelData) level.getLevelData();
        data.setClearWeatherTime(0);
        SeasonCheck.check(LocalRain.model(level) != null, "local weather is back");
        ChunkPos mid = new ChunkPos(around);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int asked = 0;
        long cold = 0, warm = 0;
        for (int tick = 0; tick < 400; tick++) {
            long start = System.nanoTime();
            for (int dz = -12; dz <= 12; dz++) for (int dx = -12; dx <= 12; dx++) {
                p.set((mid.x + dx) * 16 + 8, around.getY(), (mid.z + dz) * 16 + 8);
                if (LocalRain.raining(level, p, false)) asked++;
                if (LocalRain.thundering(level, p, false)) asked++;
                if (LocalRain.raining(level, p, false)) asked++;
            }
            long took = System.nanoTime() - start;
            if (tick == 0) cold = took; else if (tick > 200) warm += took;
        }
        Geoforge.LOG.info(String.format("SELFTEST rain cost: 625 chunks, first tick %.2f ms, then %.3f ms a tick (%d yes)", cold / 1e6, warm / 199 / 1e6, asked));
    }
}
