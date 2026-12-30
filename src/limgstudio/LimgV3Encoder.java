package limgstudio;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
public final class LimgV3Encoder {
    public enum Detail { LOW, MEDIUM, HIGH, ULTRA }
    public enum PaletteMode { AUTO, MONO, RGB, RETRO16 }
    public static final class Settings {
        public int colorCount = 64;
        public Detail detail = Detail.HIGH;
        public boolean watermark = true;
        public int targetKb = 60;
        public boolean auto = true;
        public boolean minimalSize = false;
        public PaletteMode paletteMode = PaletteMode.AUTO;
        public long seed = 12345L;
    }
    public static final class Progress {
        public final int percent; public final double similarity; public final int bytes; public final LimgV3Image image;
        public Progress(int percent,double similarity,int bytes,LimgV3Image image){this.percent=percent;this.similarity=similarity;this.bytes=bytes;this.image=image;}
    }
    public interface Listener { void onProgress(Progress p); }

    public static LimgV3Image encode(BufferedImage src, Settings s, AtomicBoolean stopFlag, Listener listener) throws Exception {
        Settings ss = s;
        if (s.minimalSize) {
            ss = copy(s); ss.auto = true; ss.targetKb = Math.min(s.targetKb, 20); ss.detail = Detail.LOW; if (ss.paletteMode==PaletteMode.AUTO) ss.colorCount = Math.min(ss.colorCount, 32);
        }
        int[] auto = autoPick(src, ss);
        int baseLong = auto[0]; int colors = auto[1];
        BufferedImage work = scaleToLongSide(src, baseLong);
        int[][] palette = buildPalette(work, colors, ss);
        byte[] indices = ditherToPalette(work, palette);
        LimgV3Image img = new LimgV3Image(src.getWidth(), src.getHeight(), work.getWidth(), work.getHeight(), flattenPalette(palette), indices, ss.watermark?LimgFormat.FLAG_WATERMARK_6PX:0);
        if (listener!=null) listener.onProgress(new Progress(100, similarity(src,img), estimateBytes(img), img));
        if (ss.auto && estimateBytes(img) > ss.targetKb*1024 && baseLong>160) {
            int baseLong2 = Math.max(160, (int)(baseLong*0.72));
            int colors2 = Math.max(8, colors*3/4);
            BufferedImage work2 = scaleToLongSide(src, baseLong2);
            int[][] pal2 = buildPalette(work2, colors2, ss);
            byte[] idx2 = ditherToPalette(work2, pal2);
            LimgV3Image img2 = new LimgV3Image(src.getWidth(), src.getHeight(), work2.getWidth(), work2.getHeight(), flattenPalette(pal2), idx2, ss.watermark?LimgFormat.FLAG_WATERMARK_6PX:0);
            if (listener!=null) listener.onProgress(new Progress(100, similarity(src,img2), estimateBytes(img2), img2));
            return img2;
        }
        return img;
    }

    private static Settings copy(Settings s){ Settings n=new Settings(); n.colorCount=s.colorCount; n.detail=s.detail; n.watermark=s.watermark; n.targetKb=s.targetKb; n.auto=s.auto; n.minimalSize=s.minimalSize; n.paletteMode=s.paletteMode; n.seed=s.seed; return n; }

    private static int[][] buildPalette(BufferedImage work, int colors, Settings s){
        if (s.paletteMode == PaletteMode.MONO) return monoPalette(colors);
        if (s.paletteMode == PaletteMode.RGB) return rgbPalette(colors);
        if (s.paletteMode == PaletteMode.RETRO16) return retroPalette();
        int[][] p = kmeans(work, clampInt(colors,8,256), s.seed);
        return sortPaletteByLuma(p);
    }

    private static int[][] monoPalette(int colors){
        int n = clampInt(colors,2,64); int[][] p=new int[n][3];
        for(int i=0;i<n;i++){ int v = (int)Math.round(i*255.0/(n-1)); p[i]=new int[]{v,v,v}; } return p;
    }
    private static int[][] rgbPalette(int colors){
        // simple RGB/primary palette + shades
        int[][] base = new int[][]{{0,0,0},{255,255,255},{255,0,0},{0,255,0},{0,0,255},{255,255,0},{0,255,255},{255,0,255},{255,128,0},{128,0,255}};
        if(colors<=base.length){ int[][] p=new int[colors][3]; for(int i=0;i<colors;i++) p[i]=base[i]; return p; }
        java.util.List<int[]> list=new java.util.ArrayList<int[]>();
        for(int[] c:base) list.add(c);
        // add shades
        int levels = Math.max(2, (int)Math.round(Math.cbrt(colors)));
        for(int r=0;r<levels;r++) for(int g=0;g<levels;g++) for(int b=0;b<levels;b++){
            list.add(new int[]{(int)Math.round(r*255.0/(levels-1)), (int)Math.round(g*255.0/(levels-1)), (int)Math.round(b*255.0/(levels-1))});
            if(list.size()>=colors) break; }
        while(list.size()<colors) list.add(new int[]{255,255,255});
        int[][] p=new int[Math.min(colors,list.size())][3]; for(int i=0;i<p.length;i++) p[i]=list.get(i); return p;
    }
    private static int[][] retroPalette(){
        return new int[][]{
            {0,0,0},{255,255,255},{255,0,0},{0,255,0},{0,0,255},{255,255,0},{0,255,255},{255,0,255},
            {128,0,0},{0,128,0},{0,0,128},{128,128,0},{0,128,128},{128,0,128},{192,192,192},{128,128,128}
        };
    }

