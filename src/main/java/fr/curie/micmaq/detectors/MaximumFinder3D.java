package fr.curie.micmaq.detectors;
import ij.IJ;
import mcib3d.geom.Voxel3D;
import mcib3d.image3d.ImageHandler;

import java.util.*;

public class MaximumFinder3D {
    private float globalMaximum = Float.NEGATIVE_INFINITY;
    private final ImageHandler image;
    private final float prominence;
    private final int sx, sy, sz, size;
    private final float[] pixels;
    private final int[] visited;
    private int stamp = 0;
    private double minDistance = 0;
    private double pixelWidth = 1;
    private double pixelDepth = 1;
    private int[] queue;
    private int[] parent;
    private byte[] rank;
    private boolean[] active;
    private int[] componentPeak;
    private int[] componentHead;
    private int[] componentTail;
    private int[] nextPeak;
    private float[] peakDeathLevel;
    private ArrayList<Peak> candidatesUF;


    private static class Peak {
        int index;
        float value;
        Peak(int index, float value) {
            this.index = index;
            this.value = value;
        }
    }
    public MaximumFinder3D(ImageHandler image, float prominence) {
        this.image = image;
        this.prominence = Math.max(0, prominence);
        this.sx = image.sizeX;
        this.sy = image.sizeY;
        this.sz = image.sizeZ;
        this.size = Math.multiplyExact(Math.multiplyExact(sx, sy), sz);
        this.pixels = new float[size];
        this.visited = new int[size];
        for(int z=0;z<sz;z++){
            for(int y=0;y<sy;y++){
                for(int x=0;x<sx;x++){
                    float value = image.getPixel(x,y,z);
                    pixels[index(x,y,z)] = value;
                    if(Float.isFinite(value) && value > globalMaximum) globalMaximum = value;
                }
            }
        }
    }
    public void setMinimumDistance(double distance, double pixelWidth, double pixelDepth) {
        this.minDistance = Math.max(0,distance);
        this.pixelWidth = pixelWidth > 0 ? pixelWidth : 1;
        this.pixelDepth = pixelDepth > 0 ? pixelDepth : 1;
    }
    private int index(int x,int y,int z) {
        return x + sx*(y + sy*z);
    }
    private int x(int index) {
        return index%sx;
    }
    private int y(int index) {
        return (index/sx)%sy;
    }
    private int z(int index) {
        return index/(sx*sy);
    }
    private int nextStamp() {
        if(stamp == Integer.MAX_VALUE){
            Arrays.fill(visited,0);
            stamp = 0;
        }
        return ++stamp;
    }
    private boolean valid(float value) {
        return Float.isFinite(value) && value > 0;
    }

    private ArrayList<Peak> findLocalMaxima(){
        ArrayList<Peak> peaks = new ArrayList<>();
        boolean[] processed = new boolean[size];
        int[] queue = new int[size];
        for(int p=0;p<size;p++){
            if(processed[p] || !valid(pixels[p])) continue;
            float value = pixels[p];
            boolean maximum = true;
            int head = 0;
            int tail = 0;
            double sumX = 0;
            double sumY = 0;
            double sumZ = 0;
            processed[p] = true;
            queue[tail++] = p;
            while(head<tail){
                int current = queue[head++];
                int cx = x(current);
                int cy = y(current);
                int cz = z(current);
                sumX += cx;
                sumY += cy;
                sumZ += cz;
                for(int dz=-1;dz<=1;dz++){
                    int nz = cz+dz;
                    if(nz<0 || nz>=sz) continue;
                    for(int dy=-1;dy<=1;dy++){
                        int ny = cy+dy;
                        if(ny<0 || ny>=sy) continue;
                        for(int dx=-1;dx<=1;dx++){
                            int nx = cx+dx;
                            if(nx<0 || nx>=sx || (dx==0 && dy==0 && dz==0)) continue;
                            int neighbor = index(nx,ny,nz);
                            float neighborValue = pixels[neighbor];
                            if(neighborValue>value) maximum = false;
                            if(neighborValue==value && !processed[neighbor]){
                                processed[neighbor] = true;
                                queue[tail++] = neighbor;
                            }
                        }
                    }
                }
            }
            if(!maximum) continue;
            double centerX = sumX/tail;
            double centerY = sumY/tail;
            double centerZ = sumZ/tail;
            int representative = p;
            double bestDistance = Double.POSITIVE_INFINITY;
            for(int i=0;i<tail;i++){
                int voxel = queue[i];
                double dx = x(voxel)-centerX;
                double dy = y(voxel)-centerY;
                double dz = z(voxel)-centerZ;
                double distance = dx*dx+dy*dy+dz*dz;
                if(distance<bestDistance){
                    bestDistance = distance;
                    representative = voxel;
                }
            }
            peaks.add(new Peak(representative,value));
        }
        peaks.sort(Comparator.comparingDouble((Peak p)->p.value).reversed());
        return peaks;
    }

