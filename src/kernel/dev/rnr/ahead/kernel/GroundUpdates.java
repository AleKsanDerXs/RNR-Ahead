package dev.rnr.ahead.kernel;

import dev.rnr.ahead.kernel.mixin.ReplayScope;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.SableCommonEvents;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

/** Optional pinned Sable 2.0.6 adapter. Minecraft's setBlockState itself is never delayed. */
public final class GroundUpdates {
    public static final boolean ENABLED=Boolean.getBoolean("rnr.regions.sableGround");
    private static final LongAdder batches=new LongAdder(),submitted=new LongAdder(),breaks=new LongAdder();
    private static long finished,delivered,stale,late,maxAge,replayNs,leases,waitNs;
    private static final LongAdder routed=new LongAdder(),interior=new LongAdder();
    private static long replayed,missing,busy,fluidNs;
    private static long changed,wakes,unloaded,replaced,remoteWakes;
    public static long remoteWakes(){return remoteWakes;}
    private static boolean applying;
    public interface FluidAccess { void ahead$replayFluid(BlockPos pos,Fluid type); }
    private record FluidTick(BlockPos pos,Fluid type){}
    private ArrayList<FluidTick> fluids;
    private final ServerLevel level;
    private final String key;
    private final int region,issued;
    private final GroundBatch<LevelChunk,BlockState> changes=new GroundBatch<>();

    private GroundUpdates(ServerLevel level,String key,int region){
        this.level=level;
        this.key=key;
        this.region=region;
        issued=level.getServer().getTickCount();
    }

    static void reset(){
        if(applying || batches.sum()!=finished || routed.sum()!=replayed+missing)throw new IllegalStateException("terrain work survived shutdown");
        batches.reset();
        submitted.reset();
        breaks.reset();
        routed.reset();
        interior.reset();
        replayed=missing=busy=fluidNs=0;
        changed=wakes=unloaded=replaced=remoteWakes=0;
        finished=delivered=stale=late=maxAge=replayNs=leases=waitNs=0;
    }

    private static GroundUpdates batch(ServerLevel level){
        var binding=RegionThreadContext.currentBinding();
        var clock=Kernel.currentClock();
        if(binding==null || clock==null)throw new IllegalStateException("missing terrain owner");
        var batch=clock.terrain;
        if(batch==null){
            if(!binding.levelKey().equals(level.dimension().location().toString()))
                throw new IllegalStateException("wrong terrain dimension");
            clock.terrain=batch=new GroundUpdates(level,binding.levelKey(),binding.region().id());
        }
        if(batch.level!=level || batch.region!=binding.region().id())
            throw new IllegalStateException("terrain owner changed mid-batch");
        return batch;
    }

    public static boolean offerFluid(ServerLevel level,BlockPos pos,Fluid type){
        if(!ENABLED || !RegionWorkers.isWorkerThread() || !Controller.running())return false;
        var binding=RegionThreadContext.currentBinding();
        if(binding==null || Kernel.currentClock()==null ||
                !binding.levelKey().equals(level.dimension().location().toString()))
            throw new IllegalStateException("missing fluid owner");
        if(FluidBorder.interior(pos.getX()>>4,pos.getZ()>>4,binding.region()::ownsChunk)){
            interior.increment();
            return false;
        }
        var batch=batch(level);
        if(batch.fluids==null)batch.fluids=new ArrayList<>();
        batch.fluids.add(new FluidTick(pos.immutable(),type));
        return true;
    }

    public static boolean offer(ServerLevel level,LevelChunk chunk,int x,int y,int z,BlockState before,BlockState after){
        if(IslandQueues.ENABLED && before!=null && after!=null && before.getBlock()!=after.getBlock())
            IslandQueues.changed(level,x,z);
        if(!ENABLED || !RegionWorkers.isWorkerThread() || !Controller.running())return false;
        var binding=RegionThreadContext.currentBinding();
        var pos=chunk.getPos();
        if((x>>4)!=pos.x || (z>>4)!=pos.z || level!=chunk.getLevel())
            throw new IllegalStateException("Sable terrain chunk mismatch");
        if(binding==null || !binding.region().ownsChunk(pos.x,pos.z))
            throw new IllegalStateException("unowned Sable terrain mutation");
        var batch=batch(level);
        var container=SubLevelContainer.getContainer(level);
        if(container==null || container.inBounds(pos))
            throw new IllegalStateException("cannot defer ship storage");
        batch.changes.add(BlockPos.asLong(x,y,z),chunk,before,after);
        return true;
    }

    static void publish(Kernel.Clock clock){
        var batch=clock.terrain;
        if(batch==null)return;
        clock.terrain=null;
        if(batch.fluids!=null)routed.add(batch.fluids.size());
        if(batch.changes.size()>0)batches.increment();
        submitted.add(batch.changes.size());
        breaks.add(batch.changes.breaks());
        // The binding has been cleared by Tessellate. Retain the source explicitly, never await the whole pool.
        DeferredMainThreadWork.deferForRegion(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                batch.key,batch.region,batch::replay);
    }

    private BlockState current(GroundBatch.Change<LevelChunk,BlockState> change){
        var pos=change.chunk().getPos();
        var index=RegionTracker.index(level);
        // A split may have changed the numeric owner after publication. Never discard a live update.
        if(index!=null && !index.chunkIdle(pos.toLong())){
            long start=System.nanoTime();
            index.leaseChunk(pos.toLong());
            leases++;
            waitNs+=System.nanoTime()-start;
        }
        var chunk=level.getChunkSource().getChunkNow(pos.x,pos.z);
        if(chunk==null){unloaded++;return null;}
        if(chunk!=change.chunk()){replaced++;return null;}
        return chunk.getBlockState(BlockPos.of(change.pos()));
    }

