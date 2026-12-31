package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.kernel.Controller;
import dev.rnr.ahead.kernel.PromotionQueue;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.LevelRegionIndex;

@Mixin(value=LevelRegionIndex.class, remap=false)
abstract class PromotionFence implements PromotionQueue.Owner {

    @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
    private it.unimi.dsi.fastutil.longs.LongSet tickingChunks;
    @Unique private final PromotionQueue ahead$queue = new PromotionQueue();
    @Unique private final LongConsumer ahead$publish =
        key -> ((LevelRegionIndex)(Object)this).onChunkStatusChange(key, true);
    public PromotionQueue ahead$promotions() { return ahead$queue; }

    @Unique private void ahead$close(boolean early) {
        if (ahead$queue.active()) ahead$queue.close(ahead$publish, early);
    }

    // A level may skip dispatch entirely. Publish before the next topology update in that case.
    @Inject(method="tick", at=@At("HEAD"), require=1, allow=1)
    private void ahead$previous(CallbackInfo ci) {
        ahead$close(true);
    }

    // The owners are fixed for this pass. Keep both the chunk set and the invalidation
    // together until claims finish. Minecraft itself still changes status immediately.
    @Inject(method="tick", at=@At(value="INVOKE", shift=At.Shift.AFTER,
        target="Lorg/texboobcat/tessellate/region/LevelRegionIndex;applyPendingTopology()V"),
        require=1, allow=1)
    private void ahead$freeze(CallbackInfo ci) {
        var index = (LevelRegionIndex)(Object)this;
        if (PromotionQueue.ENABLED && Controller.running() && !Controller.draining()
                && org.texboobcat.tessellate.Config.asyncRegionLoops && index.usesFullRegionTick()
                && index.level().getServer().isSameThread() && !index.regionizer().hasPendingChanges())
            ahead$queue.begin();
    }

    @Inject(method="onChunkStatusChange", at=@At("HEAD"), cancellable=true, require=1, allow=1)
    private void ahead$notify(long key, boolean entering, CallbackInfo ci) {
        if (!ahead$queue.active()) return;
        var index = (LevelRegionIndex)(Object)this;
        if (!index.level().getServer().isSameThread())
            throw new IllegalStateException("chunk status outside server thread");
        if (entering && Controller.running() && !Controller.draining() && ahead$queue.offer(key)) {
            ci.cancel();
            return;
        }
        // FULL and BLOCK_TICKING both arrive as false before ENTITY_TICKING.
        // If the key has never entered the index, the original handler is a no-op.
        if (!entering && !tickingChunks.contains(key) && !ahead$queue.contains(key)) return;
        // A demotion must see preceding additions before it leases the chunk.
        ahead$close(true);
    }

    @WrapMethod(method="tickFullRegionsAsync")
    private void ahead$capture(List<?> regions, List<?> drains, Map<?,?> tickers, Consumer<Entity> consumer,
            boolean entities, LevelRegionIndex.RegionalLevelAccess access, LevelRegionIndex.RegionalChunkWork work,
            Runnable events, Operation<Void> original) {
        try {
            original.call(regions, drains, tickers, consumer, entities, access, work, events);
        } finally {
            ahead$close(true);
        }
    }

    @Inject(method="claimRegions", at=@At("HEAD"), require=1, allow=1)
    private void ahead$validate(CallbackInfoReturnable<?> ci) {
        var index = (LevelRegionIndex)(Object)this;
        if (ahead$queue.active() && (!Controller.running() || Controller.draining()
                || index.regionizer().hasPendingChanges())) ahead$close(true);
    }

    @Inject(method="claimRegions", at=@At("RETURN"), require=1, allow=1)
    private void ahead$flush(CallbackInfoReturnable<?> ci) {
        ahead$close(false);
    }
}
