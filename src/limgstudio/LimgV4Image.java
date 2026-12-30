package limgstudio;

public final class LimgV4Image {
    public int version = LimgFormat.VERSION_4;
    public int flags = LimgFormat.FLAG_WATERMARK_6PX;
    public int refWidth, refHeight;
    public int baseWidth, baseHeight;
    public int tileSize;
    public int bits;
    public int tileColorsMax;
    public int renderMode;
    public int sharpnessPct;
    public int tileCols, tileRows;
    public int[] tilePaletteRgb;   // tileCount * tileColorsMax * 3
    public int[] tileColorCounts;  // tileCount
    public byte[] indices;         // baseWidth * baseHeight, локальный индекс внутри блока
    private int[] baseRgb;

    public LimgV4Image(int refW, int refH, int baseW, int baseH, int tileSize, int bits,
                       int tileColorsMax, int renderMode, int sharpnessPct,
                       int tileCols, int tileRows, int[] tilePaletteRgb, int[] tileColorCounts,
                       byte[] indices, int flags) {
        this.refWidth = refW; this.refHeight = refH;
        this.baseWidth = baseW; this.baseHeight = baseH;
        this.tileSize = tileSize; this.bits = bits; this.tileColorsMax = tileColorsMax;
        this.renderMode = renderMode; this.sharpnessPct = sharpnessPct;
        this.tileCols = tileCols; this.tileRows = tileRows;
        this.tilePaletteRgb = tilePaletteRgb; this.tileColorCounts = tileColorCounts;
        this.indices = indices; this.flags = flags;
    }

    public boolean watermarkEnabled() { return (flags & LimgFormat.FLAG_WATERMARK_6PX) != 0; }

    /** Развернуть локальные палитры блоков в обычный RGB-массив базового разрешения. */
    public int[] baseRgb() {
        if (baseRgb != null) return baseRgb;
        int bw = baseWidth, bh = baseHeight, ts = Math.max(1, tileSize), stride = tileColorsMax * 3;
        int[] out = new int[bw * bh];
        for (int y = 0; y < bh; y++) {
            int ty = y / ts;
            for (int x = 0; x < bw; x++) {
                int tile = ty * tileCols + (x / ts);
                int count = tileColorCounts[tile];
                int idx = indices[y * bw + x] & 0xFF;
                if (idx >= count) idx = count - 1;
                if (idx < 0) idx = 0;
                int p = tile * stride + idx * 3;
                out[y * bw + x] = (255 << 24) | ((tilePaletteRgb[p] & 255) << 16)
                        | ((tilePaletteRgb[p + 1] & 255) << 8) | (tilePaletteRgb[p + 2] & 255);
            }
        }
        baseRgb = out;
        return out;
    }
}
