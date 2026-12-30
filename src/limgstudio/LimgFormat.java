package limgstudio;

public final class LimgFormat {
    private LimgFormat() {}

    public static final byte[] MAGIC = new byte[] { 'L', 'I', 'M', 'G' };
    public static final int VERSION_1 = 1;
    public static final int VERSION_2 = 2;
    public static final int VERSION_3 = 3;
    public static final int VERSION_4 = 4;
    public static final int HEADER_SIZE = 30;
    public static final int LAYER_SIZE = 16;

    public static final int FLAG_WATERMARK_6PX = 0x01;

    public static final int SHAPE_ELLIPSE = 0;
    public static final int SHAPE_RECT = 1;
    public static final int SHAPE_TRIANGLE = 2;
    public static final int SHAPE_SOFT_SPOT = 3;

    public static final int BLEND_NORMAL = 0;
    public static final int BLEND_MULTIPLY = 1;
    public static final int BLEND_SCREEN = 2;

    public static final int[] WATERMARK_COLORS = new int[] {
            0xFF00E5FF, // cyan
            0xFF2979FF, // blue
            0xFF651FFF, // indigo
            0xFF00E676, // green
            0xFFFFEA00, // yellow
            0xFFFF1744  // coral red
    };

    public static int clamp255(int v) { return Math.max(0, Math.min(255, v)); }
    public static double u16ToUnit(int v) { return (v & 0xFFFF) / 65535.0; }
    public static int unitToU16(double v) {
        if (v < 0) v = 0; if (v > 1) v = 1;
        return (int) Math.round(v * 65535.0);
    }
    public static double angleByteToRad(int angleByte) {
        return ((angleByte & 0xFF) * 2.0 * Math.PI) / 256.0;
    }
}
