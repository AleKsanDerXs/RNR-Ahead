package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.ShipState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
abstract class ShipGuard {
    @ModifyVariable(
        method = {"assembleBlocks(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/core/BlockPos;Ljava/lang/Iterable;"
            + "Ldev/ryanhcode/sable/companion/math/BoundingBox3ic;)"
            + "Ldev/ryanhcode/sable/sublevel/ServerSubLevel;",
            "moveBlocks(Lnet/minecraft/server/level/ServerLevel;"
            + "Ldev/ryanhcode/sable/api/SubLevelAssemblyHelper$AssemblyTransform;Ljava/lang/Iterable;)V"},
        at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 2, allow = 2)
    private static ServerLevel ahead$beforeAssembly(ServerLevel level) {
        ShipState.beforeChange(level, "Sable ship assembly");
        return level;
    }
}

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer", remap = false)
abstract class ShipAllocation {
    @Shadow
    public abstract Level getLevel();

    @Inject(method = "allocateSubLevel(Ljava/util/UUID;II"
        + "Ldev/ryanhcode/sable/companion/math/Pose3d;)Ldev/ryanhcode/sable/sublevel/SubLevel;",
        at = @At("HEAD"), require = 1)
    private void ahead$beforeAllocation(CallbackInfoReturnable<?> callback) {
        if (getLevel() instanceof ServerLevel level) {
            ShipState.beforeChange(level, "Sable ship allocation");
        }
    }
}
