package limgstudio;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Кодировщик LIMG v4: локальные палитры на блоки + плотная упаковка индексов.
 * Идея формата та же (небольшая палитра + сниженное разрешение + zlib), но вместо одной
 * глобальной палитры на всю картинку каждый блок подбирает свои цвета.
 * В v3.4.2: подбор палитры по всем пикселям блока (median cut + уточнение Ллойда),
 * прогрессивное уменьшение без алиасинга, дизеринг без «размазывания» через границы,
 * и поиск лучшего качества при заданном размере файла.
 */
public final class LimgV4Encoder {
    public enum Profile {
        IDEAL("Идеальное", 720, 6, 32, 35, 30, 120),
        NORMAL("Норм", 512, 5, 32, 30, 28, 60),
        SMALLER("Меньше", 400, 4, 32, 22, 25, 35),
        ULTRA("Ультра сжатие", 288, 4, 32, 12, 20, 20),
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
        public int ditherPct = 30;         // сила дизеринга 0..100
        public int sharpnessPct = 28;      // резкость при показе 0..100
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

    private static final class Candidate {
        final LimgV4Image image;
        final int bytes;
        final double rmse;
        Candidate(LimgV4Image image, int bytes, double rmse) {
            this.image = image; this.bytes = bytes; this.rmse = rmse;
        }
    }

    /**
     * Подбирает вариант с лучшим качеством в пределах targetKb (или лучший компромисс
     * качество/размер, если целевой размер недостижим).
     */
    public static LimgV4Image encode(BufferedImage src, Settings s, AtomicBoolean stopFlag, Listener listener) throws Exception {
        Settings cur = s.copy();
        if (cur.minimalSize) {
            cur.baseLong = Math.min(cur.baseLong, 190);
            cur.bits = Math.min(cur.bits, 4);
            cur.ditherPct = Math.min(cur.ditherPct, 10);
            cur.targetKb = Math.min(cur.targetKb, 12);
            cur.auto = true;
        }
        BufferedImage ref = scaleToLongSide(src, 384);
        List<Candidate> tried = new ArrayList<Candidate>();
        int maxAttempts = cur.auto ? 7 : 1;
        long targetBytes = Math.max(1L, cur.targetKb) * 1024L;

        boolean haveFitting = false;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            if (stopFlag != null && stopFlag.get()) break;
            LimgV4Image candImg = encodeOnce(src, cur, stopFlag, listener);
            int bytes = estimateBytes(candImg);
            double rmse = visualRmse(ref, candImg);
            tried.add(new Candidate(candImg, bytes, rmse));
            if (!cur.auto) break;
            if (bytes <= targetBytes) { haveFitting = true; break; }
            cur = nextSettings(s, attempt);
        }
        if (tried.isEmpty()) return encodeOnce(src, s.copy(), stopFlag, listener);

        // Если в лимит уложились — пробуем один «апгрейд» качества на остаток бюджета
        if (cur.auto && haveFitting && (stopFlag == null || !stopFlag.get())) {
            Candidate last = tried.get(tried.size() - 1);
            Settings up = last.image.bits < 8 ? lastImageSettings(s, last.image) : null;
            if (up != null && up.bits < 8) {
                up.bits += 1;
                up.ditherPct = clampInt((int) (up.ditherPct * 1.15), 0, 100);
                LimgV4Image candImg = encodeOnce(src, up, stopFlag, listener);
                int bytes = estimateBytes(candImg);
                if (bytes <= targetBytes) {
                    tried.add(new Candidate(candImg, bytes, visualRmse(ref, candImg)));
                }
            }
        }

        Candidate best = null;
        double bestScore = Double.MAX_VALUE;
        for (Candidate c : tried) {
            // Среди вариантов, уложившихся в лимит, побеждает самый точный.
            // Если ни один не уложился — выбираем лучшее качество на байт.
            double over = Math.max(1.0, c.bytes / (double) targetBytes);
            double score = c.rmse * (c.bytes <= targetBytes ? 1.0 : Math.pow(over, 1.2));
            if (score < bestScore) { bestScore = score; best = c; }
        }
        if (listener != null) {
            listener.onProgress(new Progress(100, similarity(src, best.image), best.bytes, best.image));
        }
        return best.image;
    }

    private static Settings lastImageSettings(Settings s, LimgV4Image img) {
        Settings n = s.copy();
        n.baseLong = Math.max(img.baseWidth, img.baseHeight);
        n.bits = img.bits;
        n.tileSize = img.tileSize;
        return n;
    }

