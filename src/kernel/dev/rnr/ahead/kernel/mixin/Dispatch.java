package dev.rnr.ahead.kernel.mixin;

import dev.rnr.ahead.kernel.Kernel;
import dev.rnr.ahead.kernel.IslandTail;
import dev.rnr.ahead.kernel.RadarOwner;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.rnr.ahead.kernel.Membership;
import dev.rnr.ahead.kernel.TickerPages;
import dev.rnr.ahead.kernel.TickerSwap;
import java.util.Map;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.RandomAccess;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.List;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.*;

@Mixin(value=Region.class,remap=false)
abstract class Owner implements Kernel.Timed {
    @Unique private final Kernel.Clock ahead$owner = new Kernel.Clock();
    public Kernel.Clock ahead$clock(){return ahead$owner;}
}

@Mixin(value=LevelRegionIndex.class,remap=false)
abstract class Dispatch implements Kernel.PagedIndex,TickerSwap.Positions {
    @Unique private Membership ahead$members;
    @Unique private int ahead$retry;
    @Shadow @Final private Reference2ObjectMap<TickingBlockEntity,BlockPos> tickerPositions;
    @Shadow private List<TickingBlockEntity> blockEntityGroup(Map<Integer,List<TickingBlockEntity>> map,int id){
        throw new AssertionError();
    }
    @Shadow private void reportUnplaceableTicker(TickingBlockEntity ticker){throw new AssertionError();}

    // The native -1 list runs on the server thread before asynchronous region claims.
    @ModifyExpressionValue(method="groupBlockEntityTickers",require=1,allow=1,
        at=@At(value="INVOKE",target="Lorg/texboobcat/tessellate/region/Regionizer;regionForChunk(II)Lorg/texboobcat/tessellate/region/Region;"))
    private Region ahead$radarOwner(Region owner,@Local(ordinal=0) TickingBlockEntity ticker){
        return RadarOwner.routed(ticker)?null:owner;
    }

    // A slot only proves putIfAbsent has succeeded. Positions and ownership are never carried to the next tick.
    @Unique private TickingBlockEntity[] ahead$known;
    @Unique private boolean ahead$dirty;
    @Unique private TickerPages ahead$pages;
    public void ahead$forgetDetached(TickingBlockEntity ticker){
        tickerPositions.remove(ticker);
    }

    public void ahead$dropGroups(){
        if(ahead$pages!=null)Kernel.pagesCleared++;
        ahead$pages=null;
        ahead$members=null;
        ahead$known=null;
        ahead$dirty=false;
    }

    @Inject(method="prepareBlockEntityTickers",at=@At("HEAD"),require=1,allow=1)
    private void ahead$serial(CallbackInfo ci){ahead$dropGroups();}

    @Inject(method="removeTickerIfRemoved",at=@At(value="INVOKE",
        target="Lit/unimi/dsi/fastutil/objects/Reference2ObjectMap;remove(Ljava/lang/Object;)Ljava/lang/Object;"),
        require=1,allow=1)
    private void ahead$removed(TickingBlockEntity ticker,CallbackInfoReturnable<Boolean> ci){
        ahead$dirty=true;
        if(ahead$pages!=null)ahead$pages.removed(ticker);
    }

