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

    private static final java.util.ArrayDeque<Cold> pending=new java.util.ArrayDeque<>();
    private record Cold(ServerLevel level,BlockEntity source,BooleanSupplier same,Runnable action,
                        int x,int z,int at){}
    private static int queued,ready,expired,cancelled,lost;
    public static final boolean ACTIVE=Boolean.parseBoolean(System.getProperty("rnr.regions.loadedRails","true"));

    public static boolean offer(ServerLevel level,BlockEntity source,BooleanSupplier same,
                                Runnable action,int x,int z){
        if(!Controller.running() || Controller.draining() || pending.size()>=256)return false;
        pending.addLast(new Cold(level,source,same,action,x,z,level.getServer().getTickCount()));
        queued++;
        return true;
    }

    // Check only cold chunks. Do not generate a maintenance ticket beyond the player's load radius.
    static void tick(){
        for(int left=pending.size();left>0;left--){
            Cold c=pending.removeFirst();
            if(c.level.getServer().getTickCount()-c.at>=100){
                // Create performs a new complete maintenance pass every 100 ticks.
                expired++;
            }else if(c.level.getServer().getLevel(c.level.dimension())!=c.level){
                cancelled++;
            }else if(c.level.getChunkSource().getChunkNow(c.x,c.z)!=null){
                ready++;
                enqueue(c.level,c.source,c.same,()->{
                    if(c.level.getChunkSource().getChunkNow(c.x,c.z)!=null)c.action.run();
                    else lost++;
                });
            }else pending.addLast(c);
        }
    }

    static void clear(){
        cancelled+=pending.size();
        pending.clear();
    }

    static void start(){
        pending.clear();
        ready=queued=expired=cancelled=lost=0;
        submitted.reset();
        applied.reset();
        stale.reset();
    }
    public static String status(){
        return "submitted="+submitted.sum()+" applied="+applied.sum()+" stale="+stale.sum()
            +" queued="+queued+" ready="+ready+" expired="+expired+" cancelled="+cancelled+" lost="+lost+" pending="+pending.size();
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
