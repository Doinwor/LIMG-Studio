package limgstudio;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Кодировщик LIMG v4: локальные палитры на блоки + плотная упаковка индексов.
 * Идея формата та же (небольшая палитра + сниженное разрешение + zlib), но вместо одной
 * глобальной палитры на всю картинку каждый блок подбирает свои цвета:
 * это даёт заметно лучшую цветопередачу и/или меньший размер при том же качестве.
 */
public final class LimgV4Encoder {
    public enum Profile {
        IDEAL("Идеальное", 720, 6, 32, 45, 35, 120),
        NORMAL("Норм", 512, 5, 32, 40, 30, 60),
        SMALLER("Меньше", 400, 4, 32, 30, 25, 35),
        ULTRA("Ультра сжатие", 288, 4, 32, 15, 20, 20),
        MINIMAL("Минимальный вес", 180, 4, 48, 0, 15, 10);

        public final String title;
        public final Settings settings;
        Profile(String title, int baseLong, int bits, int tileSize, int ditherPct, int sharpnessPct, int targetKb) {
            this.title = title;
            Settings s = new Settings();
            s.baseLong = baseLong; s.bits = bits; s.tileSize = tileSize;
            s.ditherPct = ditherPct; s.sharpnessPct = sharpnessPct; s.targetKb = targetKb;
            this.settings = s;
        }
    }

    public static final class Settings {
        public int baseLong = 512;         // длинная сторона базовой сетки
        public int bits = 5;               // 4..8 бит на пиксель (16..256 цветов на блок)
        public int tileSize = 32;          // размер блока в базовых пикселях
        public int ditherPct = 40;         // сила дизеринга 0..100
        public int sharpnessPct = 30;      // резкость при показе 0..100
        public int renderMode = 1;         // 0 = гладко, 1 = чёткие края (edge-aware)
        public int targetKb = 60;
        public boolean auto = true;        // подгонять под целевой размер
        public boolean minimalSize = false;
        public boolean watermark = true;
        public LimgV3Encoder.PaletteMode paletteMode = LimgV3Encoder.PaletteMode.AUTO;
        public long seed = 12345L;

        public Settings copy() {
            Settings n = new Settings();
            n.baseLong = baseLong; n.bits = bits; n.tileSize = tileSize;
            n.ditherPct = ditherPct; n.sharpnessPct = sharpnessPct; n.renderMode = renderMode;
            n.targetKb = targetKb; n.auto = auto; n.minimalSize = minimalSize;
            n.watermark = watermark; n.paletteMode = paletteMode; n.seed = seed;
            return n;
        }
    }

    public static final class Progress {
        public final int percent;
        public final double similarity;
        public final int bytes;
        public final LimgV4Image image;
        public Progress(int percent, double similarity, int bytes, LimgV4Image image) {
            this.percent = percent; this.similarity = similarity; this.bytes = bytes; this.image = image;
        }
    }
    public interface Listener { void onProgress(Progress p); }

    public static LimgV4Image encode(BufferedImage src, Settings s, AtomicBoolean stopFlag, Listener listener) throws Exception {
        Settings cur = s.copy();
        if (cur.minimalSize) {
            cur.baseLong = Math.min(cur.baseLong, 190);
            cur.bits = Math.min(cur.bits, 4);
            cur.ditherPct = Math.min(cur.ditherPct, 15);
            cur.targetKb = Math.min(cur.targetKb, 12);
            cur.auto = true;
        }
        LimgV4Image best = null;
        int bestBytes = Integer.MAX_VALUE;
        for (int attempt = 0; attempt < 5; attempt++) {
            if (stopFlag != null && stopFlag.get()) break;
            LimgV4Image cand = encodeOnce(src, cur, stopFlag, listener);
            int bytes = estimateBytes(cand);
            if (bytes < bestBytes) { bestBytes = bytes; best = cand; }
            if (!cur.auto || bytes <= cur.targetKb * 1024) return cand;
            if (cur.bits > 5) cur.bits--;
            else if (cur.baseLong > 220) cur.baseLong = Math.max(160, (int) Math.round(cur.baseLong * 0.83));
            else if (cur.bits > 4) cur.bits--;
            else break;
        }
        return best;
    }

