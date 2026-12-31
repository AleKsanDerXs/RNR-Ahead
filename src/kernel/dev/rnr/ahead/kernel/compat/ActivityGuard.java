package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets="dev.pffix.ticktrims.ActivityCache",remap=false)
abstract class ActivityGuard {
    // LEVELS plus PerLevel.value and readAt form a single cache. A hit can race a rehash
    // of either primitive table. Controller warms dimension data before enabling workers.
    @Unique private static final Object ahead$activityLock=new Object();

    @WrapMethod(method="get(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/ChunkPos;)J")
    private static long ahead$get(Level level,ChunkPos pos,Operation<Long> original){
        synchronized(ahead$activityLock){return original.call(level,pos);}
    }

    @WrapMethod(method="clear()V")
    private static void ahead$clear(Operation<Void> original){
        synchronized(ahead$activityLock){original.call();}
    }
}
