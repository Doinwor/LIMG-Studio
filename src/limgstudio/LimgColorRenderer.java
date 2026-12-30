package limgstudio;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/**
 * Общий рендерер для растровых .limg (v3/v4).
 * Главное улучшение: интерполяция идёт в пространстве ЦВЕТОВ, а не индексов палитры
 * (в v3 интерполяция индексов давала случайные цвета и «шум» на границах).
 * При renderMode != 0 включена edge-aware (двусторонняя) интерполяция: на контрастных
 * границах цвета не размазываются, а в гладких областях остаётся плавность.
 */
public final class LimgColorRenderer {
    private LimgColorRenderer() {}

    public static BufferedImage render(int[] baseRgb, int bw, int bh, int targetW, int targetH,
                                       int renderMode, int sharpnessPct, boolean watermark) {
        int tw = Math.max(1, targetW), th = Math.max(1, targetH);
        if (bw <= 0 || bh <= 0 || baseRgb == null || baseRgb.length < bw * bh) {
            return blank(tw, th, watermark);
        }
        // Edge-aware weighting полезна только при увеличении; при уменьшении она
        // отключает усреднение и усиливает алиасинг/шум дизеринга.
        boolean edgeAware = renderMode != 0 && tw > bw && th > bh;
        int[] dst = new int[tw * th];
        for (int y = 0; y < th; y++) {
            double sy = (bh <= 1) ? 0 : ((y + 0.5) * bh / th - 0.5);
            int y0 = clamp((int) Math.floor(sy), 0, bh - 1);
            int y1 = clamp(y0 + 1, 0, bh - 1);
            double fy = sy - Math.floor(sy);
            if (fy < 0 || fy > 1) fy = 0;
            for (int x = 0; x < tw; x++) {
                double sx = (bw <= 1) ? 0 : ((x + 0.5) * bw / tw - 0.5);
                int x0 = clamp((int) Math.floor(sx), 0, bw - 1);
                int x1 = clamp(x0 + 1, 0, bw - 1);
                double fx = sx - Math.floor(sx);
                if (fx < 0 || fx > 1) fx = 0;

                int c00 = baseRgb[y0 * bw + x0], c10 = baseRgb[y0 * bw + x1];
                int c01 = baseRgb[y1 * bw + x0], c11 = baseRgb[y1 * bw + x1];
                double wx = fx, wy = fy;
                if (edgeAware) {
                    double dh = 0.5 * (colorDiff(c00, c10) + colorDiff(c01, c11));
                    double dv = 0.5 * (colorDiff(c00, c01) + colorDiff(c10, c11));
                    wx = edgeWeight(fx, dh);
                    wy = edgeWeight(fy, dv);
                }
                double r0 = chan(c00, c10, wx, 16), g0 = chan(c00, c10, wx, 8), b0 = chan(c00, c10, wx, 0);
                double r1 = chan(c01, c11, wx, 16), g1 = chan(c01, c11, wx, 8), b1 = chan(c01, c11, wx, 0);
                int r = clamp((int) Math.round(r0 + (r1 - r0) * wy), 0, 255);
                int g = clamp((int) Math.round(g0 + (g1 - g0) * wy), 0, 255);
                int b = clamp((int) Math.round(b0 + (b1 - b0) * wy), 0, 255);
                dst[y * tw + x] = (255 << 24) | (r << 16) | (g << 8) | b;
            }
        }
        if (sharpnessPct > 0) dst = sharpen(dst, tw, th, sharpnessPct);
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, tw, th, dst, 0, tw);
        if (watermark) {
            Graphics2D g = out.createGraphics();
            LimgRenderer.drawWatermark(g, tw, th);
            g.dispose();
        }
        return out;
    }

    /** Собрать base RGB из глобальной палитры и индексов (v3). */
    public static int[] expandGlobal(int[] paletteRgb, byte[] indices, int bw, int bh) {
        int n = bw * bh;
        int[] out = new int[n];
        int pc = Math.max(1, paletteRgb.length / 3);
        for (int i = 0; i < n; i++) {
            int p = (indices[i] & 0xFF) % pc * 3;
            out[i] = (255 << 24) | ((paletteRgb[p] & 255) << 16)
                    | ((paletteRgb[p + 1] & 255) << 8) | (paletteRgb[p + 2] & 255);
        }
        return out;
    }

    private static BufferedImage blank(int tw, int th, boolean watermark) {
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        if (watermark) {
            Graphics2D g = out.createGraphics();
            LimgRenderer.drawWatermark(g, tw, th);
            g.dispose();
        }
        return out;
    }

    private static double edgeWeight(double f, double diff) {
        if (diff <= 10) return f;
        double s = Math.min(1.0, (diff - 10) / 110.0);
        double k = 2.0 + 22.0 * s * s;
        double t = 1.0 / (1.0 + Math.exp(-(f - 0.5) * k));
        return f * (1.0 - 0.85 * s) + t * (0.85 * s);
    }

    private static double colorDiff(int a, int b) {
        int dr = ((a >>> 16) & 255) - ((b >>> 16) & 255);
        int dg = ((a >>> 8) & 255) - ((b >>> 8) & 255);
        int db = (a & 255) - (b & 255);
        return 0.35 * Math.abs(dr) + 0.55 * Math.abs(dg) + 0.10 * Math.abs(db);
    }

    private static double chan(int a, int b, double f, int shift) {
        double av = (a >>> shift) & 255;
        double bv = (b >>> shift) & 255;
        return av + (bv - av) * f;
    }

    private static int[] sharpen(int[] src, int w, int h, int pct) {
        double amount = 0.05 + 0.34 * (Math.max(0, Math.min(100, pct)) / 100.0);
        int[] dst = new int[src.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x, c = src[idx];
                int r = (c >>> 16) & 255, g = (c >>> 8) & 255, b = c & 255;
                if (x > 0 && x < w - 1 && y > 0 && y < h - 1) {
                    int up = src[idx - w], dn = src[idx + w], lf = src[idx - 1], rt = src[idx + 1];
                    double ar = (((up >>> 16) & 255) + ((dn >>> 16) & 255) + ((lf >>> 16) & 255) + ((rt >>> 16) & 255)) * 0.25;
                    double ag = (((up >>> 8) & 255) + ((dn >>> 8) & 255) + ((lf >>> 8) & 255) + ((rt >>> 8) & 255)) * 0.25;
                    double ab = ((up & 255) + (dn & 255) + (lf & 255) + (rt & 255)) * 0.25;
                    double contrast = Math.abs(ar - r) + Math.abs(ag - g) + Math.abs(ab - b);
                    double a = amount * (contrast > 60 ? 0.45 : 1.0);
                    r = clamp((int) Math.round(r + (r - ar) * a), 0, 255);
                    g = clamp((int) Math.round(g + (g - ag) * a), 0, 255);
                    b = clamp((int) Math.round(b + (b - ab) * a), 0, 255);
                }
                dst[idx] = (255 << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return dst;
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
