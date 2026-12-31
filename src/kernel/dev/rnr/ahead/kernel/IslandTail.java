package dev.rnr.ahead.kernel;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTickState;
import org.texboobcat.tessellate.region.RegionWorkers;

/** An existing Tessellate claim keeps its snapshot and completion contract across both phases. */
public final class IslandTail implements Runnable, LevelRegionIndex.RegionalLevelAccess {
    public static final boolean ENABLED=IslandQueues.ENABLED || Boolean.getBoolean("rnr.regions.shipFactories");
    private static boolean enabled=ENABLED;
    private static final boolean PREDICT=IslandQueues.PILOT && Boolean.getBoolean("rnr.regions.queueFirst");

    boolean predictTransfer(){
        return PREDICT && Controller.running() && !Controller.draining()
                && Kernel.clock(region).shipSubmittedAt==level.getServer().getTickCount()-1;
    }
    private static long examined,eligible,networks,planningNs;
    private static final LongAdder executionNs=new LongAdder();

    static void clear(){
        enabled=ENABLED;
        if(IslandQueues.ENABLED)IslandQueues.reset();
        examined=eligible=networks=planningNs=0;
        for(var c:new LongAdder[]{submitted,completed,slots,fallback,rejected,faults,executionNs})c.reset();
    }

    public static String coverage(){
        return "kinetic="+examined+" members="+eligible+" networks="+networks+
            " planNs="+planningNs+" executionNs="+executionNs.sum();
    }

    public static boolean enabled(){return enabled && (!IslandQueues.ENABLED || IslandQueues.watching());}

    // Select the policy for new claims only. A transferred claim must always finish on its owner.
    public static void select(boolean value){
        if(!ENABLED || Thread.currentThread()!=Controller.sceneOwner() || Kernel.executingRegion()
                || IslandQueue.current()!=null || RegionWorkers.anyTaskInFlight())
            throw new IllegalStateException("island policy requires an idle server boundary");
        enabled=value;
    }
    private static final ThreadLocal<IslandTail> finishing=new ThreadLocal<>();
    private static final LongAdder submitted=new LongAdder(), completed=new LongAdder(), slots=new LongAdder();
    private static final LongAdder fallback=new LongAdder(), rejected=new LongAdder(), faults=new LongAdder();
    public interface Prefix {
        void tick(Region region,RegionTickState state,IslandTail capture);
    }

    private final ServerLevel level;
    private final Region region;
    private final RegionTickState state;
    private final Prefix prefix;
    private List<TickingBlockEntity> source;
    private final Runnable task;
    private final Consumer<Throwable> failed;
    private Kernel.Clock clock;
    private ShipClearance clearance;
    private long prefixNs;
    private List<TickingBlockEntity> tickers;
    private String key;
    private boolean captured,consumed;
    private Throwable failure;

    public IslandTail(ServerLevel level,Region region,RegionTickState state,Prefix prefix,
                      Runnable task,Consumer<Throwable> failed){
        this.level=level;
        this.region=region;
        this.state=state;
        this.prefix=prefix;
        this.task=task;
        this.failed=failed;
    }

    public static String status(){
        return "submitted="+submitted.sum()+" completed="+completed.sum()+" slots="+slots.sum()
            +" fallback="+fallback.sum()+" rejected="+rejected.sum()+" faults="+faults.sum();
    }

    public void suspend(){
        clock=Kernel.detach(region);
    }

    @Override public void run(){
        // Prefix uses the original drains, chunk work, events and entity phase. Never replay it on failure.
        try{
            prefix.tick(region,state,this);
            if(clock==null || !captured)throw new IllegalStateException("missing regional prefix");
        }catch(Throwable t){
            failure=t;
        }
        if(failure==null && tickers!=null){
            submitted.increment();
            try{
                int issued=PREDICT?level.getServer().getTickCount():0;
                RegionWorkers.submit(this::finish,failed);
                if(PREDICT)clock.shipSubmittedAt=issued;
                return;
            }catch(java.util.concurrent.RejectedExecutionException busy){
                submitted.decrement();
                rejected.increment();
            }catch(Throwable t){
                submitted.decrement();
                failure=t;
            }
        }
        finish();
    }

