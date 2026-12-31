package dev.rnr.ahead.kernel.mixin;

import dev.rnr.ahead.kernel.SpawnPlan;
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
