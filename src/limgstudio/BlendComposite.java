package limgstudio;

import java.awt.*;
import java.awt.image.ColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;

public final class BlendComposite implements Composite {
    public static final BlendComposite MULTIPLY = new BlendComposite(LimgFormat.BLEND_MULTIPLY);
    public static final BlendComposite SCREEN = new BlendComposite(LimgFormat.BLEND_SCREEN);

    private final int mode;

    private BlendComposite(int mode) { this.mode = mode; }

    @Override
    public CompositeContext createContext(ColorModel srcColorModel, ColorModel dstColorModel, RenderingHints hints) {
        return new BlendContext(mode);
    }

    private static final class BlendContext implements CompositeContext {
        private final int mode;
        BlendContext(int mode) { this.mode = mode; }

        @Override
        public void dispose() {}

        @Override
        public void compose(Raster src, Raster dstIn, WritableRaster dstOut) {
            int w = Math.min(src.getWidth(), dstIn.getWidth());
            int h = Math.min(src.getHeight(), dstIn.getHeight());
            int[] srcPx = new int[4];
            int[] dstPx = new int[4];
            // We assume TYPE_INT_ARGB-like 4 components; fall back to generic.
            Object srcData = null, dstData = null;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    src.getPixel(x, y, srcPx);
                    dstIn.getPixel(x, y, dstPx);

                    double sa = srcPx[3] / 255.0;
                    double da = dstPx[3] / 255.0;
                    double sr = srcPx[0] / 255.0;
                    double sg = srcPx[1] / 255.0;
                    double sb = srcPx[2] / 255.0;
                    double dr = dstPx[0] / 255.0;
                    double dg = dstPx[1] / 255.0;
                    double db = dstPx[2] / 255.0;

                    double fr = blend(sr, dr);
                    double fg = blend(sg, dg);
                    double fb = blend(sb, db);

                    // W3C/CSS compositing (source-over with blend mode), non-premultiplied
                    // outA = sa + da - sa*da
                    double outA = sa + da - sa * da;
                    double or, og, ob;
                    if (outA <= 0.0000001) {
                        or = og = ob = 0;
                        outA = 0;
                    } else {
                        // Cr = (1-da)*Cs + da * B(Cb,Cs)  (per-channel blend result), then composite with alpha
                        // Standard formula: Co = as*(1-ab)*Cs + as*ab*B(Cb,Cs) + (1-as)*ab*Cb
                        or = sa * (1 - da) * sr + sa * da * fr + (1 - sa) * da * dr;
                        og = sa * (1 - da) * sg + sa * da * fg + (1 - sa) * da * dg;
                        ob = sa * (1 - da) * sb + sa * da * fb + (1 - sa) * da * db;
                        // or/og/ob are already premultiplied by outA? No: formula gives premultiplied contribution summing to outA.
                        // Convert to straight for storage (Raster stores straight-like components in INT_ARGB)
                        or /= outA; og /= outA; ob /= outA;
                    }

                    dstPx[0] = clamp255((int) Math.round(or * 255.0));
                    dstPx[1] = clamp255((int) Math.round(og * 255.0));
                    dstPx[2] = clamp255((int) Math.round(ob * 255.0));
                    dstPx[3] = clamp255((int) Math.round(outA * 255.0));
                    dstOut.setPixel(x, y, dstPx);
                }
            }
        }

        private double blend(double s, double d) {
            if (mode == LimgFormat.BLEND_MULTIPLY) {
                return s * d;
            } else { // SCREEN
                return s + d - s * d;
            }
        }

        private static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
    }
}
