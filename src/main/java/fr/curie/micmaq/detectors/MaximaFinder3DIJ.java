package fr.curie.micmaq.detectors;
import mcib3d.geom.Voxel3D;
import mcib3d.image3d.ImageHandler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.IntStream;
/**
 * 3D adaptation of ImageJ Find Maxima (ij.plugin.filter.MaximumFinder) for z-stacks, using 26-connectivity.
 * Algorithm (same as ImageJ):
 * - local maxima: voxels without any strictly higher neighbor (see ImageJ getSortedMaxPoints)
 * - prominence: maxima are processed from highest to lowest; a flood fill collects all connected voxels with value >= max-prominence.
 *   The maximum is rejected if the flood fill reaches a higher voxel or a region already processed by a higher maximum (see ImageJ analyseAndMarkMaxima).
 *   Each voxel becomes PROCESSED after its flood fill, so each voxel is explored only once.
 * - one point per maximum: the plateau voxel nearest to the plateau centroid.
 * Differences with ImageJ:
 * - sorting uses exact float values, so ImageJ sortingError handling is not needed
 * - the optional minimum threshold only removes candidate maxima; the image is not modified, so prominence is computed on original intensities
 * - zRatio (pixelDepth/pixelWidth) weights z distances when choosing the central voxel of a plateau and in the optional minimum distance filter
 * Sorted local maxima are cached: changing only the prominence (live preview) does not recompute them.
 */
