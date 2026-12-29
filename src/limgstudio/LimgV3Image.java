package limgstudio;
public final class LimgV3Image {
    public int version=3;
    public int flags = LimgFormat.FLAG_WATERMARK_6PX;
    public int refWidth, refHeight;
    public int baseWidth, baseHeight;
    public int[] paletteRgb; // length colorCount*3
    public byte[] indices;   // baseWidth*baseHeight, values 0..colorCount-1
    public LimgV3Image(int refW,int refH,int baseW,int baseH,int[] paletteRgb,byte[] indices,int flags){
        this.refWidth=refW; this.refHeight=refH; this.baseWidth=baseW; this.baseHeight=baseH; this.paletteRgb=paletteRgb; this.indices=indices; this.flags=flags;
    }
    public boolean watermarkEnabled(){ return (flags & LimgFormat.FLAG_WATERMARK_6PX)!=0; }
}
