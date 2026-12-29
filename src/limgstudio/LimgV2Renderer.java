package limgstudio;

import java.awt.*;
import java.awt.geom.GeneralPath;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;

public final class LimgV2Renderer {
    private LimgV2Renderer() {}

    public static BufferedImage render(LimgV2Image img, int targetW, int targetH, int layersToDraw) {
        BufferedImage out = new BufferedImage(Math.max(1, targetW), Math.max(1, targetH), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            renderTo(g, img, targetW, targetH, layersToDraw);
        } finally {
            g.dispose();
        }
        return out;
    }

    public static void renderTo(Graphics2D g, LimgV2Image img, int targetW, int targetH, int layersToDraw) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // background
        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.Src);
        if (img.hasAlpha()) {
            g.setColor(new Color(0,0,0,0));
        } else {
            g.setColor(new Color(img.bgR & 255, img.bgG & 255, img.bgB & 255, 255));
        }
        g.fillRect(0, 0, targetW, targetH);
        g.setComposite(old);

        int max = Math.max(0, Math.min(img.layers.size(), layersToDraw));
        for (int i = 0; i < max; i++) {
            drawLayer(g, img, img.layers.get(i), targetW, targetH);
        }

        if (img.watermarkEnabled() && max == img.layers.size()) {
            LimgRenderer.drawWatermark(g, targetW, targetH);
        }
    }

    public static void drawLayer(Graphics2D g, LimgV2Image img, LimgV2Layer layer, int targetW, int targetH) {
        int[] rgb = (layer.colorIndex >= 0 && layer.colorIndex < img.palette.size()) ? img.palette.get(layer.colorIndex) : new int[] {255,0,255};
        int a = clamp255(layer.alpha);
        if (a == 0) return;
        Color color = new Color(rgb[0] & 255, rgb[1] & 255, rgb[2] & 255, a);

        if (layer.contours.isEmpty()) {
            // full-canvas fill
            Composite old = g.getComposite();
            g.setComposite(AlphaComposite.SrcOver);
            g.setColor(color);
            g.fillRect(0, 0, targetW, targetH);
            g.setComposite(old);
            return;
        }

        GeneralPath path = buildPath(layer, targetW, targetH);
        if (layer.feather <= 0) {
            Composite old = g.getComposite();
            g.setComposite(AlphaComposite.SrcOver);
            g.setColor(color);
            g.fill(path);
            g.setComposite(old);
        } else {
            drawFeathered(g, path, color, layer, targetW, targetH);
        }
    }

    private static void drawFeathered(Graphics2D g, GeneralPath path, Color color, LimgV2Layer layer, int targetW, int targetH) {
        // Render to temp mask then blur and tint. Use bbox to limit work.
        int pad = Math.max(2, (int) Math.round((layer.feather / 255.0) * Math.min(targetW, targetH) * 0.03) + 2);
        int bx0 = (int) Math.floor(LimgFormat.u16ToUnit(layer.minX) * targetW) - pad;
        int by0 = (int) Math.floor(LimgFormat.u16ToUnit(layer.minY) * targetH) - pad;
        int bx1 = (int) Math.ceil(LimgFormat.u16ToUnit(layer.maxX) * targetW) + pad;
        int by1 = (int) Math.ceil(LimgFormat.u16ToUnit(layer.maxY) * targetH) + pad;
        if (bx0 < 0) bx0 = 0; if (by0 < 0) by0 = 0;
        if (bx1 > targetW) bx1 = targetW; if (by1 > targetH) by1 = targetH;
        int bw = Math.max(1, bx1 - bx0);
        int bh = Math.max(1, by1 - by0);
        if (bw > targetW) bw = targetW;
        if (bh > targetH) bh = targetH;

        BufferedImage mask = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D mg = mask.createGraphics();
        mg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        mg.translate(-bx0, -by0);
        mg.setComposite(AlphaComposite.Src);
        mg.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha()));
        mg.fill(path);
        mg.dispose();

        int radius = Math.max(1, Math.min(12, Math.round((layer.feather / 255.0f) * 10.0f)));
        BufferedImage blurred = blur(mask, radius);

        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver);
        g.drawImage(blurred, bx0, by0, null);
        g.setComposite(old);
    }

    private static GeneralPath buildPath(LimgV2Layer layer, int targetW, int targetH) {
        GeneralPath path = new GeneralPath(GeneralPath.WIND_EVEN_ODD);
        for (LimgV2Layer.Contour c : layer.contours) {
            if (c.xs == null || c.xs.length < 3) continue;
            double x0 = LimgFormat.u16ToUnit(c.xs[0]) * targetW;
            double y0 = LimgFormat.u16ToUnit(c.ys[0]) * targetH;
            path.moveTo(x0, y0);
            for (int i = 1; i < c.xs.length; i++) {
                double x = LimgFormat.u16ToUnit(c.xs[i]) * targetW;
                double y = LimgFormat.u16ToUnit(c.ys[i]) * targetH;
                path.lineTo(x, y);
            }
            path.closePath();
        }
        return path;
    }

    private static BufferedImage blur(BufferedImage src, int radius) {
        if (radius <= 0) return src;
        int size = radius * 2 + 1;
        float w = 1.0f / (size * size);
        float[] data = new float[size * size];
        for (int i = 0; i < data.length; i++) data[i] = w;
        Kernel kernel = new Kernel(size, size, data);
        ConvolveOp op = new ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null);
        // ConvolveOp needs compatible destination
        BufferedImage tmp = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        BufferedImage dst = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        try {
            op.filter(src, tmp);
            // second pass for softer result
            op.filter(tmp, dst);
            return dst;
        } catch (Exception e) {
            return src;
        }
    }

    private static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