    /** Лестница кандидатов: постепенно снижаем вес, не опускаясь ниже 4 бит/блок. */
    private static Settings nextSettings(Settings s0, int attempt) {
        Settings n = s0.copy();
        int base = s0.baseLong, bits = s0.bits, tile = s0.tileSize;
        int dither = s0.ditherPct;
        switch (attempt) {
            case 0: bits -= 1; dither = (int) (dither * 0.85); break;
            case 1: base = (int) Math.round(base * 0.85); bits = Math.min(bits, 5); dither = (int) (dither * 0.9); break;
            case 2: base = (int) Math.round(base * 0.72); bits = Math.min(bits, 5); dither = (int) (dither * 0.85); break;
            case 3: base = (int) Math.round(base * 0.60); bits = Math.min(bits, 4); dither = (int) (dither * 0.8); break;
            case 4: base = (int) Math.round(base * 0.50); bits = 4; tile = Math.min(96, Math.max(tile, 48)); dither = (int) (dither * 0.75); break;
            case 5: base = (int) Math.round(base * 0.42); bits = 4; tile = 48; dither = (int) (dither * 0.65); break;
            default: base = (int) Math.round(base * 0.36); bits = 4; tile = 48; dither = (int) (dither * 0.5); break;
        }
        n.baseLong = clampInt(base, 112, 1024);
        n.bits = clampInt(bits, 4, 8);
        n.tileSize = clampInt(tile, 8, 96);
        n.ditherPct = clampInt(dither, 0, 100);
        return n;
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
        if (listener != null) listener.onProgress(new Progress(70, similarity(src, img), estimateBytes(img), img));
        return img;
    }

