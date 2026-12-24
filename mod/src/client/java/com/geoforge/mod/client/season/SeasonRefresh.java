package com.geoforge.mod.client.season;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.PlantSeason;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.season.PlantKinds;
import com.geoforge.mod.world.ModelCache;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;

/**
 * Plant colours are part of the built chunks, so chunks are built again as the season moves on: eight steps a day, nearest first, a few sections a tick, and only
 * those with plants whose colour has moved enough to be seen. Client thread.
 */
public final class SeasonRefresh {
    private SeasonRefresh() {}

    private static final int STEP_TICKS = 3000, SLOW = 4, FAST = 32, COLUMNS_A_TICK = 24;
    /** Of 255: a change of a 32nd. */
    private static final int SEEN = 8;
    private static final int NEVER = -1;

    private static ClientLevel level;
    private static SeasonTint.Date before;
    private static boolean fast;
    private static final ArrayDeque<ChunkPos> columns = new ArrayDeque<>();
    /** What each section with plants was last built with: yellow, orange, grey as bytes. */
    private static final Long2IntOpenHashMap built = new Long2IntOpenHashMap();
    static { built.defaultReturnValue(NEVER); }

    public static void tick(Minecraft mc) {
        if (mc.level != level) { level = mc.level; columns.clear(); built.clear(); SeasonTint.date = before = null; }
        SeasonTint.Date now = wanted(mc.level), old = SeasonTint.date;
        if (now == null ? old != null : old == null || now.time() != old.time() || now.model() != old.model()) {
            fast = now == null || old == null || Math.abs(now.time() - old.time()) > 24000 || fast && !columns.isEmpty();
            before = old;
            SeasonTint.date = now;
            if (mc.level != null && mc.player != null) queue(mc);
        }
        work(mc);
    }

    private static SeasonTint.Date wanted(ClientLevel level) {
        GeoSettings s = GeoCalendar.client;
        if (level == null || s == null || !GeoCalendar.seasonsOn(level)) return null;
        SeasonTint.Date d = SeasonTint.date;
        long time = Math.floorDiv(GeoCalendar.climateTime(level), (long) STEP_TICKS) * STEP_TICKS;
        if (d != null && d.time() == time) return d;
        WorldModel m = d != null ? d.model() : ModelCache.isReady(s) ? ModelCache.get(s) : null;
        return m == null ? null : new SeasonTint.Date(m, time);
    }

    private static void queue(Minecraft mc) {
        ChunkPos me = mc.player.chunkPosition();
        int r = mc.options.getEffectiveRenderDistance() + 1;
        ArrayList<ChunkPos> all = new ArrayList<>();
        for (int z = -r; z <= r; z++) for (int x = -r; x <= r; x++) if (x * x + z * z <= (r + 1) * (r + 1)) all.add(new ChunkPos(me.x + x, me.z + z));
        all.sort(Comparator.comparingInt(p -> (p.x - me.x) * (p.x - me.x) + (p.z - me.z) * (p.z - me.z)));
        columns.clear();
        columns.addAll(all);
    }

    private static void work(Minecraft mc) {
        int left = fast ? FAST : SLOW;
        for (int i = 0; i < COLUMNS_A_TICK && left > 0 && !columns.isEmpty(); i++) {
            ChunkPos p = columns.peek();
            LevelChunk c = level.getChunkSource().getChunk(p.x, p.z, false);
            if (c != null) left -= column(mc, c, left);
            if (left > 0 || c == null) columns.poll();       // out of budget in the middle of a column: it goes on next tick
        }
        if (columns.isEmpty()) fast = false;
    }

    private static int column(Minecraft mc, LevelChunk c, int budget) {
        int done = 0;
        LevelChunkSection[] sections = c.getSections();
        for (int i = 0; i < sections.length && done < budget; i++) {
            if (!hasPlants(sections[i])) continue;
            int sy = c.getSectionYFromSectionIndex(i);
            long key = SectionPos.asLong(c.getPos().x, sy, c.getPos().z);
            int now = code(SeasonTint.date, c.getPos(), sy), was = built.get(key);
            // first seen: it was built with the colours of the step before
            if (was == NEVER) built.put(key, was = code(before, c.getPos(), sy));
            if (!differs(was, now)) continue;
            built.put(key, now);
            mc.levelRenderer.setSectionDirty(c.getPos().x, sy, c.getPos().z);
            done++;
        }
        return done;
    }

    private static boolean hasPlants(LevelChunkSection s) { return !s.hasOnlyAir() && s.maybeHas(b -> PlantKinds.of(b) != null); }

    private static int code(SeasonTint.Date d, ChunkPos p, int sy) {
        if (d == null) return 0;
        PlantSeason s = d.at(p.getMinBlockX() + 8, sy * 16 + 8, p.getMinBlockZ() + 8);
        return Math.round(s.yellow() * 255) << 16 | Math.round(s.orange() * 255) << 8 | Math.round(s.grey() * 255);
    }

    private static boolean differs(int a, int b) {
        for (int k = 0; k <= 16; k += 8) if (Math.abs((a >> k & 255) - (b >> k & 255)) >= SEEN) return true;
        return false;
    }

    public static void unload(ClientLevel l, LevelChunk c) {
        if (l == level) for (int i = 0; i < c.getSections().length; i++) built.remove(SectionPos.asLong(c.getPos().x, c.getSectionYFromSectionIndex(i), c.getPos().z));
    }
}