    private static int[] autoPick(BufferedImage src, Settings s){
        int target = Math.max(8, s.targetKb);
        int baseLong, colors;
        if (!s.auto) {
            colors = clampInt(s.colorCount,2,256);
            switch(s.detail){ case LOW: baseLong=256; break; case MEDIUM: baseLong=384; break; case HIGH: baseLong=512; break; default: baseLong=704; break; }
        } else {
            if (target <= 12) { baseLong=180; colors=24; }
            else if (target <= 20) { baseLong=240; colors=32; }
            else if (target <= 35) { baseLong=320; colors=48; }
            else if (target <= 60) { baseLong=448; colors=64; }
            else if (target <= 100) { baseLong=576; colors=96; }
            else { baseLong=720; colors=128; }
            double complexity = complexity(src);
            if (complexity > 0.45) { baseLong = Math.min(768, baseLong + 96); colors = Math.min(160, colors + 16); }
            else if (complexity < 0.20) { baseLong = Math.max(160, baseLong - 64); colors = Math.max(16, colors - 16); }
            if (s.detail==Detail.ULTRA){ baseLong += 96; colors=Math.min(192, colors+32); }
            if (s.detail==Detail.LOW){ baseLong=Math.max(140, baseLong-96); colors=Math.max(12, colors-16); }
        }
        if (s.minimalSize) { baseLong = Math.min(baseLong, 220); colors = Math.min(colors, 32); target = Math.min(target, 20); }
        if (s.paletteMode==PaletteMode.MONO) colors = Math.min(colors, 32);
        if (s.paletteMode==PaletteMode.RETRO16) colors = 16;
        if (s.paletteMode==PaletteMode.RGB) colors = Math.min(colors, 64);
        return new int[]{baseLong, colors};
    }

    private static double complexity(BufferedImage src){
        BufferedImage s = scaleToLongSide(src, 160); int w=s.getWidth(), h=s.getHeight(); long edges=0; int cnt=0;
        for(int y=1;y<h-1;y++) for(int x=1;x<w-1;x++){ int p=s.getRGB(x,y), p1=s.getRGB(x+1,y), p2=s.getRGB(x,y+1); int dr=((p>>>16)&255)-((p1>>>16)&255); int dg=((p>>>8)&255)-((p1>>>8)&255); int db=(p&255)-(p1&255); int dr2=((p>>>16)&255)-((p2>>>16)&255); int dg2=((p>>>8)&255)-((p2>>>8)&255); int db2=(p&255)-(p2&255); edges += Math.abs(dr)+Math.abs(dg)+Math.abs(db)+Math.abs(dr2)+Math.abs(dg2)+Math.abs(db2); cnt++; }
        if(cnt==0) return 0.2; return Math.min(1.0, (edges/(double)cnt)/120.0);
    }

