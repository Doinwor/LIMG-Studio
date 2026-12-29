package limgstudio;

public final class LimgLayer {
    public int typeBlend; // 1 byte
    public int x, y, rx, ry; // uint16
    public int angle; // uint8 0..255
    public int param; // uint16 (hi=p1/hardness, lo=p2/0)
    public int r, g, b, a; // uint8

    public LimgLayer() {}

    public LimgLayer(int shapeType, int blendMode, int x, int y, int rx, int ry, int angle, int param, int r, int g, int b, int a) {
        this.typeBlend = ((blendMode & 0x0F) << 4) | (shapeType & 0x0F);
        this.x = x & 0xFFFF; this.y = y & 0xFFFF; this.rx = rx & 0xFFFF; this.ry = ry & 0xFFFF;
        this.angle = angle & 0xFF;
        this.param = param & 0xFFFF;
        this.r = r & 0xFF; this.g = g & 0xFF; this.b = b & 0xFF; this.a = a & 0xFF;
    }

    public int shapeType() { return typeBlend & 0x0F; }
    public int blendMode() { return (typeBlend >>> 4) & 0x0F; }
    public int paramHi() { return (param >>> 8) & 0xFF; }
    public int paramLo() { return param & 0xFF; }
    public byte paramHiSigned() { return (byte) paramHi(); }
    public byte paramLoSigned() { return (byte) paramLo(); }

    public LimgLayer copy() {
        LimgLayer c = new LimgLayer();
        c.typeBlend = typeBlend; c.x=x; c.y=y; c.rx=rx; c.ry=ry; c.angle=angle; c.param=param;
        c.r=r; c.g=g; c.b=b; c.a=a; return c;
    }
}
