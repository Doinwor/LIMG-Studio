package limgstudio;

import java.util.ArrayList;
import java.util.List;

public final class LimgImage {
    public int version = LimgFormat.VERSION_1;
    public int flags = LimgFormat.FLAG_WATERMARK_6PX;
    public int refWidth = 1920;
    public int refHeight = 1080;
    public int bgR = 0, bgG = 0, bgB = 0, bgA = 255;
    public final List<LimgLayer> layers = new ArrayList<>();

    public LimgImage() {}

    public LimgImage(int refWidth, int refHeight, int bgR, int bgG, int bgB, int bgA, int flags) {
        this.refWidth = refWidth; this.refHeight = refHeight;
        this.bgR = bgR; this.bgG = bgG; this.bgB = bgB; this.bgA = bgA;
        this.flags = flags;
    }

    public boolean watermarkEnabled() { return (flags & LimgFormat.FLAG_WATERMARK_6PX) != 0; }
    public void setWatermarkEnabled(boolean on) {
        if (on) flags |= LimgFormat.FLAG_WATERMARK_6PX; else flags &= ~LimgFormat.FLAG_WATERMARK_6PX;
    }
}
