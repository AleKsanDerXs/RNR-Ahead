package bench105.mixin;

import bench105.ContactRun;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerLevel;

@Mixin(targets="dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline",remap=false)
abstract class SceneSpan {
    @Shadow @Final private ServerLevel level;
    private static final String STEP="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;step(JD)V";
    @Inject(method="physicsTick(D)V",at=@At("HEAD"))
    private void contact$start(double dt,CallbackInfo ci){ContactRun.enter(level);}
    @Inject(method="physicsTick(D)V",at=@At(value="INVOKE",target=STEP))
    private void contact$before(double dt,CallbackInfo ci){ContactRun.before(level);}
    @Inject(method="physicsTick(D)V",at=@At(value="INVOKE",target=STEP,shift=At.Shift.AFTER))
    private void contact$after(double dt,CallbackInfo ci){ContactRun.after(level);}
    @Inject(method="physicsTick(D)V",at=@At("RETURN"))
    private void contact$end(double dt,CallbackInfo ci){ContactRun.leave(level);}
    @ModifyExpressionValue(method="processCollisionEffects()V",at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/physics/impl/rapier/Rapier3D;clearCollisions(J)[D"))
    private double[] contact$records(double[] data){return ContactRun.contacts(level,data);}
}

@Mixin(targets="com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity",remap=false)
abstract class MillSpan {
    @Inject(method="tick()V",at=@At("HEAD"))
    private void contact$mill(CallbackInfo ci){ContactRun.mill((net.minecraft.world.level.block.entity.BlockEntity)(Object)this);}
}
