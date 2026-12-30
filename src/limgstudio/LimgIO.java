package limgstudio;

import java.io.*;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

public final class LimgIO {
    private LimgIO() {}

    public static Object readAny(File file) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            return readAny(in);
        }
    }

    public static Object readAny(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(rawIn);
        byte[] magic = readFullyBytes(in, 4);
        if (magic.length != 4 || magic[0] != 'L' || magic[1] != 'I' || magic[2] != 'M' || magic[3] != 'G') {
            throw new IOException("Неверная сигнатура LIMG");
        }
        int version = in.readUnsignedByte();
        int flags = in.readUnsignedByte();
        int refWidth = in.readUnsignedShort();
        int refHeight = in.readUnsignedShort();

        if (version == LimgFormat.VERSION_4) {
            return LimgV4IO.read(in, flags, refWidth, refHeight);
        }
        if (version == LimgFormat.VERSION_3) {
            return LimgV3IO.read(in, flags, refWidth, refHeight);
        }
        if (version == LimgFormat.VERSION_2) {
            return LimgV2IO.read(in, flags, refWidth, refHeight);
        }
        if (version != LimgFormat.VERSION_1) {
            throw new IOException("Формат v" + version + " не поддерживается. Обновите LIMG Studio.");
        }

        int bgR = in.readUnsignedByte();
        int bgG = in.readUnsignedByte();
        int bgB = in.readUnsignedByte();
        int bgA = in.readUnsignedByte();
        int layerCount = in.readUnsignedShort();
        long uncompressedSize = readU32(in);
        long compressedSize = readU32(in);
        long crcExpected = readU32(in);

        if (uncompressedSize != (long) layerCount * LimgFormat.LAYER_SIZE) {
            throw new IOException("Некорректный uncompressedSize");
        }
        byte[] compressed = readFullyBytes(in, (int) compressedSize);
        if (compressed.length != (int) compressedSize) {
            throw new IOException("Файл обрезан (compressed block)");
        }
        byte[] uncompressed = inflate(compressed, (int) uncompressedSize);
        if (uncompressed.length != (int) uncompressedSize) {
            throw new IOException("Некорректный размер распакованных данных");
        }
        long crcActual = crc32(uncompressed);
        if (crcActual != crcExpected) {
            throw new IOException("CRC32 не совпадает (файл повреждён)");
        }

        LimgImage img = new LimgImage(refWidth, refHeight, bgR, bgG, bgB, bgA, flags);
        img.version = version;
        DataInputStream din = new DataInputStream(new ByteArrayInputStream(uncompressed));
        for (int i = 0; i < layerCount; i++) {
            LimgLayer l = new LimgLayer();
            l.typeBlend = din.readUnsignedByte();
            l.x = din.readUnsignedShort();
            l.y = din.readUnsignedShort();
            l.rx = din.readUnsignedShort();
            l.ry = din.readUnsignedShort();
            l.angle = din.readUnsignedByte();
            l.param = din.readUnsignedShort();
            l.r = din.readUnsignedByte();
            l.g = din.readUnsignedByte();
            l.b = din.readUnsignedByte();
            l.a = din.readUnsignedByte();
            img.layers.add(l);
        }
        return img;
    }

    public static LimgImage read(File file) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            return read(in);
        }
    }

    public static LimgImage read(InputStream rawIn) throws IOException {
        Object o = readAny(rawIn);
        if (o instanceof LimgImage) return (LimgImage) o;
        throw new IOException("Этот файл LIMG v2/v3/v4. Откройте через новый ридер.");
    }

    public static void write(LimgImage img, File file) throws IOException {
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            write(img, out);
        }
    }

    public static void write(LimgImage img, OutputStream rawOut) throws IOException {
        byte[] uncompressed = serializeLayers(img);
        long crc = crc32(uncompressed);
        byte[] compressed = deflate(uncompressed);

        DataOutputStream out = new DataOutputStream(rawOut);
        out.write(LimgFormat.MAGIC);
        out.writeByte(img.version & 0xFF);
        out.writeByte(img.flags & 0xFF);
        out.writeShort(img.refWidth & 0xFFFF);
        out.writeShort(img.refHeight & 0xFFFF);
        out.writeByte(img.bgR & 0xFF);
        out.writeByte(img.bgG & 0xFF);
        out.writeByte(img.bgB & 0xFF);
        out.writeByte(img.bgA & 0xFF);
        out.writeShort(img.layers.size() & 0xFFFF);
        writeU32(out, uncompressed.length);
        writeU32(out, compressed.length);
        writeU32(out, crc);
        out.write(compressed);
        out.flush();
    }

    public static byte[] serializeLayers(LimgImage img) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(img.layers.size() * LimgFormat.LAYER_SIZE);
        DataOutputStream dout = new DataOutputStream(baos);
        for (LimgLayer l : img.layers) {
            dout.writeByte(l.typeBlend & 0xFF);
            dout.writeShort(l.x & 0xFFFF);
            dout.writeShort(l.y & 0xFFFF);
            dout.writeShort(l.rx & 0xFFFF);
            dout.writeShort(l.ry & 0xFFFF);
            dout.writeByte(l.angle & 0xFF);
            dout.writeShort(l.param & 0xFFFF);
            dout.writeByte(l.r & 0xFF);
            dout.writeByte(l.g & 0xFF);
            dout.writeByte(l.b & 0xFF);
            dout.writeByte(l.a & 0xFF);
        }
        dout.flush();
        return baos.toByteArray();
    }

    public static byte[] deflate(byte[] data) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, false);
        try (DeflaterOutputStream dos = new DeflaterOutputStream(baos, deflater)) {
            dos.write(data);
        } finally {
            deflater.end();
        }
        return baos.toByteArray();
    }

    public static byte[] inflate(byte[] compressed, int expectedSize) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(32, expectedSize));
        try (InflaterInputStream iis = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = iis.read(buf)) >= 0) {
                baos.write(buf, 0, n);
                if (baos.size() > expectedSize * 4L + 1024L) break;
            }
        } catch (IOException e) {
            throw new IOException("Ошибка распаковки zlib: " + e.getMessage(), e);
        }
        return baos.toByteArray();
    }

    public static long crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        return crc.getValue() & 0xFFFFFFFFL;
    }

    private static void writeU32(DataOutputStream out, long v) throws IOException { out.writeInt((int) (v & 0xFFFFFFFFL)); }
    private static long readU32(DataInputStream in) throws IOException { return ((long) in.readInt()) & 0xFFFFFFFFL; }

    private static byte[] readFullyBytes(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        if (off == len) return buf;
        byte[] out = new byte[off];
        System.arraycopy(buf, 0, out, 0, off);
        return out;
    }
}