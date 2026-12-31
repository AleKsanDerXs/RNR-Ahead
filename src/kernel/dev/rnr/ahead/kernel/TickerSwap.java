package dev.rnr.ahead.kernel;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTickState;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

public final class TickerSwap {
    public static final boolean ENABLED=Boolean.getBoolean("rnr.regions.tickerSwap");
    public static final boolean GRACE=Boolean.getBoolean("rnr.regions.tickerGrace");
    // Held by the receiver, not the region. Orphans run before claimRegions, and
    // a split can replace the original region while its callbacks are queued.
    public interface Receiver {
        Load ahead$pendingLoad();
        Load ahead$requireLoad();
    }
    public static final class Load {
        private final AtomicInteger state=new AtomicInteger();
        private static final int WAITED=1, READY=2;
        private long arrived;
        void complete(){state.set(READY);}
        public boolean ready(){return state.get()==READY;}

        public boolean defer(){
            if(ready())return false;
            if(state.compareAndSet(0,WAITED)){
                delayed.increment();
                return true;
            }
            if(ready())return false;
            fault=true;
            return true;
        }
    }

    // A revived instance may already have an older onLoad in the list. Only
    // callbacks published before this drain belong to its frozen fresh batch.
    private static final LongAdder posted=new LongAdder();
    private static long arrivals;
    private static final class Batch {
        final long cut=arrivals;
        ArrayList<Load> completed;
    }
    private static final ThreadLocal<Batch> loading=new ThreadLocal<>();

    public static void drainFresh(Runnable drain){
        var parent=loading.get();
        var batch=new Batch();
        loading.set(batch);
        try{
            drain.run();
            if(batch.completed!=null)for(var load:batch.completed)load.complete();
        }catch(Throwable failure){
            fault=true;
            throw failure;
        }finally{
            if(parent==null)loading.remove();
            else loading.set(parent);
        }
    }

    public static void loaded(Load load){
        if(load==null || load.ready())return;
        var batch=loading.get();
        if(batch==null || load.arrived==0 || load.arrived>batch.cut)return;
        // Two entries in this batch can refer to the same receiver. Keep its
        // gate closed until every original callback has returned successfully.
        if(batch.completed==null)batch.completed=new ArrayList<>();
        batch.completed.add(load);
    }

    public static void postFresh(Load load,Runnable post){
        var clock=Kernel.currentClock();
        if(clock==null)throw new IllegalStateException("fresh registration outside owner");
        var parent=clock.posting;
        posted.increment();
        clock.posting=load;
        try{
            post.run();
        }finally{
            if(clock.posting!=null)fault=true;
            clock.posting=parent;
        }
    }

    private static final LongAdder delayed=new LongAdder();
    public static long delayed(){return delayed.sum();}
    public static boolean deferTick(BlockEntity receiver){
        var load=((Receiver)receiver).ahead$pendingLoad();
        return load!=null && Controller.regional() && load.defer();
    }

    public interface Binding {
        BlockEntity ahead$receiver();
        void ahead$markRevival(BlockEntity target);
        boolean ahead$needsRegistration(BlockEntity next);
    }
    public interface Positions {
        void ahead$forgetDetached(TickingBlockEntity retired);
    }

    private static final LongAdder detached=new LongAdder(),released=new LongAdder();
    private static final LongAdder queued=new LongAdder(),applied=new LongAdder(),held=new LongAdder();
    // Callbacks and snapshot boundaries are serial on the server thread. The worker
    // publishes its outstanding count before releasing RegionTickState.
    static final class Window {
        final AtomicInteger pending=new AtomicInteger();
        final long ownerGeneration;
        Window(long ownerGeneration){this.ownerGeneration=ownerGeneration;}
        long first,last;
        boolean advanced,held;
    }
    private static long publication,gaps;
    public static long publication(){return publication;}
    private static volatile boolean fault;
    static void reset(){
        publication=gaps=arrivals=0;
        posted.reset();
        fault=false;
        detached.reset();released.reset();queued.reset();applied.reset();held.reset();delayed.reset();
    }
    public static long detached(){return detached.sum();}
    public static long released(){return released.sum();}
    public static boolean settled(){
        return !fault && posted.sum()==arrivals && detached()==released() && queued.sum()==applied.sum() && applied.sum()>=2*detached();
    }
    static boolean invalid(){return fault;}
    static boolean checkStopped(){
        if(!settled())fault=true;
        return !fault;
    }
    static String status(){
        return "detached="+detached()+" released="+released()+" queued="+queued.sum()
            +" applied="+applied.sum()+" held="+held.sum()+" gaps="+gaps+" delayed="+delayed()+" fault="+(fault?1:0);
    }

