package dev.rnr.ahead.kernel.mixin;

import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=ServerChunkCache.class,remap=false)
public interface ArrivalRequest {
    // The public getChunkFuture pumps the server loop until the chunk is ready.
    @Invoker("getChunkFutureMainThread")
    CompletableFuture<ChunkResult<ChunkAccess>> ahead$request(int x,int z,ChunkStatus status,boolean create);
}
