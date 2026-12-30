package limgstudio;

import java.io.*;
import java.util.zip.CRC32;

/**
 * LIMG v4 — локальные палитры по блокам + плотно упакованные индексы.
 * Заголовок полностью совместим по структуре с v1/v2/v3 (30 байт),
 * полезная нагрузка защищена CRC32 и сжата zlib, как в предыдущих версиях.
 */
public final class LimgV4IO {
    private LimgV4IO(){}

    public static LimgV4Image read(DataInputStream in, int flags, int refWidth, int refHeight) throws IOException {
        in.readUnsignedByte(); in.readUnsignedByte(); in.readUnsignedByte(); // bg reserved
        in.readUnsignedByte(); // colorCount / bits hint (informational)
        int baseW = in.readUnsignedShort();
        int baseH = in.readUnsignedShort();
        long uncompressedSize = readU32(in);
        long compressedSize = readU32(in);
        long crcExpected = readU32(in);
        if (compressedSize > 256L * 1024 * 1024 || uncompressedSize > 512L * 1024 * 1024)
            throw new IOException("Некорректный размер данных LIMG v4");
        byte[] compressed = readFully(in, (int) compressedSize);
        if (compressed.length != (int) compressedSize) throw new IOException("Файл обрезан (compressed block)");
        byte[] payload = LimgIO.inflate(compressed, (int) uncompressedSize);
        if (payload.length != (int) uncompressedSize) throw new IOException("Некорректный размер payload");
        if (crc32(payload) != crcExpected) throw new IOException("CRC32 не совпадает (файл повреждён)");

        DataInputStream din = new DataInputStream(new ByteArrayInputStream(payload));
        int tileSize = din.readUnsignedShort();
        int bits = din.readUnsignedByte();
        int tileColorsMax = din.readUnsignedByte();
        int renderMode = din.readUnsignedByte();
        int sharpnessPct = din.readUnsignedByte();
        int tileCols = din.readUnsignedShort();
        int tileRows = din.readUnsignedShort();
        if (tileSize < 4 || tileSize > 128 || bits < 1 || bits > 8 || tileColorsMax < 1
                || tileColorsMax > (1 << bits) || tileCols < 1 || tileRows < 1
                || tileCols * tileRows > 65536) {
            throw new IOException("Некорректные параметры блоков LIMG v4");
        }
        int tileCount = tileCols * tileRows;
        int stride = tileColorsMax * 3;
        int[] counts = new int[tileCount];
        int[] pal = new int[tileCount * stride];
        for (int t = 0; t < tileCount; t++) {
            int c = din.readUnsignedByte();
            if (c < 1 || c > tileColorsMax) throw new IOException("Некорректная палитра блока LIMG v4");
            counts[t] = c;
            int off = t * stride;
            for (int i = 0; i < c * 3; i++) pal[off + i] = din.readUnsignedByte();
        }
        byte[] indices = unpack(din, baseW, baseH, bits, counts, tileCols, tileSize);
        return new LimgV4Image(refWidth, refHeight, baseW, baseH, tileSize, bits, tileColorsMax,
                renderMode, sharpnessPct, tileCols, tileRows, pal, counts, indices, flags);
    }

    public static void write(LimgV4Image img, File file) throws IOException {
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(file))) { write(img, os); }
    }

    public static void write(LimgV4Image img, OutputStream rawOut) throws IOException {
        byte[] payload = serializePayload(img);
        byte[] compressed = LimgIO.deflate(payload);
        long crc = crc32(payload);
        DataOutputStream out = new DataOutputStream(rawOut);
        out.write(LimgFormat.MAGIC);
        out.writeByte(LimgFormat.VERSION_4);
        out.writeByte(img.flags & 0xFF);
        out.writeShort(img.refWidth & 0xFFFF);
        out.writeShort(img.refHeight & 0xFFFF);
        out.writeByte(0); out.writeByte(0); out.writeByte(0); // bg reserved
        out.writeByte(img.bits & 0xFF); // informational
        out.writeShort(img.baseWidth & 0xFFFF);
        out.writeShort(img.baseHeight & 0xFFFF);
        writeU32(out, payload.length);
        writeU32(out, compressed.length);
        writeU32(out, crc);
        out.write(compressed);
        out.flush();
    }

    public static byte[] serializePayload(LimgV4Image img) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        out.writeShort(img.tileSize & 0xFFFF);
        out.writeByte(img.bits & 0xFF);
        out.writeByte(img.tileColorsMax & 0xFF);
        out.writeByte(img.renderMode & 0xFF);
        out.writeByte(Math.max(0, Math.min(100, img.sharpnessPct)) & 0xFF);
        out.writeShort(img.tileCols & 0xFFFF);
        out.writeShort(img.tileRows & 0xFFFF);
        int stride = img.tileColorsMax * 3;
        for (int t = 0; t < img.tileColorCounts.length; t++) {
            int c = img.tileColorCounts[t];
            out.writeByte(c & 0xFF);
            int off = t * stride;
            for (int i = 0; i < c * 3; i++) out.writeByte(img.tilePaletteRgb[off + i] & 0xFF);
        }
        out.write(packIndices(img.indices, img.baseWidth * img.baseHeight, img.bits));
        out.flush();
        return baos.toByteArray();
    }

    private static byte[] packIndices(byte[] indices, int n, int bits) {
        byte[] packed = new byte[(n * bits + 7) / 8];
        int acc = 0, avail = 0, p = 0;
        for (int i = 0; i < n; i++) {
            acc = (acc << bits) | (indices[i] & 0xFF);
            avail += bits;
            while (avail >= 8) {
                avail -= 8;
                packed[p++] = (byte) ((acc >>> avail) & 0xFF);
            }
        }
        if (avail > 0) packed[p] = (byte) ((acc << (8 - avail)) & 0xFF);
        return packed;
    }

    private static byte[] unpack(DataInputStream din, int baseW, int baseH, int bits,
                                 int[] counts, int tileCols, int tileSize) throws IOException {
        int n = baseW * baseH;
        int need = (n * bits + 7) / 8;
        byte[] packed = readFully(din, need);
        if (packed.length != need) throw new IOException("Файл обрезан (индексы LIMG v4)");
        byte[] indices = new byte[n];
        int acc = 0, avail = 0, p = 0;
        int mask = (1 << bits) - 1;
        for (int i = 0; i < n; i++) {
            while (avail < bits) {
                acc = (acc << 8) | (packed[p++] & 0xFF);
                avail += 8;
            }
            avail -= bits;
            int v = (acc >>> avail) & mask;
            int tile = (i / baseW / tileSize) * tileCols + ((i % baseW) / tileSize);
            int max = counts[tile] - 1;
            if (v > max) v = Math.max(0, max);
            indices[i] = (byte) v;
        }
        return indices;
    }

    private static long crc32(byte[] d) { CRC32 c = new CRC32(); c.update(d, 0, d.length); return c.getValue() & 0xFFFFFFFFL; }
    private static void writeU32(DataOutputStream out, long v) throws IOException { out.writeInt((int) (v & 0xFFFFFFFFL)); }
    private static long readU32(DataInputStream in) throws IOException { return ((long) in.readInt()) & 0xFFFFFFFFL; }
    private static byte[] readFully(InputStream in, int len) throws IOException {
        byte[] b = new byte[len]; int off = 0;
        while (off < len) { int n = in.read(b, off, len - off); if (n < 0) break; off += n; }
        if (off != len) { byte[] o = new byte[off]; System.arraycopy(b, 0, o, 0, off); return o; }
        return b;
    }
}
