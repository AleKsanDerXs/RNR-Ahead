package dev.rnr.ahead.kernel.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.texboobcat.tessellate.region.MainThreadBoundaries;

@Mixin(value=MainThreadBoundaries.class,remap=false)
public interface ReplayScope {
    @Accessor("REPLAYING")
    static ThreadLocal<?> ahead$getBoundary(){throw new AssertionError();}
}
