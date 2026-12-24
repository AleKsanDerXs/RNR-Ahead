package dev.rnr.ahead.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.rnr.ahead.FactoryMemory;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

@Mixin(value=ServerChunkCache.class,remap=false)
abstract class FactoryRead {
    // A ticket update may itself run unrelated world callbacks.
    @WrapOperation(method="getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
        at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerChunkCache;getChunkFutureMainThread(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;"),require=1,allow=1)
    private CompletableFuture<?> ahead$prepare(ServerChunkCache cache,int x,int z,ChunkStatus status,boolean required,
                                               Operation<CompletableFuture<?>> original){
        FactoryMemory memory=FactoryMemory.current();
        if(memory==null || !memory.tracking())return original.call(cache,x,z,status,required);
        var outer=memory.swap(null);
        try{return original.call(cache,x,z,status,required);}
        finally{memory.swap(outer);}
    }

    @WrapOperation(method="getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
        at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"),require=1,allow=1)
    private void ahead$wait(@Coerce Object executor,BooleanSupplier ready,Operation<Void> original,
                            int x,int z,ChunkStatus status,boolean required){
        FactoryMemory memory=FactoryMemory.current();
        if(memory==null || !memory.tracking()){
            original.call(executor,ready);
            return;
        }
        var outer=memory.swap(null);
        try{
            if(!required || status!=ChunkStatus.FULL){
                original.call(executor,ready);
                return;
            }
            // Vanilla passes future::isDone. Do not wait for, replace or complete the future.
            boolean done=ready.getAsBoolean();
            long start=done?0:System.nanoTime();
            original.call(executor,ready);
            memory.read((ServerChunkCache)(Object)this,outer,x,z,done?0:System.nanoTime()-start,done);
        }finally{memory.swap(outer);}
    }
}
