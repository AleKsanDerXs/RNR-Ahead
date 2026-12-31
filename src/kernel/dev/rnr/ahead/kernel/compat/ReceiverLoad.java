package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.rnr.ahead.kernel.TickerSwap;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.PlatformHooks;

@Mixin(BlockEntity.class)
abstract class ReceiverLoad implements TickerSwap.Receiver {
    @Unique private volatile TickerSwap.Load ahead$load;

    public TickerSwap.Load ahead$pendingLoad(){return ahead$load;}
    public TickerSwap.Load ahead$requireLoad(){return ahead$load=new TickerSwap.Load();}
}

@Mixin(value=PlatformHooks.class,remap=false)
abstract class RegionalLoad {
    @WrapMethod(method="drainFreshBlockEntities",require=1,allow=1)
    private static void ahead$batch(Level level,Consumer<BlockEntity> consumer,Operation<Void> original){
        if(!TickerSwap.ENABLED)original.call(level,consumer);
        else TickerSwap.drainFresh(()->original.call(level,consumer));
    }

    @WrapMethod(method="onBlockEntityLoad",require=1,allow=1)
    private static void ahead$regionalLoad(BlockEntity receiver,Operation<Void> original){
        // A reentrant onLoad can install another admission on the same instance.
        TickerSwap.Load load=TickerSwap.ENABLED?((TickerSwap.Receiver)receiver).ahead$pendingLoad():null;
        original.call(receiver);
        if(load!=null)TickerSwap.loaded(load);
    }
}

@Mixin(value=Level.class,remap=false)
abstract class SerialLoad {
    @WrapOperation(method="tickBlockEntities",require=1,allow=1,
        at=@At(value="INVOKE",target="Ljava/util/ArrayList;forEach(Ljava/util/function/Consumer;)V"))
    private void ahead$serialBatch(ArrayList<BlockEntity> fresh,Consumer<BlockEntity> consumer,Operation<Void> original){
        if(!TickerSwap.ENABLED)original.call(fresh,consumer);
        else TickerSwap.drainFresh(()->original.call(fresh,consumer));
    }

    // A stop between callback delivery and the next snapshot hands loading to vanilla.
    @WrapOperation(method="lambda$tickBlockEntities$0",require=1,allow=1,
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/entity/BlockEntity;onLoad()V"))
    private static void ahead$serialLoad(BlockEntity receiver,Operation<Void> original){
        TickerSwap.Load load=TickerSwap.ENABLED?((TickerSwap.Receiver)receiver).ahead$pendingLoad():null;
        original.call(receiver);
        if(load!=null)TickerSwap.loaded(load);
    }
}
