package dev.rnr.ahead.kernel.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rnr.ahead.kernel.IslandQueue;
import dev.rnr.ahead.kernel.IslandTail;
import dev.rnr.ahead.kernel.ShipIslands;
import dev.rnr.ahead.kernel.ShipState;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import java.util.UUID;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.*;

@Mixin(value=LevelRegionIndex.class,remap=false)
abstract class ShipDispatch {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private Int2ObjectMap<RegionTickState> states;
    @Shadow @Final private Regionizer regionizer;
    @Shadow private void tickFullRegion(LevelRegionIndex.RegionRun run,RegionTickState state,List<?> drains,
                                        List<TickingBlockEntity> tickers,Consumer<Entity> consumer,boolean tick,
                                        LevelRegionIndex.RegionalLevelAccess access,
                                        LevelRegionIndex.RegionalChunkWork work,Runnable events){throw new AssertionError();}
    @Unique private IslandTail.Prefix ahead$prefix;

    @WrapMethod(method="submitClaimedRegions")
    private void ahead$islands(List<?> claims,List<?> drains,Map<Integer,List<TickingBlockEntity>> entities,
                               Consumer<Entity> consumer,boolean tick,LevelRegionIndex.RegionalLevelAccess access,
                               LevelRegionIndex.RegionalChunkWork work,Runnable events,Operation<Void> original){
        if(!ShipIslands.applies(level) || claims.isEmpty()){
            original.call(claims,drains,entities,consumer,tick,access,work,events);
            return;
        }
        // Enqueue every remote claim before starting any local work.
        var batch=new IslandQueue();
        try(batch){
            if(IslandTail.ENABLED && IslandTail.enabled() && tick){
                ahead$prefix=(region,state,capture)->tickFullRegion(new LevelRegionIndex.RegionRun(region,1,-1),
                    state,drains,entities.getOrDefault(region.id(),List.of()),consumer,true,capture,work,events);
            }
            original.call(claims,drains,entities,consumer,tick,access,work,events);
        }finally{ahead$prefix=null;}
        ShipIslands.count(batch,claims.size());
    }

    @WrapOperation(method="submitClaimedRegion",require=1,allow=1,
        at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/RegionWorkers;submit(Ljava/lang/Runnable;Ljava/util/function/Consumer;)V"))
    private void ahead$route(Runnable task,Consumer<Throwable> failed,Operation<Void> submit,@Local(ordinal=0) Region region){
        var batch=IslandQueue.current();
        if(batch!=null && ShipIslands.applies(level) && ShipIslands.local(level,region,regionizer.sectionShift())){
            var state=states.get(region.id());
            if(state==null || !state.isInFlight())throw new IllegalStateException("missing local claim");
            if(ahead$prefix!=null && region.tickDivisor()==1)
                batch.add(state,new IslandTail(level,region,state,ahead$prefix,task,failed),failed);
            else batch.add(state,task,failed);
        }else submit.call(task,failed);
    }

    @WrapOperation(method="leaseCell",require=1,allow=1,
        at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/RegionTickState;awaitIdle()V"))
    private void ahead$localLease(RegionTickState state,Operation<Void> await){
        if(IslandQueue.lease(state))return;
        if(IslandQueue.current()!=null && state.isInFlight())
            throw new IllegalStateException("local task attempted to block on a remote claim");
        await.call(state);
    }
}

@Mixin(value=RegionTickState.class,remap=false)
abstract class ShipClaimGuard {
    @Inject(method="awaitIdle",at=@At("HEAD"),require=1,allow=1)
    private void ahead$rejectSelfWait(CallbackInfo ci){
        if(IslandQueue.owns(this))throw new IllegalStateException("nested wait for a main-owned region");
    }
}

@Mixin(value=SubLevelPhysicsSystem.class,remap=false)
abstract class ShipMotionGuard {
    @Inject(method="updatePose",at=@At("RETURN"),require=1)
    private void ahead$checkPose(ServerSubLevel ship,CallbackInfo ci){ShipIslands.pose(ship,false);}
}

// Keep the existing HEAD fences. Only a successful outer call may leave a restart ticket.
@Mixin(value=SubLevelAssemblyHelper.class,remap=false)
abstract class ShipChangeGuard {
    @WrapMethod(method="assembleBlocks")
    private static ServerSubLevel ahead$assembly(ServerLevel level,BlockPos pivot,Iterable<BlockPos> blocks,
                                               BoundingBox3ic bounds,Operation<ServerSubLevel> original){
        return ShipState.guardChange(()->original.call(level,pivot,blocks,bounds));
    }

    @WrapMethod(method="moveBlocks")
    private static void ahead$move(ServerLevel level,SubLevelAssemblyHelper.AssemblyTransform transform,
                                  Iterable<BlockPos> blocks,Operation<Void> original){
        ShipState.guardChange(()->{original.call(level,transform,blocks);return true;});
    }
}

@Mixin(value=ServerSubLevelContainer.class,remap=false)
abstract class ShipRemoval {
    // ServerSubLevelContainer deletes entities before delegating to SubLevelContainer.
    @WrapMethod(method="removeSubLevel(IILdev/ryanhcode/sable/sublevel/storage/SubLevelRemovalReason;)V")
    private void ahead$beforeRemoval(int x,int z,SubLevelRemovalReason reason,Operation<Void> original){
        ShipState.guardChange(()->{
            ShipIslands.beforeRemoval(this);
            original.call(x,z,reason);
            return true;
        });
    }
}

@Mixin(value=SubLevelContainer.class,remap=false)
abstract class ShipQuery {
    @WrapMethod(method="allocateSubLevel")
    private SubLevel ahead$allocate(UUID id,int x,int z,Pose3d pose,Operation<SubLevel> original){
        return ShipState.guardChange(()->original.call(id,x,z,pose));
    }

    @WrapMethod(method="processSubLevelRemovals")
    private void ahead$destroy(Operation<Void> original){
        ShipState.guardChange(()->{original.call();return true;});
    }

    @Inject(method={"getLocalPlot","getSubLevel(II)Ldev/ryanhcode/sable/sublevel/SubLevel;"},
        at=@At(value="FIELD",target="Ldev/ryanhcode/sable/api/sublevel/SubLevelContainer;subLevels:[Ldev/ryanhcode/sable/sublevel/SubLevel;"),
        require=2,allow=2)
    private void ahead$storage(CallbackInfoReturnable<?> cir){ShipIslands.direct(this);}

    @Inject(method={"getAllSubLevels","getOccupancy","getSubLevel(Ljava/util/UUID;)Ldev/ryanhcode/sable/sublevel/SubLevel;"},
        at=@At("HEAD"),require=3,allow=3)
    private void ahead$liveCollection(CallbackInfoReturnable<?> cir){ShipIslands.direct(this);}

    @Inject(method="processSubLevelRemovals",require=1,allow=1,
        at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/sublevel/plot/ServerLevelPlot;destroyAllBlocks()V"))
    private void ahead$beforeDestruction(CallbackInfo ci){ShipIslands.beforeRemoval(this);}

    @WrapMethod(method="queryIntersecting")
    private Iterable<SubLevel> ahead$outside(BoundingBox3dc box,Operation<Iterable<SubLevel>> original){
        return ShipIslands.outside(this,box)?List.of():original.call(box);
    }
}
