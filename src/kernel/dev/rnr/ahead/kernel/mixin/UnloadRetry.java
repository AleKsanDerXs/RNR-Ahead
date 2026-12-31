package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.rnr.ahead.kernel.UnloadGuard;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ChunkMap.class,remap=false)
abstract class UnloadRetry {
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;
    @Shadow @Final private Queue<Runnable> unloadQueue;
    @Shadow @Final private LongSet toDrop;
    @Unique private boolean ahead$yieldUnload,ahead$pending;
    @Unique private long ahead$unloadStart;

    // Vanilla removes (key, holder) only after checking generation references. When a chunk
    // returns, the cancelled holder can enqueue itself forever before reaching that check.
    @Inject(method="scheduleUnload(JLnet/minecraft/server/level/ChunkHolder;)V",at=@At("HEAD"),
            cancellable=true,require=1,allow=1)
    private void ahead$checkUnload(long key,ChunkHolder holder,CallbackInfo ci){
        if(!UnloadGuard.active())return;
        if(UnloadGuard.expired(pendingUnloads.get(key),holder)){
            ci.cancel();
            return;
        }
        if(UnloadGuard.defer(holder.getGenerationRefCount(),holder.getSaveSyncFuture().isDone()))
            ahead$yieldUnload=true;
    }

    // A real pending callback stays queued. ChunkMap.hasWork keeps the close loop alive
    // while waitUntilNextTick gives generation a chance to release its reference.
    @WrapOperation(method="processUnloads",require=1,allow=1,at=@At(value="INVOKE",
            target="Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object ahead$nextUnload(Queue<?> queue,Operation<Object> original){
        if(ahead$yieldUnload && UnloadGuard.active()){
            ahead$yieldUnload=false;
            UnloadGuard.yielded();
            return null;
        }
        return original.call(queue);
    }

    @Inject(method="processUnloads",at=@At("HEAD"),require=1,allow=1)
    private void ahead$startUnload(BooleanSupplier budget,CallbackInfo ci){
        if(UnloadGuard.active())ahead$unloadStart=UnloadGuard.begin(toDrop.size(),pendingUnloads.size());
    }

    @Inject(method="processUnloads",at=@At("RETURN"),require=1,allow=1)
    private void ahead$finishUnload(BooleanSupplier budget,CallbackInfo ci){
        if(!UnloadGuard.active())return;
        boolean remaining=!pendingUnloads.isEmpty() || !toDrop.isEmpty() || !unloadQueue.isEmpty();
        UnloadGuard.end(ahead$unloadStart,ahead$pending,remaining);
        ahead$pending=remaining;
    }
}
