package dev.rnr.ahead.kernel.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=ServerChunkCache.class,remap=false)
public interface VisibleChunks {
    @Invoker("getVisibleChunkIfPresent")
    ChunkHolder ahead$visible(long key);
}
