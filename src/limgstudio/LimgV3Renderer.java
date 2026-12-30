package limgstudio;

import java.awt.image.BufferedImage;

public final class LimgV3Renderer {
    private LimgV3Renderer(){}
    public static BufferedImage render(LimgV3Image img, int targetW, int targetH) {
        int[] baseRgb = LimgColorRenderer.expandGlobal(img.paletteRgb, img.indices, img.baseWidth, img.baseHeight);
        return LimgColorRenderer.render(baseRgb, img.baseWidth, img.baseHeight, targetW, targetH,
                1, 62, img.watermarkEnabled());
    }
}
