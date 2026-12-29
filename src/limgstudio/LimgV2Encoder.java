package limgstudio;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LimgV2Encoder {
    public enum Detail { LOW, MEDIUM, HIGH, ULTRA }

    public static final class Settings {
        public int colorCount = 48;
        public Detail detail = Detail.HIGH;
        public boolean featherEdges = true;
        public boolean watermark = true;
        public int workSize = 768;
        public long seed = 12345L;
        public int targetKb = 40;
    }

    public static final class Progress {
        public final int stageColor;
        public final int totalColors;
        public final int layerCount;
        public final double similarityPercent;
        public final int compressedBytes;
        public final LimgV2Image imageSnapshot;
        public Progress(int stageColor, int totalColors, int layerCount, double similarityPercent, int compressedBytes, LimgV2Image imageSnapshot) {
            this.stageColor = stageColor; this.totalColors = totalColors; this.layerCount = layerCount;
            this.similarityPercent = similarityPercent; this.compressedBytes = compressedBytes; this.imageSnapshot = imageSnapshot;
        }
    }

    public interface Listener { void onProgress(Progress p); }

    public static LimgV2Image encode(BufferedImage sourceOriginal, Settings s, AtomicBoolean stopFlag, Listener listener) throws Exception {
        BufferedImage work = scaleToLongSide(sourceOriginal, s.workSize);
        work = edgeAwareSmooth(work);
        int w = work.getWidth(), h = work.getHeight();

        float[] importance = computeImportance(work); // general: edges + contrast, not face-specific
        int[][] palette = kmeans(work, s.colorCount, s.seed, importance);
        palette = mergeSimilarColors(palette, 10.0);
        int[] indexed = mapToPalette(work, palette, importance);
        indexed = smoothIndexed(indexed, w, h, 1, importance);
        indexed = smoothIndexed(indexed, w, h, 1, importance);

        int bgIndex = dominantIndex(indexed, palette.length);
        int[] bg = palette[bgIndex];
        LimgV2Image img = new LimgV2Image(sourceOriginal.getWidth(), sourceOriginal.getHeight(), bg[0], bg[1], bg[2],
                s.watermark ? LimgFormat.FLAG_WATERMARK_6PX : 0);
        for (int i = 0; i < palette.length; i++) img.palette.add(new int[]{palette[i][0], palette[i][1], palette[i][2]});

        LimgV2Layer bgLayer = new LimgV2Layer(bgIndex, 255, 0);
        bgLayer.minX = 0; bgLayer.minY = 0; bgLayer.maxX = 65535; bgLayer.maxY = 65535;
        img.layers.add(bgLayer);

        double baseEps; int minArea;
        switch (s.detail) {
            case LOW: baseEps = 2.0; minArea = 28; break;
            case MEDIUM: baseEps = 1.3; minArea = 14; break;
            case HIGH: baseEps = 0.9; minArea = 8; break;
            case ULTRA: default: baseEps = 0.65; minArea = 5; break;
        }
        // more colors = more noise, so increase min area a bit
        if (s.colorCount >= 64) { minArea += 6; baseEps += 0.15; }
        else if (s.colorCount >= 48) { minArea += 3; baseEps += 0.08; }
        int featherVal = s.featherEdges ? 18 : 6;

        List<LimgV2Layer> colorLayers = new ArrayList<LimgV2Layer>();
        for (int ci = 0; ci < palette.length; ci++) {
            if (stopFlag != null && stopFlag.get()) break;
            boolean[] mask = new boolean[w*h];
            int area = 0;
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) { if (indexed[y*w+x]==ci) { mask[y*w+x]=true; area++; } }
            if (ci == bgIndex) continue;
            if (area < minArea) continue;

            boolean[] cleaned = cleanupMask(mask, w, h, minArea);
            area = countTrue(cleaned);
            if (area < minArea) continue;

            double imp = averageImportance(cleaned, importance, w, h);
            double eps = baseEps * (imp > 1.3 ? 0.65 : (imp > 1.0 ? 0.85 : 1.0)); // keep more detail in important/complex zones
            int localMinArea = imp > 1.2 ? Math.max(2, minArea/2) : minArea;

            List<LimgV2Layer.Contour> contours = extractContours(cleaned, w, h, eps, localMinArea);
            if (contours.isEmpty()) continue;

            LimgV2Layer layer = new LimgV2Layer(ci, 255, featherVal);
            for (LimgV2Layer.Contour c : contours) layer.contours.add(c);
            computeBBox(layer);
            colorLayers.add(layer);

            double simNow = 0; int bytesNow = 0;
            if (listener != null && (ci % 2 == 0 || ci == palette.length-1)) {
                simNow = quickSimilarity(img, colorLayers, work);
                bytesNow = safeSize(img, colorLayers);
                listener.onProgress(new Progress(ci+1, palette.length, 1 + colorLayers.size(), simNow, bytesNow, snapshot(img, colorLayers)));
            }
            if (s.targetKb > 0 && (ci % 3 == 0)) {
                if (bytesNow == 0) bytesNow = safeSize(img, colorLayers);
                if (bytesNow > s.targetKb * 1024) break;
            }
        }

        Collections.sort(colorLayers, new Comparator<LimgV2Layer>() {
            public int compare(LimgV2Layer a, LimgV2Layer b) { return Integer.compare(areaOf(b), areaOf(a)); }
        });
        for (LimgV2Layer l : colorLayers) img.layers.add(l);

        if (listener != null) {
            double sim = similarityPercent(LimgV2Renderer.render(img, w, h, img.layers.size()), work);
            int bytes = safeSizeFinal(img);
            listener.onProgress(new Progress(palette.length, palette.length, img.layers.size(), sim, bytes, snapshotFinal(img)));
        }
        return img;
    }

    private static float[] computeImportance(BufferedImage img) {
        int w=img.getWidth(), h=img.getHeight(); float[] imp = new float[w*h];
        for (int y=1;y<h-1;y++) for (int x=1;x<w-1;x++) {
            int p=img.getRGB(x,y); int r=(p>>>16)&255,g=(p>>>8)&255,b=p&255;
            int p1=img.getRGB(x+1,y), p2=img.getRGB(x-1,y), p3=img.getRGB(x,y+1), p4=img.getRGB(x,y-1);
            int gx = ((p1>>>16)&255)-((p2>>>16)&255) + ((p1>>>8)&255)-((p2>>>8)&255) + (p1&255)-(p2&255);
            int gy = ((p3>>>16)&255)-((p4>>>16)&255) + ((p3>>>8)&255)-((p4>>>8)&255) + (p3&255)-(p4&255);
            float edge = Math.min(1.5f, (Math.abs(gx)+Math.abs(gy)) / 255.0f);
            // local contrast
            int minL=255,maxL=0;
            for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++){ int q=img.getRGB(x+dx,y+dy); int l=((q>>>16)&255)*30+(((q>>>8)&255)*59)+((q&255)*11); l/=100; if(l<minL)minL=l; if(l>maxL)maxL=l; }
            float contrast = Math.min(1.0f, (maxL-minL)/80.0f);
            imp[y*w+x] = 0.6f + 0.9f*edge + 0.5f*contrast;
        }
        // blur importance slightly
        float[] out = imp.clone();
        for(int y=1;y<h-1;y++) for(int x=1;x<w-1;x++){ float s=0; for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) s+=imp[(y+dy)*w+(x+dx)]; out[y*w+x]=s/9f; }
        return out;
    }
    private static double averageImportance(boolean[] mask, float[] imp, int w, int h){ double s=0; int c=0; for(int i=0;i<mask.length;i+=4){ if(mask[i]){ s+=imp[i]; c++; } } return c==0?1.0:s/c; }

    private static LimgV2Image snapshot(LimgV2Image base, List<LimgV2Layer> extra) {
        LimgV2Image c = new LimgV2Image(base.refWidth, base.refHeight, base.bgR, base.bgG, base.bgB, base.flags);
        c.version = 2; for (int[] p : base.palette) c.palette.add(new int[]{p[0],p[1],p[2]}); c.layers.addAll(base.layers); c.layers.addAll(extra); return c;
    }
    private static LimgV2Image snapshotFinal(LimgV2Image base) { LimgV2Image c = new LimgV2Image(base.refWidth, base.refHeight, base.bgR, base.bgG, base.bgB, base.flags); c.version=2; for(int[] p:base.palette)c.palette.add(new int[]{p[0],p[1],p[2]}); c.layers.addAll(base.layers); return c; }
    private static int safeSize(LimgV2Image base, List<LimgV2Layer> extra) { try { return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV2IO.serializePayload(snapshot(base, extra))).length; } catch (Exception e) { return 0; } }
    private static int safeSizeFinal(LimgV2Image img) { try { return LimgFormat.HEADER_SIZE + LimgIO.deflate(LimgV2IO.serializePayload(img)).length; } catch (Exception e) { return 0; } }
    private static double quickSimilarity(LimgV2Image base, List<LimgV2Layer> extra, BufferedImage work) { try { return similarityPercent(LimgV2Renderer.render(snapshot(base, extra), work.getWidth(), work.getHeight(), base.layers.size()+extra.size()), work); } catch(Exception e){ return 0; } }
    private static double similarityPercent(BufferedImage a, BufferedImage b) {
        if (a == null || b == null) return 0; int w = Math.min(a.getWidth(), b.getWidth()); int h = Math.min(a.getHeight(), b.getHeight());
        long sum = 0; int cnt = 0; for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) { int pa=a.getRGB(x,y), pb=b.getRGB(x,y); int dr=((pa>>>16)&255)-((pb>>>16)&255); int dg=((pa>>>8)&255)-((pb>>>8)&255); int db=(pa&255)-(pb&255); sum += dr*dr + dg*dg + db*db; cnt+=3; }
        if (cnt==0) return 100; double mse = (double)sum/cnt; return Math.max(0, Math.min(100, 100.0 - Math.sqrt(mse) * 1.35));
    }
    private static BufferedImage scaleToLongSide(BufferedImage src, int longSide) {
        int w = src.getWidth(), h = src.getHeight(); double scale = (double) longSide / Math.max(w,h); if (scale > 1) scale = 1;
        int tw = Math.max(1,(int)Math.round(w*scale)); int th = Math.max(1,(int)Math.round(h*scale));
        BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY); g.drawImage(src,0,0,tw,th,null); g.dispose(); return out;
    }
    private static BufferedImage edgeAwareSmooth(BufferedImage src) {
        int w=src.getWidth(), h=src.getHeight(); BufferedImage out = new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            int p=src.getRGB(x,y); int r=(p>>>16)&255,gc=(p>>>8)&255,b=p&255,a=(p>>>24)&255;
            double rs=0,gs=0,bs=0,as=0,ws=0;
            for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++){
                int xx=Math.min(w-1,Math.max(0,x+dx)); int yy=Math.min(h-1,Math.max(0,y+dy));
                int q=src.getRGB(xx,yy); int rr=(q>>>16)&255,gg=(q>>>8)&255,bb=q&255,aa=(q>>>24)&255;
                double dr=rr-r,dg=gg-gc,db=bb-b; double cd = dr*dr+dg*dg+db*db;
                double wgt = Math.exp(-cd/450.0); rs+=rr*wgt; gs+=gg*wgt; bs+=bb*wgt; as+=aa*wgt; ws+=wgt;
            }
            out.setRGB(x,y, (((int)Math.round(as/ws))<<24)|(((int)Math.round(rs/ws))<<16)|(((int)Math.round(gs/ws))<<8)|((int)Math.round(bs/ws)));
        }
        return out;
    }
    private static int[][] mergeSimilarColors(int[][] palette, double threshold) {
        boolean[] used = new boolean[palette.length];
        java.util.List<int[]> out = new java.util.ArrayList<int[]>();
        for (int i=0;i<palette.length;i++) {
            if (used[i]) continue;
            long sr=palette[i][0], sg=palette[i][1], sb=palette[i][2]; int cnt=1; used[i]=true;
            for (int j=i+1;j<palette.length;j++) {
                if (used[j]) continue;
                double dr=palette[i][0]-palette[j][0], dg=palette[i][1]-palette[j][1], db=palette[i][2]-palette[j][2];
                double d = Math.sqrt(dr*dr+dg*dg+db*db);
                if (d < threshold) { used[j]=true; sr+=palette[j][0]; sg+=palette[j][1]; sb+=palette[j][2]; cnt++; }
            }
            out.add(new int[]{(int)(sr/cnt),(int)(sg/cnt),(int)(sb/cnt)});
        }
        int[][] res = new int[out.size()][3];
        for (int i=0;i<out.size();i++) res[i]=out.get(i);
        return res;
    }

    private static int[][] kmeans(BufferedImage img, int k, long seed, float[] importance) {
        int w=img.getWidth(), h=img.getHeight(); int n=w*h;
        int[] samples = new int[n]; for(int y=0;y<h;y++) for(int x=0;x<w;x++) samples[y*w+x]=img.getRGB(x,y);
        Random rnd = new Random(seed);
        int[][] centers = new int[k][3];
        centers[0] = rgb(samples[pickWeightedSample(importance,rnd,n)]);
        double[] dist = new double[n]; Arrays.fill(dist, Double.MAX_VALUE);
        for (int i=1;i<k;i++) {
            double sum=0; for (int p=0;p<n;p++){ int[] c=rgb(samples[p]); double d=dist2Lab(c, centers[i-1]) * (0.7 + importance[p]); if(d<dist[p]) dist[p]=d; sum+=dist[p]; }
            double r0 = rnd.nextDouble()*sum, acc=0; int chosen=rnd.nextInt(n);
            for (int p=0;p<n;p++){ acc+=dist[p]; if(acc>=r0){ chosen=p; break; } }
            centers[i]=rgb(samples[chosen]);
        }
        int[] assign = new int[n];
        for (int iter=0; iter<16; iter++) {
            boolean changed=false;
            for (int p=0;p<n;p++) {
                int[] c=rgb(samples[p]); int best=0; double bd=Double.MAX_VALUE;
                for(int i=0;i<k;i++){ double d=dist2Lab(c, centers[i]); if(d<bd){bd=d; best=i;} }
                if(assign[p]!=best){assign[p]=best; changed=true;}
            }
            long[][] sum = new long[k][4];
            for(int p=0;p<n;p++){
                int[] c=rgb(samples[p]); int aidx=assign[p]; double weight=0.7 + importance[p];
                int wgt = Math.max(1,(int)Math.round(weight*10)); sum[aidx][0]+=c[0]*wgt; sum[aidx][1]+=c[1]*wgt; sum[aidx][2]+=c[2]*wgt; sum[aidx][3]+=wgt;
            }
            for(int i=0;i<k;i++) if(sum[i][3]>0){ centers[i][0]=(int)(sum[i][0]/sum[i][3]); centers[i][1]=(int)(sum[i][1]/sum[i][3]); centers[i][2]=(int)(sum[i][2]/sum[i][3]); }
            if(!changed) break;
        }
        return centers;
    }
    private static int pickWeightedSample(float[] imp, Random rnd, int n){ double sum=0; for(int i=0;i<n;i+=8) sum+=imp[i]; double r=rnd.nextDouble()*Math.max(1,sum), acc=0; for(int i=0;i<n;i+=8){ acc+=imp[i]; if(acc>=r) return i; } return rnd.nextInt(n); }
    private static int[] mapToPalette(BufferedImage img, int[][] palette, float[] importance) {
        int w=img.getWidth(), h=img.getHeight(); int[] idx = new int[w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){
            int[] c = rgb(img.getRGB(x,y)); int best=0; double bd=Double.MAX_VALUE;
            for(int i=0;i<palette.length;i++){ double d=dist2Lab(c,palette[i]); if(d<bd){bd=d; best=i;} }
            idx[y*w+x]=best;
        }
        return idx;
    }
    private static int[] smoothIndexed(int[] idx, int w, int h, int radius, float[] importance) {
        int[] out = idx.clone(); int[] counts = new int[256];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){
            float imp = importance[y*w+x];
            int r = imp > 1.8f ? 0 : (imp > 1.3f ? Math.max(0,radius-1) : radius);
            if (r <= 0) { out[y*w+x]=idx[y*w+x]; continue; }
            Arrays.fill(counts,0); int best=idx[y*w+x], bestC=-1;
            for(int dy=-r; dy<=r; dy++) for(int dx=-r; dx<=r; dx++){
                int xx=x+dx, yy=y+dy; if(xx<0||yy<0||xx>=w||yy>=h) continue;
                int v = idx[yy*w+xx]; if(v<0||v>255) continue; counts[v]++; if(counts[v]>bestC){ bestC=counts[v]; best=v; }
            }
            out[y*w+x]=best;
        }
        return out;
    }
    private static int dominantIndex(int[] indexed, int paletteSize) { int[] counts = new int[paletteSize]; for(int v: indexed) if(v>=0 && v<paletteSize) counts[v]++; int best=0; for(int i=1;i<paletteSize;i++) if(counts[i]>counts[best]) best=i; return best; }
    private static int[] rgb(int argb) { return new int[]{(argb>>>16)&255,(argb>>>8)&255,argb&255}; }
    private static double dist2Lab(int[] a,int[] b){ double dr=a[0]-b[0], dg=a[1]-b[1], db=a[2]-b[2]; double lumA=(a[0]*30+a[1]*59+a[2]*11)/100.0; double lumB=(b[0]*30+b[1]*59+b[2]*11)/100.0; double dl=lumA-lumB; return 0.35*dr*dr+0.55*dg*dg+0.10*db*db + 0.30*dl*dl; }
    private static boolean[] cleanupMask(boolean[] mask, int w, int h, int minArea) { boolean[] out = mask.clone(); out = removeSmallComponents(out, w, h, minArea, true); out = removeSmallComponents(out, w, h, minArea, false); return out; }
    private static boolean[] removeSmallComponents(boolean[] mask, int w, int h, int minArea, boolean targetValue) {
        boolean[] out = mask.clone(); boolean[] visited = new boolean[w*h]; int[] q = new int[w*h];
        for (int y=0;y<h;y++) for(int x=0;x<w;x++){
            int idx=y*w+x; if (visited[idx] || out[idx]!=targetValue) continue;
            int head=0, tail=0; q[tail++]=idx; visited[idx]=true;
            while(head<tail){ int cur=q[head++]; int cx=cur%w, cy=cur/w; int[][] nb={{1,0},{-1,0},{0,1},{0,-1}}; for(int[] d:nb){ int nx=cx+d[0], ny=cy+d[1]; if(nx<0||ny<0||nx>=w||ny>=h) continue; int ni=ny*w+nx; if(visited[ni]||out[ni]!=targetValue) continue; visited[ni]=true; q[tail++]=ni; } }
            if (tail < minArea) { for(int i=0;i<tail;i++) out[q[i]] = !targetValue; }
        }
        return out;
    }
    private static int countTrue(boolean[] m){ int c=0; for(boolean v:m) if(v) c++; return c; }
    private static int areaOf(LimgV2Layer l) { int dx=Math.max(0,(l.maxX-l.minX)); int dy=Math.max(0,(l.maxY-l.minY)); return dx*dy; }
    private static List<LimgV2Layer.Contour> extractContours(boolean[] mask, int w, int h, double simplifyEps, int minArea) {
        List<LimgV2Layer.Contour> result = new ArrayList<LimgV2Layer.Contour>(); List<int[]> loops = marchingSquares(mask, w, h);
        for (int[] loop : loops) {
            if (loop.length < 6) continue;
            double area = Math.abs(polygonArea(loop)); if (area < minArea) continue;
            int[] smoothed = chaikin(loop, 1);
            int[] simplified = rdpSimplify(smoothed, simplifyEps);
            if (simplified.length < 6) continue;
            int n = simplified.length/2; int[] xs = new int[n]; int[] ys = new int[n];
            for(int i=0;i<n;i++){ xs[i]=toU16(simplified[i*2], w); ys[i]=toU16(simplified[i*2+1], h); }
            result.add(new LimgV2Layer.Contour(xs, ys));
        }
        return result;
    }

    private static int[] chaikin(int[] pts, int iterations) {
        int[] cur = pts;
        for (int it=0; it<iterations; it++) {
            int n = cur.length/2; if (n < 3) return cur;
            int[] out = new int[n*4];
            int k=0;
            for (int i=0;i<n;i++) {
                int j=(i+1)%n;
                double x0=cur[i*2], y0=cur[i*2+1], x1=cur[j*2], y1=cur[j*2+1];
                out[k++] = (int)Math.round(0.75*x0 + 0.25*x1);
                out[k++] = (int)Math.round(0.75*y0 + 0.25*y1);
                out[k++] = (int)Math.round(0.25*x0 + 0.75*x1);
                out[k++] = (int)Math.round(0.25*y0 + 0.75*y1);
            }
            cur = out;
        }
        return cur;
    }
    private static int toU16(int v, int max) { if (max <= 1) return 0; double t = v / (double)(max - 1); if (t < 0) t = 0; if (t > 1) t = 1; return (int)Math.round(t * 65535.0); }
    private static double polygonArea(int[] pts) { int n=pts.length/2; if(n<3) return 0; double sum=0; for(int i=0;i<n;i++){ int j=(i+1)%n; sum += (double)pts[i*2]*pts[j*2+1] - (double)pts[j*2]*pts[i*2+1]; } return sum*0.5; }
    private static List<int[]> marchingSquares(boolean[] mask, int w, int h) {
        ArrayList<int[]> segments = new ArrayList<int[]>();
        for (int y=0; y<h; y++) for (int x=0; x<w; x++) {
            int tl = get(mask,w,h,x-1,y-1)?1:0; int tr = get(mask,w,h,x,y-1)?1:0; int br = get(mask,w,h,x,y)?1:0; int bl = get(mask,w,h,x-1,y)?1:0;
            int state = tl*8 + tr*4 + br*2 + bl*1; if (state == 0 || state == 15) continue;
            int Tx=2*x+1, Ty=2*y; int Rx=2*x+2, Ry=2*y+1; int Bx=2*x+1, By=2*y+2; int Lx=2*x, Ly=2*y+1;
            switch(state){
                case 1: addSeg(segments,Lx,Ly,Bx,By); break; case 2: addSeg(segments,Bx,By,Rx,Ry); break; case 3: addSeg(segments,Lx,Ly,Rx,Ry); break;
                case 4: addSeg(segments,Tx,Ty,Rx,Ry); break; case 5: if (centerOn(mask,w,h,x,y)) { addSeg(segments,Tx,Ty,Lx,Ly); addSeg(segments,Bx,By,Rx,Ry); } else { addSeg(segments,Tx,Ty,Rx,Ry); addSeg(segments,Lx,Ly,Bx,By); } break;
                case 6: addSeg(segments,Tx,Ty,Bx,By); break; case 7: addSeg(segments,Tx,Ty,Lx,Ly); break; case 8: addSeg(segments,Tx,Ty,Lx,Ly); break; case 9: addSeg(segments,Tx,Ty,Bx,By); break;
                case 10: if (centerOn(mask,w,h,x,y)) { addSeg(segments,Tx,Ty,Rx,Ry); addSeg(segments,Lx,Ly,Bx,By); } else { addSeg(segments,Tx,Ty,Lx,Ly); addSeg(segments,Bx,By,Rx,Ry); } break;
                case 11: addSeg(segments,Tx,Ty,Rx,Ry); break; case 12: addSeg(segments,Lx,Ly,Rx,Ry); break; case 13: addSeg(segments,Bx,By,Rx,Ry); break; case 14: addSeg(segments,Lx,Ly,Bx,By); break;
            }
        }
        List<int[]> loops = stitchSegments(segments); List<int[]> out = new ArrayList<int[]>();
        for (int[] loop : loops) { if (loop.length < 6) continue; int[] pts = new int[loop.length]; for(int i=0;i<loop.length;i+=2){ pts[i]=loop[i]/2; pts[i+1]=loop[i+1]/2; } out.add(pts); }
        return out;
    }
    private static boolean get(boolean[] mask,int w,int h,int x,int y){ if(x<0||y<0||x>=w||y>=h) return false; return mask[y*w+x]; }
    private static boolean centerOn(boolean[] mask,int w,int h,int x,int y){ int c=0; if(get(mask,w,h,x-1,y-1))c++; if(get(mask,w,h,x,y-1))c++; if(get(mask,w,h,x,y))c++; if(get(mask,w,h,x-1,y))c++; return c>=2; }
    private static void addSeg(List<int[]> segs,int x1,int y1,int x2,int y2){ segs.add(new int[]{x1,y1,x2,y2}); }
    private static List<int[]> stitchSegments(List<int[]> segments) {
        HashMap<Long, ArrayList<Integer>> map = new HashMap<Long, ArrayList<Integer>>();
        for (int i=0;i<segments.size();i++){ int[] s=segments.get(i); long k1=key(s[0],s[1]); long k2=key(s[2],s[3]); if(!map.containsKey(k1)) map.put(k1,new ArrayList<Integer>()); if(!map.containsKey(k2)) map.put(k2,new ArrayList<Integer>()); map.get(k1).add(i); map.get(k2).add(i); }
        boolean[] used = new boolean[segments.size()]; List<int[]> loops = new ArrayList<int[]>();
        for (int i=0;i<segments.size();i++){
            if(used[i]) continue; used[i]=true; int[] s=segments.get(i); ArrayList<Integer> pts = new ArrayList<Integer>(); pts.add(s[0]); pts.add(s[1]); pts.add(s[2]); pts.add(s[3]);
            boolean extended=true;
            while(extended){ extended=false; int cx=pts.get(pts.size()-2), cy=pts.get(pts.size()-1); int sx=pts.get(0), sy=pts.get(1); if (cx==sx && cy==sy && pts.size()>4) break; ArrayList<Integer> cand = map.get(key(cx,cy)); if (cand==null) break;
                for (int si : cand){ if(used[si]) continue; int[] ns=segments.get(si); int nx,ny; if(ns[0]==cx && ns[1]==cy){ nx=ns[2]; ny=ns[3]; } else if(ns[2]==cx && ns[3]==cy){ nx=ns[0]; ny=ns[1]; } else continue; used[si]=true; pts.add(nx); pts.add(ny); extended=true; break; } }
            if (pts.size()>=4) { int n=pts.size(); if (pts.get(n-2).equals(pts.get(0)) && pts.get(n-1).equals(pts.get(1))) { pts.remove(n-1); pts.remove(n-2); } }
            if (pts.size() >= 6) { int[] arr = new int[pts.size()]; for(int k=0;k<pts.size();k++) arr[k]=pts.get(k); loops.add(arr); }
        }
        return loops;
    }
    private static long key(int x,int y){ return (((long)x)&0xFFFFFFFFL)<<32 | (((long)y)&0xFFFFFFFFL); }
    private static int[] rdpSimplify(int[] pts, double eps) { int n = pts.length/2; if (n <= 3) return pts.clone(); boolean[] keep = new boolean[n]; keep[0]=true; keep[n-1]=true; rdpMark(pts,0,n-1,eps*eps,keep); int cnt=0; for(boolean b:keep) if(b) cnt++; if (cnt < 3) return pts.clone(); int[] out = new int[cnt*2]; int j=0; for(int i=0;i<n;i++) if(keep[i]){ out[j++]=pts[i*2]; out[j++]=pts[i*2+1]; } return out; }
    private static void rdpMark(int[] pts,int a,int b,double eps2,boolean[] keep){ double maxD=0; int idx=-1; double ax=pts[a*2], ay=pts[a*2+1], bx=pts[b*2], by=pts[b*2+1]; for(int i=a+1;i<b;i++){ double d=pointSegDist2(pts[i*2],pts[i*2+1],ax,ay,bx,by); if(d>maxD){maxD=d; idx=i;} } if (idx!=-1 && maxD > eps2) { keep[idx]=true; rdpMark(pts,a,idx,eps2,keep); rdpMark(pts,idx,b,eps2,keep); } }
    private static double pointSegDist2(double px,double py,double ax,double ay,double bx,double by){ double dx=bx-ax, dy=by-ay; double len2=dx*dx+dy*dy; double t = (len2==0)?0:(((px-ax)*dx + (py-ay)*dy)/len2); if(t<0)t=0; if(t>1)t=1; double cx=ax+t*dx, cy=ay+t*dy; double ex=px-cx, ey=py-cy; return ex*ex+ey*ey; }
    private static void computeBBox(LimgV2Layer layer) { int minX=65535,minY=65535,maxX=0,maxY=0; for (LimgV2Layer.Contour c : layer.contours) { for(int i=0;i<c.xs.length;i++){ int x=c.xs[i], y=c.ys[i]; if(x<minX)minX=x; if(y<minY)minY=y; if(x>maxX)maxX=x; if(y>maxY)maxY=y; } } if (minX>maxX) { minX=0;minY=0;maxX=65535;maxY=65535; } layer.minX=minX; layer.minY=minY; layer.maxX=maxX; layer.maxY=maxY; }
}