    private static int[][] buildPalette(int[] samples, int n, int k, Settings s) {
        switch (s.paletteMode) {
            case MONO: return monoPalette(k);
            case RGB: return rgbPalette(k);
            case RETRO16: return retroPalette(k);
            default: return medianCut(samples, n, k);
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

    private static final class Box {
        int start, end;   // диапазон в массиве samples
        int ch;           // канал, по которому можно разделить, или -1
        int splitVal;
        boolean divisible;
    }

    /**
     * Median cut по ВСЕМ пикселям блока + уточнение центров методом Ллойда
     * в перцептивной метрике. Даёт заметно лучшую палитру, чем k-means по 320 выборкам.
     */
    private static int[][] medianCut(int[] samples, int n, int k) {
        k = Math.max(1, Math.min(k, n));
        List<Box> boxes = new ArrayList<Box>();
        Box first = boxFor(samples, 0, n);
        boxes.add(first);
        int[] hist = new int[256];
        while (boxes.size() < k) {
            Box pick = null;
            double best = -1;
            for (Box b : boxes) {
                if (!b.divisible) continue;
                double score = boxRange(samples, b) * Math.sqrt(b.end - b.start);
                if (score > best) { best = score; pick = b; }
            }
            if (pick == null) break;
            Arrays.fill(hist, 0);
            for (int i = pick.start; i < pick.end; i++) {
                hist[(samples[i] >>> pick.ch) & 255]++;
            }
            int half = (pick.end - pick.start + 1) / 2;
            int acc = 0, split = pick.splitVal;
            for (int v = 0; v < 256; v++) {
                acc += hist[v];
                if (acc >= half) { split = v; break; }
            }
            int left = pick.start, right = pick.end - 1;
            while (left <= right) {
                int cv = (samples[left] >>> pick.ch) & 255;
                if (cv > split) {
                    int tmp = samples[left]; samples[left] = samples[right]; samples[right] = tmp;
                    right--;
                } else left++;
            }
            int mid = left;
            if (mid <= pick.start || mid >= pick.end) { pick.divisible = false; continue; }
            int oldEnd = pick.end;
            pick.end = mid;
            Box nb = boxFor(samples, mid, oldEnd);
            boxes.add(nb);
        }

        int m = boxes.size();
        int[][] centers = new int[m][3];
        for (int i = 0; i < m; i++) {
            int[] mean = boxMean(samples, boxes.get(i));
            centers[i] = mean;
        }

        // Уточнение Ллойда на детерминированной выборке до 512 пикселей
        int maxLloydSamples = 512;
        int step = Math.max(1, n / maxLloydSamples);
        int ln = 0;
        for (int i = 0; i < n; i += step) ln++;
        int[] ls = new int[ln];
        int q = 0;
        for (int i = 0; i < n && q < ln; i += step) ls[q++] = samples[i];
        int[] assign = new int[ln];
        for (int iter = 0; iter < 5; iter++) {
            boolean changed = false;
            for (int j = 0; j < ln; j++) {
                int[] c = rgb(ls[j]);
                int best = nearestCenter(c, centers);
                if (assign[j] != best) { assign[j] = best; changed = true; }
            }
            long[][] sum = new long[m][4];
            for (int j = 0; j < ln; j++) {
                int[] c = rgb(ls[j]); int a = assign[j];
                sum[a][0] += c[0]; sum[a][1] += c[1]; sum[a][2] += c[2]; sum[a][3]++;
            }
            for (int i = 0; i < m; i++) if (sum[i][3] > 0) {
                centers[i][0] = (int) (sum[i][0] / sum[i][3]);
                centers[i][1] = (int) (sum[i][1] / sum[i][3]);
                centers[i][2] = (int) (sum[i][2] / sum[i][3]);
            }
            if (!changed) break;
        }
        // Финальный проход по всем пикселям блока
        long[][] sum = new long[m][4];
        for (int i = 0; i < n; i++) {
            int[] c = rgb(samples[i]);
            int a = nearestCenter(c, centers);
            sum[a][0] += c[0]; sum[a][1] += c[1]; sum[a][2] += c[2]; sum[a][3]++;
        }
        int alive = 0;
        for (int i = 0; i < m; i++) if (sum[i][3] > 0) {
            centers[alive][0] = (int) (sum[i][0] / sum[i][3]);
            centers[alive][1] = (int) (sum[i][1] / sum[i][3]);
            centers[alive][2] = (int) (sum[i][2] / sum[i][3]);
            alive++;
        }
        int[][] out = Arrays.copyOf(centers, alive);
        // Сортировка по яркости: плавные градиенты дают близкие индексы → лучше сжатие zlib
        Arrays.sort(out, (a, b) -> Integer.compare(a[0] * 30 + a[1] * 59 + a[2] * 11,
                b[0] * 30 + b[1] * 59 + b[2] * 11));
        return out;
    }

    private static Box boxFor(int[] samples, int start, int end) {
        Box b = new Box();
        b.start = start; b.end = end;
        b.ch = 0; b.splitVal = 0; b.divisible = false;
        if (end - start < 2) return b;
        int[] mn = {255, 255, 255}, mx = {0, 0, 0};
        for (int i = start; i < end; i++) {
            int[] c = rgb(samples[i]);
            for (int ch = 0; ch < 3; ch++) {
                if (c[ch] < mn[ch]) mn[ch] = c[ch];
                if (c[ch] > mx[ch]) mx[ch] = c[ch];
            }
        }
        int bestCh = 0; double bestRange = -1;
        double[] w = {0.32, 0.36, 0.32};
        for (int ch = 0; ch < 3; ch++) {
            double range = w[ch] * (mx[ch] - mn[ch]);
            if (range > bestRange) { bestRange = range; bestCh = ch; }
        }
        if (bestRange < 1.0) return b;
        b.ch = bestCh * 8;
        b.splitVal = (mn[bestCh] + mx[bestCh]) / 2;
        b.divisible = true;
        return b;
    }

    private static double boxRange(int[] samples, Box b) {
        int sh = b.ch;
        int mn = 255, mx = 0;
        for (int i = b.start; i < b.end; i++) {
            int v = (samples[i] >>> sh) & 255;
            if (v < mn) mn = v;
            if (v > mx) mx = v;
        }
        double[] w = {0.32, 0.36, 0.32};
        return w[b.ch / 8] * (mx - mn);
    }

    private static int[] boxMean(int[] samples, Box b) {
        long r = 0, g = 0, bl = 0; int cnt = 0;
        for (int i = b.start; i < b.end; i++) {
            int[] c = rgb(samples[i]);
            r += c[0]; g += c[1]; bl += c[2]; cnt++;
        }
        if (cnt == 0) return new int[]{0, 0, 0};
        return new int[]{(int) (r / cnt), (int) (g / cnt), (int) (bl / cnt)};
    }

    /** Перцептивный квантователь с дизерингом, не размазывающим ошибку через резкие границы. */
    private static void ditherTile(int[] px, double[] eR, double[] eG, double[] eB,
                                   byte[] out, int x0, int y0, int bw, int tw, int th,
                                   int[][] palette, double strength) {
        for (int i = 0; i < tw * th; i++) {
            int c = px[i];
            eR[i] = ((c >>> 16) & 255); eG[i] = ((c >>> 8) & 255); eB[i] = (c & 255);
        }
        double[][] weights = {{7.0/16.0, 3.0/16.0, 5.0/16.0, 1.0/16.0}};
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
                double er = clamp((r - palette[best][0]) * strength, -64, 64);
                double eg = clamp((g - palette[best][1]) * strength, -64, 64);
                double eb = clamp((b - palette[best][2]) * strength, -64, 64);
                int dir = rev ? -1 : 1;
                spread(px, eR, eG, eB, tw, th, i, lx + dir, ly, er, eg, eb, weights[0][0]);
                spread(px, eR, eG, eB, tw, th, i, lx - dir, ly + 1, er, eg, eb, weights[0][1]);
                spread(px, eR, eG, eB, tw, th, i, lx, ly + 1, er, eg, eb, weights[0][2]);
                spread(px, eR, eG, eB, tw, th, i, lx + dir, ly + 1, er, eg, eb, weights[0][3]);
            }
        }
    }

