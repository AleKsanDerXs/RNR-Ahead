package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=TessellateApi.class,remap=false)
abstract class EmptyRules {
    @WrapMethod(method="requiresMainThreadBlockEntityTick(Lnet/minecraft/world/level/block/entity/BlockEntityType;)Z",require=1,allow=1)
    private static boolean ahead$empty(BlockEntityType<?> type,Operation<Boolean> original){
        // Consult both live sources on every call, so registration needs no cache invalidation.
        if(type!=null && RegionWorkers.isWorkerThread() && !TessellateApi.hasMainThreadBlockEntityTypes())return false;
        return original.call(type);
    }
}
