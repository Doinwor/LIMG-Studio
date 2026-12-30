package limgstudio;
import java.io.*;
import java.util.zip.CRC32;
public final class LimgV3IO {
    private LimgV3IO(){}
    public static LimgV3Image read(DataInputStream in, int flags, int refWidth, int refHeight) throws IOException {
        int bgR=in.readUnsignedByte(); int bgG=in.readUnsignedByte(); int bgB=in.readUnsignedByte(); // reserved
        int colorCount=in.readUnsignedByte();
        int baseW=in.readUnsignedShort();
        int baseH=in.readUnsignedShort();
        long uncompressedSize = readU32(in);
        long compressedSize = readU32(in);
        long crcExpected = readU32(in);
        byte[] compressed = readFully(in,(int)compressedSize);
        byte[] payload = LimgIO.inflate(compressed,(int)uncompressedSize);
        long crcActual = crc32(payload);
        if (crcActual != crcExpected) throw new IOException("CRC32 не совпадает");
        DataInputStream din = new DataInputStream(new ByteArrayInputStream(payload));
        int[] palette = new int[colorCount*3];
        for(int i=0;i<palette.length;i++) palette[i]=din.readUnsignedByte();
        byte[] indices = readFully(din, baseW*baseH);
        return new LimgV3Image(refWidth,refHeight,baseW,baseH,palette,indices,flags);
    }
    public static void write(LimgV3Image img, File file) throws IOException { try(OutputStream os=new BufferedOutputStream(new FileOutputStream(file))){ write(img,os);} }
    public static void write(LimgV3Image img, OutputStream rawOut) throws IOException {
        byte[] payload = serializePayload(img);
        byte[] compressed = LimgIO.deflate(payload);
        long crc = crc32(payload);
        DataOutputStream out = new DataOutputStream(rawOut);
        out.write(LimgFormat.MAGIC); out.writeByte(3); out.writeByte(img.flags&0xFF);
        out.writeShort(img.refWidth&0xFFFF); out.writeShort(img.refHeight&0xFFFF);
        out.writeByte(0); out.writeByte(0); out.writeByte(0); // bg reserved
        out.writeByte((img.paletteRgb.length/3)&0xFF);
        out.writeShort(img.baseWidth&0xFFFF); out.writeShort(img.baseHeight&0xFFFF);
        writeU32(out,payload.length); writeU32(out,compressed.length); writeU32(out,crc);
        out.write(compressed); out.flush();
    }
    public static byte[] serializePayload(LimgV3Image img) throws IOException {
        ByteArrayOutputStream baos=new ByteArrayOutputStream(); DataOutputStream out=new DataOutputStream(baos);
        for(int v: img.paletteRgb) out.writeByte(v&0xFF);
        out.write(img.indices);
        out.flush(); return baos.toByteArray();
    }
    private static long crc32(byte[] d){ CRC32 c=new CRC32(); c.update(d,0,d.length); return c.getValue()&0xFFFFFFFFL; }
    private static void writeU32(DataOutputStream out,long v)throws IOException{ out.writeInt((int)(v&0xFFFFFFFFL)); }
    private static long readU32(DataInputStream in)throws IOException{ return ((long)in.readInt())&0xFFFFFFFFL; }
    private static byte[] readFully(InputStream in,int len)throws IOException{ byte[] b=new byte[len]; int off=0; while(off<len){ int n=in.read(b,off,len-off); if(n<0) break; off+=n;} if(off!=len){ byte[] o=new byte[off]; System.arraycopy(b,0,o,0,off); return o;} return b; }
}
