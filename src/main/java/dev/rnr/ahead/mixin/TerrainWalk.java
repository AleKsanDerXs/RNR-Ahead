package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Terrain;
import org.spongepowered.asm.mixin.*;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.*;

@Mixin(WalkNodeEvaluator.class)
abstract class TerrainWalk {
    @WrapMethod(method="getPathTypeStatic(Lnet/minecraft/world/level/pathfinder/PathfindingContext;Lnet/minecraft/core/BlockPos$MutableBlockPos;)Lnet/minecraft/world/level/pathfinder/PathType;")
    private static PathType ahead$cell(PathfindingContext ctx, BlockPos.MutableBlockPos pos, Operation<PathType> original) {
        if (!Terrain.walk(ctx.level(),pos)) return original.call(ctx,pos);
        if (Terrain.apply()) return PathType.WALKABLE;
        PathType actual=original.call(ctx,pos);
        if (actual!=PathType.WALKABLE) Terrain.mismatch("walkability");
        return actual;
    }
}