    private void finish(){
        // The original runnable releases the claim, queues broadcasts and decrements the
        // block-entity phase counter exactly once, including on exceptions.
        if(finishing.get()!=null)throw new IllegalStateException("nested region tail");
        finishing.set(this);
        try{
            task.run();
            if(!consumed)throw new IllegalStateException("missing tail dispatch");
        }catch(Throwable t){
            faults.increment();
            throw t;
        }finally{
            finishing.remove();
        }
    }

    public static boolean active(ServerLevel level){
        var tail=finishing.get();
        return tail!=null && tail.level==level && tail.consumed && tail.tickers!=null;
    }

    static ShipClearance clearance(){
        var tail=finishing.get();
        return tail!=null && tail.consumed && tail.tickers!=null ? tail.clearance : null;
    }

    public static boolean consume(Region r,RegionTickState state,List<TickingBlockEntity> list,
                                  LevelRegionIndex.RegionalLevelAccess access){
        var tail=finishing.get();
        if(tail==null)return false;
        if(tail.consumed || tail.region!=r || tail.state!=state || !state.isInFlight())
            throw new IllegalStateException("wrong continuation");
        tail.consumed=true;
        if(tail.clock!=null)Kernel.attach(r,tail.clock);
        boolean success=false;
        try{
            if(tail.failure!=null)throw new IllegalStateException("island prefix failed",tail.failure);
            if(tail.clock==null)throw new IllegalStateException("missing clock");
            if(tail.tickers!=null){
                if(list!=tail.source || RegionThreadContext.currentBinding()!=null)
                    throw new IllegalStateException("regional input changed");
                RegionThreadContext.enter(r,tail.key);
                try{
                    long start=System.nanoTime();
                    access.tessellate$tickRegionalBlockEntities(r,tail.tickers);
                    executionNs.add(System.nanoTime()-start);
                    if(tail.prefixNs>0)r.recordBlockEntityTick(tail.prefixNs+r.lastBlockEntityNanos());
                }finally{RegionThreadContext.exit();}
                if(RegionWorkers.isWorkerThread()){
                    slots.add(tail.tickers.size());
                    completed.increment();
                }
            }
            success=true;
            return true;
        }finally{
            if(tail.clock!=null)Kernel.leave(success);
        }
    }

    @Override public void tessellate$tickRegionalBlockEntities(Region r,List<TickingBlockEntity> list){
        var binding=RegionThreadContext.currentBinding();
        if(captured || region!=r || binding==null || binding.region()!=r || RegionWorkers.isWorkerThread())
            throw new IllegalStateException("invalid island prefix");
        captured=true;
        var access=(LevelRegionIndex.RegionalLevelAccess)(Object)level;
        if(IslandQueues.ENABLED){
            var batch=ShipIslands.choose(level,r,list,access);
            if(batch!=null){
                clearance=batch.mask();
                key=binding.levelKey();
                source=list;
                tickers=batch.local()==0?list:list.subList(batch.local(),list.size());
                prefixNs=batch.prefixNs();
            }
            return;
        }
        if(list.size()>=64){
            long start=System.nanoTime();
            var plan=new FactoryPlan(level,region,list);
            var batch=plan.remote;
            examined+=plan.kinetic;
            eligible+=plan.closedMembers;
            networks+=plan.accepted;
            boolean move=!batch.isEmpty() && ShipIslands.ground(level,batch);
            planningNs+=System.nanoTime()-start;
            if(move){
                // Local work can replace a ticker or connect a previously isolated machine.
                if(!plan.local.isEmpty())access.tessellate$tickRegionalBlockEntities(r,plan.local);
                start=System.nanoTime();
                boolean unchanged=plan.stillClosed() && ShipIslands.ground(level,batch);
                planningNs+=System.nanoTime()-start;
                if(!unchanged){
                    fallback.increment();
                    access.tessellate$tickRegionalBlockEntities(r,batch);
                    return;
                }
                key=binding.levelKey();
                source=list;
                tickers=batch;
                return;
            }
        }
        fallback.increment();
        access.tessellate$tickRegionalBlockEntities(r,list);
    }

    // The pinned tickFullRegion bytecode only calls the method above.
    @Override public void tessellate$leasePos(BlockPos pos){throw new AssertionError();}
    @Override public void tessellate$runVanillaBlockEntityPass(){throw new AssertionError();}
    @Override public Map<Integer,List<TickingBlockEntity>> tessellate$prepareRegionalBlockEntities(LevelRegionIndex index){
        throw new AssertionError();
    }
    @Override public void tessellate$finishRegionalBlockEntities(){throw new AssertionError();}
}
