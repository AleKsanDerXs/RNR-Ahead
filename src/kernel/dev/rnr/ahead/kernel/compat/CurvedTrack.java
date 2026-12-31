package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import dev.rnr.ahead.kernel.TrackHandoff;
import java.util.Map;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=TrackBlockEntity.class,remap=false)
abstract class CurvedTrack {
    @Shadow Map<BlockPos,BezierConnection> connections;

    // Placement and removal have different ordering requirements. Only intercept lazy maintenance.
    @WrapOperation(method="lazyTick",at=@At(value="INVOKE",
        target="Lcom/simibubi/create/content/trains/track/TrackBlockEntity;manageFakeTracksAlong(Lcom/simibubi/create/content/trains/track/BezierConnection;Z)V"))
    private void ahead$curve(TrackBlockEntity source,BezierConnection curve,boolean remove,Operation<Void> original){
        if(!remove && source.getLevel() instanceof ServerLevel level &&
                (RegionWorkers.isWorkerThread() || (TrackHandoff.ACTIVE && level.getServer().isSameThread()
                        && dev.rnr.ahead.kernel.Controller.running() && !dev.rnr.ahead.kernel.Controller.draining()))){
            var key=curve.getKey();
            java.util.function.BooleanSupplier same=()->connections.get(key)==curve && curve.isPrimary();
            Runnable refresh=()->original.call(source,curve,false);
            if(RegionWorkers.isWorkerThread())
                TrackHandoff.enqueue(level,source,same,()->ahead$loaded(level,source,curve,same,refresh));
            else
                ahead$loaded(level,source,curve,same,refresh);
            return;
        }
        original.call(source,curve,remove);
    }
    @org.spongepowered.asm.mixin.Unique private BezierConnection ahead$target;
    @org.spongepowered.asm.mixin.Unique private Map<Pair<Integer,Integer>,Double> ahead$batch;

    // Only one invocation consumes the override. Nested placement and removal keep their own map.
    @WrapOperation(method="manageFakeTracksAlong",require=1,allow=1,at=@At(value="INVOKE",
        target="Lcom/simibubi/create/content/trains/track/BezierConnection;rasterise()Ljava/util/Map;"))
    private Map<Pair<Integer,Integer>,Double> ahead$raster(BezierConnection curve,Operation<Map<Pair<Integer,Integer>,Double>> original){
        if(ahead$target!=curve)return original.call(curve);
        var result=ahead$batch;
        ahead$target=null;
        ahead$batch=null;
        return result;
    }

    @org.spongepowered.asm.mixin.Unique
    private void ahead$run(BezierConnection curve,Map<Pair<Integer,Integer>,Double> entries,Runnable refresh){
        if(entries.isEmpty())return;
        if(ahead$target!=null)throw new IllegalStateException("unconsumed rail batch");
        ahead$target=curve;
        ahead$batch=entries;
        try{refresh.run();}
        finally{ahead$target=null;ahead$batch=null;}
    }

    @org.spongepowered.asm.mixin.Unique
    private void ahead$loaded(ServerLevel level,TrackBlockEntity source,BezierConnection curve,
                              java.util.function.BooleanSupplier same,Runnable refresh){
        if(!TrackHandoff.ACTIVE){refresh.run();return;}
        var origin=curve.bePositions.getFirst();
        var cells=curve.rasterise();
        java.util.LinkedHashMap<Pair<Integer,Integer>,Double> hot=null;
        java.util.HashMap<Long,Map<Pair<Integer,Integer>,Double>> cold=null;
        long last=0;
        boolean first=true,loaded=false;
        for(var entry:cells.entrySet()){
            var key=entry.getKey();
            int x=(origin.getX()+key.getFirst())>>4, z=(origin.getZ()+key.getSecond())>>4;
            long chunk=net.minecraft.world.level.ChunkPos.asLong(x,z);
            if(first || chunk!=last){
                loaded=level.getChunkSource().getChunkNow(x,z)!=null;
                first=false;
                last=chunk;
            }
            if(loaded)continue;
            if(hot==null){
                hot=new java.util.LinkedHashMap<>(cells);
                cold=new java.util.HashMap<>();
            }
            hot.remove(key);
            cold.computeIfAbsent(chunk,ignored->new java.util.LinkedHashMap<>()).put(key,entry.getValue());
        }
        if(hot==null){refresh.run();return;}
        for(var entry:cold.entrySet()){
            long chunk=entry.getKey();
            var batch=entry.getValue();
            if(!TrackHandoff.offer(level,source,same,()->ahead$run(curve,batch,refresh),
                    net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk)))
                hot.putAll(batch);
        }
        ahead$run(curve,hot,refresh);
    }
}
