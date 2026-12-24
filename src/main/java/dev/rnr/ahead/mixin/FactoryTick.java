package dev.rnr.ahead.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.FactoryMemory;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets="com.simibubi.create.foundation.blockEntity.SmartBlockEntityTicker",remap=false)
abstract class FactoryTick {
    @WrapMethod(method="tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/BlockEntity;)V")
    private void ahead$source(Level level,BlockPos pos,BlockState state,BlockEntity be,Operation<Void> original){
        FactoryMemory memory=FactoryMemory.current();
        if(memory==null){
            original.call(level,pos,state,be);
            return;
        }
        var old=memory.swap(be);
        try{original.call(level,pos,state,be);}
        finally{memory.swap(old);}
    }
}
