package dev.rnr.ahead.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.rnr.ahead.Ahead;
import dev.rnr.ahead.SectionPlan;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.AbortableIterationConsumer.Continuation;
import net.minecraft.util.ClassInstanceMultiMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(EntitySection.class)
abstract class SectionMixin<T extends EntityAccess> {
    @Shadow @Final private ClassInstanceMultiMap<T> storage;
    @Unique private SectionPlan ahead$plan;
    @Unique private boolean ahead$inside;
    @Unique private int ahead$requests;

    @Unique private void ahead$discard() {
        if (ahead$plan != null) ahead$plan.invalidate();
        ahead$plan = null;
        ahead$requests = 0;
    }

    @Inject(method = "add", at = @At("HEAD"))
    private void ahead$add(T entity, CallbackInfo ci) { ahead$discard(); }

    @Inject(method = "remove", at = @At("HEAD"))
    private void ahead$remove(T entity, CallbackInfoReturnable<Boolean> ci) { ahead$discard(); }

    @Inject(method = "updateChunkStatus", at = @At("HEAD"))
    private void ahead$visibility(Visibility visibility, CallbackInfoReturnable<Visibility> ci) {
        ahead$discard();
    }

    @WrapMethod(method = "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/AbortableIterationConsumer$Continuation;")
    private Continuation ahead$shadow(AABB box, AbortableIterationConsumer<T> consumer, Operation<Continuation> vanilla) {
        Ahead a = Ahead.current();
        if (a == null || a.mode() == 0 || ahead$inside || storage.size() < 32 || storage.size() > 256)
            return vanilla.call(box, consumer);
        if (ahead$plan != null && ahead$plan.expired(a, storage.size())) ahead$discard();
        if (ahead$plan == null && ++ahead$requests >= 8) {
            ahead$requests = 0;
            ahead$plan = SectionPlan.capture(a, storage);
        }
        SectionPlan plan = ahead$plan;
        if (plan == null || !plan.predict(box)) return vanilla.call(box, consumer);

        ahead$inside = true;
        try {
            if (a.useAnswers()) return plan.deliver(consumer);
            AbortableIterationConsumer<T> compare = entity -> {
                plan.observe(entity);
                return consumer.accept(entity);
            };
            Continuation result = vanilla.call(box, compare);
            plan.finish(result);
            return result;
        } finally {
            ahead$inside = false;
        }
    }
}
