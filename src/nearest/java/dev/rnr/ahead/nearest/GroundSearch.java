package dev.rnr.ahead.nearest;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.pffix.sablefast.SableFast;
import dev.rnr.ahead.kernel.Controller;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.lang.ref.WeakReference;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class GroundSearch {
    private record Result(Player player,int count) {}
    private static final ThreadLocal<GroundSearch> lanes=ThreadLocal.withInitial(GroundSearch::new);
    private WeakReference<SubLevelContainer> source=new WeakReference<>(null);
    private Vec3[] checked=new Vec3[64];
    private NearestControl.Run generation;
    private long sequence;

    private Result lookup(ServerLevel level,double x,double y,double z){
        var plots=SubLevelContainer.getContainer((Level)level);
        if(plots==null || plots.inBounds(Mth.floor(x)>>4,Mth.floor(z)>>4))return null;
        if(source.get()!=plots){
            source=new WeakReference<>(plots);
            java.util.Arrays.fill(checked,null);
        }
        var players=level.players();
        int size=players.size();
        if(size>256)return null;
        if(size>checked.length)checked=new Vec3[size];
        Player winner=null;
        double best=-1;
        int eligible=0;
        for(int i=0;i<size;i++){
            var player=players.get(i);
            if(player.getClass()!=ServerPlayer.class || player.level()!=level)return null;
            if(!EntitySelector.NO_SPECTATORS.test(player))continue;
            // Re-read the immutable position every query. Only the fixed plot-storage
            // exclusion may survive movement, list edits, or the next regional tick.
            Vec3 p=player.position();
            if(checked[i]!=p){
                if(p.getClass()!=Vec3.class || !Double.isFinite(p.x) || !Double.isFinite(p.y) ||
                        !Double.isFinite(p.z) || plots.inBounds(Mth.floor(p.x)>>4,Mth.floor(p.z)>>4))return null;
                checked[i]=p;
            }
            double dx=p.x-x,dy=p.y-y,dz=p.z-z;
            double distance=Math.fma(dx,dx,Math.fma(dy,dy,dz*dz));
            if(best<0 || distance<best){
                best=distance;
                winner=player;
            }
            eligible++;
        }
        return new Result(winner,eligible);
    }

    public static Player nearest(ServerLevel level,double x,double y,double z,double limit,boolean creative,
                                 Operation<Player> original){
        var run=NearestControl.current;
        if(run==null || !Controller.running() || limit!=-1 || creative || level.dimension()!=Level.OVERWORLD ||
                !SableFast.distance || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
            return original.call(level,x,y,z,limit,creative);
        var lane=lanes.get();
        if(lane.generation!=run){
            lane.generation=run;
            lane.sequence=0;
            lane.source.clear();
        }
        Result result;
        try{
            result=lane.lookup(level,x,y,z);
        }catch(RuntimeException failure){
            NearestControl.fail(run,failure);
            result=null;
        }
        // The vanilla call must never be retried, including when another mod throws.
        if(result==null || NearestControl.current!=run || !SableFast.distance || !Controller.running()){
            run.fallback.increment();
            return original.call(level,x,y,z,limit,creative);
        }
        long n=++lane.sequence;
        if(run.audit || n<=4096 || (n&127)==0){
            Player expected=original.call(level,x,y,z,limit,creative);
            run.compared.increment();
            if(expected!=result.player())NearestControl.fail(run,null);
            return expected;
        }
        SableFast.DIST_FAST.addAndGet(result.count());
        run.served.increment();
        return result.player();
    }
}