    private static LimgV4Image encodeOnce(BufferedImage src, Settings s, AtomicBoolean stopFlag, Listener listener) throws Exception {
        int baseLong = clampInt(s.baseLong, 96, 1024);
        int bits = clampInt(s.bits, 2, 8);
        int tileSize = clampInt(s.tileSize, 8, 96);
        if (s.paletteMode == LimgV3Encoder.PaletteMode.RETRO16) bits = Math.min(bits, 4);
        int tileColorsMax = 1 << bits;
        BufferedImage work = scaleToLongSide(src, baseLong);
        int bw = work.getWidth(), bh = work.getHeight();
        int tileCols = (bw + tileSize - 1) / tileSize;
        int tileRows = (bh + tileSize - 1) / tileSize;
        int tileCount = tileCols * tileRows;
        int[] counts = new int[tileCount];
        int[] pal = new int[tileCount * tileColorsMax * 3];
        byte[] indices = new byte[bw * bh];

        int[] px = new int[tileSize * tileSize];
        double[] eR = new double[tileSize * tileSize];
        double[] eG = new double[tileSize * tileSize];
        double[] eB = new double[tileSize * tileSize];
        double dither = Math.max(0, Math.min(100, s.ditherPct)) / 100.0;

        for (int ty = 0; ty < tileRows; ty++) {
            for (int tx = 0; tx < tileCols; tx++) {
                if (stopFlag != null && stopFlag.get()) throw new InterruptedException("Остановлено");
                int x0 = tx * tileSize, y0 = ty * tileSize;
                int tw = Math.min(tileSize, bw - x0), th = Math.min(tileSize, bh - y0);
                int n = tw * th;
                int[] samples = new int[n];
                for (int ly = 0; ly < th; ly++) for (int lx = 0; lx < tw; lx++) {
                    int argb = work.getRGB(x0 + lx, y0 + ly);
                    px[ly * tw + lx] = argb;
                    samples[ly * tw + lx] = argb;
                }
                int k = Math.min(tileColorsMax, n);
                int[][] palette = buildPalette(samples, n, k, s);
                int tile = ty * tileCols + tx;
                counts[tile] = palette.length;
                int off = tile * tileColorsMax * 3;
                for (int c = 0; c < palette.length; c++) {
                    pal[off + c * 3] = palette[c][0];
                    pal[off + c * 3 + 1] = palette[c][1];
                    pal[off + c * 3 + 2] = palette[c][2];
                }
                if (dither > 0) {
                    ditherTile(px, eR, eG, eB, indices, x0, y0, bw, tw, th, palette, dither);
                } else {
                    for (int ly = 0; ly < th; ly++) for (int lx = 0; lx < tw; lx++) {
                        int argb = px[ly * tw + lx];
                        int best = nearest((argb >>> 16) & 255, (argb >>> 8) & 255, argb & 255, palette);
                        indices[(y0 + ly) * bw + (x0 + lx)] = (byte) best;
                    }
                }
            }
        }
        LimgV4Image img = new LimgV4Image(src.getWidth(), src.getHeight(), bw, bh,
                tileSize, bits, tileColorsMax, s.renderMode, s.sharpnessPct,
                tileCols, tileRows, pal, counts, indices,
                s.watermark ? LimgFormat.FLAG_WATERMARK_6PX : 0);
        if (listener != null) listener.onProgress(new Progress(100, similarity(src, img), estimateBytes(img), img));
        return img;
    }

    private static int[][] buildPalette(int[] samples, int n, int k, Settings s) {
        switch (s.paletteMode) {
            case MONO: return monoPalette(k);
            case RGB: return rgbPalette(k);
            case RETRO16: return retroPalette(k);
            default: return kmeans(samples, n, k, s.seed);
        }
    }

    private static int[][] monoPalette(int k) {
        int n = Math.max(1, k);
        int[][] p = new int[n][3];
        for (int i = 0; i < n; i++) {
            int v = n == 1 ? 0 : (int) Math.round(i * 255.0 / (n - 1));
            p[i] = new int[]{v, v, v};
        }
        return p;
    }

