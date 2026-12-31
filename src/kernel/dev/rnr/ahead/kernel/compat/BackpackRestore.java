package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.BackpackLoads;
import dev.rnr.ahead.kernel.ShipState;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackBlockEntity",remap=false)
abstract class BackpackRestore {
    @Shadow private ItemStack pendingLoadedBackpack;
    @Shadow private BlockPos controllerPos;
    @Unique private boolean ahead$fromDisk;
    @Unique private boolean ahead$unchanged;

    @WrapMethod(method="onLoad()V")
    private void ahead$loaded(Operation<Void> original){
        if(pendingLoadedBackpack==null || controllerPos!=null || ahead$fromDisk
                || !BackpackLoads.accepting((BlockEntity)(Object)this)){
            original.call();
            return;
        }
        ahead$fromDisk=true;
        var previous=BackpackLoads.restoring((BlockEntity)(Object)this);
        try{original.call();}finally{
            BackpackLoads.restoring(previous);
            ahead$fromDisk=ahead$unchanged=false;
        }
    }

    @WrapOperation(method="refreshRenderState",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private boolean ahead$state(Level level,BlockPos pos,BlockState next,Operation<Boolean> original){
        boolean same=ahead$fromDisk && level.getBlockState(pos)==next;
        if(ahead$fromDisk && !same)BackpackLoads.beforeAccess((BlockEntity)(Object)this);
        boolean changed=original.call(level,pos,next);
        ahead$unchanged=same && !changed && level.getBlockState(pos)==next;
        return changed;
    }

    @WrapOperation(method="refreshRenderState",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;updateNeighborsAt(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"))
    private void ahead$notify(Level level,BlockPos pos,Block block,Operation<Void> original){
        boolean eligible=ahead$fromDisk && ahead$unchanged;
        ahead$unchanged=false;
        var source=(BlockEntity)(Object)this;
        if(eligible && level instanceof ServerLevel server && BackpackLoads.offer(server,source,pos,block))return;
        if(ahead$fromDisk && !eligible)BackpackLoads.beforeAccess(source);
        original.call(level,pos,block);
    }

    @WrapOperation(method="onLoad",at=@At(value="INVOKE",
        target="Lnet/p3pp3rf1y/sophisticatedbackpacks/backpack/BackpackBlockEntity;registerWithControllerOnLoad()V"))
    private void ahead$register(net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackBlockEntity self,
                                Operation<Void> original){
        if(ahead$fromDisk && BackpackLoads.follow((BlockEntity)(Object)this,()->original.call(self)))return;
        original.call(self);
    }

    @Inject(method={"getBackpackWrapper","getExternalItemHandler","getStorageWrapper"},at=@At("HEAD"),require=3)
    private void ahead$access(CallbackInfoReturnable<?> ci){
        if(!ahead$fromDisk)BackpackLoads.beforeAccess((BlockEntity)(Object)this);
    }

    @Inject(method={"setRemoved","onChunkUnloaded"},at=@At("HEAD"),require=2)
    private void ahead$detach(CallbackInfo ci){BackpackLoads.removed((BlockEntity)(Object)this);}
}

@Mixin(MinecraftServer.class)
abstract class BackpackSave {
    // saveEverything writes player inventories before saveAllChunks. Keep both gates:
    // callers may save chunks directly, or enqueue regional changes while saving players.
    @WrapMethod(method="saveEverything(ZZZ)Z",require=1,allow=1)
    private boolean ahead$playersAndWorld(boolean silent,boolean flush,boolean forced,Operation<Boolean> original){
        return ahead$guardSave(silent,flush,forced,original);
    }

    @WrapMethod(method="saveAllChunks(ZZZ)Z",require=1,allow=1)
    private boolean ahead$save(boolean silent,boolean flush,boolean forced,Operation<Boolean> original){
        return ahead$guardSave(silent,flush,forced,original);
    }

    @Unique private boolean ahead$guardSave(boolean silent,boolean flush,boolean forced,Operation<Boolean> original){
        var server=(MinecraftServer)(Object)this;
        if(!dev.rnr.ahead.kernel.RadarDelivery.beforeSave(server))return false;
        if(!BackpackLoads.beforeSave(server))return false;
        try{return original.call(silent,flush,forced);}
        finally{BackpackLoads.afterSave();}
    }
}

@Mixin(ChunkMap.class)
abstract class BackpackAutosave {
    @Shadow @Final private ServerLevel level;
    @Inject(method="saveChunkIfNeeded",at=@At("HEAD"),cancellable=true)
    private void ahead$pending(ChunkHolder holder,CallbackInfoReturnable<Boolean> ci){
        if(!ShipState.savingAllowed() || BackpackLoads.pending(level,holder.getPos()))ci.setReturnValue(false);
    }
}

@Mixin(BlockEntity.class)
abstract class BackpackSignal {
    // Preserve blockEntityChanged (dirty flag). Only the following comparator scan may wait.
    @WrapOperation(method="setChanged(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;updateNeighbourForOutputSignal(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;)V"),
        require=1,allow=1)
    private static void ahead$signal(Level level,BlockPos pos,Block block,Operation<Void> original){
        if(block instanceof net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackBlock){
            var immutable=pos.immutable();
            if(BackpackLoads.deferSignal(level,immutable,block,()->original.call(level,immutable,block)))return;
        }
        original.call(level,pos,block);
    }
}
