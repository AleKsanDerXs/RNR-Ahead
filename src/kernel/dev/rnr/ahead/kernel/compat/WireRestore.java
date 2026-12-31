package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.KineticHandoff;
import edn.stratodonut.drivebywire.blocks.WireNetworkBackupBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=WireNetworkBackupBlockEntity.class,remap=false)
abstract class WireRestore {
    // Retry countdown is local. Move the entire restore attempt before it edits graph topology.
    @Inject(method="serverTick",require=1,allow=1,cancellable=true,at=@At(value="FIELD",ordinal=0,
        target="Ledn/stratodonut/drivebywire/blocks/WireNetworkBackupBlockEntity;restoreAttempts:I"))
    private static void ahead$restore(Level level,BlockPos pos,BlockState state,WireNetworkBackupBlockEntity source,CallbackInfo ci){
        if(RegionWorkers.isWorkerThread() && level instanceof ServerLevel server){
            KineticHandoff.defer(server,source,()->WireNetworkBackupBlockEntity.serverTick(
                server,source.getBlockPos(),source.getBlockState(),source));
            ci.cancel();
        }
    }
}
