package dev.rnr.ahead.kernel.mixin;

import dev.rnr.ahead.kernel.SpawnPlan;
import dev.rnr.ahead.kernel.Controller;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.mixin.ChunkMapInvoker;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import it.unimi.dsi.fastutil.longs.LongSet;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.MainThreadBoundaries;

@Mixin(value=NaturalSpawner.SpawnState.class,remap=false)
abstract class SpawnCaps implements SpawnPlan.Binding {
    @Unique private volatile SpawnPlan.Batch ahead$capBatch;
    public SpawnPlan.Batch ahead$batch(){return ahead$capBatch;}
    public void ahead$bind(SpawnPlan.Batch v){ahead$capBatch=v;}
}

@Mixin(value=ServerChunkCache.class,remap=false,priority=1300)
abstract class SpawnDispatch {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private ChunkMap chunkMap;
    @Shadow @Final private DistanceManager distanceManager;

    // Tessellate 1.2.13 routes by section. A single collection uses a fixed topology.
    // Cache only the output list, never eligibility, holder readiness or a prior tick.
    @WrapOperation(method="tessellate$prepareRegionalChunks",require=1,allow=1,at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/ServerChunkCache;tessellate$collectTickingChunks(Lorg/texboobcat/tessellate/region/LevelRegionIndex;Ljava/util/Map;Ljava/util/List;Lit/unimi/dsi/fastutil/longs/LongSet;Z)V"))
    private void ahead$collect(ServerChunkCache source,LevelRegionIndex index,Map<Integer,List<LevelChunk>> groups,
            List<LevelChunk> unowned,LongSet eligible,boolean spawning,Operation<Void> original){
        if(!Controller.canGroup() || index.regionizer().sectionShift()!=2 || index.regionizer().hasPendingChanges()){
            original.call(source,index,groups,unowned,eligible,spawning);
            return;
        }
        var view=(ChunkMapInvoker)chunkMap;
        long[] keys=new long[256];
        @SuppressWarnings("unchecked")
        List<LevelChunk>[] targets=(List<LevelChunk>[])new List<?>[keys.length];
        for(var holder:view.tessellate$getChunks()){
            var chunk=holder.getTickingChunk();
            if(chunk==null)continue;
            var pos=chunk.getPos();
            int x=pos.x>>2,z=pos.z>>2;
            long key=((long)x<<32)|(z&0xffffffffL);
            int slot=(x*31+z)&255;
            List<LevelChunk> out=targets[slot];
            if(out==null || keys[slot]!=key){
                var region=index.regionForChunk(pos);
                out=region==null?unowned:groups.computeIfAbsent(region.id(),id->new ArrayList<>());
                keys[slot]=key;
                targets[slot]=out;
            }
            out.add(chunk);
            if(spawning && ((level.isNaturalSpawningAllowed(pos) && view.tessellate$anyPlayerCloseEnoughForSpawning(pos))
                    || PlatformHooks.shouldForceTicks(level,distanceManager,pos.toLong())))eligible.add(pos.toLong());
        }
    }

    @WrapOperation(method="tessellate$prepareRegionalChunks",require=1,allow=1,at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/NaturalSpawner;createState(ILjava/lang/Iterable;Lnet/minecraft/world/level/NaturalSpawner$ChunkGetter;Lnet/minecraft/world/level/LocalMobCapCalculator;)Lnet/minecraft/world/level/NaturalSpawner$SpawnState;"))
    private NaturalSpawner.SpawnState ahead$snapshot(int count,Iterable<Entity> entities,
            NaturalSpawner.ChunkGetter chunks,LocalMobCapCalculator caps,Operation<NaturalSpawner.SpawnState> original){
        var game=original.call(count,entities,chunks,caps);
        SpawnPlan.prepare(level,count,entities,chunks,game);
        return game;
    }

    @WrapOperation(method="tessellate$spawnMobs",require=1,allow=1,at=@At(value="INVOKE",
        target="Lorg/texboobcat/tessellate/region/DeferredMainThreadWork;defer(Lorg/texboobcat/tessellate/region/MainThreadBoundaries$Boundary;Ljava/lang/Runnable;)V"))
    private void ahead$worker(MainThreadBoundaries.Boundary kind,Runnable task,Operation<Void> defer,
                              @Local(argsOnly=true) NaturalSpawner.SpawnState caps){
        var batch=SpawnPlan.lookup(caps);
        if(batch==null)defer.call(kind,task);
        else SpawnPlan.execute(batch,level,task);
    }

    // Unowned chunks and Sable owners must draw against the same caps as the workers.
    @WrapOperation(method="tessellate$spawnMobs",require=1,allow=1,at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/ServerChunkCache;tessellate$spawnForChunk(Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/NaturalSpawner$SpawnState;Z)V"))
    private void ahead$main(ServerChunkCache cache,LevelChunk chunk,NaturalSpawner.SpawnState caps,
                            boolean periodic,Operation<Void> call){
        var batch=SpawnPlan.lookup(caps);
        if(batch==null)call.call(cache,chunk,caps,periodic);
        else SpawnPlan.execute(batch,level,()->call.call(cache,chunk,caps,periodic));
    }
}
