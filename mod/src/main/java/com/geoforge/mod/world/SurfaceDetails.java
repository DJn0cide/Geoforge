package com.geoforge.mod.world;

import com.geoforge.core.math.Hash;
import com.geoforge.core.model.ColumnSampler;
import com.geoforge.core.model.WorldModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Small things placed with the surface, inside the chunk only (no neighbours needed): boulders on scree and slide
 * debris, charred snags and fallen trunks in burns and windthrow, palms and reeds at oases, coral, kelp and seagrass
 * on the sea floor, bubbling hot springs and geyser vents, fumarole pits, and basalt column steps on volcanic shores.
 */
public final class SurfaceDetails {
    private SurfaceDetails() {}

    private static final BlockState AIR = Blocks.AIR.defaultBlockState(), WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState[] CORAL_PLANTS = {Blocks.TUBE_CORAL.defaultBlockState(), Blocks.BRAIN_CORAL.defaultBlockState(),
            Blocks.BUBBLE_CORAL.defaultBlockState(), Blocks.FIRE_CORAL.defaultBlockState(), Blocks.HORN_CORAL.defaultBlockState(),
            Blocks.TUBE_CORAL_FAN.defaultBlockState(), Blocks.BRAIN_CORAL_FAN.defaultBlockState(), Blocks.FIRE_CORAL_FAN.defaultBlockState(),
            Blocks.HORN_CORAL_FAN.defaultBlockState(), Blocks.SEA_PICKLE.defaultBlockState().setValue(SeaPickleBlock.PICKLES, 3)};