    // Sable 2.0.6 on ordinary ground: no plot or mass update. An untouched Rapier scene
    // cancels the voxel update in RapierTerrain. Preserve only the remaining wake notification.
    private boolean superseded(GroundBatch.Change<LevelChunk,BlockState> change){
        changed++;
        if(!applying || !Controller.islandTrial() || RapierSections.invalid()
                || !ShipState.groundReplay(ReplayScope.ahead$getBoundary().get()))return false;
        var pos=change.chunk().getPos();
        var container=SubLevelContainer.getContainer(level);
        if(container==null || container.inBounds(pos) || container.getChunkHolder(pos)!=null
                || container.getPlot(pos)!=null || Sable.HELPER.getContaining(level,pos)!=null)return false;
        var physics=container.physicsSystem();
        if(!(physics.getPipeline() instanceof RapierSections.View view))return false;
        long p=change.pos();
        boolean remote=ShipIslands.armed();
        if(remote){
            // The latest state is already in this exact chunk. Never send an old voxel to a live collider.
            if(issued!=level.getServer().getTickCount() || leases!=0 || changes.breaks()!=0
                    || !ShipIslands.remoteGround(level,pos,p)
                    || !view.ahead$unusedVoxel(BlockPos.getX(p),BlockPos.getY(p),BlockPos.getZ(p)))return false;
        }else if(ShipState.issue(level.getServer())!=null || !view.ahead$untouchedScene())return false;
        physics.wakeUpObjectsAt(BlockPos.getX(p),BlockPos.getY(p),BlockPos.getZ(p));
        wakes++;
        if(remote)remoteWakes++;
        return true;
    }

    private void write(GroundBatch.Change<LevelChunk,BlockState> change){
        long pos=change.pos();
        SableCommonEvents.handleBlockChange(level,change.chunk(),BlockPos.getX(pos),BlockPos.getY(pos),
                BlockPos.getZ(pos),change.before(),change.after());
    }

    // Re-resolve owners after a split. A busy neighbor postpones the suffix, never a global fence.
    private void replayFluids(int start){
        var server=level.getServer();
        if(server.getRunningThread()!=Thread.currentThread() || applying || SubLevelPhysicsSystem.IN_PHYSICS_STEP)
            throw new IllegalStateException("unsafe fluid replay");
        long begin=System.nanoTime();
        applying=true;
        try{
            int age=server.getTickCount()-issued;
            if(age<0 || age>1)late++;
            maxAge=Math.max(maxAge,age);
            var index=RegionTracker.index(level);
            for(int i=start;i<fluids.size();i++){
                var tick=fluids.get(i);
                int x=tick.pos.getX()>>4,z=tick.pos.getZ()>>4;
                if(index!=null){
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                        long chunk=ChunkPos.asLong(x+dx,z+dz);
                        if(index.chunkIdle(chunk))continue;
                        var owner=index.regionizer().regionForChunkLong(chunk);
                        if(owner==null)throw new IllegalStateException("busy fluid chunk lost its owner");
                        int resume=i;
                        busy++;
                        DeferredMainThreadWork.deferForRegion(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                                key,owner.id(),()->replayFluids(resume));
                        return;
                    }
                }
                if(server.getLevel(level.dimension())!=level || level.getChunkSource().getChunkNow(x,z)==null){
                    missing++;
                    continue;
                }
                // Vanilla rechecks the current fluid type, including intervening bucket or block changes.
                ((FluidAccess)(Object)level).ahead$replayFluid(tick.pos,tick.type);
                replayed++;
            }
        }finally{
            applying=false;
            fluidNs+=System.nanoTime()-begin;
        }
    }

    private void replay(){
        var server=level.getServer();
        if(server.getRunningThread()!=Thread.currentThread() || applying || SubLevelPhysicsSystem.IN_PHYSICS_STEP)
            throw new IllegalStateException("unsafe Sable terrain replay");
        long begin=System.nanoTime();
        applying=true;
        try{
            int age=server.getTickCount()-issued;
            if(age<0 || age>1)late++;
            maxAge=Math.max(maxAge,age);
            long prior=wakes;
            int n=server.getLevel(level.dimension())==level ? changes.apply(this::current,this::write,this::superseded) : 0;
            delivered+=n-(wakes-prior);
            stale+=changes.size()-n;
            if(changes.size()>0)finished++;
        }finally{
            applying=false;
            replayNs+=System.nanoTime()-begin;
        }
        if(fluids!=null)replayFluids(0);
    }

    static String resolution(){
        return "changed="+changed+" wakes="+wakes+" unloaded="+unloaded+" replaced="+replaced+" remoteWakes="+remoteWakes;
    }

    static String fluidStatus(){
        return "interior="+interior.sum()+" routed="+routed.sum()+" replayed="+replayed+" missing="+missing
                +" busy="+busy+" fluidNs="+fluidNs;
    }
    static boolean invalid(){return missing!=0 || stale!=0 || late!=0 || leases!=0 || breaks.sum()!=0;}
    static String status(){
        return "batches="+batches.sum()+" finished="+finished+" submitted="+submitted.sum()+" delivered="+delivered
            +" stale="+stale+" breaks="+breaks.sum()+" late="+late+" maxAge="+maxAge+" replayNs="+replayNs
            +" leases="+leases+" waitNs="+waitNs;
    }
}
