package com.geoforge.core.io;

import com.geoforge.core.GeoSettings;
import com.geoforge.core.model.PlanetView;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** The planet's picture on the disk: colours as JPEG, water packed; some 2 MB. */
public final class PlanetViewIO {
    private PlanetViewIO() {}

    /** Another look of the same planet (colours, relief) must raise this, or old pictures stay. */
    private static final int LOOK = 5, MAGIC = 0x47455631;

    /** real: painted from the world's biomes, not from its climate alone. */
    public static String fileName(GeoSettings s, PlanetView.View v, boolean real) {
        return (real ? "planet-v" : "planet-climate-v") + GeoSettings.WORLDGEN_VERSION + "." + LOOK + "-" + Long.toHexString(s.hash()) + "-" + Long.toHexString(v.hash()) + ".view";
    }

    public static void write(PlanetView.Picture p, Path file) throws IOException {
        int n = p.size();
        byte[] rgba = p.rgba(), water = new byte[n * n];
        BufferedImage im = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int o = (y * n + x) * 4;
                row[x] = (rgba[o] & 255) << 16 | (rgba[o + 1] & 255) << 8 | rgba[o + 2] & 255;
                water[y * n + x] = rgba[o + 3];
            }
            im.setRGB(0, y, n, 1, row, 0, n);
        }
        var jpeg = new ByteArrayOutputStream(1 << 21);
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var out = new MemoryCacheImageOutputStream(jpeg)) {
            var how = writer.getDefaultWriteParam();
            how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            how.setCompressionQuality(0.92f);
            writer.setOutput(out);
            writer.write(null, new IIOImage(im, null, null), how);
        } finally {
            writer.dispose();
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.getParent());
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(n);
            out.writeDouble(p.latitude());
            out.writeInt(jpeg.size());
            jpeg.writeTo(out);
            try (var pack = new DeflaterOutputStream(out)) { pack.write(water); }
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Looks at the head and the length alone: a file cut short is made anew. */
    public static void check(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("not a planet's picture");
            in.readInt();
            in.readDouble();
            if (Files.size(file) <= 20L + in.readInt()) throw new IOException("cut short");
        }
    }

    public static PlanetView.Picture read(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("not a planet's picture");
            int n = in.readInt();
            if (n < 1 || n > 8192) throw new IOException("bad size " + n);
            double latitude = in.readDouble();
            byte[] jpeg = in.readNBytes(in.readInt());
            BufferedImage im = ImageIO.read(new ByteArrayInputStream(jpeg));
            if (im == null || im.getWidth() != n || im.getHeight() != n) throw new IOException("bad picture");
            byte[] water = new InflaterInputStream(in).readNBytes(n * n), rgba = new byte[n * n * 4];
            if (water.length != n * n) throw new IOException("cut short");
            int[] row = new int[n];
            for (int y = 0; y < n; y++) {
                im.getRGB(0, y, n, 1, row, 0, n);
                for (int x = 0; x < n; x++) {
                    int o = (y * n + x) * 4;
                    rgba[o] = (byte) (row[x] >> 16); rgba[o + 1] = (byte) (row[x] >> 8); rgba[o + 2] = (byte) row[x];
                    rgba[o + 3] = water[y * n + x];
                }
            }
            return new PlanetView.Picture(n, latitude, rgba);
        }
    }
}
