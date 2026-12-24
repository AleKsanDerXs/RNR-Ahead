package dev.rnr.ahead;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Comparator;
import java.util.ArrayList;

/** Overworld only. The graph outlives chunk unloads, but never stores live chunks or machines. */
public final class FactoryMemory {
    private static final int SOURCES=2048, PER_SOURCE=4, MAX_AGE=36000, WINDOW=400;
    private static volatile FactoryMemory active;
    private final MinecraftServer server;
    private final Long2ObjectLinkedOpenHashMap<ArrayList<Edge>> graph=new Long2ObjectLinkedOpenHashMap<>();
    private BlockEntity source;
    private boolean failed;
    private long waits, waitNs, learned, submitted, early, late, stale, evicted;

    static final class Edge {
        final BlockPos origin;
        final Block block;
        final long target;
        int observed, requested;
        long worstNs;
        boolean outstanding;
        Edge(BlockEntity be,long target,int now,long ns){
            origin=be.getBlockPos().immutable();
            block=be.getBlockState().getBlock();
            this.target=target;
            observed=now;
            worstNs=ns;
        }
    }

    FactoryMemory(MinecraftServer server){
        this.server=server;
        active=this;
    }

    public static FactoryMemory current(){
        var m=active;
        return m!=null && m.server.isSameThread()?m:null;
    }

    public BlockEntity swap(BlockEntity be){
        var previous=source;
        source=be;
        return previous;
    }

    public boolean tracking(){return source!=null;}
    boolean failed(){return failed;}

    // Called only on the server thread. Nested work executed by managedBlock has no outer owner.
    public void read(ServerChunkCache cache,BlockEntity be,int x,int z,long elapsed,boolean wasReady){
        try{
            record(cache,be,x,z,elapsed,wasReady);
        }catch(RuntimeException failure){
            failed=true;
            active=null;
            LogUtils.getLogger().error("RNR Ahead stopped learning factory dependencies",failure);
        }
    }

    private void record(ServerChunkCache cache,BlockEntity be,int x,int z,long elapsed,boolean wasReady){
        if(wasReady && graph.isEmpty())return;
        if(cache!=server.overworld().getChunkSource() || be.getLevel()!=server.overworld() || be.isRemoved())return;
        var p=be.getBlockPos();
        int sx=p.getX()>>4, sz=p.getZ()>>4;
        if((x==sx && z==sz) || Math.abs((long)sx-x)>2 || Math.abs((long)sz-z)>2)return;
        long from=ChunkPos.asLong(sx,sz), to=ChunkPos.asLong(x,z);
        int now=server.getTickCount();
        var list=graph.get(from);
        Edge found=null;
        if(list!=null){
            for(int i=0;i<list.size();i++){
                Edge e=list.get(i);
                if(e.target==to && e.origin.equals(p) && e.block==be.getBlockState().getBlock()){
                    found=e;
                    if(e.outstanding){
                        e.outstanding=false;
                        if(now-e.requested<=WINDOW){
                            if(wasReady)early++;else late++;
                            e.observed=now;
                        }
                    }
                    break;
                }
            }
        }
        if(wasReady || elapsed<1_000_000L)return;
        waits++;
        waitNs+=elapsed;
        if(list==null){
            if(graph.size()>=SOURCES){graph.removeFirst();evicted++;}
            graph.put(from,list=new ArrayList<>(PER_SOURCE));
        }else graph.getAndMoveToLast(from);
        if(found!=null){
            found.observed=now;
            found.worstNs=Math.max(found.worstNs,elapsed);
            return;
        }
        if(list.size()>=PER_SOURCE){
            int oldest=0;
            for(int i=1;i<list.size();i++)
                if(now-list.get(i).observed>now-list.get(oldest).observed)oldest=i;
            list.remove(oldest);
            evicted++;
        }
        list.add(new Edge(be,to,now,elapsed));
        learned++;
    }

    /** Look only at newly approached sources. Never react to a prefetch by starting a chain. */
    void approach(ArrayList<Edge> queue,ChunkPos here,int radius,int now,int oldX,int oldZ,boolean reset){
        if(reset)queue.clear();
        else queue.removeIf(e->Math.abs((e.origin.getX()>>4)-here.x)>radius+1 || Math.abs((e.origin.getZ()>>4)-here.z)>radius+1);
        if(graph.isEmpty())return;
        int reach=radius+1;
        for(int x=here.x-reach;x<=here.x+reach;x++)for(int z=here.z-reach;z<=here.z+reach;z++){
            if(!reset && Math.abs(x-oldX)<=reach && Math.abs(z-oldZ)<=reach)continue;
            long key=ChunkPos.asLong(x,z);
            var edges=graph.get(key);
            if(edges==null)continue;
            for(int i=edges.size()-1;i>=0;i--){
                Edge e=edges.get(i);
                if(now-e.observed>MAX_AGE){edges.remove(i);stale++;continue;}
                if(e.outstanding && now-e.requested<=WINDOW)continue;
                if(queue.size()==8){
                    var weakest=queue.get(0);
                    for(int j=1;j<8;j++)if(queue.get(j).worstNs<weakest.worstNs)weakest=queue.get(j);
                    if(weakest.worstNs>=e.worstNs)continue;
                    queue.remove(weakest);
                }
                queue.add(e);
            }
            if(edges.isEmpty())graph.remove(key);
        }
        if(queue.size()>1)queue.sort(Comparator.comparingLong(e->e.worstNs));
    }

    boolean valid(Edge e,ServerChunkCache cache,int now){
        long key=ChunkPos.asLong(e.origin);
        var edges=graph.get(key);
        if(edges==null || !edges.contains(e) || (e.outstanding && now-e.requested<=WINDOW))return false;
        var chunk=cache.getChunkNow(e.origin.getX()>>4,e.origin.getZ()>>4);
        if(now-e.observed>MAX_AGE || (chunk!=null && !chunk.getBlockState(e.origin).is(e.block))){
            edges.remove(e);
            if(edges.isEmpty())graph.remove(key);
            stale++;
            return false;
        }
        return true;
    }

    void request(Edge e,int now){
        e.outstanding=true;
        e.requested=now;
        submitted++;
    }

    void close(){
        active=null;
        source=null;
        graph.clear();
        LogUtils.getLogger().info("RNR Ahead factory waits={} waitNs={} learned={} submitted={} readyAtRead={} lateAtRead={} stale={} evicted={}",
                waits,waitNs,learned,submitted,early,late,stale,evicted);
    }
}
