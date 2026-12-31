package dev.rnr.ahead.kernel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rnr.ahead.kernel.Controller;
import dev.rnr.ahead.kernel.PromotionQueue;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.LevelRegionIndex;

@Mixin(value=LevelRegionIndex.class, remap=false)
abstract class PromotionFence implements PromotionQueue.Owner {
    @Shadow private void blockTopologyAround(long key) { throw new AssertionError(); }
    @Unique private final PromotionQueue ahead$queue = new PromotionQueue();
    @Unique private final LongConsumer ahead$publish = this::blockTopologyAround;
    public PromotionQueue ahead$promotions() { return ahead$queue; }

    @WrapMethod(method="tickFullRegionsAsync")
    private void ahead$capture(List<?> regions, List<?> drains, Map<?,?> tickers, Consumer<Entity> consumer,
            boolean entities, LevelRegionIndex.RegionalLevelAccess access, LevelRegionIndex.RegionalChunkWork work,
            Runnable events, Operation<Void> original) {
        var index = (LevelRegionIndex)(Object)this;
        boolean enabled = PromotionQueue.ENABLED && Controller.running() && index.level().getServer().isSameThread();
        if (enabled) ahead$queue.begin();
        try {
            original.call(regions, drains, tickers, consumer, entities, access, work, events);
        } finally {
            if (enabled && ahead$queue.active()) ahead$queue.close(ahead$publish, true);
        }
    }

    // Only postpone the invalidation for an addition inside an already owned section.
    // Tessellate still mutates tickingChunks and chunksBySection in the original call.
    @WrapOperation(method="onChunkStatusChange", at=@At(value="INVOKE",
        target="Lorg/texboobcat/tessellate/region/LevelRegionIndex;blockTopologyAround(J)V"), require=2, allow=2)
    private void ahead$notify(LevelRegionIndex index, long key, Operation<Void> original,
            @Local(argsOnly=true) boolean entering) {
        if (ahead$queue.active() && index.level().getServer().isSameThread()) {
            var grid = index.regionizer();
            var owner = entering ? grid.regionForChunkLong(key) : null;
            if (owner != null && !grid.hasPendingChanges() && index.regionIdle(owner.id())
                    && ahead$queue.offer(key)) return;
            ahead$queue.close(ahead$publish, true);
        }
        original.call(index, key);
    }

    @Inject(method="claimRegions", at=@At("HEAD"), require=1, allow=1)
    private void ahead$validate(CallbackInfoReturnable<?> ci) {
        var index = (LevelRegionIndex)(Object)this;
        if (ahead$queue.active() && (!Controller.running() || index.regionizer().hasPendingChanges()))
            ahead$queue.close(ahead$publish, true);
    }

    @Inject(method="claimRegions", at=@At("RETURN"), require=1, allow=1)
    private void ahead$flush(CallbackInfoReturnable<?> ci) {
        if (ahead$queue.active()) ahead$queue.close(ahead$publish, false);
    }
}
