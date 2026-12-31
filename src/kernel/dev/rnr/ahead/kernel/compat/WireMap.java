package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.rnr.ahead.kernel.WireChannels;
import edn.stratodonut.drivebywire.wire.WireNetworkManager;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.concurrent.ConcurrentHashMap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="edn.stratodonut.drivebywire.wire.WireNetworkManager",remap=false)
abstract class WireMap {
    @Shadow @Final @Mutable private Map<Long, Map<String, Integer>> sourceValues;

    @Shadow @Final @Mutable private Map<Long,?> sinks;

    // Regions publish different positions. Do not hold a lock while notifying a sink.
    @Inject(method="<init>",at=@At("RETURN"))
    private void ahead$index(CallbackInfo ci){
        sourceValues=new ConcurrentHashMap<>(sourceValues);
        sinks=new ConcurrentHashMap<>(sinks);
    }

    @WrapOperation(method={"setSource","getCurrentSignal","remapMovedBlockInternal"},require=4,allow=4,
        at=@At(value="INVOKE",target="Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"))
    private Object ahead$position(Map<?,?> map,Object key,Function<?,?> factory,Operation<Object> original){
        if(map!=sourceValues)return original.call(map,key,factory);
        return new WireChannels((ConcurrentMap<Long,Map<String,Integer>>)sourceValues,(Long)key);
    }

    // Remapping discards the world channel from the *detached* map before merging it.
    @WrapOperation(method="remapMovedBlockInternal",require=4,allow=4,
        at=@At(value="INVOKE",target="Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object ahead$detach(Map<?,?> map,Object key,Operation<Object> original){
        Object value=original.call(map,key);
        return map==sourceValues && value instanceof Map<?,?> channels ? new HashMap<>(channels) : value;
    }

    // The last channel removes its position atomically. A later unconditional delete loses new channels.
    @WrapOperation(method="setSource",require=2,allow=2,
        at=@At(value="INVOKE",target="Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object ahead$remove(Map<?,?> map,Object key,Operation<Object> original){
        if(map==sourceValues)return null;
        return original.call(map,key);
    }

    // A worker must not mutate a sink node, notify another region or split a write from its pulse.
    // Leave the frequent, unconnected neighbor updates on their owning workers.
    @Inject(method="setSource",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private void ahead$send(Level level,BlockPos pos,String channel,int signal,CallbackInfo ci){
        if(RegionWorkers.isWorkerThread() && level instanceof ServerLevel server && sinks.containsKey(pos.asLong())){
            BlockPos source=pos.immutable();
            var manager=(WireNetworkManager)(Object)this;
            ahead$deliver(server,()->manager.setSource(server,source,channel,signal));
            ci.cancel();
        }
    }

    @Inject(method="clearSourceSignals",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private void ahead$clear(Level level,BlockPos pos,CallbackInfo ci){
        if(RegionWorkers.isWorkerThread() && level instanceof ServerLevel server && sinks.containsKey(pos.asLong())){
            BlockPos source=pos.immutable();
            var manager=(WireNetworkManager)(Object)this;
            ahead$deliver(server,()->manager.clearSourceSignals(server,source));
            ci.cancel();
        }
    }

    @Unique private static void ahead$deliver(ServerLevel level,Runnable action){
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,()->{
            var server=level.getServer();
            if(server.getRunningThread()!=Thread.currentThread() || RegionWorkers.anyTaskInFlight())
                throw new IllegalStateException("unsafe wire delivery");
            if(server.getLevel(level.dimension())==level)action.run();
        });
    }
}