    @Unique private int ahead$runs(LevelRegionIndex index,List<TickingBlockEntity> list,
                                   Map<Integer,List<TickingBlockEntity>> out){
        int n=list.size();
        var known=ahead$known;
        if(known==null || known.length<n || known.length>2L*n){
            ahead$known=known=new TickingBlockEntity[n+(n>>4)];
        }else if(ahead$dirty){
            java.util.Arrays.fill(known,null);
        }else if(n<known.length){
            java.util.Arrays.fill(known,n,known.length,null);
        }
        ahead$dirty=false;
        int x=0,z=0,orphans=0,hits=0,slice=-1;
        boolean located=false;
        Region owner=null;
        List<TickingBlockEntity> group=null,unowned=null;
        for(int i=0;i<n;i++){
            var ticker=list.get(i);
            var pos=ticker.getPos();
            if(pos==null){
                known[i]=null;
                pos=tickerPositions.get(ticker);
            }else if(ticker!=known[i]){
                tickerPositions.putIfAbsent(ticker,pos);
                known[i]=ticker;
            }else hits++;
            if(pos!=null && !RadarOwner.routed(ticker)){
                int cx=pos.getX()>>4,cz=pos.getZ()>>4;
                if(!located || x!=cx || z!=cz){
                    var next=index.regionizer().regionForChunk(cx,cz);
                    if(owner!=next){
                        owner=next;
                        group=null;
                        if(owner!=null)slice=owner.sliceOn(index.serverTick());
                    }
                    x=cx;
                    z=cz;
                    located=true;
                }
                if(owner!=null){
                    if(slice<0 || owner.memberInSlice(pos.hashCode(),slice)){
                        if(group==null)group=blockEntityGroup(out,owner.id());
                        group.add(ticker);
                    }
                    continue;
                }
            }else if(pos==null)reportUnplaceableTicker(ticker);
            if(unowned==null)unowned=blockEntityGroup(out,-1);
            unowned.add(ticker);
            orphans++;
        }
        Kernel.passes++;
        Kernel.slots+=n;
        Kernel.remembered+=hits;
        return orphans;
    }

    @WrapMethod(method="groupBlockEntityTickers")
    private int ahead$group(List<TickingBlockEntity> list, Map<Integer,List<TickingBlockEntity>> out,
                            Operation<Integer> original){
        // Native removal/compaction always runs before this method.
        var index=(LevelRegionIndex)(Object)this;
        if(Kernel.groupRuns && Kernel.ordered() && dev.rnr.ahead.kernel.Controller.canGroup() && list.size()>=256 && list instanceof RandomAccess && out.isEmpty()){
            ahead$members=null;
            int missing;
            if(Kernel.OWNER_PAGES && !RadarOwner.ENABLED){
                ahead$known=null;
                if(ahead$pages==null)ahead$pages=new TickerPages(index,tickerPositions,this::reportUnplaceableTicker);
                missing=ahead$pages.group(list,out);
                Kernel.passes++;
                Kernel.slots+=list.size();
                Kernel.remembered+=64L*ahead$pages.reused;
                Kernel.pagesReused+=ahead$pages.reused;
                Kernel.pagesBuilt+=ahead$pages.rebuilt;
            }else{
                ahead$pages=null;
                missing=ahead$runs(index,list,out);
            }
            if(Kernel.checkRuns){
                if(ahead$pages!=null)ahead$pages.checkPositions(tickerPositions);
                var known=ahead$known;
                if(known!=null)for(int i=0;i<list.size();i++){
                    var ticker=known[i];
                    if(ticker!=null && (ticker!=list.get(i) || tickerPositions.get(ticker)==null))
                        throw new IllegalStateException("ticker lost its fallback position");
                }
                var reference=new java.util.HashMap<Integer,List<TickingBlockEntity>>();
                if(original.call(list,reference)!=missing || !reference.keySet().equals(out.keySet()))
                    throw new IllegalStateException("ticker owners differ");
                for(var entry:reference.entrySet()){
                    var a=entry.getValue();
                    var b=out.get(entry.getKey());
                    if(a.size()!=b.size())throw new IllegalStateException("ticker counts differ");
                    for(int i=0;i<a.size();i++)if(a.get(i)!=b.get(i))
                        throw new IllegalStateException("ticker order differs");
                }
                Kernel.checked++;
            }
            return missing;
        }
        if(ahead$pages!=null)ahead$dropGroups();
        if(ahead$dirty || !Kernel.ordered() || list.size()<256)ahead$known=null;
        if(RadarOwner.ENABLED || !Kernel.membershipCache || !Kernel.ordered() || list.size()<256 || !(list instanceof RandomAccess) || !out.isEmpty()){
            ahead$members=null;
            return original.call(list,out);
        }
        if(ahead$members!=null && ahead$members.matches(index,list)){
            if((Kernel.hits++ & 63)==0){
                int n=original.call(list,out);
                ahead$members.verify(out,n);
                Kernel.checked++;
                return n;
            }
            ahead$members.copy(out);
            return 0;
        }
        int n=original.call(list,out);
        if(ahead$members!=null){ahead$members=null;ahead$retry=4;}
        if(ahead$retry>0)ahead$retry--;
        else if(n==0){
            ahead$members=Membership.capture(index,list,out);
            Kernel.rebuilds++;
            if(ahead$members==null)ahead$retry=32;
        }
        return n;
    }
    // A changed source region can still own the callback queue even if the
    // new ticker belongs to someone else. Never grant that source a grace tick.
    @Inject(method={"onRegionSplit","onRegionsMerged"},at=@At("HEAD"),require=2,allow=2)
    private void ahead$reshape(Region owner,List<Region> others,CallbackInfo ci){
        if(!TickerSwap.ENABLED || !TickerSwap.GRACE)return;
        TickerSwap.reshaped(Kernel.clock(owner));
        for(var region:others)if(region!=owner)TickerSwap.reshaped(Kernel.clock(region));
    }

