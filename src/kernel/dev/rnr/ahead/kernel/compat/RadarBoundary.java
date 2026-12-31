package dev.rnr.ahead.kernel.compat;

import dev.rnr.ahead.kernel.RadarDelivery;
import com.happysg.radar.block.arad.aradnetworks.RadarContactRegistryTicker;
import com.happysg.radar.block.behavior.networks.WeaponGroupCoordinator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=WeaponGroupCoordinator.class,remap=false)
abstract class DeliverWeapons {
    @Inject(method="onLevelTick",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private static void ahead$deliver(LevelTickEvent.Post e,CallbackInfo ci){
        if(RadarDelivery.ENABLED && RadarDelivery.offer(e,1,()->WeaponGroupCoordinator.onLevelTick(e)))ci.cancel();
    }
}

@Mixin(value=RadarContactRegistryTicker.class,remap=false)
abstract class DeliverRegistry {
    @Inject(method="onLevelTick",at=@At("HEAD"),cancellable=true,require=1,allow=1)
    private static void ahead$deliver(LevelTickEvent.Post e,CallbackInfo ci){
        if(RadarDelivery.ENABLED && RadarDelivery.offer(e,2,()->RadarContactRegistryTicker.onLevelTick(e)))ci.cancel();
    }
}

// Record chunk coordinates only. The original owner check and live read still run.
@Mixin(targets="com.happysg.radar.block.behavior.networks.WeaponNetworkRuntime",remap=false)
abstract class DeliveryContacts {
    @WrapOperation(method="lambda$pruneStaleInputs$10(Ljava/util/Map$Entry;)Z",
        at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerLevel;getBlockEntity(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;"),
        require=1,allow=1)
    private BlockEntity ahead$observe(ServerLevel world,BlockPos pos,Operation<BlockEntity> original){
        RadarDelivery.touch(world,pos);
        return original.call(world,pos);
    }
}

@Mixin(targets="com.happysg.radar.api.arad.ARADTargeting",remap=false)
abstract class DeliveryEmitters {
    @WrapOperation(method="liveRwrEmitters(Lnet/minecraft/server/level/ServerLevel;)Ljava/util/List;",
        at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerLevel;getBlockEntity(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;"),
        require=1,allow=1)
    private static BlockEntity ahead$observe(ServerLevel world,BlockPos pos,Operation<BlockEntity> original){
        RadarDelivery.touch(world,pos);
        return original.call(world,pos);
    }
}

@Mixin(ServerPlayerGameMode.class)
abstract class DeliveryActions {
    @Inject(method={"useItemOn","useItem","destroyBlock"},at=@At("HEAD"),require=3,allow=3)
    private void ahead$flushInteraction(CallbackInfoReturnable<?> ci){RadarDelivery.flush();}
}

@Mixin(Commands.class)
abstract class DeliveryCommands {
    @Inject(method="performCommand",at=@At("HEAD"),require=1,allow=1)
    private void ahead$flushCommand(CallbackInfo ci){RadarDelivery.flush();}
}

// The whole-tick meter has higher priority, so it must include delivery at HEAD.
@Mixin(value=MinecraftServer.class,priority=800)
abstract class DeliveryServer {
    @Inject(method="tickServer",at=@At("HEAD"),require=1,allow=1)
    private void ahead$deliver(CallbackInfo ci){RadarDelivery.begin((MinecraftServer)(Object)this);}

    @Inject(method="tickServer",at=@At("RETURN"),require=1)
    private void ahead$done(CallbackInfo ci){RadarDelivery.end((MinecraftServer)(Object)this);}

    @Inject(method="stopServer()V",at=@At("HEAD"),require=1,allow=1)
    private void ahead$stop(CallbackInfo ci){RadarDelivery.flush();}
}

@Mixin(ChunkMap.class)
abstract class DeliveryChunk {
    @Shadow @Final private ServerLevel level;

    @Inject(method="save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z",at=@At("HEAD"),require=1,allow=1)
    private void ahead$saveChunk(CallbackInfoReturnable<Boolean> ci){
        RadarDelivery.beforeChunkWrite(level.getServer());
    }
}
