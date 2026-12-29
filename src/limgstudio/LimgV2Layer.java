package limgstudio;

import java.util.ArrayList;
import java.util.List;

public final class LimgV2Layer {
    public int colorIndex;
    public int alpha = 255;
    public int feather = 0;
    public int minX, minY, maxX, maxY; // uint16 normalized
    public final List<Contour> contours = new ArrayList<Contour>();

    public static final class Contour {
        public final int[] xs; // uint16 absolute normalized points
        public final int[] ys;
        public Contour(int[] xs, int[] ys) { this.xs = xs; this.ys = ys; }
    }

    public LimgV2Layer() {}
    public LimgV2Layer(int colorIndex, int alpha, int feather) {
        this.colorIndex = colorIndex; this.alpha = alpha; this.feather = feather;
    }
}
