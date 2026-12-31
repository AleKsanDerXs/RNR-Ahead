package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import dev.rnr.ahead.kernel.TrackHandoff;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(value=TrackBlockEntity.class,remap=false)
abstract class CurvedTrack {
    @Shadow Map<BlockPos,BezierConnection> connections;

    // Placement and removal have different ordering requirements. Only intercept lazy maintenance.
    @WrapOperation(method="lazyTick",at=@At(value="INVOKE",
        target="Lcom/simibubi/create/content/trains/track/TrackBlockEntity;manageFakeTracksAlong(Lcom/simibubi/create/content/trains/track/BezierConnection;Z)V"))
    private void ahead$curve(TrackBlockEntity source,BezierConnection curve,boolean remove,Operation<Void> original){
        if(!remove && RegionWorkers.isWorkerThread() && source.getLevel() instanceof ServerLevel level){
            var key=curve.getKey();
            TrackHandoff.enqueue(level,source,()->connections.get(key)==curve && curve.isPrimary(),
                    ()->original.call(source,curve,false));
            return;
        }
        original.call(source,curve,remove);
    }
}
