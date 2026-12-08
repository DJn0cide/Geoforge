package com.geoforge.core.io;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.HydroL1;
import com.geoforge.core.model.IntIntMap;
import com.geoforge.core.model.MacroL0;
import com.geoforge.core.model.WorldModel;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Binary cache of a built planet model (L0 fields + L1 hydrology): loading it takes a second or two instead of the
 * ~11 s simulation. Keyed by worldgen version and the macro settings hash; any mismatch means rebuild.
 */
public final class ModelIO {
    private ModelIO() {}

    private static final int MAGIC = 0x47464D31; // "GFM1"

    public static String fileName(GeoSettings s) {
        return "model-v" + GeoSettings.WORLDGEN_VERSION + "-" + Long.toHexString(s.macroHash()) + ".bin.gz";
    }

    public static void write(WorldModel m, Path file) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(Files.newOutputStream(tmp), 1 << 16) {{ def.setLevel(Deflater.BEST_SPEED); }}, 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(GeoSettings.WORLDGEN_VERSION);
            out.writeLong(m.settings.macroHash());
            MacroL0 l = m.l0;
            out.writeInt(l.cellSize); out.writeInt(l.w); out.writeInt(l.h);
            shorts(out, l.elev); shorts(out, l.tSea); bytes(out, l.hum); shorts(out, l.datum); bytes(out, l.geo);
            bytes(out, l.arc); bytes(out, l.craton); bytes(out, l.rift); bytes(out, l.crust); shorts(out, l.plate);
            HydroL1 h = m.hydro;
            out.writeInt(h.cellSize); out.writeInt(h.w); out.writeInt(h.h);
            map(out, h.rivers); map(out, h.lakeCells);
            ints(out, h.lakeLevel); bytes(out, h.lakeFlags); ints(out, h.lakeDepth);
            out.writeBoolean(h.incision != null);
            if (h.incision != null) shorts(out, h.incision);
        }
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    /** Reads a cached model for these settings, or null if the file does not match. */
    public static WorldModel read(GeoSettings s, Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file), 1 << 16), 1 << 16))) {
            if (in.readInt() != MAGIC || in.readInt() != GeoSettings.WORLDGEN_VERSION || in.readLong() != s.macroHash()) return null;
            int cs = in.readInt(), w = in.readInt(), h = in.readInt();
            short[] elev = shorts(in), tSea = shorts(in);
            byte[] hum = bytes(in);
            short[] datum = shorts(in);
            byte[] geo = bytes(in), arc = bytes(in), craton = bytes(in), rift = bytes(in), crust = bytes(in);
            short[] plate = shorts(in);
            MacroL0 l0 = new MacroL0(s, cs, w, h, elev, tSea, hum, datum, geo, arc, craton, rift, crust, plate);
            int hcs = in.readInt(), hw = in.readInt(), hh = in.readInt();
            IntIntMap rivers = map(in), lakes = map(in);
            int[] lakeLevel = ints(in);
            byte[] lakeFlags = bytes(in);
            int[] lakeDepth = ints(in);
            short[] inc = in.readBoolean() ? shorts(in) : null;
            HydroL1 hy = new HydroL1(hcs, hw, hh, rivers, lakes, lakeLevel, lakeFlags, lakeDepth, inc);
            return new WorldModel(s, l0, hy);
        }
    }

    private static void shorts(DataOutputStream o, short[] a) throws IOException {
        o.writeInt(a.length);
        byte[] b = new byte[a.length * 2];
        for (int i = 0; i < a.length; i++) { b[2 * i] = (byte) (a[i] >> 8); b[2 * i + 1] = (byte) a[i]; }
        o.write(b);
    }

    private static short[] shorts(DataInputStream in) throws IOException {
        int n = in.readInt();
        byte[] b = new byte[n * 2];
        in.readFully(b);
        short[] a = new short[n];
        for (int i = 0; i < n; i++) a[i] = (short) ((b[2 * i] << 8) | (b[2 * i + 1] & 0xFF));
        return a;
    }

    private static void bytes(DataOutputStream o, byte[] a) throws IOException { o.writeInt(a.length); o.write(a); }

    private static byte[] bytes(DataInputStream in) throws IOException {
        byte[] a = new byte[in.readInt()];
        in.readFully(a);
        return a;
    }

    private static void ints(DataOutputStream o, int[] a) throws IOException { o.writeInt(a.length); for (int v : a) o.writeInt(v); }

    private static int[] ints(DataInputStream in) throws IOException {
        int[] a = new int[in.readInt()];
        for (int i = 0; i < a.length; i++) a[i] = in.readInt();
        return a;
    }

    private static void map(DataOutputStream o, IntIntMap m) throws IOException {
        int[][] e = m.sortedEntries();
        ints(o, e[0]); ints(o, e[1]);
    }

    private static IntIntMap map(DataInputStream in) throws IOException {
        int[] k = ints(in), v = ints(in);
        IntIntMap m = new IntIntMap(Math.max(1024, k.length * 2));
        for (int i = 0; i < k.length; i++) m.put(k[i], v[i]);
        return m;
    }
}
