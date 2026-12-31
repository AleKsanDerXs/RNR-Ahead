package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.GroundUpdates;
import dev.ryanhcode.sable.SableCommonEvents;
import dev.ryanhcode.sable.api.math.LevelReusedVectors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Shadow;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Sable 2.0.6 mutates this scratch before testing whether any ship intersects the entity.
@Mixin(value=Level.class,priority=1200,remap=false)
abstract class SableVectors {
    @Unique private final ThreadLocal<LevelReusedVectors> ahead$vectors=ThreadLocal.withInitial(LevelReusedVectors::new);

    @Inject(method="sable$getJOMLSink()Ldev/ryanhcode/sable/api/math/LevelReusedVectors;",
        at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private void ahead$local(CallbackInfoReturnable<LevelReusedVectors> ci){
        ci.setReturnValue(ahead$vectors.get());
    }
}

// Move the entire scheduled call before the first block write, not just Sable's notification.
@Mixin(value=ServerLevel.class,remap=false)
abstract class BoundaryFluid implements GroundUpdates.FluidAccess {
    @Shadow private void tickFluid(BlockPos pos,Fluid type){throw new AssertionError();}

    @Inject(method="tickFluid(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/Fluid;)V",
            at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private void ahead$border(BlockPos pos,Fluid type,CallbackInfo ci){
        if(GroundUpdates.offerFluid((ServerLevel)(Object)this,pos,type))ci.cancel();
    }

    @Override public void ahead$replayFluid(BlockPos pos,Fluid type){tickFluid(pos,type);}
}

@Mixin(value=SableCommonEvents.class,remap=false)
abstract class SableTerrain {
    @Inject(method="handleBlockChange",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private static void ahead$ground(ServerLevel level,LevelChunk chunk,int x,int y,int z,
                                     BlockState before,BlockState after,CallbackInfo ci){
        if(GroundUpdates.offer(level,chunk,x,y,z,before,after))ci.cancel();
    }
}
