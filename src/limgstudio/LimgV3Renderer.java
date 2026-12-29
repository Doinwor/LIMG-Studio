package limgstudio;
import java.awt.*;
import java.awt.image.BufferedImage;
public final class LimgV3Renderer {
    private LimgV3Renderer(){}
    public static BufferedImage render(LimgV3Image img, int targetW, int targetH) {
        BufferedImage out = new BufferedImage(Math.max(1,targetW), Math.max(1,targetH), BufferedImage.TYPE_INT_ARGB);
        int bw=img.baseWidth, bh=img.baseHeight; int[] pal=img.paletteRgb; byte[] idx=img.indices;
        for(int y=0;y<targetH;y++){
            double sy = (bh<=1)?0: ((y+0.5)*bh/targetH - 0.5);
            int y0 = clamp((int)Math.floor(sy),0,bh-1); int y1 = clamp(y0+1,0,bh-1); double fy = sy - Math.floor(sy); if(fy<0) fy=0;
            for(int x=0;x<targetW;x++){
                double sx = (bw<=1)?0: ((x+0.5)*bw/targetW - 0.5);
                int x0 = clamp((int)Math.floor(sx),0,bw-1); int x1 = clamp(x0+1,0,bw-1); double fx = sx - Math.floor(sx); if(fx<0) fx=0;
                int c00 = idx[y0*bw+x0]&0xFF; int c10 = idx[y0*bw+x1]&0xFF; int c01 = idx[y1*bw+x0]&0xFF; int c11 = idx[y1*bw+x1]&0xFF;
                double r = bilerp(pal,c00,c10,c01,c11,0,fx,fy);
                double g = bilerp(pal,c00,c10,c01,c11,1,fx,fy);
                double b = bilerp(pal,c00,c10,c01,c11,2,fx,fy);
                int argb = (255<<24) | (clamp((int)Math.round(r),0,255)<<16) | (clamp((int)Math.round(g),0,255)<<8) | clamp((int)Math.round(b),0,255);
                out.setRGB(x,y,argb);
            }
        }
        // mild sharpen
        out = sharpen(out);
        if (img.watermarkEnabled()) {
            Graphics2D g = out.createGraphics();
            LimgRenderer.drawWatermark(g,targetW,targetH);
            g.dispose();
        }
        return out;
    }
    private static double bilerp(int[] pal,int c00,int c10,int c01,int c11,int ch,double fx,double fy){
        double v00=pal[c00*3+ch], v10=pal[c10*3+ch], v01=pal[c01*3+ch], v11=pal[c11*3+ch];
        double a=v00+(v10-v00)*fx; double b=v01+(v11-v01)*fx; return a+(b-a)*fy;
    }
    private static int clamp(int v,int lo,int hi){ return v<lo?lo:(v>hi?hi:v); }
    private static BufferedImage sharpen(BufferedImage src){
        int w=src.getWidth(), h=src.getHeight(); BufferedImage dst=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){
            int c=src.getRGB(x,y); int r=(c>>>16)&255,g=(c>>>8)&255,b=c&255;
            int rn=r,gn=g,bn=b;
            if(x>0&&x<w-1&&y>0&&y<h-1){
                int up=src.getRGB(x,y-1), dn=src.getRGB(x,y+1), lf=src.getRGB(x-1,y), rt=src.getRGB(x+1,y);
                rn = clamp((int)Math.round(r*1.25 - (((up>>>16)&255)+((dn>>>16)&255)+((lf>>>16)&255)+((rt>>>16)&255))*0.0625),0,255);
                gn = clamp((int)Math.round(g*1.25 - (((up>>>8)&255)+((dn>>>8)&255)+((lf>>>8)&255)+((rt>>>8)&255))*0.0625),0,255);
                bn = clamp((int)Math.round(b*1.25 - ((up&255)+(dn&255)+(lf&255)+(rt&255))*0.0625),0,255);
            }
            dst.setRGB(x,y,(255<<24)|(rn<<16)|(gn<<8)|bn);
        }
        return dst;
    }
}
