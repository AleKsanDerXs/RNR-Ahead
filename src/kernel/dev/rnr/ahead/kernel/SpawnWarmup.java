package dev.rnr.ahead.kernel;

import dev.rnr.ahead.kernel.mixin.VisibleChunks;
import com.mojang.logging.LogUtils;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressStructure;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.texboobcat.tessellate.guard.RegionThreadContext;

/** Speculate on references only. The game still resolves every spawn from the current world. */
public final class SpawnWarmup {
    private static final int CAP=128, ACTIVE=16, STARTS_PER_TICK=4;
    private static final ChunkStatus STARTS=ChunkStatus.STRUCTURE_STARTS;
    private record Origin(ServerLevel level,long key){}
    private static final Set<Origin> pending=new LinkedHashSet<>();
    private static final Map<Origin,CompletableFuture<?>> active=new HashMap<>();
    private static volatile MinecraftServer owner;
    private static boolean enabled;
    private static int queued,hot,started,finished,unavailable,dropped,cleared,peak,failures;

    static void start(MinecraftServer server,boolean verified){
        pending.clear();
        active.clear();
        queued=hot=started=finished=unavailable=dropped=cleared=peak=failures=0;
        enabled=verified && Boolean.getBoolean("rnr.regions.spawnWarmup");
        owner=verified?server:null;
    }

    static boolean enable(boolean on){
        var server=owner;
        if(server==null || Thread.currentThread()!=server.getRunningThread())return false;
        enabled=on;
        if(!on){
            cleared+=pending.size();
            pending.clear();
            // The game owns these tasks. Never cancel a future shared with a real consumer.
            reap();
        }
        return true;
    }

    static void stop(){
        enable(false);
        active.clear();
        owner=null;
    }

    static void loaded(ChunkEvent.Load event){
        var server=owner;
        if(server==null || Thread.currentThread()!=server.getRunningThread() || !enabled
                || RegionThreadContext.currentBinding()!=null || Kernel.executingRegion()
                || !(event.getChunk() instanceof LevelChunk chunk) || !(chunk.getLevel() instanceof ServerLevel level)
                || level.getServer()!=server || !chunk.hasAnyStructureReferences())return;
        try{capture(chunk,level);}
        catch(RuntimeException failure){refuse(failure);}
    }

    private static void refuse(RuntimeException failure){
        failures++;
        enable(false);
        LogUtils.getLogger().error("[RNR regions] structure warmup disabled",failure);
    }

    private static void capture(LevelChunk chunk,ServerLevel level){
        var source=chunk.getPos();
        // Loading callbacks can run during publication. Only capture keys here.
        for(var entry:chunk.getAllReferences().entrySet()){
            var structure=entry.getKey();
            if(structure.spawnOverrides().isEmpty() && !(structure instanceof NetherFortressStructure))continue;
            var refs=entry.getValue().iterator();
            while(refs.hasNext()){
                long key=refs.nextLong();
                if(key==source.toLong() || Math.abs(ChunkPos.getX(key)-source.x)>8
                        || Math.abs(ChunkPos.getZ(key)-source.z)>8)continue;
                var origin=new Origin(level,key);
                if(pending.size()>=CAP){dropped++;return;}
                if(!active.containsKey(origin) && pending.add(origin))queued++;
            }
        }
    }

    private static void reap(){
        var it=active.values().iterator();
        while(it.hasNext()){
            var future=it.next();
            if(!future.isDone())continue;
            if(future.isCompletedExceptionally())failures++;
            finished++;
            it.remove();
        }
    }

    static void tick(){
        var server=owner;
        if(server==null || Thread.currentThread()!=server.getRunningThread())return;
        if(!active.isEmpty())reap();
        if(!enabled || pending.isEmpty() || RegionThreadContext.currentBinding()!=null || Kernel.executingRegion())return;
        try{schedule(server);}
        catch(RuntimeException failure){refuse(failure);}
    }

    private static void schedule(MinecraftServer server){
        int budget=STARTS_PER_TICK;
        var it=pending.iterator();
        while(budget>0 && active.size()<ACTIVE && it.hasNext()){
            var origin=it.next();
            it.remove();
            var level=origin.level;
            if(server.getLevel(level.dimension())!=level){unavailable++;continue;}
            var cache=level.getChunkSource();
            var holder=((VisibleChunks)cache).ahead$visible(origin.key);
            if(holder==null || holder.getTicketLevel()>ChunkLevel.byStatus(STARTS)){unavailable++;continue;}
            if(holder.getChunkIfPresent(STARTS)!=null){hot++;continue;}
            // Public getChunkFuture calls managedBlock even with create=false. No new tickets.
            active.put(origin,holder.scheduleChunkGenerationTask(STARTS,cache.chunkMap));
            started++;
            peak=Math.max(peak,active.size());
            budget--;
        }
    }

    public static String status(){
        return "enabled="+enabled+" queued="+queued+" hot="+hot+" started="+started+" finished="+finished
            +" unavailable="+unavailable+" dropped="+dropped+" cleared="+cleared+" pending="+pending.size()
            +" active="+active.size()+" peak="+peak+" failures="+failures;
    }
}