    private static void spread(int[] px, double[] r, double[] g, double[] b, int w, int h,
                               int srcIdx, int x, int y, double er, double eg, double eb, double k) {
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        int i = y * w + x;
        double atten = colorDiff(px[srcIdx], px[i]) > 45 ? 0.25 : 1.0;
        double f = k * atten;
        r[i] += er * f; g[i] += eg * f; b[i] += eb * f;
    }

    private static int nearest(int r, int g, int b, int[][] pal) {
        return nearestCenter(new int[]{r, g, b}, pal);
    }

    private static int nearestCenter(int[] c, int[][] pal) {
        int best = 0; double bd = Double.MAX_VALUE;
        for (int i = 0; i < pal.length; i++) {
            double d = dist2(c, pal[i]);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private static int[] rgb(int argb) { return new int[]{(argb >>> 16) & 255, (argb >>> 8) & 255, argb & 255}; }

    /** Единая метрика для кластеризации и квантования (почти равные каналы + лёгкий учёт яркости). */
    private static double dist2(int[] a, int[] b) {
        double dr = a[0] - b[0], dg = a[1] - b[1], db = a[2] - b[2];
        double la = a[0] * 0.30 + a[1] * 0.59 + a[2] * 0.11;
        double lb = b[0] * 0.30 + b[1] * 0.59 + b[2] * 0.11;
        double dl = la - lb;
        return 0.32 * dr * dr + 0.36 * dg * dg + 0.32 * db * db + 0.05 * dl * dl;
    }

    private static double colorDiff(int a, int b) {
        return 0.30 * Math.abs(((a >>> 16) & 255) - ((b >>> 16) & 255))
                + 0.59 * Math.abs(((a >>> 8) & 255) - ((b >>> 8) & 255))
                + 0.11 * Math.abs((a & 255) - (b & 255));
    }

    /** Прогрессивное уменьшение (шаг ≤ 2) — меньше алиасинга и шума на мелких деталях. */
    private static BufferedImage scaleToLongSide(BufferedImage src, int longSide) {
        int w = src.getWidth(), h = src.getHeight();
        double scale = Math.min(1.0, longSide / (double) Math.max(w, h));
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage cur = src;
        while (cur.getWidth() > tw * 2 || cur.getHeight() > th * 2) {
            int nw = Math.max(tw, (cur.getWidth() + 1) / 2);
            int nh = Math.max(th, (cur.getHeight() + 1) / 2);
            cur = resize(cur, nw, nh);
        }
        return (cur.getWidth() == tw && cur.getHeight() == th) ? cur : resize(cur, tw, th);
    }

    private static BufferedImage resize(BufferedImage src, int tw, int th) {
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, tw, th, null);
        g.dispose();
        return out;
    }

    private static double visualRmse(BufferedImage ref, LimgV4Image img) {
        BufferedImage r = LimgV4Renderer.render(img, ref.getWidth(), ref.getHeight());
        long sum = 0; int cnt = 0;
        int w = ref.getWidth(), h = ref.getHeight();
        for (int y = 0; y < h; y += 3) for (int x = 0; x < w; x += 3) {
            int a = ref.getRGB(x, y), b = r.getRGB(x, y);
            for (int sh : new int[]{16, 8, 0}) {
                double d = ((a >>> sh) & 255) - ((b >>> sh) & 255);
                sum += (long) (d * d); cnt++;
            }
        }
        return cnt == 0 ? 0 : Math.sqrt(sum / (double) cnt);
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

    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : (v > hi ? hi : v); }
    private static int clampInt(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
