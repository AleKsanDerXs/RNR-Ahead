package dev.rnr.ahead.nearest.mixin;

import dev.rnr.ahead.nearest.GroundSearch;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=NaturalSpawner.class,remap=false)
abstract class GroundQuery {
    @WrapOperation(method="spawnCategoryForPosition(Lnet/minecraft/world/entity/MobCategory;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/NaturalSpawner$SpawnPredicate;Lnet/minecraft/world/level/NaturalSpawner$AfterSpawnCallback;)V",require=0,allow=1,at=@At(value="INVOKE",
      target="Lnet/minecraft/server/level/ServerLevel;getNearestPlayer(DDDDZ)Lnet/minecraft/world/entity/player/Player;"))
    private static Player rnrGround$nearest(ServerLevel level,double x,double y,double z,double limit,boolean creative,
                                         Operation<Player> call){
        return GroundSearch.nearest(level,x,y,z,limit,creative,call);
    }
}
