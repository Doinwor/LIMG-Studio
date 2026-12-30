package limgstudio;

import java.util.ArrayList;
import java.util.List;

public final class LimgV2Image {
    public int version = 2;
    public int flags = LimgFormat.FLAG_WATERMARK_6PX; // bit0 watermark, bit1 hasAlpha
    public int refWidth;
    public int refHeight;
    public int bgR, bgG, bgB;
    public final List<int[]> palette = new ArrayList<int[]>(); // each [r,g,b]
    public final List<LimgV2Layer> layers = new ArrayList<LimgV2Layer>();

    public static final int FLAG_HAS_ALPHA = 0x02;

    public LimgV2Image() {}
    public LimgV2Image(int refWidth, int refHeight, int bgR, int bgG, int bgB, int flags) {
        this.refWidth = refWidth; this.refHeight = refHeight;
        this.bgR = bgR; this.bgG = bgG; this.bgB = bgB; this.flags = flags;
    }

    public boolean watermarkEnabled() { return (flags & LimgFormat.FLAG_WATERMARK_6PX) != 0; }
    public boolean hasAlpha() { return (flags & FLAG_HAS_ALPHA) != 0; }
    public void setWatermarkEnabled(boolean on) {
        if (on) flags |= LimgFormat.FLAG_WATERMARK_6PX; else flags &= ~LimgFormat.FLAG_WATERMARK_6PX;
    }
}
