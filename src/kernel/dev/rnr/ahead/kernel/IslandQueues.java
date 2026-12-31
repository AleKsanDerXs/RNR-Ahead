package dev.rnr.ahead.kernel;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

/** Experimental admission for a stable native queue or its contiguous tail. Coordinator only. */
final class IslandQueues {
    static final boolean PILOT=Boolean.getBoolean("rnr.regions.queuePilot");
    static final boolean ENABLED=PILOT || Boolean.getBoolean("rnr.regions.observeQueues");
    private static final boolean SPLIT=PILOT && Boolean.getBoolean("rnr.regions.queueSplit");
    private static final int MIN=512;
    private static final ThreadLocal<Trace> watching=new ThreadLocal<>();
    private static boolean watch=true,move;
    private static Object generation=new Object();
    private static long sampled,blocked,ready,transfers,changes,resets,edits,movement,held;
    private static long direct,geometry,partial,stale,retained,invalidated;
    private static volatile boolean tripped;

    static void reset(){
        watch=true;
        move=tripped=false;
        direct=geometry=partial=stale=retained=invalidated=0;
        generation=new Object();
        sampled=blocked=ready=transfers=changes=resets=edits=movement=held=0;
    }

    // Observation and active mode share evidence. Stopping discards every permit.
    static boolean select(String action){
        if(!ENABLED || (tripped && !action.equals("queues-off")) || Kernel.executingRegion() || IslandQueue.current()!=null ||
                Thread.currentThread()!=Controller.sceneOwner() || RegionWorkers.anyTaskInFlight())return false;
        switch(action){
            case "queues-off" -> {watch=move=false;generation=new Object();ShipIslands.dropQueues();}
            case "queues-watch" -> {watch=true;move=false;}
            case "queues-on" -> {
                if(!PILOT)return false;
                watch=move=true;
            }
            default -> {return false;}
        }
        return true;
    }

    static String status(){
        return "queues="+(tripped?"fault":!watch?"off":move?"pilot":"watch")+
               " sampled="+sampled+" protected="+blocked+" eligible="+ready+
               " transfers="+transfers+" changes="+changes+" resets="+resets+
               " edits="+edits+" roster="+(changes-edits)+" movement="+movement+" held="+held+
               " direct="+direct+" geometry="+geometry+" partial="+partial+" stale="+stale+" retained="+retained+" invalidated="+invalidated+" advanced="+IslandQueue.advanced();
    }

    static void standby(){move=false;generation=new Object();}
    static void fault(){tripped=true;}
    static boolean watching(){return watch && !tripped;}

    private static final class Trace {
        final QueueWindow window=new QueueWindow();
        final long revision;
        final long[] sections;
        long topology;

        // The global epoch also changes for a player on the far side of the world.
        // Retain evidence only for an identical local owner and its complete footprint.
        boolean sameOwner(Region region,LevelRegionIndex index) {
            if (sections.length!=region.sectionCount()) return false;
            for (long section:sections)
                if (!region.sections().contains(section) || index.regionizer().regionForSection(section)!=region)
                    return false;
            return true;
        }
        final ShipClearance mask;
        final Object[] tickers,targets;
        final BlockPos[] positions;
        final QueueSplit<TickingBlockEntity> probe=SPLIT?new QueueSplit<>():null;
        int local;
        boolean unsafe;

        Trace(int size,ShipClearance mask,long revision,Region region,long topology){
            this.sections=region.sections().toLongArray();
            this.topology=topology;
            this.revision=revision;
            this.mask=mask;
            tickers=new Object[size];
            targets=new Object[size];
            positions=new BlockPos[size];
        }

        boolean capture(List<TickingBlockEntity> list,Region region,LevelRegionIndex index,boolean init){
            if(tickers.length!=list.size())return false;
            for(int i=0;i<tickers.length;i++){
                var ticker=list.get(i);
                var target=ticker instanceof TickerSwap.Binding b?b.ahead$receiver():null;
                var pos=ticker.getPos();
                if(init){
                    if(pos==null){
                        if(target!=null)return false;
                    }else if(mask.container.inBounds(pos) ||
                            index.regionizer().regionForChunk(pos.getX()>>4,pos.getZ()>>4)!=region)return false;
                    // Beacon effects can wait 80 ticks between queries. Even a long clean
                    // history cannot establish that a ship query will never occur.
                    if(target instanceof net.minecraft.world.level.block.entity.BeaconBlockEntity ||
                            (target!=null && target.getClass().getName().equals(
                                "dev.simulated_team.simulated.content.blocks.spring.SpringBlockEntity"))){
                        if(!SPLIT)return false;
                        local=i+1;
                    }
                    tickers[i]=ticker;
                    targets[i]=target;
                    positions[i]=pos==null?null:pos.immutable();
                }else if(ticker!=tickers[i] || target!=targets[i] ||
                         !java.util.Objects.equals(pos,positions[i]))return false;
            }
            return true;
        }
    }

    static void changed(ServerLevel level,int x,int z){
        if(!ShipIslands.applies(level))return;
        var clock=Kernel.currentClock();
        if(Thread.currentThread()==level.getServer().getRunningThread()){
            var index=RegionTracker.index(level);
            if(index==null)return;
            var region=index.regionizer().regionForChunk(x>>4,z>>4);
            if(region==null)return;
            clock=Kernel.clock(region);
        }
        if(clock!=null)clock.queueEdits.incrementAndGet();
        else tripped=true;
    }

