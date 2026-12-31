package bench105;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.rnr.ahead.kernel.Kernel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.server.level.ServerLevel;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.*;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

// Fixture only. Both motor/mill arrays are placed on empty platforms by Probe.place.
// No modded neighbors, imports, exports or actors can enter these cells during the trial.
public final class MillLanes {
    public interface Wrapper {Object bridge$target();}
    public interface Direct {Object bridge$block();}
    public interface Network {int bridge$count();}
    static final int SIZE=704;
    static final Lane[] lanes=new Lane[1520];
    static Probe rig;
    static final class Lane {
        long split,checked,localStart,localEnd,remoteStart,remoteEnd,localId,remoteId,done;
        int state;
    }
    static void observe(Probe p,int n){
        rig=p;
        lanes[n]=new Lane();
    }
    static int slot(int x,int y,int z){
        if(y<199 || y>240 || ((x|z)&1)!=0 || ((y+1)&3)>1)return -1;
        int i=((y-199)>>2)*64+((z&15)>>1)*8+((x&15)>>1);
        return 2*i+(y&1);
    }
    static final class Group {
        final ChunkPos site;
        final int base;
        final ArrayList<TickingBlockEntity> list=new ArrayList<>(2*SIZE);
        final KineticBlockEntity[] members=new KineticBlockEntity[2*SIZE];
        Group(int id){site=rig.sites[id];base=id*SIZE;}
        boolean matches(int x,int z){return x>>4==site.x && z>>4==site.z;}
        boolean add(int index,TickingBlockEntity t){
            if(members[index]!=null || !(t instanceof Wrapper bind)
                    || !(bind.bridge$target() instanceof KineticBlockEntity k))return false;
            if((index&1)==0){
                if(k.getClass()!=MillstoneBlockEntity.class || rig.mills[base+index/2]!=k)return false;
            }else if(k.getClass()!=CreativeMotorBlockEntity.class)return false;
            members[index]=k;list.add(t);
            return true;
        }
        boolean valid(ServerLevel level){
            if(list.size()!=members.length)return false;
            for(var t:list){
                var pos=t.getPos();
                if(pos==null || !matches(pos.getX(),pos.getZ()))return false;
                int index=slot(pos.getX(),pos.getY(),pos.getZ());
                if(index<0)return false;
                var k=members[index];
                if(((Wrapper)t).bridge$target()!=k || k.isRemoved() || t.isRemoved()
                    || k.getLevel()!=level || !pos.equals(k.getBlockPos()) || k.network==null
                    || k.networkDirty || k.updateSpeed || k.getSpeed()==0
                    || ((Network)(Object)k).bridge$count()!=2)return false;
                if((index&1)==0){
                    var motor=members[index+1];
                    if(!motor.getBlockPos().equals(k.source) || motor.source!=null
                            || !k.network.equals(motor.network))return false;
                }
            }
            return true;
        }
    }
    public static boolean run(LevelRegionIndex.RegionalLevelAccess access,Region r,List<TickingBlockEntity> list){
        int n=Corridor.step;
        if(n<260 || n>=750 || r!=Corridor.first || r!=Corridor.second || !RegionWorkers.isWorkerThread()
                || !(access instanceof ServerLevel level) || RegionWorkers.poolSize()<2)return false;
        Lane v=lanes[n];
        var bind=RegionThreadContext.currentBinding();
        if(bind==null || bind.region()!=r || !r.ownsSection(Corridor.left) || !r.ownsSection(Corridor.right)
                || RegionSectionPos.chebyshev(Corridor.left,Corridor.right)<4)return false;
        v.state=1;
        long start=System.nanoTime();
        var a=new Group(3);var b=new Group(4);
        var rest=new ArrayList<TickingBlockEntity>(list.size());
        int unpositioned=0;
        for(var ticker:list){
            var pos=ticker.getPos();
            if(pos==null){unpositioned++;rest.add(ticker);continue;}
            int x=pos.getX(),y=pos.getY(),z=pos.getZ();
            int j=slot(x,y,z);
            Group g=j<0?null:a.matches(x,z)?a:b.matches(x,z)?b:null;
            if(g==null || ticker.isRemoved())rest.add(ticker);
            else if(!g.add(j,ticker)){if(n%120==0)System.out.println("[lanes] unexpected binding "+ticker.getClass().getName());return false;}
        }
        if(a.list.size()!=2*SIZE || b.list.size()!=2*SIZE){if(n%120==0)System.out.println("[lanes] incomplete "+a.list.size()+" "+b.list.size());return false;}
        if(n==360)System.out.println("[lanes] local without position="+unpositioned+" sizes="+a.list.size()+" "+b.list.size()+" network="+((Network)(Object)a.members[0]).bridge$count());
        v.split=System.nanoTime()-start;
        v.state=2;
        // Do all arbitrary world-facing work serially. Never replay it on fallback.
        access.tessellate$tickRegionalBlockEntities(r,rest);
        long check=System.nanoTime();
        boolean ok=a.valid(level) && b.valid(level);
        v.checked=System.nanoTime()-check;
        if(!ok){
            if(v.state==2 && n%120==0)System.out.println("[lanes] state changed, staying local");
            access.tessellate$tickRegionalBlockEntities(r,a.list);
            access.tessellate$tickRegionalBlockEntities(r,b.list);
            return true;
        }
        var child=new Region(r.id(),Corridor.graph.sectionShift());
        ((Slice)(Object)child).bridge$add(Corridor.right);
        Probe.check(child.ownsChunk(b.site.x,b.site.z) && !child.ownsChunk(a.site.x,a.site.z),"lease boundary");
        v.state=3;
        var claim=new AtomicBoolean();
        var finished=new CompletableFuture<Void>();
        Runnable helper=()->{
            if(!claim.compareAndSet(false,true))return;
            try{
                boolean remote=RegionThreadContext.currentBinding()==null;
                if(remote){
                    RegionThreadContext.enter(child,bind.levelKey());
                    try{
                        Kernel.enter(child);
                        boolean success=false;
                        try{execute(access,child,b,v);success=true;}finally{Kernel.leave(success);}
                    }finally{RegionThreadContext.exit();}
                }else{
                    Probe.check(RegionThreadContext.currentBinding()==bind,"incorrect owner");
                    execute(access,r,b,v);
                }
                finished.complete(null);
            }catch(Throwable failure){finished.completeExceptionally(failure);}
        };
        try{RegionWorkers.submit(helper,finished::completeExceptionally);}
        catch(RejectedExecutionException busy){ /* owner takes the unstarted half below */ }
        try{
            v.localId=Thread.currentThread().threadId();
            v.localStart=System.nanoTime();
            access.tessellate$tickRegionalBlockEntities(r,a.list);
            v.localEnd=System.nanoTime();
        }finally{
            // If all other workers are occupied the owner steals the pending half.
            helper.run();
            finished.join();
        }
        v.done=System.nanoTime();
        v.state=4;
        return true;
    }
    static void execute(LevelRegionIndex.RegionalLevelAccess access,Region r,Group g,Lane v){
        v.remoteId=Thread.currentThread().threadId();
        v.remoteStart=System.nanoTime();
        access.tessellate$tickRegionalBlockEntities(r,g.list);
        v.remoteEnd=System.nanoTime();
    }
    public interface Slice {void bridge$add(long section);}
    static void save(){
        var out=new StringBuilder("step,state,partition,validation,aStart,aEnd,bStart,bEnd,threadA,threadB,done\n");
        int parallel=0;
        for(int n=0;n<lanes.length;n++){
            Lane v=lanes[n];
            if(v.state==4 && v.localId!=v.remoteId)parallel++;
            out.append(n).append(',').append(v.state).append(',').append(v.split).append(',').append(v.checked)
               .append(',').append(v.localStart).append(',').append(v.localEnd).append(',').append(v.remoteStart)
               .append(',').append(v.remoteEnd).append(',').append(v.localId).append(',').append(v.remoteId)
               .append(',').append(v.done).append('\n');
        }
        System.out.println("[lanes] different workers="+parallel);
        try{Files.writeString(Path.of("lanes.csv"),out);}catch(Exception e){throw new IllegalStateException(e);}
    }
}
