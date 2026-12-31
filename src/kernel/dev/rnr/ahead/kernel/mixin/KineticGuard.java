package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.belt.BeltBlockEntity;
import dev.rnr.ahead.kernel.KineticHandoff;
import dev.rnr.ahead.kernel.RadarOwner;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=Level.class,priority=1100,remap=false)
abstract class KineticGuard {
    // Use Tessellate's whole ticker continuation, before belt setup or attachKinetics mutates anything.
    @WrapOperation(method="tessellate$tickBlockEntity(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/entity/TickingBlockEntity;Lnet/minecraft/core/BlockPos;)V",
        at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/CompatibilityTicks;deferBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntityType;Ljava/lang/Runnable;)Z"),
        require=1,allow=1)
    private static boolean ahead$deferKinetics(BlockEntityType<?> type,Runnable tick,Operation<Boolean> original,
                                              @Local(ordinal=0) BlockEntity source,
                                              @Local(argsOnly=true) TickingBlockEntity wrapper){
        if(original.call(type,tick))return true;
        if(source instanceof KineticBlockEntity machine && (machine.updateSpeed
                || (machine instanceof BeltBlockEntity belt && belt.beltLength==0))
                && RegionWorkers.isWorkerThread() && source.getLevel() instanceof ServerLevel level){
            if(RadarOwner.ENABLED && wrapper instanceof RadarOwner.Slot slot){
                Object epoch=slot.ahead$bindingEpoch();
                KineticHandoff.defer(level,source,tick,()->slot.ahead$bindingEpoch()==epoch);
            }else KineticHandoff.defer(level,source,tick,null);
            return true;
        }
        return false;
    }
}