    private ArrayList<Peak> findLocalMaximaLegacy() {
        ArrayList<Peak> peaks = new ArrayList<>();
        boolean[] processed = new boolean[size];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        ArrayList<Integer> plateau = new ArrayList<>();
        for(int p=0;p<size;p++){
            if(processed[p] || !valid(pixels[p])) continue;
            float value = pixels[p];
            boolean maximum = true;
            processed[p] = true;
            queue.add(p);
            plateau.clear();
            double sumX = 0;
            double sumY = 0;
            double sumZ = 0;
            while(!queue.isEmpty()){
                int current = queue.removeFirst();
                int cx = x(current);
                int cy = y(current);
                int cz = z(current);
                plateau.add(current);
                sumX += cx;
                sumY += cy;
                sumZ += cz;
                for(int dz=-1;dz<=1;dz++){
                    int nz = cz+dz;
                    if(nz<0 || nz>=sz) continue;
                    for(int dy=-1;dy<=1;dy++){
                        int ny = cy+dy;
                        if(ny<0 || ny>=sy) continue;
                        for(int dx=-1;dx<=1;dx++){
                            int nx = cx+dx;
                            if(nx<0 || nx>=sx || (dx==0 && dy==0 && dz==0)) continue;
                            int neighbor = index(nx,ny,nz);
                            float neighborValue = pixels[neighbor];
                            if(neighborValue>value) maximum = false;
                            if(neighborValue==value && !processed[neighbor]){
                                processed[neighbor] = true;
                                queue.add(neighbor);
                            }
                        }
                    }
                }
            }
            if(maximum){
                double centerX = sumX/plateau.size();
                double centerY = sumY/plateau.size();
                double centerZ = sumZ/plateau.size();
                int representative = p;
                double bestDistance = Double.POSITIVE_INFINITY;
                for(int voxel : plateau){
                    double dx = x(voxel)-centerX;
                    double dy = y(voxel)-centerY;
                    double dz = z(voxel)-centerZ;
                    double distance = dx*dx+dy*dy+dz*dz;
                    if(distance<bestDistance){
                        bestDistance = distance;
                        representative = voxel;
                    }
                }
                peaks.add(new Peak(representative,value));
            }
        }
        peaks.sort(Comparator.comparingDouble((Peak p)->p.value).reversed());
        return peaks;
    }