    @Unique private long ahead$beforeLoad,ahead$afterSnapshot;

    @Inject(method="tickFullRegions",at=@At("HEAD"),require=1,allow=1)
    private void ahead$markBeforeLoad(CallbackInfo ci){
        if(!TickerSwap.ENABLED)return;
        ahead$beforeLoad=TickerSwap.publication();
        ahead$afterSnapshot=-1;
    }

    @Inject(method="tickFullRegions",at=@At(value="INVOKE",shift=At.Shift.AFTER,
        target="Lorg/texboobcat/tessellate/region/LevelRegionIndex$RegionalLevelAccess;tessellate$prepareRegionalBlockEntities(Lorg/texboobcat/tessellate/region/LevelRegionIndex;)Ljava/util/Map;"),require=1,allow=1)
    private void ahead$snapshotComplete(CallbackInfo ci){
        if(TickerSwap.ENABLED)ahead$afterSnapshot=TickerSwap.publication();
    }

    @ModifyVariable(method="claimRegions",at=@At("HEAD"),argsOnly=true,ordinal=0)
    private List<Region> ahead$order(List<Region> regions) {
        return Kernel.schedule(regions);
    }
    @ModifyExpressionValue(method="claimRegions",at=@At(value="INVOKE",
        target="Lorg/texboobcat/tessellate/region/RegionTickState;tryClaim()Z"),require=1,allow=1)
    private boolean ahead$registered(boolean claimed,@Local Region region,@Local RegionTickState state){
        if(!claimed || !TickerSwap.ENABLED)return claimed;
        return TickerSwap.admit(Kernel.clock(region),state,ahead$beforeLoad,ahead$afterSnapshot);
    }

    @Inject(method="runFor",at=@At("RETURN"))
    private void ahead$assign(Region region, CallbackInfoReturnable<LevelRegionIndex.RegionRun> cir){
        Kernel.assign(region);
    }
    @WrapMethod(method="tickFullRegion")
    private void ahead$region(LevelRegionIndex.RegionRun run, RegionTickState state,
                              List<?> drains, List<TickingBlockEntity> blockEntities,
                              Consumer<Entity> consumer, boolean tickEntityPhase,
                              LevelRegionIndex.RegionalLevelAccess access, LevelRegionIndex.RegionalChunkWork work,
                              Runnable eventDrain, Operation<Void> original) {
        if(IslandTail.ENABLED && IslandTail.consume(run.region(),state,blockEntities,access))return;
        Kernel.enter(run.region());
        boolean success=false;
        try {
            original.call(run,state,drains,blockEntities,consumer,tickEntityPhase,access,work,eventDrain);
            success=true;
        } finally {
            if(IslandTail.ENABLED && access instanceof IslandTail tail)tail.suspend();
            else Kernel.leave(success);
        }
    }
}
