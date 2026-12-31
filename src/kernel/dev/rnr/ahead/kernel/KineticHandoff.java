package dev.rnr.ahead.kernel;

import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

public final class KineticHandoff {
    private static final LongAdder submitted=new LongAdder(), replayed=new LongAdder(), stale=new LongAdder();

    private KineticHandoff(){}

    static void start(){
        submitted.reset();
        replayed.reset();
        stale.reset();
    }

    static String status(){
        return "submitted="+submitted.sum()+" replayed="+replayed.sum()+" stale="+stale.sum();
    }

    public static void defer(ServerLevel level,BlockEntity source,Runnable tick){
        defer(level,source,tick,null);
    }

    public static void defer(ServerLevel level,BlockEntity source,Runnable tick,java.util.function.BooleanSupplier valid){
        submitted.increment();
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,()->{
            if(level.getServer().getRunningThread()!=Thread.currentThread() || RegionWorkers.anyTaskInFlight())
                throw new IllegalStateException("unsafe kinetic replay");
            if(level.getServer().getLevel(level.dimension())!=level || source.isRemoved() || source.getLevel()!=level){
                stale.increment();
                return;
            }
            var p=source.getBlockPos();
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            // Never promote pending NBT or apply an old continuation to a replacement.
            if(chunk==null || chunk.getBlockEntities().get(p)!=source || (valid!=null && !valid.getAsBoolean())){
                stale.increment();
                return;
            }
            tick.run();
            replayed.increment();
        });
    }
}
