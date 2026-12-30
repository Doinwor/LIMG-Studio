package limgstudio;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LimgEncoder {
    public enum BrushMode { SOFT, GEOMETRY, MIX }
    public enum CharacterPreset { WATERCOLOR, GEOMETRY, BALANCED }

    public static final class Settings {
        public int totalLayers = 1500;
        public BrushMode brushMode = BrushMode.MIX;
        public CharacterPreset character = CharacterPreset.BALANCED;
        public int candidates = 100;
        public int mutations = 25;
        public boolean watermark = true;
        public long seed = System.nanoTime();
        public int workSize = 192; // long side for evaluation
    }

    public static final class Progress {
        public final int layer;
        public final int total;
        public final double similarityPercent;
        public final int compressedBytes;
        public final LimgImage imageSnapshot;
        public Progress(int layer, int total, double similarityPercent, int compressedBytes, LimgImage imageSnapshot) {
            this.layer = layer; this.total = total; this.similarityPercent = similarityPercent;
            this.compressedBytes = compressedBytes; this.imageSnapshot = imageSnapshot;
        }
    }

    public interface Listener {
        void onProgress(Progress p);
    }

    private final BufferedImage sourceOriginal; // original (for reference)
    private final BufferedImage sourceWork;     // downscaled for evaluation
    private final Settings settings;
    private final Random rnd;

    public LimgEncoder(BufferedImage sourceOriginal, Settings settings) {
        this.sourceOriginal = sourceOriginal;
        this.settings = settings;
        this.rnd = new Random(settings.seed);
        this.sourceWork = makeWork(sourceOriginal, settings.workSize);
    }

    public LimgImage encode(AtomicBoolean pauseFlag, AtomicBoolean stopFlag, Listener listener) throws Exception {
        int[] bg = computeMedianColor(sourceWork);
        int bgR = bg[0], bgG = bg[1], bgB = bg[2], bgA = 255;
        LimgImage img = new LimgImage(sourceOriginal.getWidth(), sourceOriginal.getHeight(), bgR, bgG, bgB, bgA,
                settings.watermark ? LimgFormat.FLAG_WATERMARK_6PX : 0);

        BufferedImage current = new BufferedImage(sourceWork.getWidth(), sourceWork.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D cg = current.createGraphics();
        cg.setComposite(AlphaComposite.Src);
        cg.setColor(new Color(bgR, bgG, bgB, bgA));
        cg.fillRect(0, 0, current.getWidth(), current.getHeight());
        cg.dispose();

        double baseErr = mse(current, sourceWork);
        if (baseErr <= 0.0000001) baseErr = 1;
        double currentErr = baseErr;

        // Error map for guided sampling (coarse)
        int gridW = 24, gridH = 24;
        double[] errMap = new double[gridW * gridH];

        for (int i = 0; i < settings.totalLayers; i++) {
            while (pauseFlag != null && pauseFlag.get() && (stopFlag == null || !stopFlag.get())) {
                Thread.sleep(40);
            }
            if (stopFlag != null && stopFlag.get()) break;

            updateErrorMap(current, sourceWork, gridW, gridH, errMap);

            Candidate best = null;
            double bestErr = currentErr;
            // generate candidates
            for (int c = 0; c < settings.candidates; c++) {
                Candidate cand = randomCandidate(img, i, settings.totalLayers, errMap, gridW, gridH);
                double err = evaluateCandidate(current, sourceWork, cand, currentErr);
                if (err < bestErr) { bestErr = err; best = cand; }
            }
            if (best == null) {
                // still try a small random one to avoid deadlock
                best = randomCandidate(img, i, settings.totalLayers, errMap, gridW, gridH);
                bestErr = evaluateCandidate(current, sourceWork, best, currentErr);
            }
            // mutate
            for (int m = 0; m < settings.mutations; m++) {
                Candidate mut = mutate(best, i, settings.totalLayers);
                double err = evaluateCandidate(current, sourceWork, mut, bestErr);
                if (err < bestErr) { bestErr = err; best = mut; }
            }

            // apply
            LimgLayer layer = best.toLayer();
            img.layers.add(layer);
            Graphics2D g = current.createGraphics();
            LimgRenderer.drawLayer(g, layer, current.getWidth(), current.getHeight());
            g.dispose();
            currentErr = bestErr;

            if (listener != null && (i % 10 == 0 || i == settings.totalLayers - 1)) {
                int compressed = safeCompressedSize(img);
                double sim = similarityPercent(currentErr, baseErr);
                listener.onProgress(new Progress(img.layers.size(), settings.totalLayers, sim, compressed, snapshot(img)));
            }
        }

        if (listener != null) {
            int compressed = safeCompressedSize(img);
            // recompute final similarity at work resolution
            double finalErr = mse(current, sourceWork);
            double sim = similarityPercent(finalErr, baseErr);
            listener.onProgress(new Progress(img.layers.size(), settings.totalLayers, sim, compressed, snapshot(img)));
        }
        return img;
    }

    private static LimgImage snapshot(LimgImage src) {
        LimgImage c = new LimgImage(src.refWidth, src.refHeight, src.bgR, src.bgG, src.bgB, src.bgA, src.flags);
        c.version = src.version;
        c.layers.addAll(src.layers); // layers are immutable during encode after add
        return c;
    }

    private static int safeCompressedSize(LimgImage img) {
        try {
            byte[] raw = LimgIO.serializeLayers(img);
            byte[] comp = LimgIO.deflate(raw);
            return LimgFormat.HEADER_SIZE + comp.length;
        } catch (Exception e) {
            return img.layers.size() * LimgFormat.LAYER_SIZE;
        }
    }

    private static double similarityPercent(double currentErr, double baseErr) {
        if (baseErr <= 0.0000001) return 100.0;
        double ratio = currentErr / baseErr; // 0..1
        double sim = (1.0 - Math.sqrt(Math.max(0, ratio))) * 100.0;
        if (sim < 0) sim = 0; if (sim > 100) sim = 100;
        return sim;
    }

    private static BufferedImage makeWork(BufferedImage src, int workSize) {
        int w = src.getWidth(), h = src.getHeight();
        double scale = (double) workSize / Math.max(w, h);
        if (scale > 1) scale = 1;
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(src, 0, 0, tw, th, null);
        g.dispose();
        return out;
    }

    private static int[] computeMedianColor(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int n = w * h;
        int[] rs = new int[n], gs = new int[n], bs = new int[n];
        int k = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                if (a < 10) { r = 255; g = 255; b = 255; }
                rs[k] = r; gs[k] = g; bs[k] = b; k++;
            }
        }
        java.util.Arrays.sort(rs); java.util.Arrays.sort(gs); java.util.Arrays.sort(bs);
        int mid = n / 2;
        return new int[] { rs[mid], gs[mid], bs[mid], 255 };
    }

    private void updateErrorMap(BufferedImage current, BufferedImage ref, int gridW, int gridH, double[] errMap) {
        int w = current.getWidth(), h = current.getHeight();
        for (int gy = 0; gy < gridH; gy++) {
            for (int gx = 0; gx < gridW; gx++) {
                int x0 = gx * w / gridW;
                int x1 = (gx + 1) * w / gridW;
                int y0 = gy * h / gridH;
                int y1 = (gy + 1) * h / gridH;
                double sum = 0; int cnt = 0;
                for (int y = y0; y < y1; y += 2) {
                    for (int x = x0; x < x1; x += 2) {
                        int c = current.getRGB(x, y);
                        int r = ref.getRGB(x, y);
                        int dr = ((c >>> 16) & 0xFF) - ((r >>> 16) & 0xFF);
                        int dg = ((c >>> 8) & 0xFF) - ((r >>> 8) & 0xFF);
                        int db = (c & 0xFF) - (r & 0xFF);
                        sum += dr*dr + dg*dg + db*db;
                        cnt++;
                    }
                }
                errMap[gy * gridW + gx] = cnt == 0 ? 0 : (sum / cnt);
            }
        }
    }

    private int pickWeightedCell(double[] errMap) {
        double total = 0;
        for (double v : errMap) total += v + 0.001;
        double t = rnd.nextDouble() * total;
        double acc = 0;
        for (int i = 0; i < errMap.length; i++) {
            acc += errMap[i] + 0.001;
            if (t <= acc) return i;
        }
        return errMap.length - 1;
    }

    private Candidate randomCandidate(LimgImage img, int layerIndex, int totalLayers, double[] errMap, int gridW, int gridH) {
        Candidate c = new Candidate();
        // shape by brush/preset/stage
        c.shapeType = pickShape(layerIndex, totalLayers);
        c.blendMode = LimgFormat.BLEND_NORMAL;

        // position (70% guided)
        double px, py;
        if (rnd.nextDouble() < 0.70) {
            int cell = pickWeightedCell(errMap);
            int gx = cell % gridW;
            int gy = cell / gridW;
            px = (gx + rnd.nextDouble()) / (double) gridW;
            py = (gy + rnd.nextDouble()) / (double) gridH;
        } else {
            px = rnd.nextDouble();
            py = rnd.nextDouble();
        }
        c.x = clamp01(px);
        c.y = clamp01(py);

        // size schedule
        double progress = (double) layerIndex / Math.max(1, totalLayers);
        double maxScale;
        double minScale;
        if (progress < 0.15) { maxScale = 0.80; minScale = 0.15; }
        else { maxScale = lerp(0.50, 0.08, (progress - 0.15) / 0.85); minScale = 0.01; }
        if (maxScale < minScale) maxScale = minScale;
        double sx = minScale + rnd.nextDouble() * (maxScale - minScale);
        double sy = minScale + rnd.nextDouble() * (maxScale - minScale);
        // slight bias for strokes
        if (c.shapeType == LimgFormat.SHAPE_RECT && rnd.nextDouble() < 0.5) {
            sy = Math.max(minScale, sx * (0.15 + rnd.nextDouble() * 0.5));
        }
        c.rx = clamp01(sx * (0.5 + rnd.nextDouble() * 0.5));
        c.ry = clamp01(sy * (0.5 + rnd.nextDouble() * 0.5));
        c.angle = rnd.nextInt(256);

        // param
        if (c.shapeType == LimgFormat.SHAPE_TRIANGLE) {
            int p1 = rnd.nextInt(256) - 128;
            int p2 = rnd.nextInt(256) - 128;
            c.param = ((p1 & 0xFF) << 8) | (p2 & 0xFF);
        } else if (c.shapeType == LimgFormat.SHAPE_SOFT_SPOT) {
            int hardness = (int) (rnd.nextDouble() * 180); // softer by default
            c.param = ((hardness & 0xFF) << 8);
        } else {
            c.param = 0;
        }

        // color sampled from source at point
        int sxp = (int) Math.round(c.x * (sourceWork.getWidth() - 1));
        int syp = (int) Math.round(c.y * (sourceWork.getHeight() - 1));
        int argb = sourceWork.getRGB(clampInt(sxp,0,sourceWork.getWidth()-1), clampInt(syp,0,sourceWork.getHeight()-1));
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        // small jitter
        c.r = clamp255(r + rnd.nextInt(41) - 20);
        c.g = clamp255(g + rnd.nextInt(41) - 20);
        c.b = clamp255(b + rnd.nextInt(41) - 20);
        // alpha schedule
        int minA, maxA;
        if (progress < 0.2) { minA = 40; maxA = 140; }
        else if (progress < 0.7) { minA = 30; maxA = 160; }
        else { minA = 20; maxA = 120; }
        if (settings.character == CharacterPreset.WATERCOLOR) { minA = 20; maxA = 110; }
        c.a = minA + rnd.nextInt(Math.max(1, maxA - minA + 1));

        // occasional multiply/screen for depth
        double rm = rnd.nextDouble();
        if (rm < 0.08) c.blendMode = LimgFormat.BLEND_MULTIPLY;
        else if (rm < 0.14) c.blendMode = LimgFormat.BLEND_SCREEN;
        else c.blendMode = LimgFormat.BLEND_NORMAL;

        return c;
    }

    private Candidate mutate(Candidate base, int layerIndex, int totalLayers) {
        Candidate c = base.copy();
        double progress = (double) layerIndex / Math.max(1, totalLayers);
        double posJ = 0.08 * (1.0 - progress * 0.7) + 0.01;
        double sizeJ = 0.10 * (1.0 - progress * 0.7) + 0.01;
        c.x = clamp01(c.x + (rnd.nextDouble() * 2 - 1) * posJ);
        c.y = clamp01(c.y + (rnd.nextDouble() * 2 - 1) * posJ);
        c.rx = clamp01(c.rx + (rnd.nextDouble() * 2 - 1) * sizeJ);
        c.ry = clamp01(c.ry + (rnd.nextDouble() * 2 - 1) * sizeJ);
        c.angle = (c.angle + rnd.nextInt(21) - 10) & 0xFF;
        c.r = clamp255(c.r + rnd.nextInt(31) - 15);
        c.g = clamp255(c.g + rnd.nextInt(31) - 15);
        c.b = clamp255(c.b + rnd.nextInt(31) - 15);
        c.a = clamp255(c.a + rnd.nextInt(31) - 15);
        if (c.a < 5) c.a = 5;
        if (c.shapeType == LimgFormat.SHAPE_TRIANGLE) {
            int p1 = (byte)((c.param >>> 8) & 0xFF);
            int p2 = (byte)(c.param & 0xFF);
            p1 = clampInt(p1 + rnd.nextInt(25) - 12, -128, 127);
            p2 = clampInt(p2 + rnd.nextInt(25) - 12, -128, 127);
            c.param = ((p1 & 0xFF) << 8) | (p2 & 0xFF);
        } else if (c.shapeType == LimgFormat.SHAPE_SOFT_SPOT) {
            int h = (c.param >>> 8) & 0xFF;
            h = clampInt(h + rnd.nextInt(41) - 20, 0, 255);
            c.param = (h << 8);
        }
        return c;
    }

    private int pickShape(int layerIndex, int totalLayers) {
        double progress = (double) layerIndex / Math.max(1, totalLayers);
        if (settings.brushMode == BrushMode.SOFT) return LimgFormat.SHAPE_SOFT_SPOT;
        if (settings.brushMode == BrushMode.GEOMETRY) {
            return rnd.nextDouble() < 0.55 ? LimgFormat.SHAPE_TRIANGLE : LimgFormat.SHAPE_RECT;
        }
        // MIX depends on character and stage
        if (settings.character == CharacterPreset.WATERCOLOR) {
            double r = rnd.nextDouble();
            if (progress < 0.5) return (r < 0.75) ? LimgFormat.SHAPE_SOFT_SPOT : LimgFormat.SHAPE_ELLIPSE;
            return (r < 0.55) ? LimgFormat.SHAPE_SOFT_SPOT : (r < 0.80 ? LimgFormat.SHAPE_ELLIPSE : LimgFormat.SHAPE_RECT);
        }
        if (settings.character == CharacterPreset.GEOMETRY) {
            double r = rnd.nextDouble();
            if (progress < 0.3) return (r < 0.45) ? LimgFormat.SHAPE_RECT : (r < 0.75 ? LimgFormat.SHAPE_ELLIPSE : LimgFormat.SHAPE_TRIANGLE);
            return (r < 0.50) ? LimgFormat.SHAPE_TRIANGLE : (r < 0.80 ? LimgFormat.SHAPE_RECT : LimgFormat.SHAPE_ELLIPSE);
        }
        // BALANCED
        double r = rnd.nextDouble();
        if (progress < 0.35) {
            if (r < 0.45) return LimgFormat.SHAPE_SOFT_SPOT;
            if (r < 0.75) return LimgFormat.SHAPE_ELLIPSE;
            return LimgFormat.SHAPE_RECT;
        } else {
            if (r < 0.20) return LimgFormat.SHAPE_SOFT_SPOT;
            if (r < 0.45) return LimgFormat.SHAPE_ELLIPSE;
            if (r < 0.75) return LimgFormat.SHAPE_TRIANGLE;
            return LimgFormat.SHAPE_RECT;
        }
    }

    private double evaluateCandidate(BufferedImage current, BufferedImage ref, Candidate cand, double currentErr) {
        // draw candidate onto a copy
        BufferedImage test = copyImage(current);
        Graphics2D g = test.createGraphics();
        LimgRenderer.drawLayer(g, cand.toLayer(), test.getWidth(), test.getHeight());
        g.dispose();
        return mse(test, ref);
    }

    private static BufferedImage copyImage(BufferedImage src) {
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static double mse(BufferedImage a, BufferedImage b) {
        int w = Math.min(a.getWidth(), b.getWidth());
        int h = Math.min(a.getHeight(), b.getHeight());
        long sum = 0;
        int cnt = 0;
        // sample every 2px for speed
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int pa = a.getRGB(x, y);
                int pb = b.getRGB(x, y);
                int dr = ((pa >>> 16) & 0xFF) - ((pb >>> 16) & 0xFF);
                int dg = ((pa >>> 8) & 0xFF) - ((pb >>> 8) & 0xFF);
                int db = (pa & 0xFF) - (pb & 0xFF);
                sum += dr*dr + dg*dg + db*db;
                cnt += 3;
            }
        }
        if (cnt == 0) return 0;
        return (double) sum / (double) cnt;
    }

    private static double clamp01(double v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    private static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
    private static int clampInt(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    private static final class Candidate {
        int shapeType;
        int blendMode;
        double x, y, rx, ry; // 0..1
        int angle; // 0..255
        int param;
        int r,g,b,a;

        Candidate copy() {
            Candidate c = new Candidate();
            c.shapeType=shapeType; c.blendMode=blendMode; c.x=x; c.y=y; c.rx=rx; c.ry=ry;
            c.angle=angle; c.param=param; c.r=r; c.g=g; c.b=b; c.a=a; return c;
        }

        LimgLayer toLayer() {
            return new LimgLayer(
                    shapeType, blendMode,
                    LimgFormat.unitToU16(x), LimgFormat.unitToU16(y),
                    LimgFormat.unitToU16(rx), LimgFormat.unitToU16(ry),
                    angle & 0xFF, param & 0xFFFF,
                    r,g,b,a
            );
        }
    }
}
