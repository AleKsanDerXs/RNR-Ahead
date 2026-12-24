package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Terrain;
import org.spongepowered.asm.mixin.*;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.google.common.collect.AbstractIterator;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeper",remap=false)
abstract class TerrainLithium extends AbstractIterator<VoxelShape> {
    @Shadow @Final private AABB box;
    @Shadow @Final private Level world;
    @Shadow private VoxelShape maxShape;
    @Unique private boolean ahead$tested;
    @Unique private boolean ahead$audit;

    @Inject(method="computeNext()Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("HEAD"),cancellable=true)
    private void ahead$skip(CallbackInfoReturnable<VoxelShape> ci) {
        if (ahead$tested) return;
        ahead$tested=true;
        if (!Terrain.lithium(world,box)) return;
        if (Terrain.apply()) ci.setReturnValue(endOfData());
        else ahead$audit=true;
    }

    @Inject(method="computeNext()Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("RETURN"))
    private void ahead$verify(CallbackInfoReturnable<VoxelShape> ci) {
        if (ahead$audit && (ci.getReturnValue()!=null || maxShape!=null)) Terrain.mismatch("Lithium collision");
    }
}
