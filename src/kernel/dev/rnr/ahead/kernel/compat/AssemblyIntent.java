package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.kernel.ShipState;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

// Both mechanisms resolve mutable Sable bodies by UUID, even without an assembly request.
@Mixin(targets="dev.simulated_team.simulated.content.blocks.swivel_bearing.SwivelBearingBlockEntity",remap=false)
abstract class SwivelLink implements dev.rnr.ahead.kernel.RadarOwner.Swivel {}

@Mixin(targets="dev.simulated_team.simulated.content.blocks.rope.rope_winch.RopeWinchBlockEntity",remap=false)
abstract class WinchLink implements dev.rnr.ahead.kernel.RadarOwner.Winch {}

// SimAssemblyHelper can disassemble Create contraptions before Sable's assembly hook.
// Move the whole requested tick, including the flag reset and post-assembly linkage.
@Mixin(targets="dev.simulated_team.simulated.content.blocks.swivel_bearing.SwivelBearingBlockEntity",remap=false)
abstract class SwivelIntent {
    @Shadow public boolean assembleNextTick;

    @WrapMethod(method="tick()V")
    private void ahead$swivel(Operation<Void> original){
        if(assembleNextTick && ShipState.handoff((BlockEntity)(Object)this,()->original.call()))return;
        original.call();
    }
}

@Mixin(targets="dev.simulated_team.simulated.content.blocks.physics_assembler.PhysicsAssemblerBlockEntity",remap=false)
abstract class PhysicsIntent {
    @WrapMethod(method="assembleOrDisassemble()V")
    private void ahead$assembler(Operation<Void> original){
        if(!ShipState.handoff((BlockEntity)(Object)this,()->original.call()))original.call();
    }
}
