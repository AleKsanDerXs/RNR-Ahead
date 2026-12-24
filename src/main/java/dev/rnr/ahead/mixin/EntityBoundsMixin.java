package dev.rnr.ahead.mixin;

import dev.rnr.ahead.Watch;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class EntityBoundsMixin implements Watch.Target {
    @Unique private Watch ahead$watch;

    @Override public void ahead$watch(Watch watch) { ahead$watch = watch; }

    @Inject(method = "setBoundingBox", at = @At("RETURN"))
    private void ahead$moved(AABB box, CallbackInfo ci) {
        if (ahead$watch != null) ahead$watch.update(box);
    }
}
