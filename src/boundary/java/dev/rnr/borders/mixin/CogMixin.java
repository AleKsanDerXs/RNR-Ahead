package dev.rnr.borders.mixin;

import dev.rnr.borders.Guard;
import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.*;
import net.minecraft.core.BlockPos;
import java.util.List;
import java.util.ArrayList;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import com.simibubi.create.content.kinetics.base.IRotate;
import com.simibubi.create.content.kinetics.belt.BeltBlockEntity;

// A chunk retained by an unload delay can become accessible without a second Load event.
@Mixin(value=ChunkMap.class,remap=false)
abstract class AccessScope {
    @Shadow @Final private ServerLevel level;
    @Inject(method="onFullChunkStatusChange",at=@At("TAIL"),require=1)
    private void borders$ready(ChunkPos pos,FullChunkStatus status,CallbackInfo ci){
        if(status.isOrAfter(FullChunkStatus.FULL))Guard.arrive(level,pos,true);
    }
}

@Mixin(value=RotationPropagator.class,remap=false)
abstract class AddScope {
    @WrapOperation(method="propagateNewSource",at=@At(value="INVOKE",target="Lcom/simibubi/create/content/kinetics/RotationPropagator;getConnectedNeighbours(Lcom/simibubi/create/content/kinetics/base/KineticBlockEntity;)Ljava/util/List;"),require=1,allow=1)
    private static List<KineticBlockEntity> borders$added(KineticBlockEntity be,Operation<List<KineticBlockEntity>> call){
        if(!Guard.enabled||!(be.getLevel() instanceof net.minecraft.server.level.ServerLevel l)||!l.getServer().isSameThread())return call.call(be);
        var old=Guard.probing;
        Guard.probing=be;
        try{return call.call(be);}finally{Guard.probing=old;}
    }
}

@Mixin(value=RotationPropagator.class,remap=false)
abstract class CogMixin {
    // Simulated reads the returned positions before Create checks the neighboring block entity.
    @WrapOperation(method="getPotentialNeighbourLocations",at=@At(value="INVOKE",target="Lcom/simibubi/create/content/kinetics/base/KineticBlockEntity;addPropagationLocations(Lcom/simibubi/create/content/kinetics/base/IRotate;Lnet/minecraft/world/level/block/state/BlockState;Ljava/util/List;)Ljava/util/List;"),require=1,allow=1)
    private static List<BlockPos> borders$neighbors(KineticBlockEntity be, IRotate rotate, BlockState state,
                                                   List<BlockPos> base, Operation<List<BlockPos>> call){
        var list=call.call(be,rotate,state,base);
        if(!Guard.enabled||Guard.probing!=be)return list;
        List<BlockPos> filtered=null;
        int index=0;
        for(var pos:list){
            if(pos!=null&&Guard.defer(be,pos)){
                if(filtered==null)filtered=new ArrayList<>(list.subList(0,index));
            }else if(filtered!=null)filtered.add(pos);
            index++;
        }
        return filtered==null?list:filtered;
    }
}

@Mixin(value=BeltBlockEntity.class,remap=false)
abstract class BeltScope {
    // Create retries an unbound handler on its next tick.
    @WrapOperation(method="initializeItemHandler",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;isLoaded(Lnet/minecraft/core/BlockPos;)Z"),require=1,allow=1)
    private boolean borders$controller(Level level,BlockPos pos,Operation<Boolean> call){
        boolean loaded=call.call(level,pos);
        if(!loaded||!Guard.enabled||!(level instanceof ServerLevel l)||!l.getServer().isSameThread())return loaded;
        if(l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null)return true;
        Guard.beltWait++;
        return false;
    }
}
