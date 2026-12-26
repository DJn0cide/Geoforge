package com.geoforge.mod.structure;

import com.geoforge.mod.mixin.StructureTemplateAccessor;
import com.geoforge.mod.mixin.TemplatePaletteInvoker;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/**
 * Structure templates as LODs need them: of every column the two highest blocks and the lowest, and the blocks whose data says how pieces join. The game makes
 * several objects of every block, air too, and then brings each file up to date as a whole: half of all the memory far terrain went through (2 MB a template,
 * and the pack has 10,000). Here the file's bytes are walked, and a block state or a jigsaw's data is brought up to date once, however many files hold it.
 */
public final class LodTemplates {
    private LodTemplates() {}

    static final Set<String> NOTHING = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:structure_void", "minecraft:barrier", "minecraft:light",
            "minecraft:water", "minecraft:lava");

    // ---- kept templates: two generations, so that finding one takes no lock and keeps no list of who asked last
    private static final int GENERATION = 1_000_000;                 // blocks, 48 bytes each: 100 MB at most in both
    private static volatile Map<ResourceLocation, Optional<StructureTemplate>> young = new ConcurrentHashMap<>(), old = new ConcurrentHashMap<>();
    private static final AtomicInteger WEIGHT = new AtomicInteger();

    /** Null when it has not been read yet. */
    public static Optional<StructureTemplate> get(ResourceLocation id) {
        Optional<StructureTemplate> t = young.get(id);
        if (t == null && (t = old.get(id)) != null) put(id, t);
        return t;
    }

    public static void put(ResourceLocation id, Optional<StructureTemplate> t) {
        if (young.putIfAbsent(id, t) != null) return;
        int n = 200;
        if (t.isPresent()) for (var p : ((StructureTemplateAccessor) t.get()).geoforge$palettes()) n += p.blocks().size();
        if (WEIGHT.addAndGet(n) > GENERATION) synchronized (LodTemplates.class) {
            if (WEIGHT.get() > GENERATION) { old = young; young = new ConcurrentHashMap<>(); WEIGHT.set(0); }
        }
    }

    static void clear() {
        synchronized (LodTemplates.class) { young = new ConcurrentHashMap<>(); old = new ConcurrentHashMap<>(); WEIGHT.set(0); }
        STATES.clear(); DATA.clear();
    }

    // ---- what is brought up to date, once each
    private record Old(int version, CompoundTag tag) {}
    private static final Map<Old, BlockState> STATES = new ConcurrentHashMap<>();
    private static final Map<Old, CompoundTag> DATA = new ConcurrentHashMap<>();
    private static final int KEPT = 1 << 16;

    private static CompoundTag update(DataFixer fixer, DSL.TypeReference type, Old o, int now) {
        if (o.version >= now || foreign(o.tag.getString("id"))) return o.tag;
        return (CompoundTag) fixer.update(type, new Dynamic<>(NbtOps.INSTANCE, o.tag), o.version, now).getValue();
    }

    /** The game's fixer knows its own block entities only: for a mod's it logs a long error and gives the data back as it was. */
    private static boolean foreign(String id) { return id.indexOf(':') >= 0 && !id.startsWith("minecraft:"); }

    private static BlockState state(HolderGetter<Block> blocks, DataFixer fixer, int version, int now, CompoundTag t) {
        Old o = new Old(Math.min(version, now), t);
        BlockState s = STATES.get(o);
        if (s == null) {
            s = NbtUtils.readBlockState(blocks, update(fixer, References.BLOCK_STATE, o, now));
            if (STATES.size() > KEPT) STATES.clear();
            STATES.put(o, s);
        }
        return s;
    }

    private static CompoundTag data(DataFixer fixer, int version, int now, CompoundTag t) {
        Old o = new Old(Math.min(version, now), t);
        CompoundTag d = DATA.get(o);
        if (d == null) {
            d = update(fixer, References.BLOCK_ENTITY, o, now);
            if (DATA.size() > KEPT) DATA.clear();
            CompoundTag first = DATA.putIfAbsent(o, d);
            if (first != null) d = first;
        }
        return d;
    }

    /** Something this reader does not know: the game's own way is taken. */
    private static final class Unusual extends IOException {
        Unusual(String what) { super(what); }
        @Override public synchronized Throwable fillInStackTrace() { return this; }
    }

    private static final Comparator<StructureTemplate.StructureBlockInfo> ORDER = Comparator.<StructureTemplate.StructureBlockInfo>comparingInt(b -> b.pos().getY())
            .thenComparingInt(b -> b.pos().getX()).thenComparingInt(b -> b.pos().getZ());

    /** Block data of the game's own blocks that say nothing about the building: chests, signs, spawners. A mod's block may be one of its own jigsaws. */
    static boolean says(String name) { return !name.startsWith("minecraft:") || name.equals("minecraft:jigsaw") || name.equals("minecraft:structure_block"); }

    /** @param file the template as it lies on disk */
    public static StructureTemplate read(byte[] file, HolderGetter<Block> blocks, DataFixer fixer) throws IOException {
        Reader r = new Reader(inflate(file));
        try { r.root(); } catch (IndexOutOfBoundsException e) { throw new Unusual("cut short"); }
        if (r.version < 1451) throw new Unusual("before 1.13");          // blocks had other names and numbers
        int now = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
        List<ListTag> palettes = new ArrayList<>();
        if (r.palettes != null) for (Tag t : r.palettes) palettes.add((ListTag) t);
        else palettes.add(r.palette == null ? new ListTag() : r.palette);

        int most = 0;
        for (ListTag p : palettes) most = Math.max(most, p.size());
        boolean[] solid = new boolean[most], says = new boolean[most];
        for (ListTag p : palettes) for (int i = 0; i < p.size(); i++) {
            String name = p.getCompound(i).getString("Name");
            solid[i] |= !NOTHING.contains(name);
            says[i] |= says(name);
        }
        // the lowest and highest block of every column
        int n = r.count, x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        int[] b = r.blocks;
        for (int i = 0; i < n; i++) {
            int x = b[i * 5], z = b[i * 5 + 2], s = b[i * 5 + 3];
            if (s < 0 || s >= most || !solid[s]) continue;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
        }
        int w = x1 >= x0 ? x1 - x0 + 1 : 0, d = z1 >= z0 ? z1 - z0 + 1 : 0;
        if ((long) w * d > 1 << 20 || w < 0 || d < 0) throw new Unusual("very wide");
        int[] low = new int[w * d], high = new int[w * d];
        java.util.Arrays.fill(low, Integer.MAX_VALUE);
        java.util.Arrays.fill(high, Integer.MIN_VALUE);
        for (int i = 0; i < n; i++) {
            int y = b[i * 5 + 1], s = b[i * 5 + 3];
            if (s < 0 || s >= most || !solid[s]) continue;
            int c = (b[i * 5 + 2] - z0) * w + b[i * 5] - x0;
            low[c] = Math.min(low[c], y); high[c] = Math.max(high[c], y);
        }
        int kept = 0, joints = 0;
        int[] keep = new int[n];
        for (int i = 0; i < n; i++) {
            int y = b[i * 5 + 1], s = b[i * 5 + 3];
            boolean known = s >= 0 && s < most;
            if (b[i * 5 + 4] >= 0 && (!known || says[s])) { joints++; keep[kept++] = i; continue; }
            if (!known || !solid[s]) continue;
            int c = (b[i * 5 + 2] - z0) * w + b[i * 5] - x0;
            if (y == low[c] || y >= high[c] - 1) keep[kept++] = i;
        }
        BlockPos[] at = new BlockPos[kept];
        CompoundTag[] data = new CompoundTag[joints == 0 ? 0 : kept];
        for (int k = 0; k < kept; k++) {
            int i = keep[k] * 5, s = b[i + 3];
            at[k] = new BlockPos(b[i], b[i + 1], b[i + 2]);
            if (b[i + 4] >= 0 && (s < 0 || s >= most || says[s])) data[k] = data(fixer, r.version, now, r.compoundAt(b[i + 4]));
        }
        StructureTemplate t = new StructureTemplate();
        StructureTemplateAccessor a = (StructureTemplateAccessor) t;
        a.geoforge$setSize(new Vec3i(r.size[0], r.size[1], r.size[2]));
        for (ListTag p : palettes) {
            BlockState[] states = new BlockState[p.size()];
            for (int i = 0; i < states.length; i++) states[i] = state(blocks, fixer, r.palettes != null ? now : r.version, now, p.getCompound(i));   // the game never updates a list of palettes
            List<StructureTemplate.StructureBlockInfo> out = new ArrayList<>(kept), joined = new ArrayList<>(joints);
            for (int k = 0; k < kept; k++) {
                int s = b[keep[k] * 5 + 3];
                BlockState st = s >= 0 && s < states.length ? states[s] : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
                CompoundTag dt = joints == 0 ? null : data[k];
                (dt == null ? out : joined).add(new StructureTemplate.StructureBlockInfo(at[k], st, dt));
            }
            joined.sort(ORDER);                                        // the order the jigsaws are drawn in decides which piece goes where
            out.addAll(joined);
            a.geoforge$palettes().add(TemplatePaletteInvoker.geoforge$make(out));
        }
        return t;
    }

    private static byte[] inflate(byte[] file) throws IOException {
        if (file.length < 18 || (file[0] & 0xFF) != 0x1F || (file[1] & 0xFF) != 0x8B) throw new Unusual("not zipped");
        int e = file.length, size = file[e - 4] & 0xFF | (file[e - 3] & 0xFF) << 8 | (file[e - 2] & 0xFF) << 16 | (file[e - 1] & 0xFF) << 24;      // its last four bytes: the length unzipped
        if (size <= 0 || size > 1 << 26) throw new Unusual("size " + size);
        byte[] out = new byte[size];
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(file), 8192)) { if (in.readNBytes(out, 0, size) != size) throw new Unusual("shorter than it says"); }
        return out;
    }

    /** The parts of a template's file, by walking its bytes. */
    private static final class Reader {
        private final byte[] d;
        private int p;
        int version = 500, count;
        final int[] size = new int[3];
        ListTag palette, palettes;
        /** x, y, z, state, where its data starts (-1: none). */
        int[] blocks = {};

        Reader(byte[] d) { this.d = d; }

        void root() throws IOException {
            if (d[p++] != Tag.TAG_COMPOUND) throw new Unusual("no compound");
            skipName();
            for (int t; (t = d[p++]) != 0; ) {
                String name = name();
                switch (name) {
                    case "DataVersion" -> { if (t != Tag.TAG_INT) throw new Unusual("version"); version = i32(); }
                    case "size" -> { if (t != Tag.TAG_LIST || d[p] != Tag.TAG_INT) throw new Unusual("size"); p++; if (i32() != 3) throw new Unusual("size"); for (int i = 0; i < 3; i++) size[i] = i32(); }
                    case "palette" -> { if (t != Tag.TAG_LIST) throw new Unusual("palette"); palette = (ListTag) tag(t); if (!palette.isEmpty() && palette.getElementType() != Tag.TAG_COMPOUND) throw new Unusual("palette"); }
                    case "palettes" -> { if (t != Tag.TAG_LIST) throw new Unusual("palettes"); palettes = (ListTag) tag(t); if (!palettes.isEmpty() && palettes.getElementType() != Tag.TAG_LIST) throw new Unusual("palettes"); }
                    case "blocks" -> { if (t != Tag.TAG_LIST) throw new Unusual("blocks"); blocks(); }
                    default -> skip(t);
                }
            }
        }

        private void blocks() throws IOException {
            int type = d[p++], n = i32();
            if (n > 0 && type != Tag.TAG_COMPOUND) throw new Unusual("blocks");
            if (n < 0 || n > d.length) throw new Unusual("blocks");
            int[] b = new int[n * 5];
            for (int i = 0; i < n * 5; i += 5) {
                b[i + 4] = -1;
                for (int t; (t = d[p++]) != 0; ) {
                    int len = u16(), at = p;
                    p += len;
                    if (len == 3 && d[at] == 'p' && d[at + 1] == 'o' && d[at + 2] == 's') {
                        if (t != Tag.TAG_LIST || d[p++] != Tag.TAG_INT || i32() != 3) throw new Unusual("pos");
                        b[i] = i32(); b[i + 1] = i32(); b[i + 2] = i32();
                    } else if (len == 5 && d[at] == 's' && d[at + 1] == 't' && d[at + 2] == 'a' && d[at + 3] == 't' && d[at + 4] == 'e') {
                        if (t != Tag.TAG_INT) throw new Unusual("state");
                        b[i + 3] = i32();
                    } else {
                        if (len == 3 && d[at] == 'n' && d[at + 1] == 'b' && d[at + 2] == 't' && t == Tag.TAG_COMPOUND) b[i + 4] = p;
                        skip(t);
                    }
                }
            }
            blocks = b; count = n;
        }

        CompoundTag compoundAt(int at) throws IOException { p = at; return (CompoundTag) tag(Tag.TAG_COMPOUND); }

        private int u16() { int v = (d[p] & 0xFF) << 8 | d[p + 1] & 0xFF; p += 2; return v; }
        private int i32() { int v = d[p] << 24 | (d[p + 1] & 0xFF) << 16 | (d[p + 2] & 0xFF) << 8 | d[p + 3] & 0xFF; p += 4; return v; }
        private long i64() { long a = i32(); return a << 32 | i32() & 0xFFFFFFFFL; }
        private void skipName() { int n = u16(); p += n; }      // not p += u16(): that forgets the two bytes u16 goes on by

        private String name() throws IOException {
            int at = p, n = u16(), or = 0;
            for (int i = p; i < p + n; i++) or |= d[i];
            p += n;
            return or >= 0 ? new String(d, at + 2, n, StandardCharsets.ISO_8859_1) : new DataInputStream(new ByteArrayInputStream(d, at, n + 2)).readUTF();
        }

        private void skip(int type) throws IOException {
            switch (type) {
                case Tag.TAG_BYTE -> p++;
                case Tag.TAG_SHORT -> p += 2;
                case Tag.TAG_INT, Tag.TAG_FLOAT -> p += 4;
                case Tag.TAG_LONG, Tag.TAG_DOUBLE -> p += 8;
                case Tag.TAG_BYTE_ARRAY -> { int n = i32(); p += n; }
                case Tag.TAG_INT_ARRAY -> { int n = i32(); p += 4 * n; }
                case Tag.TAG_LONG_ARRAY -> { int n = i32(); p += 8 * n; }
                case Tag.TAG_STRING -> skipName();
                case Tag.TAG_LIST -> { int t = d[p++], n = i32(); for (int i = 0; i < n; i++) skip(t); }
                case Tag.TAG_COMPOUND -> { for (int t; (t = d[p++]) != 0; ) { skipName(); skip(t); } }
                default -> throw new Unusual("type " + type);
            }
        }

        private Tag tag(int type) throws IOException {
            return switch (type) {
                case Tag.TAG_BYTE -> ByteTag.valueOf(d[p++]);
                case Tag.TAG_SHORT -> ShortTag.valueOf((short) u16());
                case Tag.TAG_INT -> IntTag.valueOf(i32());
                case Tag.TAG_LONG -> LongTag.valueOf(i64());
                case Tag.TAG_FLOAT -> FloatTag.valueOf(Float.intBitsToFloat(i32()));
                case Tag.TAG_DOUBLE -> DoubleTag.valueOf(Double.longBitsToDouble(i64()));
                case Tag.TAG_BYTE_ARRAY -> { int n = i32(); p += n; yield new ByteArrayTag(java.util.Arrays.copyOfRange(d, p - n, p)); }
                case Tag.TAG_INT_ARRAY -> { int[] a = new int[i32()]; for (int i = 0; i < a.length; i++) a[i] = i32(); yield new IntArrayTag(a); }
                case Tag.TAG_LONG_ARRAY -> { long[] a = new long[i32()]; for (int i = 0; i < a.length; i++) a[i] = i64(); yield new LongArrayTag(a); }
                case Tag.TAG_STRING -> StringTag.valueOf(name());
                case Tag.TAG_LIST -> { ListTag l = new ListTag(); int t = d[p++], n = i32(); for (int i = 0; i < n; i++) l.add(tag(t)); yield l; }
                case Tag.TAG_COMPOUND -> { CompoundTag c = new CompoundTag(); for (int t; (t = d[p++]) != 0; ) { String k = name(); c.put(k, tag(t)); } yield c; }
                default -> throw new Unusual("type " + type);
            };
        }
    }
}
