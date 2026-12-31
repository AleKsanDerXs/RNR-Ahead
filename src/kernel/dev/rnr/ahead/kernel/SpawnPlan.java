package dev.rnr.ahead.kernel;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.RegionWorkers;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/** One reservation ledger per vanilla spawn pass, shared with main-owned chunks.
 * The dispatch decision travels with SpawnState. Never replay a partially executed attempt. */
public final class SpawnPlan {
    private SpawnPlan(){}
    static final boolean AVAILABLE=Boolean.getBoolean("rnr.regions.ownerSpawn");
    private static final AtomicBoolean fault=new AtomicBoolean();
    private static final LongAdder late=new LongAdder();
    private static boolean enabled;
    private static long created,bypassed,build;
    static void reset(){
        enabled=AVAILABLE;
        fault.set(false);
        late.reset();
        created=bypassed=build=0;
    }
    static boolean enable(boolean value){
        if(value && (!AVAILABLE || fault.get() || !ParallelNaturalSpawner.parallelAllowed()))return false;
        enabled=value;
        return true;
    }
    static String status(){
        if(!AVAILABLE)return "off";
        return (fault.get()?"fault":enabled?"armed":"disabled")+" batches="+created+" bypass="+bypassed+" late="+late.sum();
    }
    public static long buildNs(){return build;}
    public static long lateCount(){return late.sum();}
    static boolean failed(){return AVAILABLE && fault.get();}
    private static void disable(String why,Throwable cause){
        if(fault.compareAndSet(false,true))
            LogUtils.getLogger().error("[RNR regions] regional spawning disabled: "+why,cause);
    }
    public interface Binding {
        Batch ahead$batch();
        void ahead$bind(Batch value);
    }
    public static final class Batch {
        final ParallelNaturalSpawner.State state;
        final long time;
        Batch(ParallelNaturalSpawner.State state,long time){this.state=state;this.time=time;}
    }
    public static void prepare(ServerLevel level,int count,Iterable<Entity> entities,
                               NaturalSpawner.ChunkGetter chunks,NaturalSpawner.SpawnState caps){
        if(!AVAILABLE || !enabled || fault.get() || !Controller.islandTrial() || count<=0
                || level.dimension()!=Level.OVERWORLD)return;
        if(Thread.currentThread()!=level.getServer().getRunningThread()){
            disable("snapshot outside server thread",null);
            return;
        }
        // Never introduce a new wait. Either publish one complete pass or keep stock dispatch.
        if(RegionWorkers.anyTaskInFlight() || DeferredMainThreadWork.pendingCount()!=0){
            bypassed++;
            return;
        }
        var stats=ParallelNaturalSpawner.stats();
        if(!ParallelNaturalSpawner.parallelAllowed() || stats.capViolations()!=0 || stats.failures()!=0
                || stats.outstanding()!=0){
            disable("reservation health check",null);
            return;
        }
        long start=System.nanoTime();
        try{
            var slot=(Binding)(Object)caps;
            if(slot.ahead$batch()!=null)throw new IllegalStateException("duplicate spawn state");
            var state=new ParallelNaturalSpawner.State(level,count,caps.getMobCategoryCounts(),entities,key->{
                LevelChunk[] found={null};
                chunks.query(key,c->found[0]=c);
                return found[0];
            });
            slot.ahead$bind(new Batch(state,level.getGameTime()));
            created++;
        }catch(RuntimeException failure){
            disable("snapshot failed before dispatch",failure);
        }finally{build+=System.nanoTime()-start;}
    }
    public static Batch lookup(NaturalSpawner.SpawnState state){
        return AVAILABLE?((Binding)(Object)state).ahead$batch():null;
    }
    public static void execute(Batch batch,ServerLevel level,Runnable task){
        if(batch.time!=level.getGameTime()){
            late.increment();
            disable("late region, retaining original reservation ledger",null);
        }
        try{ParallelNaturalSpawner.run(batch.state,task);}
        catch(RuntimeException | Error failure){
            disable("failed attempt, no retry",failure);
            throw failure;
        }
    }
}