    private static int[][] rgbPalette(int k) {
        int[][] base = {{0,0,0},{255,255,255},{255,0,0},{0,255,0},{0,0,255},{255,255,0},
                {0,255,255},{255,0,255},{255,128,0},{128,0,255},{128,128,128},{128,0,0},
                {0,128,0},{0,0,128},{128,128,0},{0,128,128}};
        int n = Math.max(1, Math.min(k, 256));
        if (n <= base.length) return Arrays.copyOf(base, n);
        int[][] p = new int[n][3];
        System.arraycopy(base, 0, p, 0, base.length);
        int levels = Math.max(2, (int) Math.ceil(Math.cbrt(n)));
        int idx = base.length;
        for (int r = 0; r < levels && idx < n; r++)
            for (int g = 0; g < levels && idx < n; g++)
                for (int b = 0; b < levels && idx < n; b++) {
                    p[idx++] = new int[]{(int) Math.round(r * 255.0 / (levels - 1)),
                            (int) Math.round(g * 255.0 / (levels - 1)),
                            (int) Math.round(b * 255.0 / (levels - 1))};
                }
        return p;
    }

    private static int[][] retroPalette(int k) {
        int[][] p = {{0,0,0},{255,255,255},{255,0,0},{0,255,0},{0,0,255},{255,255,0},{0,255,255},{255,0,255},
                {128,0,0},{0,128,0},{0,0,128},{128,128,0},{0,128,128},{128,0,128},{192,192,192},{128,128,128}};
        return Arrays.copyOf(p, Math.max(1, Math.min(k, p.length)));
    }

    /** k-means++ на выборке пикселей блока с перцептивной метрикой. */
    private static int[][] kmeans(int[] samples, int n, int k, long seed) {
        k = Math.max(1, Math.min(k, n));
        int maxSamples = 320;
        int step = Math.max(1, n / maxSamples);
        int m = 0;
        for (int i = 0; i < n; i += step) m++;
        int[] s = new int[m];
        int p = 0;
        for (int i = 0; i < n && p < m; i += step) s[p++] = samples[i];

        Random rnd = new Random(seed + n * 131L + k * 17L);
        int[][] centers = new int[k][3];
        centers[0] = rgb(s[rnd.nextInt(m)]);
        double[] dist = new double[m];
        Arrays.fill(dist, Double.MAX_VALUE);
        for (int i = 1; i < k; i++) {
            double sum = 0;
            for (int j = 0; j < m; j++) {
                int[] c = rgb(s[j]);
                double d = dist2(c, centers[i - 1]);
                if (d < dist[j]) dist[j] = d;
                sum += dist[j];
            }
            double r = rnd.nextDouble() * sum, acc = 0;
            int chosen = rnd.nextInt(m);
            if (sum > 0) for (int j = 0; j < m; j++) { acc += dist[j]; if (acc >= r) { chosen = j; break; } }
            centers[i] = rgb(s[chosen]);
        }
        int[] assign = new int[m];
        for (int iter = 0; iter < 12; iter++) {
            boolean changed = false;
            for (int j = 0; j < m; j++) {
                int[] c = rgb(s[j]);
                int best = 0; double bd = Double.MAX_VALUE;
                for (int i = 0; i < k; i++) {
                    double d = dist2(c, centers[i]);
                    if (d < bd) { bd = d; best = i; }
                }
                if (assign[j] != best) { assign[j] = best; changed = true; }
            }
            long[][] sumA = new long[k][4];
            for (int j = 0; j < m; j++) {
                int[] c = rgb(s[j]); int a = assign[j];
                sumA[a][0] += c[0]; sumA[a][1] += c[1]; sumA[a][2] += c[2]; sumA[a][3]++;
            }
            for (int i = 0; i < k; i++) if (sumA[i][3] > 0) {
                centers[i][0] = (int) (sumA[i][0] / sumA[i][3]);
                centers[i][1] = (int) (sumA[i][1] / sumA[i][3]);
                centers[i][2] = (int) (sumA[i][2] / sumA[i][3]);
            }
            if (!changed) break;
        }
        Arrays.sort(centers, (a, b) -> Integer.compare(a[0] * 30 + a[1] * 59 + a[2] * 11,
                b[0] * 30 + b[1] * 59 + b[2] * 11));
        return centers;
    }