public class MaximaFinder3DIJ {
    /** voxel flags used during flood fill */
    private static final byte LISTED=1, PROCESSED=2, EQUAL=4;
    private final int sx, sy, sz, sxy, size;
    private final float[] pixels;
    private float globalMin=Float.MAX_VALUE;
    /** neighbor offsets for 26-connectivity */
    private final int[] dirX=new int[26], dirY=new int[26], dirZ=new int[26], dirOffset=new int[26];
    private double prominence;
    private float minThreshold=Float.NEGATIVE_INFINITY;
    private double minDistance=0, zRatio=1;
    private boolean excludeOnEdges=false, strict=false;
    /** cached local maxima sorted by increasing intensity, each encoded as (sortKey(value)<<32 | voxel index); null = to compute */
    private long[] maxPoints=null;
    /**
     * @param image 3D image (intensities are copied, the image is not modified)
     * @param prominence minimal prominence ("noise tolerance" in ImageJ) for a maximum to be kept
     */
    public MaximaFinder3DIJ(ImageHandler image, double prominence) {
        this.sx=image.sizeX;
        this.sy=image.sizeY;
        this.sz=image.sizeZ;
        this.sxy=sx*sy;
        this.size=Math.multiplyExact(sxy,sz);
        this.prominence=Math.max(0,prominence);
        this.pixels=new float[size];
        for(int z=0,i=0;z<sz;z++) for(int y=0;y<sy;y++) for(int x=0;x<sx;x++,i++){
            float v=image.getPixel(x,y,z);
            pixels[i]=v;
            if(v<globalMin) globalMin=v;
        }
        int d=0;
        for(int dz=-1;dz<=1;dz++) for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++){
            if(dx==0 && dy==0 && dz==0) continue;
            dirX[d]=dx;
            dirY[d]=dy;
            dirZ[d]=dz;
            dirOffset[d]=dx+dy*sx+dz*sxy;
            d++;
        }
    }
    /** change prominence without recomputing local maxima (live preview) */
    public void setProminence(double prominence) {
        this.prominence=Math.max(0,prominence);
    }
    /** candidate maxima below this value are ignored; local maxima are recomputed only if the value changes */
    public void setMinThreshold(double minThreshold) {
        float t=(float)minThreshold;
        if(t!=this.minThreshold){
            this.minThreshold=t;
            maxPoints=null;
        }
    }
    /** ratio pixelDepth/pixelWidth, used for plateau center selection and minimum distance filter */
    public void setZRatio(double zRatio) {
        this.zRatio=(zRatio>0 && Double.isFinite(zRatio))?zRatio:1;
    }
    /** same options as ImageJ "Exclude edge maxima" and "Strict" (applied to edge condition only) */
    public void setExcludeOnEdges(boolean excludeOnEdges, boolean strict) {
        this.excludeOnEdges=excludeOnEdges;
        this.strict=strict;
        maxPoints=null;
    }
    /** optional post-filter: removes maxima closer than distance (in XY pixels, z scaled by zRatio) to a higher kept maximum */
    public void setMinimumDistance(double distanceXYPixels) {
        this.minDistance=Math.max(0,distanceXYPixels);
    }
    /** @return maxima as Voxel3D (x,y,z in voxels, value = intensity), sorted from highest to lowest intensity */
    public ArrayList<Voxel3D> getListPeaks() {
        if(maxPoints==null) maxPoints=computeSortedMaxPoints();
        ArrayList<Voxel3D> peaks=analyseAndMarkMaxima(new byte[size],maxPoints);
        return minDistance>0?filterByDistance(peaks):peaks;
    }
    private boolean isEdge(int x, int y, int z) {
        return x==0 || x==sx-1 || y==0 || y==sy-1 || z==0 || z==sz-1;
    }
    private boolean isWithin(int x, int y, int z, int d) {
        int nx=x+dirX[d], ny=y+dirY[d], nz=z+dirZ[d];
        return nx>=0 && nx<sx && ny>=0 && ny<sy && nz>=0 && nz<sz;
    }
    /** int key preserving float ordering (including negative values) for sorting */
    private static int sortKey(float v) {
        int bits=Float.floatToIntBits(v);
        return bits>=0?bits:bits^0x7fffffff;
    }
    /** finds all local maxima (parallel over z planes) and sorts them by increasing intensity */
    private long[] computeSortedMaxPoints() {
        byte[] mark=new byte[size];
        int[] counts=new int[sz];
        IntStream.range(0,sz).parallel().forEach(z->counts[z]=markLocalMaxima(z,mark));
        int nMax=0;
        for(int c:counts) nMax+=c;
        long[] points=new long[nMax];
        int iMax=0;
        for(int i=0;i<size;i++) if(mark[i]!=0) points[iMax++]=((long)sortKey(pixels[i])<<32)|i;
        Arrays.parallelSort(points);
        return points;
    }
    /** marks local maxima of plane z (each thread writes only in its own plane) and returns their number */
    private int markLocalMaxima(int z, byte[] mark) {
        int n=0;
        for(int y=0,i=z*sxy;y<sy;y++) for(int x=0;x<sx;x++,i++){
            float v=pixels[i];
            if(v<minThreshold || v==globalMin || Float.isNaN(v)) continue;
            boolean edge=isEdge(x,y,z);
            if(excludeOnEdges && edge) continue;
            boolean isMax=true;
            for(int d=0;d<26;d++){
                if((!edge || isWithin(x,y,z,d)) && pixels[i+dirOffset[d]]>v){
                    isMax=false;
                    break;
                }
            }
            if(isMax){
                mark[i]=1;
                n++;
            }
        }
        return n;
    }
    /**
     * prominence analysis, adapted from ImageJ analyseAndMarkMaxima
     * @param types flag array (all zero at start)
     * @param maxPoints local maxima sorted by increasing intensity
     */
    private ArrayList<Voxel3D> analyseAndMarkMaxima(byte[] types, long[] maxPoints) {
        ArrayList<Voxel3D> result=new ArrayList<>();
        int[] pList=new int[size];
        float tolerance=(float)prominence;
        for(int iMax=maxPoints.length-1;iMax>=0;iMax--){
            int offset0=(int)maxPoints[iMax];
            if((types[offset0]&PROCESSED)!=0) continue;
            float v0=pixels[offset0];
            float vMin=v0-tolerance;
            int z0=offset0/sxy, r0=offset0-z0*sxy, y0=r0/sx, x0=r0-y0*sx;
            pList[0]=offset0;
            types[offset0]|=(EQUAL|LISTED);
            int listLen=1;
            int listI=0;
            boolean maxPossible=true;
            double xEqual=x0, yEqual=y0, zEqual=z0;
            int nEqual=1;
            //flood fill of voxels >= v0-prominence connected to the maximum
            do{
                int offset=pList[listI];
                int z=offset/sxy, r=offset-z*sxy, y=r/sx, x=r-y*sx;
                boolean isInner=x>0 && x<sx-1 && y>0 && y<sy-1 && z>0 && z<sz-1;
                for(int d=0;d<26;d++){
                    if(!isInner && !isWithin(x,y,z,d)) continue;
                    int offset2=offset+dirOffset[d];
                    byte t=types[offset2];
                    if((t&LISTED)!=0) continue;
                    if((t&PROCESSED)!=0){ //region of a higher maximum reached
                        maxPossible=false;
                        break;
                    }
                    float v2=pixels[offset2];
                    if(v2>v0){ //higher voxel reached
                        maxPossible=false;
                        break;
                    }else if(v2>=vMin){
                        pList[listLen++]=offset2;
                        types[offset2]=(byte)(t|LISTED);
                        int x2=x+dirX[d], y2=y+dirY[d], z2=z+dirZ[d];
                        if(excludeOnEdges && isEdge(x2,y2,z2) && (strict || v2>=v0)){
                            maxPossible=false;
                            break;
                        }
                        if(v2==v0){ //plateau voxel
                            types[offset2]|=EQUAL;
                            xEqual+=x2;
                            yEqual+=y2;
                            zEqual+=z2;
                            nEqual++;
                        }
                    }
                }
                listI++;
            }while(listI<listLen);
            //mark explored voxels as processed and find plateau voxel nearest to plateau centroid
            int resetMask=~(maxPossible?LISTED:(LISTED|EQUAL));
            xEqual/=nEqual;
            yEqual/=nEqual;
            zEqual/=nEqual;
            double minDist2=1e20;
            int nearestI=0;
            for(listI=0;listI<listLen;listI++){
                int offset=pList[listI];
                types[offset]&=resetMask;
                types[offset]|=PROCESSED;
                if(maxPossible && (types[offset]&EQUAL)!=0){
                    int z=offset/sxy, r=offset-z*sxy, y=r/sx, x=r-y*sx;
                    double dx=xEqual-x, dy=yEqual-y, dz=(zEqual-z)*zRatio;
                    double dist2=dx*dx+dy*dy+dz*dz;
                    if(dist2<minDist2){
                        minDist2=dist2;
                        nearestI=listI;
                    }
                }
            }
            if(maxPossible){
                int offset=pList[nearestI];
                int z=offset/sxy, r=offset-z*sxy, y=r/sx, x=r-y*sx;
                result.add(new Voxel3D(x,y,z,pixels[offset]));
            }
        }
        return result;
    }
    /** keeps maxima (highest first) not closer than minDistance (XY pixels, z scaled by zRatio) to an already kept maximum */
    private ArrayList<Voxel3D> filterByDistance(ArrayList<Voxel3D> peaks) {
        ArrayList<Voxel3D> kept=new ArrayList<>();
        double limit=minDistance*minDistance;
        for(Voxel3D p:peaks){
            boolean tooClose=false;
            for(Voxel3D q:kept){
                double dx=p.getX()-q.getX(), dy=p.getY()-q.getY(), dz=(p.getZ()-q.getZ())*zRatio;
                if(dx*dx+dy*dy+dz*dz<limit){
                    tooClose=true;
                    break;
                }
            }
            if(!tooClose) kept.add(p);
        }
        return kept;
    }
}