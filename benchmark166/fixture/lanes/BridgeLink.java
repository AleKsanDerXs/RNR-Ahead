package bench105.mixin;

import bench105.Corridor;
import bench105.MillLanes;
import java.util.List;
import java.util.function.Consumer;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.texboobcat.tessellate.region.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

@Mixin(value=Regionizer.class,remap=false)
abstract class BridgeLink {
    @Shadow private void splitRegion(Region owner,List<LongSet> sets){throw new AssertionError();}
    @Shadow private List<LongSet> connectedComponents(LongSet sections){throw new AssertionError();}
    @ModifyReturnValue(method="connectedComponents",at=@At("RETURN"))
    private List<LongSet> bridge$keep(List<LongSet> groups){
        return Corridor.retain((Regionizer)(Object)this,groups);
    }
    @Inject(method="hasPendingChanges",at=@At("RETURN"),cancellable=true)
    private void bridge$pending(CallbackInfoReturnable<Boolean> info){
        if(!info.getReturnValueZ() && Corridor.due((Regionizer)(Object)this))info.setReturnValue(true);
    }
    @Inject(method="update",at=@At("RETURN"))
    private void bridge$release(CallbackInfo ci){
        Region owner=Corridor.release((Regionizer)(Object)this);
        if(owner==null)return;
        List<LongSet> parts=connectedComponents(owner.sections());
        if(parts.size()>1)splitRegion(owner,parts);
    }
}

@Mixin(value=LevelRegionIndex.class,remap=false,priority=1350)
abstract class BridgeTime implements Corridor.Chunks {
    @Shadow @Final private LongSet tickingChunks;
    @Override public LongSet bridge$ticking(){return tickingChunks;}

    @WrapOperation(method="tickFullRegion",require=1,allow=1,at=@At(value="INVOKE",target="Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V"))
    private void bridge$chunk(Consumer<Object> task,Object arg,Operation<Void> original){
        long start=System.nanoTime();
        original.call(task,arg);
        Corridor.chunks(((LevelRegionIndex.RegionRun)arg).region(),System.nanoTime()-start);
    }
    @WrapOperation(method="tickFullRegion",require=1,allow=1,at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/LevelRegionIndex$RegionalLevelAccess;tessellate$tickRegionalBlockEntities(Lorg/texboobcat/tessellate/region/Region;Ljava/util/List;)V"))
    private void bridge$lanes(LevelRegionIndex.RegionalLevelAccess access, Region r,List<TickingBlockEntity> list,Operation<Void> original){
        if(!MillLanes.run(access,r,list))original.call(access,r,list);
    }
    @WrapMethod(method="tickFullRegion")
    private void bridge$time(LevelRegionIndex.RegionRun run,RegionTickState state,List<?> drains,
                List<TickingBlockEntity> tickers,Consumer<Entity> consumer,boolean phase,
                LevelRegionIndex.RegionalLevelAccess access,LevelRegionIndex.RegionalChunkWork work,
                Runnable events,Operation<Void> original){
        Corridor.begin(run.region(),state,tickers==null?0:tickers.size());
        original.call(run,state,drains,tickers,consumer,phase,access,work,events);
        Corridor.finish(run.region());
    }
}

@Mixin(value=Region.class,remap=false)
abstract class BridgeSlice implements MillLanes.Slice {
    @Shadow abstract void addSection(long section);
    @Override public void bridge$add(long section){addSection(section);}
}

@Mixin(targets="net.minecraft.world.level.chunk.LevelChunk$RebindableTickingBlockEntityWrapper",remap=false)
abstract class BridgeWrapper implements MillLanes.Wrapper {
    @Shadow private TickingBlockEntity ticker;
    @Override public Object bridge$target(){return ticker instanceof MillLanes.Direct d?d.bridge$block():null;}
}

@Mixin(targets="net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity",remap=false)
abstract class BridgeMember implements MillLanes.Direct {
    @Shadow @Final private net.minecraft.world.level.block.entity.BlockEntity blockEntity;
    @Override public Object bridge$block(){return blockEntity;}
}

@Mixin(value=com.simibubi.create.content.kinetics.base.KineticBlockEntity.class,remap=false)
abstract class BridgeNetwork implements MillLanes.Network {
    @Shadow private int networkSize;
    @Override public int bridge$count(){return networkSize;}
}
