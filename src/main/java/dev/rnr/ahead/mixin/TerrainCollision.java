package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Terrain;
import org.spongepowered.asm.mixin.*;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.google.common.collect.AbstractIterator;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.phys.AABB;

@Mixin(BlockCollisions.class)
abstract class TerrainCollision<T> extends AbstractIterator<T> {
    @Shadow @Final private AABB box;
    @Shadow @Final private CollisionGetter collisionGetter;

    @WrapMethod(method="computeNext")
    private T ahead$next(Operation<T> original) {
        if (!Terrain.empty(collisionGetter,box)) return original.call();
        if (Terrain.apply()) return endOfData();
        T actual=original.call();
        if (actual!=null) Terrain.mismatch("block collisions");
        return actual;
    }
}
