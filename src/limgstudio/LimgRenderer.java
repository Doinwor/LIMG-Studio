package limgstudio;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

public final class LimgRenderer {
    private LimgRenderer() {}

    public static BufferedImage render(LimgImage img, int targetW, int targetH, int layersToDraw) {
        BufferedImage out = new BufferedImage(Math.max(1, targetW), Math.max(1, targetH), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            renderTo(g, img, targetW, targetH, layersToDraw);
        } finally {
            g.dispose();
        }
        return out;
    }

    public static void renderTo(Graphics2D g, LimgImage img, int targetW, int targetH, int layersToDraw) {
        Object oldAA = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        Object oldInterp = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        Object oldRender = g.getRenderingHint(RenderingHints.KEY_RENDERING);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        // Background
        Composite oldComp = g.getComposite();
        g.setComposite(AlphaComposite.Src);
        g.setColor(new Color(img.bgR & 0xFF, img.bgG & 0xFF, img.bgB & 0xFF, img.bgA & 0xFF));
        g.fillRect(0, 0, targetW, targetH);
        g.setComposite(oldComp);

        int max = Math.max(0, Math.min(img.layers.size(), layersToDraw));
        for (int i = 0; i < max; i++) {
            drawLayer(g, img.layers.get(i), targetW, targetH);
        }

        if (img.watermarkEnabled() && max == img.layers.size()) {
            drawWatermark(g, targetW, targetH);
        }

        // restore hints (best effort)
        if (oldAA != null) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, oldAA);
        if (oldInterp != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldInterp);
        if (oldRender != null) g.setRenderingHint(RenderingHints.KEY_RENDERING, oldRender);
    }

    public static void drawLayer(Graphics2D g, LimgLayer l, int targetW, int targetH) {
        applyBlend(g, l.blendMode());
        double px = LimgFormat.u16ToUnit(l.x) * targetW;
        double py = LimgFormat.u16ToUnit(l.y) * targetH;
        double prx = LimgFormat.u16ToUnit(l.rx) * targetW;
        double pry = LimgFormat.u16ToUnit(l.ry) * targetH;
        double ang = LimgFormat.angleByteToRad(l.angle);
        Color color = new Color(l.r & 0xFF, l.g & 0xFF, l.b & 0xFF, l.a & 0xFF);

        switch (l.shapeType()) {
            case LimgFormat.SHAPE_ELLIPSE:
                drawEllipse(g, px, py, prx, pry, ang, color);
                break;
            case LimgFormat.SHAPE_RECT:
                drawRect(g, px, py, prx, pry, ang, color);
                break;
            case LimgFormat.SHAPE_TRIANGLE:
                drawTriangle(g, l, targetW, targetH, px, py, prx, pry, ang, color);
                break;
            case LimgFormat.SHAPE_SOFT_SPOT:
                drawSoftSpot(g, l, px, py, prx, pry, ang, color);
                break;
            default:
                // Unknown shape type in v1: skip safely
                break;
        }
        g.setComposite(AlphaComposite.SrcOver);
    }

    private static void applyBlend(Graphics2D g, int blendMode) {
        switch (blendMode) {
            case LimgFormat.BLEND_MULTIPLY:
                g.setComposite(BlendComposite.MULTIPLY);
                break;
            case LimgFormat.BLEND_SCREEN:
                g.setComposite(BlendComposite.SCREEN);
                break;
            case LimgFormat.BLEND_NORMAL:
            default:
                g.setComposite(AlphaComposite.SrcOver);
                break;
        }
    }

    private static void drawEllipse(Graphics2D g, double px, double py, double prx, double pry, double ang, Color color) {
        AffineTransform old = g.getTransform();
        g.translate(px, py);
        g.rotate(ang);
        g.setColor(color);
        g.fill(new Ellipse2D.Double(-prx, -pry, prx * 2.0, pry * 2.0));
        g.setTransform(old);
    }

    private static void drawRect(Graphics2D g, double px, double py, double prx, double pry, double ang, Color color) {
        AffineTransform old = g.getTransform();
        g.translate(px, py);
        g.rotate(ang);
        g.setColor(color);
        g.fill(new Rectangle.Double(-prx, -pry, prx * 2.0, pry * 2.0));
        g.setTransform(old);
    }

    private static void drawTriangle(Graphics2D g, LimgLayer l, int targetW, int targetH, double px, double py, double prx, double pry, double ang, Color color) {
        // Formula from spec: a1=angle, a2=angle+120°, a3=angle+240°; p1/p2 shift a2/a3 by +/-110°.
        double a1 = ang;
        double a2 = ang + (2.0 * Math.PI / 3.0);
        double a3 = ang + (4.0 * Math.PI / 3.0);
        int p1 = l.paramHiSigned();
        int p2 = l.paramLoSigned();
        double delta = (110.0 * Math.PI / 180.0);
        a2 += (p1 / 128.0) * delta;
        a3 += (p2 / 128.0) * delta;

        double x1 = px + prx * Math.cos(a1);
        double y1 = py + pry * Math.sin(a1);
        double x2 = px + prx * Math.cos(a2);
        double y2 = py + pry * Math.sin(a2);
        double x3 = px + prx * Math.cos(a3);
        double y3 = py + pry * Math.sin(a3);

        Path2D path = new Path2D.Double();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.closePath();
        g.setColor(color);
        g.fill(path);
    }

    private static void drawSoftSpot(Graphics2D g, LimgLayer l, double px, double py, double prx, double pry, double ang, Color color) {
        if (prx <= 0.01 || pry <= 0.01 || color.getAlpha() == 0) return;
        float hardness = ((l.paramHi() & 0xFF) / 255.0f);
        float stopPos = hardness * 0.9f;
        // clamp to valid range for RadialGradientPaint fractions
        if (stopPos < 0f) stopPos = 0f;
        if (stopPos > 0.99f) stopPos = 0.99f;

        Color c0 = color;
        Color cMid = color;
        Color c1 = new Color(color.getRed(), color.getGreen(), color.getBlue(), 0);

        AffineTransform old = g.getTransform();
        g.translate(px, py);
        g.rotate(ang);
        // scale to ellipse space: draw unit circle gradient in normalized coords
        g.scale(prx, pry);

        float[] fractions;
        Color[] colors;
        if (stopPos <= 0.0001f) {
            fractions = new float[] { 0f, 1f };
            colors = new Color[] { cMid, c1 };
        } else {
            fractions = new float[] { 0f, stopPos, 1f };
            colors = new Color[] { c0, cMid, c1 };
        }
        RadialGradientPaint paint = new RadialGradientPaint(
                new java.awt.geom.Point2D.Float(0f, 0f),
                1f,
                fractions,
                colors
        );
        g.setPaint(paint);
        g.fill(new Ellipse2D.Double(-1.0, -1.0, 2.0, 2.0));
        g.setTransform(old);
        g.setPaint(null);
    }

    public static void drawWatermark(Graphics2D g, int targetW, int targetH) {
        // Pixel-snapped, AA off for crisp grid with no seams.
        Object oldAA = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

        int minSide = Math.max(1, Math.min(targetW, targetH));
        int pixelSize = (int) Math.round(0.012 * minSide);
        if (pixelSize < 2) pixelSize = 2;
        int margin = (int) Math.round(0.02 * minSide);
        int gridW = pixelSize * 3;
        int gridH = pixelSize * 2;
        int originX = targetW - margin - gridW;
        int originY = targetH - margin - gridH;

        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 3; col++) {
                int idx = row * 3 + col;
                int argb = LimgFormat.WATERMARK_COLORS[idx];
                g.setColor(new Color(argb, true));
                g.fillRect(originX + col * pixelSize, originY + row * pixelSize, pixelSize, pixelSize);
            }
        }

        if (oldAA != null) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, oldAA);
    }
}
