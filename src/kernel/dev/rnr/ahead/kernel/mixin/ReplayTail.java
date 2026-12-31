package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rnr.ahead.kernel.TickerSwap;
import java.util.Deque;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;

@Mixin(value=DeferredMainThreadWork.class,remap=false)
abstract class ReplayTail {
    @Shadow @Final @Mutable private static Queue<Object> PENDING;

    @Inject(method="<clinit>",at=@At("RETURN"))
    private static void ahead$deque(CallbackInfo ci){
        PENDING=new ConcurrentLinkedDeque<>(PENDING);
    }

    @ModifyArg(method="defer(Lorg/texboobcat/tessellate/region/MainThreadBoundaries$Boundary;Ljava/lang/Runnable;)V",
        at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/DeferredMainThreadWork;defer(Lorg/texboobcat/tessellate/region/MainThreadBoundaries$Boundary;Ljava/lang/Runnable;Z)V"),
        index=1,require=1,allow=1)
    private static Runnable ahead$registration(MainThreadBoundaries.Boundary boundary,Runnable task,boolean global){
        return TickerSwap.track(boundary,task);
    }

    // Tessellate 1.2.13 already polled the failing action. Its finally block owns the counters.
    @WrapOperation(method="drain()V",require=1,allow=1,at=@At(value="INVOKE",
        target="Lorg/texboobcat/tessellate/region/MainThreadBoundaries;replay(Lorg/texboobcat/tessellate/region/MainThreadBoundaries$Boundary;Ljava/lang/String;Ljava/lang/Runnable;)V"))
    private static void ahead$restore(MainThreadBoundaries.Boundary boundary,String source,Runnable action,
                                       Operation<Void> replay,@Local(index=0) Queue<?> batch){
        try{
            replay.call(boundary,source,action);
        }catch(Throwable failure){
            // Preserve the unattempted suffix ahead of newer submissions, including reentrant ones.
            var queue=(Deque<Object>)PENDING;
            var suffix=batch.toArray();
            for(int i=suffix.length-1;i>=0;i--)queue.addFirst(suffix[i]);
            throw failure;
        }
    }
}
