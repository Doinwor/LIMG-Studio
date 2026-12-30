package limgstudio;

import java.awt.image.BufferedImage;

public final class LimgV4Renderer {
    private LimgV4Renderer(){}
    public static BufferedImage render(LimgV4Image img, int targetW, int targetH) {
        return LimgColorRenderer.render(img.baseRgb(), img.baseWidth, img.baseHeight,
                targetW, targetH, img.renderMode, img.sharpnessPct, img.watermarkEnabled());
    }
}