    private static void ditherTile(int[] px, double[] eR, double[] eG, double[] eB,
                                   byte[] out, int x0, int y0, int bw, int tw, int th,
                                   int[][] palette, double strength) {
        for (int i = 0; i < tw * th; i++) {
            int c = px[i];
            eR[i] = ((c >>> 16) & 255); eG[i] = ((c >>> 8) & 255); eB[i] = (c & 255);
        }
        for (int ly = 0; ly < th; ly++) {
            boolean rev = (ly & 1) == 1;
            for (int s = 0; s < tw; s++) {
                int lx = rev ? (tw - 1 - s) : s;
                int i = ly * tw + lx;
                int r = clampInt((int) Math.round(eR[i]), 0, 255);
                int g = clampInt((int) Math.round(eG[i]), 0, 255);
                int b = clampInt((int) Math.round(eB[i]), 0, 255);
                int best = nearest(r, g, b, palette);
                out[(y0 + ly) * bw + (x0 + lx)] = (byte) best;
                double er = (r - palette[best][0]) * strength;
                double eg = (g - palette[best][1]) * strength;
                double eb = (b - palette[best][2]) * strength;
                int dir = rev ? -1 : 1;
                spread(eR, eG, eB, tw, th, lx + dir, ly, er, eg, eb, 7.0 / 16.0);
                spread(eR, eG, eB, tw, th, lx - dir, ly + 1, er, eg, eb, 3.0 / 16.0);
                spread(eR, eG, eB, tw, th, lx, ly + 1, er, eg, eb, 5.0 / 16.0);
                spread(eR, eG, eB, tw, th, lx + dir, ly + 1, er, eg, eb, 1.0 / 16.0);
            }
        }
    }

    private static void spread(double[] r, double[] g, double[] b, int w, int h,
                               int x, int y, double er, double eg, double eb, double k) {
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        int i = y * w + x;
        r[i] += er * k; g[i] += eg * k; b[i] += eb * k;
    }

    private static int nearest(int r, int g, int b, int[][] pal) {
        int best = 0; double bd = Double.MAX_VALUE;
        for (int i = 0; i < pal.length; i++) {
            double dr = r - pal[i][0], dg = g - pal[i][1], db = b - pal[i][2];
            double d = 0.35 * dr * dr + 0.55 * dg * dg + 0.10 * db * db;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private static int[] rgb(int argb) { return new int[]{(argb >>> 16) & 255, (argb >>> 8) & 255, argb & 255}; }
    private static double dist2(int[] a, int[] b) {
        double dr = a[0] - b[0], dg = a[1] - b[1], db = a[2] - b[2];
        double la = (a[0] * 30 + a[1] * 59 + a[2] * 11) / 100.0;
        double lb = (b[0] * 30 + b[1] * 59 + b[2] * 11) / 100.0;
        double dl = la - lb;
        return 0.35 * dr * dr + 0.55 * dg * dg + 0.10 * db * db + 0.20 * dl * dl;
    }

    private static BufferedImage scaleToLongSide(BufferedImage src, int longSide) {
        int w = src.getWidth(), h = src.getHeight();
        double scale = (double) longSide / Math.max(w, h);
        if (scale > 1) scale = 1;
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, tw, th, null);
        g.dispose();
        return out;
    }

    public static int estimateBytes(LimgV4Image img) {
        try { return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV4IO.serializePayload(img)).length; }
        catch (Exception e) { return img.indices.length; }
    }

    public static double similarity(BufferedImage src, LimgV4Image img) {
        BufferedImage s = scaleToLongSide(src, 512);
        BufferedImage r = LimgV4Renderer.render(img, s.getWidth(), s.getHeight());
        int w = r.getWidth(), h = r.getHeight();
        long sum = 0; int cnt = 0;
        for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) {
            int a = r.getRGB(x, y), b = s.getRGB(x, y);
            int dr = ((a >>> 16) & 255) - ((b >>> 16) & 255);
            int dg = ((a >>> 8) & 255) - ((b >>> 8) & 255);
            int db = (a & 255) - (b & 255);
            sum += dr * dr + dg * dg + db * db; cnt += 3;
        }
        if (cnt == 0) return 100;
        return Math.max(0, Math.min(100, 100 - Math.sqrt(sum / (double) cnt) * 1.2));
    }

    private static int clampInt(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
