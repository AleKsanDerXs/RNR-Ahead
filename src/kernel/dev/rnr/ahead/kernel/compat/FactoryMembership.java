package dev.rnr.ahead.kernel.compat;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.rnr.ahead.kernel.FactoryPlan;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value=KineticBlockEntity.class,remap=false)
abstract class FactoryMembership implements FactoryPlan.Membership {
    @Shadow private int networkSize;
    @Override public int ahead$networkSize(){return networkSize;}
}