    private void initUnionFind(ArrayList<Peak> candidates) {
        parent = new int[size];
        rank = new byte[size];
        componentHead = new int[size];
        componentTail = new int[size];
        Arrays.fill(parent,-1);
        Arrays.fill(componentHead,-1);
        Arrays.fill(componentTail,-1);
        candidatesUF = candidates;
        nextPeak = new int[candidates.size()];
        peakDeathLevel = new float[candidates.size()];
        Arrays.fill(nextPeak,-1);
        Arrays.fill(peakDeathLevel,Float.NEGATIVE_INFINITY);
    }
    private int findRoot(int p) {
        int root = p;
        while(parent[root]!=root) root=parent[root];
        while(parent[p]!=root){
            int next = parent[p];
            parent[p] = root;
            p = next;
        }
        return root;
    }
    private void killPeaks(int head,float level) {
        while(head>=0){
            peakDeathLevel[head] = level;
            head = nextPeak[head];
        }
    }
    private int union(int a,int b,float level) {
        int ra = findRoot(a);
        int rb = findRoot(b);
        if(ra==rb) return ra;
        int ha = componentHead[ra];
        int hb = componentHead[rb];
        float va = ha>=0 ? candidatesUF.get(ha).value : Float.NEGATIVE_INFINITY;
        float vb = hb>=0 ? candidatesUF.get(hb).value : Float.NEGATIVE_INFINITY;
        int survivingHead;
        int survivingTail;
        if(va>vb){
            killPeaks(hb,level);
            survivingHead = ha;
            survivingTail = componentTail[ra];
        }else if(vb>va){
            killPeaks(ha,level);
            survivingHead = hb;
            survivingTail = componentTail[rb];
        }else if(ha<0){
            survivingHead = hb;
            survivingTail = componentTail[rb];
        }else if(hb<0){
            survivingHead = ha;
            survivingTail = componentTail[ra];
        }else{
            nextPeak[componentTail[ra]] = hb;
            survivingHead = ha;
            survivingTail = componentTail[rb];
        }
        if(rank[ra]<rank[rb]){
            parent[ra] = rb;
            componentHead[rb] = survivingHead;
            componentTail[rb] = survivingTail;
            return rb;
        }
        parent[rb] = ra;
        componentHead[ra] = survivingHead;
        componentTail[ra] = survivingTail;
        if(rank[ra]==rank[rb]) rank[ra]++;
        return ra;
    }
    private long[] getSortedActiveVoxels() {
        int count = 0;
        for(int i=0;i<size;i++) if(valid(pixels[i])) count++;
        long[] sorted = new long[count];
        int pos = 0;
        for(int i=0;i<size;i++){
            if(!valid(pixels[i])) continue;
            long intensity = Float.floatToRawIntBits(pixels[i]) & 0xffffffffL;
            sorted[pos++] = (intensity<<32) | (i & 0xffffffffL);
        }
        Arrays.sort(sorted);
        return sorted;
    }
    private void computeProminenceUnionFind(ArrayList<Peak> candidates) {
        initUnionFind(candidates);
        HashMap<Integer,Integer> peakByVoxel = new HashMap<>();
        for(int i=0;i<candidates.size();i++) peakByVoxel.put(candidates.get(i).index,i);

        float minPeak = Float.POSITIVE_INFINITY;
        for(Peak peak:candidates) minPeak = Math.min(minPeak,peak.value);
        IJ.log("UnionFind min peak=" + minPeak + " prominence=" + prominence + " minimum useful level=" + (minPeak-prominence));

        long t0 = System.nanoTime();
        long[] sorted = getSortedActiveVoxels();
        long t1 = System.nanoTime();
        IJ.log("UnionFind sorting: " + (t1-t0)/1e6 + " ms, active voxels=" + sorted.length);

        int end = sorted.length;
        while(end>0){
            int start = end-1;
            int bits = (int)(sorted[start]>>>32);
            while(start>0 && (int)(sorted[start-1]>>>32)==bits) start--;
            float level = Float.intBitsToFloat(bits);
            for(int i=start;i<end;i++){
                int p = (int)sorted[i];
                parent[p] = p;
                Integer peakID = peakByVoxel.get(p);
                if(peakID!=null){
                    componentHead[p] = peakID;
                    componentTail[p] = peakID;
                }
            }
            for(int i=start;i<end;i++){
                int p = (int)sorted[i];
                int cx = x(p);
                int cy = y(p);
                int cz = z(p);
                for(int dz=-1;dz<=1;dz++){
                    int nz = cz+dz;
                    if(nz<0 || nz>=sz) continue;
                    for(int dy=-1;dy<=1;dy++){
                        int ny = cy+dy;
                        if(ny<0 || ny>=sy) continue;
                        for(int dx=-1;dx<=1;dx++){
                            int nx = cx+dx;
                            if(nx<0 || nx>=sx || (dx==0 && dy==0 && dz==0)) continue;
                            int neighbor = index(nx,ny,nz);
                            if(parent[neighbor]>=0) union(p,neighbor,level);
                        }
                    }
                }
            }
            end = start;
        }
        IJ.log("UnionFind components: " + (System.nanoTime()-t1)/1e6 + " ms");
    }




