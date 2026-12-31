package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.rnr.ahead.kernel.RecipeLane;
import dev.rnr.ahead.kernel.Controller;
import dev.rnr.ahead.kernel.RadarOwner;
import dev.rnr.ahead.kernel.TickerSwap;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.*;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=RecipeManager.class,priority=800,remap=false)
abstract class WorkerRecipes implements RecipeLane {
    @Unique private final ThreadLocal<Object> ahead$context=new ThreadLocal<>();
    public ThreadLocal<Object> ahead$recipes(){return ahead$context;}

    @WrapMethod(method="polymorph$getContext()Ljava/lang/Object;",require=1,allow=1)
    private Object ahead$read(Operation<Object> original){
        return RegionWorkers.isWorkerThread()?ahead$context.get():original.call();
    }

    @WrapMethod(method="polymorph$setContext(Ljava/lang/Object;)V",require=1,allow=1)
    private void ahead$write(Object value,Operation<Void> original){
        if(RegionWorkers.isWorkerThread())ahead$context.set(value);
        else original.call(value);
    }
}

// Polymorph's RETURN injection clears the slot, including a parent's value. It also misses throws.
// Dispatch verifies the original BoundTickingBlockEntity.tick bytecode. Keep its body intact.
@Mixin(targets="net.minecraft.world.level.chunk.LevelChunk$RebindableTickingBlockEntityWrapper",remap=false)
abstract class RecipeTicker implements RadarOwner.Slot,TickerSwap.Binding {
    @Shadow private TickingBlockEntity ticker;
    // Plain receivers use their own identity. A Radar rebind always starts a new epoch.
    @Unique private volatile Object ahead$binding;
    @Unique private boolean ahead$revived;

    public BlockEntity ahead$receiver(){
        return ticker instanceof BoundSource bound?bound.ahead$blockEntity():null;
    }

    public void ahead$markRevival(BlockEntity target){
        if(ticker instanceof BoundSource bound && bound.ahead$blockEntity()==target)ahead$revived=true;
    }
    public boolean ahead$needsRegistration(BlockEntity next){
        return ticker instanceof BoundSource bound && (ahead$revived || bound.ahead$blockEntity()!=next);
    }

    @Inject(method={"<init>","rebind"},at=@At("RETURN"),require=2,allow=2)
    private void ahead$classify(CallbackInfo ci){
        if(TickerSwap.ENABLED)ahead$revived=false;
        if(!RadarOwner.ENABLED)return;
        var target=ticker;
        ahead$binding=target instanceof BoundSource bound
            ?RadarOwner.classify(target,bound.ahead$blockEntity()):target;
    }

    @Override public Object ahead$bindingEpoch(){return ahead$binding;}

    // Wrap the actual receiver. Calling the wrapper again would reread a possibly replaced ticker.
    @WrapOperation(method="tick()V",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"),require=1,allow=1)
    private void ahead$restore(TickingBlockEntity target,Operation<Void> original){
        if(TickerSwap.ENABLED && target instanceof BoundSource source
                && TickerSwap.deferTick(source.ahead$blockEntity()))return;
        if(RadarOwner.ENABLED && Controller.running()){
            Object epoch=ahead$binding;
            if(!RadarOwner.current(epoch,ahead$binding,target,ticker)){
                RadarOwner.changed();
                return;
            }
            if(epoch instanceof RadarOwner.Binding binding && binding.active()){
                var source=((BoundSource)target).ahead$blockEntity();
                if(source.getLevel() instanceof ServerLevel world){
                    if(RegionWorkers.isWorkerThread()){
                        RadarOwner.late(world,source,target,()->RadarOwner.current(epoch,ahead$binding,target,ticker));
                        return;
                    }
                    long begin=RadarOwner.beforeTick(world,source);
                    try{
                        if(!RadarOwner.current(epoch,ahead$binding,target,ticker))RadarOwner.changed();
                        else if(!source.isRemoved() && source.getLevel()==world)original.call(target);
                    }finally{RadarOwner.afterTick(begin);}
                    return;
                }
            }
        }
        if(!RegionWorkers.isWorkerThread() || !(target instanceof BoundSource bound)
            || !(bound.ahead$blockEntity().getLevel() instanceof ServerLevel level)){
            original.call(target);
            return;
        }
        var slot=RecipeLane.slot(level.getRecipeManager());
        Object parent=slot.get();
        try{original.call(target);}finally{slot.set(parent);}
    }
}

@Mixin(value=ServerLevel.class,remap=false)
abstract class RecipeBlock {
    @WrapMethod(method="tickBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V",require=1,allow=1)
    private void ahead$restore(BlockPos pos,Block block,Operation<Void> original){
        if(!RegionWorkers.isWorkerThread()){
            original.call(pos,block);
            return;
        }
        var slot=RecipeLane.slot(((ServerLevel)(Object)this).getRecipeManager());
        Object parent=slot.get();
        try{original.call(pos,block);}finally{slot.set(parent);}
    }
}
