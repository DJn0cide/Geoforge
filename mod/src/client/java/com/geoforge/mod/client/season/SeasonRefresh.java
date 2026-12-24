package com.geoforge.mod.client.season;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.PlantSeason;
import com.geoforge.core.model.SectionColours;
import com.geoforge.core.model.WorldModel;
import com.geoforge.mod.api.GeoCalendar;
import com.geoforge.mod.season.PlantKinds;
import com.geoforge.mod.world.ModelCache;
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

    private static ClientLevel level;
    private static SeasonTint.Date before;
    private static boolean fast;
    private static final ArrayDeque<ChunkPos> columns = new ArrayDeque<>();
    private static final SectionColours colours = new SectionColours();
    private static long ticks;

    public static void tick(Minecraft mc) {
        if (mc.level != level) { level = mc.level; columns.clear(); colours.reset(); SeasonTint.date = before = null; }
        SeasonTint.Date now = wanted(mc.level), old = SeasonTint.date;
        if (now == null ? old != null : old == null || now.time() != old.time() || now.model() != old.model()) {
            fast = now == null || old == null || Math.abs(now.time() - old.time()) > 24000 || fast && !columns.isEmpty();
            before = old;
            colours.change(columns.isEmpty());
            SeasonTint.date = now;
            if (mc.level != null && mc.player != null) queue(mc);
        }
        ticks++;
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
        for (long k; left > 0 && (k = colours.again(ticks)) != SectionColours.NONE; left--) mc.levelRenderer.setSectionDirty(SectionPos.x(k), SectionPos.y(k), SectionPos.z(k));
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
            if (!colours.look(key, code(before, c.getPos(), sy), code(SeasonTint.date, c.getPos(), sy), ticks)) continue;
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

    public static void unload(ClientLevel l, LevelChunk c) {
        if (l == level) for (int i = 0; i < c.getSections().length; i++) colours.forget(SectionPos.asLong(c.getPos().x, c.getSectionYFromSectionIndex(i), c.getPos().z));
    }
}