    static void touch(Object container,BoundingBox3dc query){
        var t=watching.get();
        if(t==null)return;
        if(query==null){
            direct++;
            t.unsafe=true;
        }else if(!t.mask.excludes(container,query)){
            geometry++;
            t.unsafe=true;
        }else return;
        if(SPLIT)t.probe.contact();
    }

    private final IdentityHashMap<Region,Trace> permits=new IdentityHashMap<>();
    private record Loan(Kernel.Clock owner,ShipClearance mask){}
    private final ArrayList<Loan> loans=new ArrayList<>();

    // Only the coordinator edits loans. Forgetting learning evidence must never revoke
    // protection of an already issued claim (including claims waiting in the pool).
    boolean boundary(){
        for(int i=loans.size()-1;i>=0;i--){
            var loan=loans.get(i);
            if(!loan.owner.outstanding())loans.remove(i);
            else if(!loan.mask.current()){
                held++;
                return false;
            }
        }
        return true;
    }

    private long topology,tick;
    private Object config;

    void clear(){
        if(!permits.isEmpty())resets++;
        permits.clear();
        config=null;
    }

    private Trace inspect(ServerLevel level,SubLevelContainer container,Region region,List<TickingBlockEntity> list){
        var index=RegionTracker.index(level);
        if(!watch || tripped || index==null || ShipState.pending() || !TickerSwap.settled() ||
                region.tickDivisor()!=1 || list.size()<MIN || index.regionizer().regionForId(region.id())!=region){
            permits.remove(region);
            return null;
        }
        long now=index.serverTick();
        if(generation!=config){
            clear();
            config=generation;
        }
        topology=index.topologyVersion();
        if(tick!=now){
            tick=now;
            permits.values().removeIf(t->t.window.stale(now));
        }
        var t=permits.get(region);
        long revision=Kernel.clock(region).queueEdits.get();
        if(t!=null && t.topology!=topology && !t.sameOwner(region,index)){
            invalidated++;
            permits.remove(region);
            t=null;
        }
        if(t!=null && !t.mask.current()){
            permits.remove(region);
            movement++;
            t=null;
        }
        if(t!=null && (revision!=t.revision || !t.capture(list,region,index,false))){
            if(revision!=t.revision)edits++;
            permits.remove(region);
            changes++;
            t=null;
        }
        if(t!=null && t.topology!=topology){
            retained++;
            t.topology=topology;
        }
        if(t==null){
            var mask=ShipClearance.capture(container,region);
            if(mask==null)return null;
            t=new Trace(list.size(),mask,revision,region,topology);
            if(!t.capture(list,region,index,true))return null;
            permits.put(region,t);
        }
        return t;
    }

    record Batch(ShipClearance mask,int local,long prefixNs){}

    private boolean validAfterPrefix(Trace t,ServerLevel level,Region region,List<TickingBlockEntity> list){
        var index=RegionTracker.index(level);
        return !tripped && move && Controller.running() && generation==config &&
            !ShipState.pending() && TickerSwap.settled() && index!=null && index.serverTick()==tick &&
            index.topologyVersion()==topology && index.regionizer().regionForId(region.id())==region &&
            region.tickDivisor()==1 && Kernel.clock(region).queueEdits.get()==t.revision &&
            t.mask.current() && t.capture(list,region,index,false);
    }

    Batch choose(ServerLevel level,SubLevelContainer container,Region region,List<TickingBlockEntity> list,
                 LevelRegionIndex.RegionalLevelAccess access){
        if(Thread.currentThread()!=level.getServer().getRunningThread() || watching.get()!=null)
            throw new IllegalStateException("not the island owner");
        Trace t=inspect(level,container,region,list);
        if(t==null){
            access.tessellate$tickRegionalBlockEntities(region,list);
            return null;
        }
        if(t.window.admit(tick) && list.size()-t.local>=MIN){
            ready++;
            if(move && !tripped){
                long prefixNs=0;
                if(t.local!=0){
                    // Keep the claim through both parts. The prefix can change the world, so it
                    // must never be replayed even if it invalidates the permission to hand over.
                    access.tessellate$tickRegionalBlockEntities(region,list.subList(0,t.local));
                    prefixNs=region.lastBlockEntityNanos();
                    if(!validAfterPrefix(t,level,region,list)){
                        permits.remove(region);
                        stale++;
                        access.tessellate$tickRegionalBlockEntities(region,list.subList(t.local,list.size()));
                        region.recordBlockEntityTick(prefixNs+region.lastBlockEntityNanos());
                        return null;
                    }
                    partial++;
                }
                loans.add(new Loan(Kernel.clock(region),t.mask));
                transfers++;
                return new Batch(t.mask,t.local,prefixNs);
            }
        }
        t.unsafe=false;
        if(SPLIT)t.probe.begin(list);
        watching.set(t);
        try{
            access.tessellate$tickRegionalBlockEntities(region,SPLIT?t.probe:list);
            sampled++;
            int last=SPLIT?t.probe.finish():(t.unsafe?list.size():0);
            if(t.unsafe)blocked++;
            if(last>t.local){
                t.window.deny();
                // A transferable suffix can only shrink until the roster is rebuilt.
                if(SPLIT)t.local=last;
            }else t.window.observed();
        }catch(Throwable failure){
            t.window.deny();
            permits.remove(region);
            throw failure;
        }finally{
            watching.remove();
        }
        return null;
    }
}