    private static BufferedImage scaleToLongSide(BufferedImage src, int longSide) {
        int w = src.getWidth(), h = src.getHeight(); double scale = (double) longSide / Math.max(w,h); if (scale > 1) scale = 1;
        int tw = Math.max(1,(int)Math.round(w*scale)); int th = Math.max(1,(int)Math.round(h*scale));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY); g.drawImage(src,0,0,tw,th,null); g.dispose(); return out;
    }

    private static int[][] kmeans(BufferedImage img, int k, long seed) {
        int w=img.getWidth(), h=img.getHeight(); int n=w*h; int[] samples=new int[n]; for(int y=0;y<h;y++) for(int x=0;x<w;x++) samples[y*w+x]=img.getRGB(x,y);
        Random rnd=new Random(seed); int[][] centers=new int[k][3]; centers[0]=rgb(samples[rnd.nextInt(n)]);
        double[] dist=new double[n]; Arrays.fill(dist,Double.MAX_VALUE);
        for(int i=1;i<k;i++){ double sum=0; for(int p=0;p<n;p++){ int[] c=rgb(samples[p]); double d=dist2(c,centers[i-1]); if(d<dist[p]) dist[p]=d; sum+=dist[p]; } double r=rnd.nextDouble()*sum, acc=0; int chosen=rnd.nextInt(n); for(int p=0;p<n;p++){ acc+=dist[p]; if(acc>=r){chosen=p; break;} } centers[i]=rgb(samples[chosen]); }
        int[] assign=new int[n];
        for(int iter=0; iter<14; iter++){ boolean changed=false; for(int p=0;p<n;p++){ int[] c=rgb(samples[p]); int best=0; double bd=Double.MAX_VALUE; for(int i=0;i<k;i++){ double d=dist2(c,centers[i]); if(d<bd){bd=d; best=i;} } if(assign[p]!=best){assign[p]=best; changed=true;} }
            long[][] sumA=new long[k][4]; for(int p=0;p<n;p++){ int[] c=rgb(samples[p]); int a=assign[p]; sumA[a][0]+=c[0]; sumA[a][1]+=c[1]; sumA[a][2]+=c[2]; sumA[a][3]++; }
            for(int i=0;i<k;i++) if(sumA[i][3]>0){ centers[i][0]=(int)(sumA[i][0]/sumA[i][3]); centers[i][1]=(int)(sumA[i][1]/sumA[i][3]); centers[i][2]=(int)(sumA[i][2]/sumA[i][3]); }
            if(!changed) break; }
        return centers;
    }

    private static byte[] ditherToPalette(BufferedImage img, int[][] palette){
        int w=img.getWidth(), h=img.getHeight(); byte[] out=new byte[w*h];
        double[][] rr=new double[h][w], gg=new double[h][w], bb=new double[h][w];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){ int p=img.getRGB(x,y); rr[y][x]=(p>>>16)&255; gg[y][x]=(p>>>8)&255; bb[y][x]=p&255; }
        for(int y=0;y<h;y++){
            for(int x=0;x<w;x++){
                int r=clampInt((int)Math.round(rr[y][x]),0,255); int g=clampInt((int)Math.round(gg[y][x]),0,255); int b=clampInt((int)Math.round(bb[y][x]),0,255);
                int best=nearest(r,g,b,palette); out[y*w+x]=(byte)(best&0xFF);
                double er=r-palette[best][0], eg=g-palette[best][1], eb=b-palette[best][2];
                addErr(rr,gg,bb,w,h,x+1,y,er,eg,eb,7.0/16.0); addErr(rr,gg,bb,w,h,x-1,y+1,er,eg,eb,3.0/16.0); addErr(rr,gg,bb,w,h,x,y+1,er,eg,eb,5.0/16.0); addErr(rr,gg,bb,w,h,x+1,y+1,er,eg,eb,1.0/16.0);
            }
        }
        return out;
    }
    private static void addErr(double[][] r,double[][] g,double[][] b,int w,int h,int x,int y,double er,double eg,double eb,double k){ if(x<0||y<0||x>=w||y>=h) return; r[y][x]+=er*k; g[y][x]+=eg*k; b[y][x]+=eb*k; }
    private static int nearest(int r,int g,int b,int[][] pal){ int best=0; double bd=Double.MAX_VALUE; for(int i=0;i<pal.length;i++){ double dr=r-pal[i][0], dg=g-pal[i][1], db=b-pal[i][2]; double d=0.35*dr*dr+0.55*dg*dg+0.10*db*db; if(d<bd){bd=d; best=i;} } return best; }
    private static int[] rgb(int argb){ return new int[]{(argb>>>16)&255,(argb>>>8)&255,argb&255}; }
    private static double dist2(int[] a,int[] b){ double dr=a[0]-b[0],dg=a[1]-b[1],db=a[2]-b[2]; double la=(a[0]*30+a[1]*59+a[2]*11)/100.0; double lb=(b[0]*30+b[1]*59+b[2]*11)/100.0; double dl=la-lb; return 0.35*dr*dr+0.55*dg*dg+0.10*db*db + 0.25*dl*dl; }
    private static int[][] sortPaletteByLuma(int[][] p){ Arrays.sort(p, (a,b)->Integer.compare((a[0]*30+a[1]*59+a[2]*11),(b[0]*30+b[1]*59+b[2]*11))); return p; }
    private static int[] flattenPalette(int[][] p){ int[] out=new int[p.length*3]; for(int i=0;i<p.length;i++){ out[i*3]=p[i][0]; out[i*3+1]=p[i][1]; out[i*3+2]=p[i][2]; } return out; }
    private static int estimateBytes(LimgV3Image img){ try{ return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV3IO.serializePayload(img)).length; }catch(Exception e){ return img.indices.length; } }
    private static double similarity(BufferedImage src, LimgV3Image img){ BufferedImage r=LimgV3Renderer.render(img, Math.min(src.getWidth(),512), Math.min(src.getHeight(),512)); BufferedImage s=scaleToLongSide(src, 512); int w=Math.min(r.getWidth(),s.getWidth()), h=Math.min(r.getHeight(),s.getHeight()); long sum=0; int cnt=0; for(int y=0;y<h;y+=2) for(int x=0;x<w;x+=2){ int a=r.getRGB(x,y), b=s.getRGB(x,y); int dr=((a>>>16)&255)-((b>>>16)&255); int dg=((a>>>8)&255)-((b>>>8)&255); int db=(a&255)-(b&255); sum+=dr*dr+dg*dg+db*db; cnt+=3;} if(cnt==0) return 100; return Math.max(0,Math.min(100,100-Math.sqrt(sum/(double)cnt)*1.2)); }
    private static int clampInt(int v,int lo,int hi){ return v<lo?lo:(v>hi?hi:v); }
}
