package bench105;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import it.unimi.dsi.fastutil.longs.*;
import org.texboobcat.tessellate.region.*;

public final class Corridor {
    public interface Chunks { LongSet bridge$ticking(); }
    private static final boolean HOLD=Boolean.getBoolean("bench166.hold");
    private static final int RELEASE=1270, N=1520;
    static final Cell[][] cells={new Cell[N],new Cell[N]};
    static final class Cell {
        volatile long begin,finish,chunks,be,thread;
        int entities,tickers;
    }
    static final int[] active=new int[N],owners=new int[N],same=new int[N],exact=new int[N];
    static final long[] topology=new long[N],group=new long[N],update=new long[N];
    static final List<LongSet> identities=new ArrayList<>();
    static final Map<Integer,List<Integer>> bySize=new HashMap<>();
    static long left,right;
    static int held,released;
    static Regionizer graph;
    static volatile Region first,second;
    static volatile int step=-1;
    static { for(var row:cells)Arrays.setAll(row,i->new Cell()); }
    static void observe(Probe p,ServerLevel level,int n){
        var index=RegionTracker.index(level);
        graph=index.regionizer();
        int shift=graph.sectionShift();
        var a=p.sites[3];var b=p.sites[4];
        left=RegionSectionPos.fromChunk(a.x,a.z,shift);
        right=RegionSectionPos.fromChunk(b.x,b.z,shift);
        first=graph.regionForSection(left);
        second=graph.regionForSection(right);
        Probe.check(first!=null && second!=null,"anchor unavailable");
        LongSet data=((Chunks)(Object)index).bridge$ticking();
        active[n]=data.size();
        if(n==0 || updateNeeded(n,index)){
            var bucket=bySize.computeIfAbsent(active[n],k->new ArrayList<>());
            int id=-1;
            for(int old:bucket)if(identities.get(old).equals(data)){id=old;break;}
            if(id<0){
                id=identities.size();bucket.add(id);identities.add(new LongOpenHashSet(data));
            }
            exact[n]=id;
        }else exact[n]=exact[n-1];
        owners[n]=graph.regionCount();
        same[n]=first==second?1:0;
        topology[n]=index.topologyVersion();
        group[n]=index.lastBlockEntityGroupNanos();
        update[n]=index.lastUpdateNanos();
        step=n;
    }
    static boolean updateNeeded(int n,LevelRegionIndex index){
        return active[n]!=active[n-1] || topology[n-1]!=index.topologyVersion() || !identities.get(exact[n-1]).equals(((Chunks)(Object)index).bridge$ticking());
    }
    private static Cell select(Region r){
        int n=step;
        if(n<0 || n>=N)return null;
        int i=r==first?0:r==second?1:-1;
        return i<0?null:cells[i][n];
    }
    public static void begin(Region r,RegionTickState state,int count){
        Cell c=select(r);
        if(c==null)return;
        c.entities=state.entityCount(); c.tickers=count;
        c.thread=Thread.currentThread().threadId();c.begin=System.nanoTime();
    }
    public static void chunks(Region r,long ns){
        Cell c=select(r);
        if(c!=null)c.chunks=ns;
    }
    public static void finish(Region r){
        Cell c=select(r);
        if(c!=null){c.finish=System.nanoTime();c.be=r.lastBlockEntityNanos();}
    }
    // Only join two components that have just separated. Never split a connected component.
    public static List<LongSet> retain(Regionizer g,List<LongSet> parts){
        if(!HOLD || graph!=g || step<740 || step>=RELEASE || parts.size()<2)return parts;
        LongSet l=null,r=null;
        for(var s:parts){if(s.contains(left))l=s;if(s.contains(right))r=s;}
        if(l==null || r==null || l==r)return parts;
        var merged=new LongOpenHashSet(l); merged.addAll(r);
        var result=new ArrayList<>(parts);
        result.set(result.indexOf(l),merged);result.remove(r);
        held++;
        return result;
    }
    public static boolean due(Regionizer g){
        return g==graph && held>0 && released==0 && step>=RELEASE && !RegionWorkers.anyTaskInFlight();
    }
    public static Region release(Regionizer g){
        if(!due(g))return null;
        var owner=g.regionForSection(left);
        Probe.check(Thread.currentThread()==Probe.serverThread,"not at topology boundary");
        released=step;
        return owner==g.regionForSection(right)?owner:null;
    }
    static void save(){
        step=-1;
        Probe.check(!HOLD || (held>0 && released>=RELEASE && released<1380),"split not released");
        System.out.println("[corridor] holds="+held+" release="+released+" sets="+identities.size());
        // Keep only opaque set equality and hash in the exported trace.
        long[] hashes=new long[identities.size()];
        for(int i=0;i<hashes.length;i++){
            long[] data=identities.get(i).toLongArray();
            Arrays.sort(data);
            long h=17;
            for(long v:data)h=h*1000003+v;
            hashes[i]=h;
        }
        var out=new StringBuilder("step,active,owners,joined,set,tag,version,group,update");
        for(int i=0;i<2;i++)for(var key:new String[]{"begin","end","chunks","be","thread","entities","tickers"})out.append(',').append(key).append(i);
        out.append('\n');
        for(int n=0;n<N;n++){
            out.append(n).append(',').append(active[n]).append(',').append(owners[n]).append(',').append(same[n]).append(',').append(exact[n]).append(',').append(hashes[exact[n]]).append(',').append(topology[n]).append(',').append(group[n]).append(',').append(update[n]);
            for(int i=0;i<2;i++){
                var v=cells[i][n];
                out.append(',').append(v.begin).append(',').append(v.finish).append(',').append(v.chunks).append(',').append(v.be).append(',').append(v.thread).append(',').append(v.entities).append(',').append(v.tickers);
            }
            out.append('\n');
        }
        try{Files.writeString(Path.of("bridge.csv"),out);}catch(Exception e){throw new IllegalStateException(e);}
    }
}
