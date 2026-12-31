package dev.rnr.ahead.kernel;

import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

/** A curved track may touch unloaded chunks beyond its owner's area. Keep the whole
 * read/write/keep-alive sequence together on Tessellate's global replay boundary. */
public final class TrackHandoff {
    private static final LongAdder submitted=new LongAdder(), applied=new LongAdder(), stale=new LongAdder();
    private TrackHandoff(){}

    static void start(){
        submitted.reset();
        applied.reset();
        stale.reset();
    }
    public static String status(){
        return "submitted="+submitted.sum()+" applied="+applied.sum()+" stale="+stale.sum();
    }

    public static void enqueue(ServerLevel level,BlockEntity source,BooleanSupplier same,Runnable refresh){
        submitted.increment();
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,()->{
            if(level.getServer().getRunningThread()!=Thread.currentThread() || RegionWorkers.anyTaskInFlight())
                throw new IllegalStateException("unsafe track replay");
            var p=source.getBlockPos();
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            if(source.isRemoved() || source.getLevel()!=level || chunk==null
                    || chunk.getBlockEntity(p,LevelChunk.EntityCreationType.CHECK)!=source || !same.getAsBoolean()){
                stale.increment();
                return;
            }
            refresh.run();
            applied.increment();
        });
    }
}
