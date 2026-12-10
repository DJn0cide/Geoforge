package com.geoforge.mod.compat.dh;

import com.geoforge.core.math.Hash;
import com.geoforge.mod.world.GeoChunkGenerator;
import com.geoforge.mod.world.Roads;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Villages and country roads for LODs, so settlements read from afar before their chunks exist. Sites and road routes
 * are the ones the chunks use (Roads: same placement choice as the village structure); the houses are a stand-in
 * layout - a dozen or two buildings along a few lanes from the centre, walls and roofs in the materials of the
 * biome's village style - replaced by the real village once its chunks are generated.
 */
public final class LodSettlements {
    private LodSettlements() {}

    /** One building: oriented rectangle, wall height, roof rise, materials. */
    record House(double cx, double cz, double cos, double sin, double hw, double hl, int wall, int roof, BlockState walls, BlockState roofs) {}

    static final class Area {
        final List<House> houses = new ArrayList<>();
        final List<double[]> paths = new ArrayList<>();
        boolean isEmpty() { return houses.isEmpty() && paths.isEmpty(); }
    }

    private static final BlockState OAK = Blocks.OAK_PLANKS.defaultBlockState(), SPRUCE = Blocks.SPRUCE_PLANKS.defaultBlockState(),
            DARK = Blocks.DARK_OAK_PLANKS.defaultBlockState(), ACACIA = Blocks.ACACIA_PLANKS.defaultBlockState(),
            SANDSTONE = Blocks.SANDSTONE.defaultBlockState(), SMOOTH_SAND = Blocks.SMOOTH_SANDSTONE.defaultBlockState(),
            TERRACOTTA = Blocks.TERRACOTTA.defaultBlockState(), SNOW = Blocks.SNOW_BLOCK.defaultBlockState(),
            COBBLE = Blocks.COBBLESTONE.defaultBlockState(), STRIPPED = Blocks.STRIPPED_OAK_LOG.defaultBlockState();

    /** Houses and roads touching the block rectangle; detail decides what is still visible. */
    static Area gather(GeoChunkGenerator gen, long seed, int x0, int z0, int x1, int z1, int step) {
        Area a = new Area();
        if (step > 64) return a;
        for (int[] s : Roads.sitesIn(gen, seed, x0, z0, x1, z1, 90)) layout(gen, seed, s, a);
        if (step <= 4) a.paths.addAll(Roads.pathsIn(gen, seed, x0, z0, x1, z1));
        return a;
    }

    private static void layout(GeoChunkGenerator gen, long seed, int[] site, Area out) {
        long h = Hash.hash(seed ^ 0x7111A6EL, site[0], site[1]);
        Holder<Biome> b = GeoChunkGenerator.surfaceBiomeAt(site[0], site[1]);
        String id = b == null ? "" : b.unwrapKey().map(k -> k.location().getPath()).orElse("");
        BlockState walls, roofs;
        if (id.contains("desert") || id.contains("badlands") || id.contains("dune")) { walls = SANDSTONE; roofs = SMOOTH_SAND; }
        else if (id.contains("savanna") || id.contains("shrub") || id.contains("xeric")) { walls = ACACIA; roofs = TERRACOTTA; }
        else if (id.contains("snow") || id.contains("frozen") || id.contains("ice") || id.contains("tundra")) { walls = SPRUCE; roofs = SNOW; }
        else if (id.contains("taiga") || id.contains("spruce") || id.contains("fir") || id.contains("boreal") || id.contains("pine")) { walls = SPRUCE; roofs = DARK; }
        else { walls = OAK; roofs = SPRUCE; }
        int lanes = 2 + (int) (Hash.unit(Hash.mix(h)) * 3);
        double a0 = 2 * Math.PI * Hash.unit(Hash.mix(h ^ 1));
        int n = 10 + (int) (Hash.unit(Hash.mix(h ^ 2)) * 14);
        for (int i = 0; i < n; i++) {
            long hi = Hash.hash(h, i, 0x40E);
            int lane = (int) (Hash.unit(hi) * lanes);
            double ang = a0 + 2 * Math.PI * lane / lanes + 0.25 * (Hash.unit(Hash.mix(hi ^ 1)) - 0.5);
            double along = 8 + 52 * Hash.unit(Hash.mix(hi ^ 2));
            double side = (Hash.unit(Hash.mix(hi ^ 3)) < 0.5 ? -1 : 1) * (5.5 + 2.5 * Hash.unit(Hash.mix(hi ^ 4)));
            double ca = Math.cos(ang), sa = Math.sin(ang);
            double cx = site[0] + ca * along - sa * side, cz = site[1] + sa * along + ca * side;
            double hw = 2 + Hash.unit(Hash.mix(hi ^ 5)) * 1.5, hl = 3 + Hash.unit(Hash.mix(hi ^ 6)) * 2;
            boolean overlap = false;
            for (House o : out.houses) if (Math.hypot(o.cx - cx, o.cz - cz) < Math.max(o.hl, o.hw) + Math.max(hw, hl) + 1) { overlap = true; break; }
            if (overlap) continue;
            int wall = 3 + (int) (Hash.unit(Hash.mix(hi ^ 7)) * 2);
            int roof = (int) Math.ceil(hw);
            out.houses.add(new House(cx, cz, ca, sa, hw, hl, wall, roof, i == 0 ? COBBLE : walls, roofs));
        }
        // the village well/bell square at the centre: a cobbled patch drawn as a low house
        out.houses.add(new House(site[0], site[1], 1, 0, 1.5, 1.5, 1, 0, COBBLE, COBBLE));
        // lanes as paths
        for (int l = 0; l < lanes; l++) {
            double ang = a0 + 2 * Math.PI * l / lanes;
            out.paths.add(new double[]{site[0], site[1], site[0] + Math.cos(ang) * 62, site[1] + Math.sin(ang) * 62});
        }
    }

