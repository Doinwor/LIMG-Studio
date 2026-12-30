package limgstudio;

import java.io.*;
import java.util.zip.CRC32;

public final class LimgV2IO {
    private LimgV2IO() {}

    public static LimgV2Image read(DataInputStream in, int flags, int refWidth, int refHeight) throws IOException {
        // version already read as 2, magic read
        int bgR = in.readUnsignedByte();
        int bgG = in.readUnsignedByte();
        int bgB = in.readUnsignedByte();
        int colorCount = in.readUnsignedByte();
        int layerCount = in.readUnsignedShort();
        long uncompressedSize = readU32(in);
        long compressedSize = readU32(in);
        long crcExpected = readU32(in);

        byte[] compressed = readFullyBytes(in, (int) compressedSize);
        if (compressed.length != (int) compressedSize) throw new IOException("Файл обрезан (compressed block)");
        byte[] payload = LimgIO.inflate(compressed, (int) uncompressedSize);
        if (payload.length != (int) uncompressedSize) throw new IOException("Некорректный размер payload");
        long crcActual = crc32(payload);
        if (crcActual != crcExpected) throw new IOException("CRC32 не совпадает (файл повреждён)");

        DataInputStream din = new DataInputStream(new ByteArrayInputStream(payload));
        LimgV2Image img = new LimgV2Image(refWidth, refHeight, bgR, bgG, bgB, flags);
        img.version = 2;
        for (int i = 0; i < colorCount; i++) {
            int r = din.readUnsignedByte();
            int g = din.readUnsignedByte();
            int b = din.readUnsignedByte();
            img.palette.add(new int[] { r, g, b });
        }
        for (int i = 0; i < layerCount; i++) {
            LimgV2Layer layer = new LimgV2Layer();
            layer.colorIndex = din.readUnsignedByte();
            layer.alpha = din.readUnsignedByte();
            layer.feather = din.readUnsignedByte();
            int reserved = din.readUnsignedByte();
            layer.minX = din.readUnsignedShort();
            layer.minY = din.readUnsignedShort();
            layer.maxX = din.readUnsignedShort();
            layer.maxY = din.readUnsignedShort();
            int contourCount = din.readUnsignedShort();
            for (int c = 0; c < contourCount; c++) {
                int pointCount = din.readUnsignedShort();
                if (pointCount == 0) {
                    layer.contours.add(new LimgV2Layer.Contour(new int[0], new int[0]));
                    continue;
                }
                int[] xs = new int[pointCount];
                int[] ys = new int[pointCount];
                xs[0] = din.readUnsignedShort();
                ys[0] = din.readUnsignedShort();
                int px = xs[0];
                int py = ys[0];
                for (int p = 1; p < pointCount; p++) {
                    int dx = din.readShort(); // int16
                    int dy = din.readShort();
                    px = clampU16(px + dx);
                    py = clampU16(py + dy);
                    xs[p] = px;
                    ys[p] = py;
                }
                layer.contours.add(new LimgV2Layer.Contour(xs, ys));
            }
            img.layers.add(layer);
        }
        return img;
    }

    public static void write(LimgV2Image img, File file) throws IOException {
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            write(img, out);
        }
    }

    public static void write(LimgV2Image img, OutputStream rawOut) throws IOException {
        byte[] payload = serializePayload(img);
        long crc = crc32(payload);
        byte[] compressed = LimgIO.deflate(payload);

        DataOutputStream out = new DataOutputStream(rawOut);
        out.write(LimgFormat.MAGIC);
        out.writeByte(0x02);
        out.writeByte(img.flags & 0xFF);
        out.writeShort(img.refWidth & 0xFFFF);
        out.writeShort(img.refHeight & 0xFFFF);
        out.writeByte(img.bgR & 0xFF);
        out.writeByte(img.bgG & 0xFF);
        out.writeByte(img.bgB & 0xFF);
        out.writeByte(img.palette.size() & 0xFF);
        out.writeShort(img.layers.size() & 0xFFFF);
        writeU32(out, payload.length);
        writeU32(out, compressed.length);
        writeU32(out, crc);
        out.write(compressed);
        out.flush();
    }

    public static byte[] serializePayload(LimgV2Image img) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        for (int i = 0; i < img.palette.size(); i++) {
            int[] c = img.palette.get(i);
            out.writeByte(c[0] & 0xFF);
            out.writeByte(c[1] & 0xFF);
            out.writeByte(c[2] & 0xFF);
        }
        for (LimgV2Layer layer : img.layers) {
            out.writeByte(layer.colorIndex & 0xFF);
            out.writeByte(layer.alpha & 0xFF);
            out.writeByte(layer.feather & 0xFF);
            out.writeByte(0); // reserved
            out.writeShort(layer.minX & 0xFFFF);
            out.writeShort(layer.minY & 0xFFFF);
            out.writeShort(layer.maxX & 0xFFFF);
            out.writeShort(layer.maxY & 0xFFFF);
            out.writeShort(layer.contours.size() & 0xFFFF);
            for (LimgV2Layer.Contour c : layer.contours) {
                int n = c.xs.length;
                out.writeShort(n & 0xFFFF);
                if (n == 0) continue;
                out.writeShort(c.xs[0] & 0xFFFF);
                out.writeShort(c.ys[0] & 0xFFFF);
                int px = c.xs[0];
                int py = c.ys[0];
                for (int p = 1; p < n; p++) {
                    int dx = c.xs[p] - px;
                    int dy = c.ys[p] - py;
                    if (dx < -32768) dx = -32768; if (dx > 32767) dx = 32767;
                    if (dy < -32768) dy = -32768; if (dy > 32767) dy = 32767;
                    out.writeShort((short) dx);
                    out.writeShort((short) dy);
                    px = clampU16(px + dx);
                    py = clampU16(py + dy);
                }
            }
        }
        out.flush();
        return baos.toByteArray();
    }

    private static int clampU16(int v) { if (v < 0) return 0; if (v > 65535) return 65535; return v; }
    private static long crc32(byte[] data) { CRC32 crc = new CRC32(); crc.update(data,0,data.length); return crc.getValue() & 0xFFFFFFFFL; }
    private static void writeU32(DataOutputStream out, long v) throws IOException { out.writeInt((int)(v & 0xFFFFFFFFL)); }
    private static long readU32(DataInputStream in) throws IOException { return ((long) in.readInt()) & 0xFFFFFFFFL; }
    private static byte[] readFullyBytes(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len]; int off = 0;
        while (off < len) { int n = in.read(buf, off, len-off); if (n < 0) break; off += n; }
        if (off == len) return buf; byte[] out = new byte[off]; System.arraycopy(buf,0,out,0,off); return out;
    }
}