    private boolean hasHigherConnection(Peak peak) {
        float threshold = peak.value-prominence;
        int currentStamp = nextStamp();
        if(queue == null) queue = new int[size];
        int head = 0;
        int tail = 0;
        queue[tail++] = peak.index;
        visited[peak.index] = currentStamp;
        while(head < tail){
            int current = queue[head++];
            int cx = x(current);
            int cy = y(current);
            int cz = z(current);
            for(int dz=-1;dz<=1;dz++){
                int nz = cz+dz;
                if(nz<0 || nz>=sz) continue;
                for(int dy=-1;dy<=1;dy++){
                    int ny = cy+dy;
                    if(ny<0 || ny>=sy) continue;
                    for(int dx=-1;dx<=1;dx++){
                        int nx = cx+dx;
                        if(nx<0 || nx>=sx || (dx==0 && dy==0 && dz==0)) continue;
                        int neighbor = index(nx,ny,nz);
                        if(visited[neighbor]==currentStamp) continue;
                        float value = pixels[neighbor];
                        if(!valid(value) || value<threshold) continue;
                        if(value>peak.value) return true;
                        visited[neighbor] = currentStamp;
                        queue[tail++] = neighbor;
                    }
                }
            }
        }
        return false;
    }
    private boolean tooClose(Peak candidate, ArrayList<Peak> accepted) {
        if(minDistance<=0) return false;
        double limit = minDistance*minDistance;
        for(Peak peak:accepted){
            double dx = (x(candidate.index)-x(peak.index))*pixelWidth;
            double dy = (y(candidate.index)-y(peak.index))*pixelWidth;
            double dz = (z(candidate.index)-z(peak.index))*pixelDepth;
            if(dx*dx+dy*dy+dz*dz<limit) return true;
        }
        return false;
    }

    private int[] getActiveVoxelIndices() {
        int count = 0;
        for(int i=0;i<size;i++){
            if(valid(pixels[i])) count++;
        }
        int[] indices = new int[count];
        int pos = 0;
        for(int i=0;i<size;i++){
            if(valid(pixels[i])) indices[pos++] = i;
        }
        return indices;
    }


    private void initUnionFind() {
        parent = new int[size];
        rank = new byte[size];
        active = new boolean[size];
        componentPeak = new int[size];
        Arrays.fill(parent,-1);
        Arrays.fill(componentPeak,-1);
    }


    private int union(int a,int b) {
        int ra = findRoot(a);
        int rb = findRoot(b);
        if(ra==rb) return ra;
        int peakA = componentPeak[ra];
        int peakB = componentPeak[rb];
        int dominant = peakA;
        if(peakA<0 || (peakB>=0 && pixels[peakB]>pixels[peakA])) dominant = peakB;
        if(rank[ra]<rank[rb]){
            parent[ra]=rb;
            componentPeak[rb]=dominant;
            return rb;
        }
        parent[rb]=ra;
        componentPeak[ra]=dominant;
        if(rank[ra]==rank[rb]) rank[ra]++;
        return ra;
    }

    private void buildUnionFind() {
        initUnionFind();
        long[] sorted = getSortedActiveVoxels();
        for(int i=sorted.length-1;i>=0;i--){
            int p = (int)sorted[i];
            active[p] = true;
            parent[p] = p;
            componentPeak[p] = p;
            int cx = x(p);
            int cy = y(p);
            int cz = z(p);
            for(int dz=-1;dz<=1;dz++){
                int nz = cz+dz;
                if(nz<0 || nz>=sz) continue;
                for(int dy=-1;dy<=1;dy++){
                    int ny = cy+dy;
                    if(ny<0 || ny>=sy) continue;
                    for(int dx=-1;dx<=1;dx++){
                        int nx = cx+dx;
                        if(nx<0 || nx>=sx || (dx==0 && dy==0 && dz==0)) continue;
                        int neighbor = index(nx,ny,nz);
                        if(active[neighbor]) union(p,neighbor);
                    }
                }
            }
        }
    }

    public ArrayList<Voxel3D> getListPeaks() {
        ArrayList<Peak> candidates = findLocalMaxima();
        computeProminenceUnionFind(candidates);
        ArrayList<Peak> accepted = new ArrayList<>();
        ArrayList<Voxel3D> result = new ArrayList<>();
        for(int i=0;i<candidates.size();i++){
            Peak peak = candidates.get(i);
            float deathLevel = peakDeathLevel[i];
            if(deathLevel!=Float.NEGATIVE_INFINITY && peak.value-(double)deathLevel<=prominence) continue;
            if(tooClose(peak,accepted)) continue;
            accepted.add(peak);
            result.add(new Voxel3D(x(peak.index),y(peak.index),z(peak.index),peak.value));
        }
        return result;
    }
}