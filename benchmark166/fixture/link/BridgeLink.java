package bench105.mixin;

import bench105.Corridor;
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
