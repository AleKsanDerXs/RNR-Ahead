package dev.rnr.ahead.kernel.mixin;

import dev.rnr.ahead.kernel.Controller;
import java.util.List;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=RegionWorkers.class,remap=false)
abstract class FinishInline {
    @Inject(method="runAllAndWait",at=@At("HEAD"),cancellable=true)
    private static void ahead$staged(List<Runnable> tasks,CallbackInfo ci){
        if(!Controller.inline())return;
        ci.cancel();
        for(Runnable task:tasks)task.run();
    }

    // An async dispatcher can already be on the stack when a world mutation trips the fence.
    @Inject(method="submit",at=@At("HEAD"),cancellable=true)
    private static void ahead$submitted(Runnable task,Consumer<Throwable> failed,CallbackInfo ci){
        if(!Controller.inline())return;
        ci.cancel();
        try{task.run();}catch(Throwable error){failed.accept(error);}
    }
}