    public static void apply(ChunkAccess chunk, ColumnSampler cs, WorldModel m, long seed, int province, boolean[] scree, float[] snow) {
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int k = z * 16 + x, gx = bx + x, gz = bz + z;
            int y = cs.surfaceY[k], wy = cs.waterY[k];
            byte sp = cs.special[k];
            long h = Hash.hash(seed ^ 0xDE7A1L, gx, gz);
            double u = Hash.unit(h);
            boolean dry = wy == ColumnSampler.NO_WATER;
            if (dry) {
                if ((scree[k] && u < 0.05) || (sp == ColumnSampler.SP_SCAR && u < 0.03) || (sp == ColumnSampler.SP_AVALANCHE && u < 0.008)
                        || (sp == ColumnSampler.SP_MOOR && u < 0.006) || (sp == ColumnSampler.SP_GLEN_ROCK && u < 0.012)
                        || (u < 0.025 && cs.riverWidth[k] > 0 && cs.riverWidth[k] < 12 && cs.riverDist[k] < 5 && cs.slope[k] > 0.12))      // hill streams
                    boulder(chunk, p, gx, y, gz, province, m, h);
                else if (sp == ColumnSampler.SP_BURN && u < 0.012 && x > 0 && z > 0 && x < 15 && z < 15)
                    snag(chunk, p, gx, y, gz, h);
                else if ((sp == ColumnSampler.SP_BURN && u < 0.02) || (sp == ColumnSampler.SP_WINDTHROW && u < 0.025))
                    log(chunk, p, x, z, bx, bz, cs, h, sp == ColumnSampler.SP_BURN ? Blocks.DARK_OAK_LOG : coldLog(m, gx, gz), sp == ColumnSampler.SP_WINDTHROW);
                else if (sp == ColumnSampler.SP_OASIS) oasis(chunk, p, x, z, bx, bz, cs, h, u);
                else if (sp == ColumnSampler.SP_VENT && u < 0.03) fumarole(chunk, p, gx, y, gz);
                else if (sp == ColumnSampler.SP_SINTER && u < 0.012 && x > 0 && z > 0 && x < 15 && z < 15) geyser(chunk, p, gx, y, gz);
                else if (province == 3 && cs.kind[k] == ColumnSampler.BEACH && y <= GeoChunkGenerator.SEA + 3 && snow[k] < SnowModel.FIELD)
                    causeway(chunk, p, gx, y, gz, seed);
            } else if (wy > y) {
                int depth = wy - y;
                p.set(gx, y + 1, gz);
                if (!chunk.getBlockState(p).is(Blocks.WATER)) continue;
                switch (sp) {
                    case ColumnSampler.SP_REEF -> { if (u < 0.4) chunk.setBlockState(p, CORAL_PLANTS[(int) ((h >>> 20) % CORAL_PLANTS.length)], false); }
                    case ColumnSampler.SP_KELP -> { if (u < 0.3 && depth >= 3) kelp(chunk, p, gx, y, gz, depth, h); }
                    case ColumnSampler.SP_SEAGRASS -> { if (u < 0.5) seagrass(chunk, p, gx, y, gz, depth, h); }
                    case ColumnSampler.SP_SPRING_POOL -> { if (u < 0.15) bubbles(chunk, p, gx, y, gz, wy); }
                    default -> {}
                }
            }
        }
    }

    private static Block coldLog(WorldModel m, int gx, int gz) {
        return m.l0.seaTemperature(m.toMapX(gx), m.toMapZ(gz)) < 7 ? Blocks.SPRUCE_LOG : Blocks.OAK_LOG;
    }

    private static boolean air(ChunkAccess c, BlockPos.MutableBlockPos p, int x, int y, int z) { return c.getBlockState(p.set(x, y, z)).isAir(); }

    /** A fallen rock: one block, or a 2-3 block cluster, of the local rock; mossy in wet country. */
    private static void boulder(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, int province, WorldModel m, long h) {
        if (!air(c, p, gx, y + 1, gz)) return;
        boolean wet = m.l0.humidity(m.toMapX(gx), m.toMapZ(gz)) > 0.6;
        BlockState rock = province == 3 ? Blocks.BASALT.defaultBlockState() : province == 4 ? Blocks.CALCITE.defaultBlockState()
                : ((h >>> 30) & 3) == 0 ? Blocks.ANDESITE.defaultBlockState() : wet && ((h >>> 32) & 1) == 0 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                : Blocks.COBBLESTONE.defaultBlockState();
        c.setBlockState(p.set(gx, y + 1, gz), rock, false);
        int size = (int) ((h >>> 40) & 7);
        if (size >= 5 && (gx & 15) < 15 && air(c, p, gx + 1, y + 1, gz)) c.setBlockState(p.set(gx + 1, y + 1, gz), rock, false);
        if (size == 7 && air(c, p, gx, y + 2, gz)) c.setBlockState(p.set(gx, y + 2, gz), wet ? Blocks.MOSS_BLOCK.defaultBlockState() : rock, false);
    }

    /** A dead, charred trunk left standing after a fire. */
    private static void snag(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, long h) {
        int hgt = 3 + (int) ((h >>> 24) % 5);
        for (int i = 1; i <= hgt; i++) if (!air(c, p, gx, y + i, gz)) return;
        for (int i = 1; i <= hgt; i++) c.setBlockState(p.set(gx, y + i, gz), Blocks.DARK_OAK_LOG.defaultBlockState(), false);
        if (((h >>> 40) & 1) == 0 && air(c, p, gx + 1, y + hgt - 1, gz))   // a broken-off branch stub
            c.setBlockState(p.set(gx + 1, y + hgt - 1, gz), Blocks.DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X), false);
    }

    /** A fallen trunk lying on the ground (3-6 blocks), with an upturned root plate after a windthrow. */
    private static void log(ChunkAccess c, BlockPos.MutableBlockPos p, int x, int z, int bx, int bz, ColumnSampler cs, long h, Block wood, boolean rootPlate) {
        boolean alongX = ((h >>> 22) & 1) == 0;
        int len = 3 + (int) ((h >>> 24) % 4);
        int y = cs.surfaceY[z * 16 + x];
        for (int i = 0; i < len; i++) {
            int xx = x + (alongX ? i : 0), zz = z + (alongX ? 0 : i);
            if (xx > 15 || zz > 15) return;
            int yy = cs.surfaceY[zz * 16 + xx];
            if (yy != y || cs.waterY[zz * 16 + xx] != ColumnSampler.NO_WATER || !air(c, p, bx + xx, y + 1, bz + zz)) return;
        }
        BlockState st = wood.defaultBlockState().setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        for (int i = 0; i < len; i++) c.setBlockState(p.set(bx + x + (alongX ? i : 0), y + 1, bz + z + (alongX ? 0 : i)), st, false);
        if (rootPlate) {
            int rx = x - (alongX ? 1 : 0), rz = z - (alongX ? 0 : 1);
            if (rx >= 0 && rz >= 0 && air(c, p, bx + rx, y + 1, bz + rz)) {
                c.setBlockState(p.set(bx + rx, y + 1, bz + rz), Blocks.ROOTED_DIRT.defaultBlockState(), false);
                if (air(c, p, bx + rx, y + 2, bz + rz)) c.setBlockState(p.set(bx + rx, y + 2, bz + rz), Blocks.COARSE_DIRT.defaultBlockState(), false);
            }
        }
    }

    /** Date palms around the spring, reeds at the water's edge. */
    private static void oasis(ChunkAccess c, BlockPos.MutableBlockPos p, int x, int z, int bx, int bz, ColumnSampler cs, long h, double u) {
        int k = z * 16 + x, y = cs.surfaceY[k], gx = bx + x, gz = bz + z;
        if (!c.getBlockState(p.set(gx, y, gz)).is(Blocks.GRASS_BLOCK)) return;
        boolean shore = false;
        for (int d = 0; d < 4; d++) {
            int xx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), zz = z + (d == 2 ? -1 : d == 3 ? 1 : 0);
            if (xx < 0 || zz < 0 || xx > 15 || zz > 15) continue;
            if (cs.waterY[zz * 16 + xx] != ColumnSampler.NO_WATER && cs.waterY[zz * 16 + xx] == y) shore = true;
        }
        if (shore && u < 0.5) {
            int hgt = 1 + (int) ((h >>> 30) % 3);
            for (int i = 1; i <= hgt && air(c, p, gx, y + i, gz); i++) c.setBlockState(p.set(gx, y + i, gz), Blocks.SUGAR_CANE.defaultBlockState(), false);
        } else if (u < 0.06 && x > 2 && z > 2 && x < 13 && z < 13) palm(c, p, gx, y, gz, h);
        else if (u < 0.25 && air(c, p, gx, y + 1, gz)) c.setBlockState(p.set(gx, y + 1, gz), Blocks.SHORT_GRASS.defaultBlockState(), false);
    }

    private static void palm(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, long h) {
        int hgt = 5 + (int) ((h >>> 26) % 4);
        for (int i = 1; i <= hgt + 1; i++) if (!air(c, p, gx, y + i, gz)) return;
        BlockState log = Blocks.JUNGLE_LOG.defaultBlockState(), leaf = Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        for (int i = 1; i <= hgt; i++) c.setBlockState(p.set(gx, y + i, gz), log, false);
        int t = y + hgt;
        c.setBlockState(p.set(gx, t + 1, gz), leaf, false);
        // fronds: arms out in four directions, drooping at the tips
        for (int d = 0; d < 4; d++) {
            int dx = d == 0 ? 1 : d == 1 ? -1 : 0, dz = d == 2 ? 1 : d == 3 ? -1 : 0;
            for (int r = 1; r <= 2; r++) if (air(c, p, gx + dx * r, t, gz + dz * r)) c.setBlockState(p, leaf, false);
            if (air(c, p, gx + dx * 3, t - 1, gz + dz * 3)) c.setBlockState(p, leaf, false);
            int ex = d < 2 ? dx : (d == 2 ? 1 : -1), ez = d < 2 ? (d == 0 ? 1 : -1) : dz;   // diagonals
            if (air(c, p, gx + ex, t, gz + ez)) c.setBlockState(p, leaf, false);
            if (air(c, p, gx + 2 * ex, t - 1, gz + 2 * ez)) c.setBlockState(p, leaf, false);
        }
    }

    /** Sulphur-crusted pit with glowing rock at the bottom. */
    private static void fumarole(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz) {
        if (!air(c, p, gx, y + 1, gz)) return;
        c.setBlockState(p.set(gx, y, gz), AIR, false);
        c.setBlockState(p.set(gx, y - 1, gz), Blocks.MAGMA_BLOCK.defaultBlockState(), false);
    }

    /** Geyser vent: a sinter cone with a water-filled throat bubbling from below. */
    private static void geyser(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz) {
        BlockState sinter = Blocks.CALCITE.defaultBlockState();
        for (int d = 0; d < 4; d++) {
            int xx = gx + (d == 0 ? -1 : d == 1 ? 1 : 0), zz = gz + (d == 2 ? -1 : d == 3 ? 1 : 0);
            if (air(c, p, xx, y + 1, zz)) c.setBlockState(p, sinter, false);
        }
        c.setBlockState(p.set(gx, y, gz), Blocks.SOUL_SAND.defaultBlockState(), false);
        c.setBlockState(p.set(gx, y + 1, gz), Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false), false);
    }

    /** Hot spring vents: rising bubbles from the pool floor. */
    private static void bubbles(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, int wy) {
        c.setBlockState(p.set(gx, y, gz), Blocks.SOUL_SAND.defaultBlockState(), false);
        BlockState col = Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false);
        for (int yy = y + 1; yy <= wy; yy++) {
            if (!c.getBlockState(p.set(gx, yy, gz)).is(Blocks.WATER)) break;
            c.setBlockState(p, col, false);
        }
    }

    private static void kelp(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, int depth, long h) {
        int len = Math.max(1, Math.min(depth - 1, 2 + (int) ((h >>> 28) % Math.max(1, depth))));
        for (int i = 1; i <= len; i++) {
            if (!c.getBlockState(p.set(gx, y + i, gz)).is(Blocks.WATER)) return;
            c.setBlockState(p, i == len ? Blocks.KELP.defaultBlockState().setValue(KelpBlock.AGE, 25) : Blocks.KELP_PLANT.defaultBlockState(), false);
        }
    }

    private static void seagrass(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, int depth, long h) {
        if (depth >= 2 && ((h >>> 33) & 7) == 0 && c.getBlockState(p.set(gx, y + 2, gz)).is(Blocks.WATER)) {
            c.setBlockState(p.set(gx, y + 1, gz), Blocks.TALL_SEAGRASS.defaultBlockState().setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.LOWER), false);
            c.setBlockState(p.set(gx, y + 2, gz), Blocks.TALL_SEAGRASS.defaultBlockState().setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER), false);
        } else c.setBlockState(p.set(gx, y + 1, gz), Blocks.SEAGRASS.defaultBlockState(), false);
    }

    /** Polygonal basalt columns stepping down to the sea (Giant's Causeway, Staffa). */
    private static void causeway(ChunkAccess c, BlockPos.MutableBlockPos p, int gx, int y, int gz, long seed) {
        // columns ~1-2 blocks: a hash per 2x2 cell picks the column height, so neighbours form steps
        long ch = Hash.hash(seed ^ 0xCA05EL, gx >> 1, gz >> 1);
        if (((ch >>> 10) & 3) == 0) return;
        c.setBlockState(p.set(gx, y, gz), SurfaceBuilder.POLISHED_BASALT, false);
        int up = (int) ((ch >>> 20) % 3);
        for (int i = 1; i <= up; i++) {
            if (!air(c, p, gx, y + i, gz)) break;
            c.setBlockState(p, i == up ? SurfaceBuilder.POLISHED_BASALT : Blocks.BASALT.defaultBlockState(), false);
        }
    }
}
