package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.rnr.ahead.kernel.TickerSwap;
import java.util.Collection;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=LevelChunk.class,remap=false)
abstract class SeparateTicker {
    @Shadow @Final private Map<BlockPos,TickingBlockEntity> tickersInLevel;
    @Shadow private void removeBlockEntityTicker(BlockPos pos){throw new AssertionError();}
    @Shadow private boolean isInLevel(){throw new AssertionError();}

    // This exact vanilla path schedules addFreshBlockEntities after installing the ticker.
    // Plain state rebinds without a matching onLoad must never arm the receiver.
    @Inject(method="addAndRegisterBlockEntity",require=1,allow=1,
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/chunk/LevelChunk;updateBlockEntityTicker(Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
    private void ahead$awaitLoad(BlockEntity next,CallbackInfo ci,
                                 @Share("aheadLoad") LocalRef<TickerSwap.Load> token){
        token.set(null);
        if(TickerSwap.active() && next.getLevel() instanceof ServerLevel level
                && level==((LevelChunk)(Object)this).getLevel())
            token.set(((TickerSwap.Receiver)next).ahead$requireLoad());
    }

    // Carry this invocation's token even if updateBlockEntityTicker re-entered
    // registration and installed a newer token on the same instance.
    @WrapOperation(method="addAndRegisterBlockEntity",require=1,allow=1,
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;addFreshBlockEntities(Ljava/util/Collection;)V"))
    private void ahead$postFresh(Level level,Collection<BlockEntity> fresh,Operation<Void> original,
                                 @Share("aheadLoad") LocalRef<TickerSwap.Load> token){
        var load=token.get();
        if(load==null)original.call(level,fresh);
        else TickerSwap.postFresh(load,()->original.call(level,fresh));
    }

    // A validated setBlockEntity can revive the same instance. Remember that it was
    // removed, but do not detach until vanilla actually requests a non-null ticker.
    @Inject(method="setBlockEntity",require=1,allow=1,
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/block/entity/BlockEntity;clearRemoved()V"))
    private void ahead$revival(BlockEntity next,CallbackInfo ci){
        if(!TickerSwap.active() || !(next.getLevel() instanceof ServerLevel level)
                || ((LevelChunk)(Object)this).getLevel()!=level || !TickerSwap.owns(level,next.getBlockPos()))return;
        if(tickersInLevel.get(next.getBlockPos()) instanceof TickerSwap.Binding binding && next.isRemoved())
            binding.ahead$markRevival(next);
    }

    // Keep the original compute and its addBlockEntityTicker callback. In particular,
    // a worker never appends directly to the live iteration list.
    @Inject(method="updateBlockEntityTicker",require=1,allow=1,
        at=@At(value="INVOKE",target="Ljava/util/Map;compute(Ljava/lang/Object;Ljava/util/function/BiFunction;)Ljava/lang/Object;"))
    private void ahead$separate(BlockEntity next,CallbackInfo ci){
        if(!TickerSwap.active() || !(next.getLevel() instanceof ServerLevel level)
                || ((LevelChunk)(Object)this).getLevel()!=level || !isInLevel())return;
        var pos=next.getBlockPos();
        if(!TickerSwap.owns(level,pos))return;
        var old=tickersInLevel.get(pos);
        if(old instanceof TickerSwap.Binding binding && binding.ahead$needsRegistration(next)){
            removeBlockEntityTicker(pos);
            TickerSwap.retire(level,old);
        }
    }
}