    /** Building at a column: height of walls+roof above the ground, materials in out[0] (walls) / out[1] (roof). */
    static int building(Area a, double px, double pz, double colHalf, BlockState[] out) {
        for (House o : a.houses) {
            double dx = px - o.cx, dz = pz - o.cz;
            double u = dx * o.cos + dz * o.sin, v = -dx * o.sin + dz * o.cos;      // along the lane, across
            if (Math.abs(u) > o.hw + colHalf || Math.abs(v) > o.hl + colHalf) continue;
            out[0] = o.walls; out[1] = o.roofs;
            int ridge = o.roof <= 0 ? 0 : (int) Math.round(o.roof * (1 - Math.min(1, Math.abs(u) / Math.max(0.5, o.hw))));
            return o.wall * 100 + ridge;    // packed: wall height, roof rise
        }
        return 0;
    }

    /** True when the column lies on a road (within half a road width plus half the column). */
    static boolean road(Area a, double px, double pz, double colHalf) {
        double lim = 1.6 + colHalf, lim2 = lim * lim;
        for (double[] p : a.paths) {
            for (int i = 0; i + 3 < p.length; i += 2) {
                double ax = p[i], az = p[i + 1], qx = p[i + 2], qz = p[i + 3];
                if (px < Math.min(ax, qx) - lim || px > Math.max(ax, qx) + lim || pz < Math.min(az, qz) - lim || pz > Math.max(az, qz) + lim) continue;
                double vx = qx - ax, vz = qz - az, l2 = vx * vx + vz * vz;
                double t = l2 > 0 ? Math.max(0, Math.min(1, ((px - ax) * vx + (pz - az) * vz) / l2)) : 0;
                double dx = ax + vx * t - px, dz = az + vz * t - pz;
                if (dx * dx + dz * dz <= lim2) return true;
            }
        }
        return false;
    }

    /** Dev: villages, houses and road polylines the LOD would draw in a block rectangle. */
    public static String debug(GeoChunkGenerator gen, long seed, int x0, int z0, int x1, int z1) {
        Area a = gather(gen, seed, x0, z0, x1, z1, 1);
        return String.format("%d village sites, %d houses, %d road/lane polylines", Roads.sitesIn(gen, seed, x0, z0, x1, z1, 0).size(),
                a.houses.size(), a.paths.size());
    }

    static final BlockState PATH = Blocks.DIRT_PATH.defaultBlockState();
    static final BlockState LOG = STRIPPED;
}