    public static boolean active(){
        return ENABLED && Controller.running() && RegionWorkers.isWorkerThread() && Kernel.executingRegion();
    }

    public static boolean owns(ServerLevel level,BlockPos pos){
        var binding=RegionThreadContext.currentBinding();
        return binding!=null && Kernel.currentClock()==Kernel.clock(binding.region())
            && binding.region().ownsChunk(pos.getX()>>4,pos.getZ()>>4)
            && binding.levelKey().equals(level.dimension().location().toString());
    }

    // Tessellate may replay the two actions in different batches. Count the actual
    // callbacks, including later registrations in this owner's current tick.
    public static Runnable track(MainThreadBoundaries.Boundary boundary,Runnable task){
        if(!ENABLED || boundary!=MainThreadBoundaries.Boundary.BLOCK_ENTITY_REGISTRATION)return task;
        var clock=Kernel.currentClock();
        if(clock==null)return task;
        var load=clock.posting;
        if(load!=null)clock.posting=null;
        if(!clock.swapping && load==null)return task;
        var window=clock.swapping?clock.registrations:null;
        if(window!=null){
            window.pending.incrementAndGet();
            queued.increment();
        }
        return ()->{
            try{
                task.run();
                if(load!=null)load.arrived=++arrivals;
                if(window!=null)applied.increment();
            }catch(Throwable failure){
                fault=true;
                throw failure;
            }finally{
                if(window!=null){
                    window.last=++publication;
                    if(window.first==0)window.first=window.last;
                    window.pending.decrementAndGet();
                }
            }
        };
    }

    // Only after tryClaim's CAS. A pre-check can miss the previous worker's last enqueue.
    public static boolean admit(Kernel.Clock clock,RegionTickState state,long before,long after){
        var window=clock.registrations;
        if(window==null)return true;
        // A late drain can empty the queue after the ticker list was built but
        // before tryClaim. Never tick a partial registration before its onLoad.
        if(window.pending.get()==0 && window.last<=before){
            clock.registrations=null;
            return true;
        }
        // Only the old snapshot can advance once. A missing preparation (idle
        // level), a partial publication or a second miss gets the strict path.
        if(GRACE && window.ownerGeneration==clock.ownerGeneration && !fault && after>=before && !window.advanced && !window.held
                && (window.first==0 || window.first>after)){
            window.advanced=true;
            gaps++;
            return true;
        }
        if(window.held)fault=true;
        window.held=true;
        state.release();
        held.increment();
        return false;
    }

    // Only the main thread applies topology changes. Workers capture the source generation.
    public static void reshaped(Kernel.Clock clock){clock.ownerGeneration++;}

    static void begin(Kernel.Clock clock){
        if(clock.registrations==null)clock.registrations=new Window(clock.ownerGeneration);
        clock.swapping=true;
    }

    // Only for wrappers permanently detached from the chunk. A late cleanup must never
    // remove the replacement's fallback position, even when both share one BlockPos.
    public static void retire(ServerLevel level,TickingBlockEntity ticker){
        begin(Kernel.currentClock());
        detached.increment();
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.BLOCK_ENTITY_REGISTRATION,()->{
            if(level.getServer().getRunningThread()!=Thread.currentThread())
                throw new IllegalStateException("ticker reference released off main");
            var index=RegionTracker.index(level);
            if(index!=null)((Positions)(Object)index).ahead$forgetDetached(ticker);
            released.increment();
        });
    }

    private TickerSwap(){}
}
