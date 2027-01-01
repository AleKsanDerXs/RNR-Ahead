package dev.rnr.ahead.kernel;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.RegionTracker;

public final class ShipIslands {
    // Ship poses and ownership checks stay on the server thread. Workers only read Routing.
    private static final class Session {
        final ServerLevel level;
        final ServerSubLevel ship;
        IslandMotion route;
        double x,y,z;
        Session(ServerLevel level,ServerSubLevel ship,IslandBounds storage){
            this.level=level;
            this.ship=ship;
            var pos=ship.logicalPose().position();
            x=pos.x(); y=pos.y(); z=pos.z();
            var box=ship.boundingBox();
            int radius=IslandMotion.reserve(x,y,z,box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ());
            route=IslandMotion.start(new IslandBounds(0,0,storage.plotX(),storage.plotZ(),storage.side(),radius),x,z);
        }
    }

    private static final class Domain {
        final ServerLevel level;
        final SubLevelContainer container;
        final ArrayList<Session> ships=new ArrayList<>();
        final IslandQueues queues=IslandQueues.ENABLED?new IslandQueues():null;
        volatile Routing routing;
        volatile double groundLimit=Double.NEGATIVE_INFINITY;
        Domain(ServerLevel level,SubLevelContainer container){
            this.level=level;
            this.container=container;
        }
    }

    private static final class Epoch {
        final IdentityHashMap<ServerLevel,Domain> levels=new IdentityHashMap<>();
        final IdentityHashMap<Object,Domain> containers=new IdentityHashMap<>();
        final IdentityHashMap<Object,Session> ships=new IdentityHashMap<>();
    }

    // Rebuild only on a cell handoff. The index includes both retiring and incoming cells.
    private static final class Routing {
        final LongOpenHashSet sections=new LongOpenHashSet();
        final IslandBounds[] live;
        Routing(Domain domain){
            live=new IslandBounds[domain.ships.size()];
            int i=0;
            for(var s:domain.ships){
                mark(live[i++]=s.route.live());
                if(s.route.pending()!=null)mark(s.route.pending());
            }
        }
        void mark(IslandBounds bounds){
            int r=bounds.buffer();
            for(int x=(int)Math.floorDiv(bounds.x()-r-1,64);x<=Math.floorDiv(bounds.x()+r,64);x++)
                for(int z=(int)Math.floorDiv(bounds.z()-r-1,64);z<=Math.floorDiv(bounds.z()+r,64);z++)
                    sections.add(ChunkPos.asLong(x,z));
        }
        boolean local(int x,int z){
            var b=live[0];
            long cx=(long)x<<2,cz=(long)z<<2;
            return (cx<b.plotX()+b.side() && cx+4>b.plotX() && cz<b.plotZ()+b.side() && cz+4>b.plotZ())
                || sections.contains(ChunkPos.asLong(x,z));
        }
        boolean clear(BoundingBox3dc box){
            double x0=box.minX(),z0=box.minZ(),x1=box.maxX(),z1=box.maxZ();
            if(!Double.isFinite(x0+z0+x1+z1) || x0>x1 || z0>z1)return false;
            int x=(int)Math.floor(x0/64),z=(int)Math.floor(z0/64);
            if(x==Math.floor(x1/64) && z==Math.floor(z1/64) && !sections.contains(ChunkPos.asLong(x,z)))return true;
            for(var b:live)if(!b.clear(x0,z0,x1,z1))return false;
            return true;
        }
    }

    private static long changes,deferrals,poses,rejections,admissions;
    private static volatile Epoch epoch;
    private static volatile boolean fault;
    private static final LongAdder emptyQueries=new LongAdder();
    private static long local,remote,leases,passes;

    // Operator-requested discovery after the last drain. Publish only a complete, verified set.
    static boolean discover(MinecraftServer server){
        if(!Controller.ISLANDS || !GroundUpdates.ENABLED || Controller.regional() || epoch!=null
                || !ShipState.idle() || Thread.currentThread()!=server.getRunningThread()
                || ShipIslands.class.getResource("/rnr-sable-islands.marker")==null)return false;
        fault=false;
        var next=new Epoch();
        try{
            for(var level:server.getAllLevels()){
                var container=SubLevelContainer.getContainer(level);
                if(container==null || container.getLoadedCount()!=container.getAllSubLevels().size())return false;
                if(container.getLoadedCount()==0)continue;
                var origin=container.getOrigin();
                int shift=container.getLogPlotSize(), bits=container.getLogSideLength();
                if(shift<0 || bits<0 || shift>30 || bits>30-shift)return false;
                var storage=new IslandBounds(0,0,(long)origin.x<<shift,(long)origin.y<<shift,1L<<(bits+shift));
                var domain=new Domain(level,container);
                if(next.containers.put(container,domain)!=null || next.levels.put(level,domain)!=null)return false;
                for(var body:container.getAllSubLevels()){
                    if(!(body instanceof ServerSubLevel ship) || ship.isRemoved())return false;
                    var s=new Session(level,ship,storage);
                    if(next.ships.put(ship,s)!=null || !valid(s))return false;
                    domain.ships.add(s);
                }
            }
            if(next.ships.isEmpty())return false;
            changes=deferrals=poses=rejections=admissions=0;
            local=remote=leases=passes=0;
            emptyQueries.reset();
            if(!refresh(server,next))return false;
            epoch=next;
            return true;
        }catch(RuntimeException | LinkageError failure){
            LogUtils.getLogger().error("[RNR regions] Sable discovery failed",failure);
            return false;
        }
    }

    static boolean armed(){return epoch!=null;}
    static void reset(){epoch=null;fault=false;pauses=0;lastMotion=boundaryMotion=null;if(IslandTail.ENABLED)IslandTail.clear();}
    static void disarm(){epoch=null;boundaryMotion=null;if(IslandQueues.ENABLED)IslandQueues.standby();}
    static boolean faulted(){return fault;}
    public static int activeShips(){var e=epoch;return e==null?0:e.ships.size();}
    public static String status(){
        return "passes="+passes+" local="+local+" remote="+remote+" leases="+leases+" empty="+emptyQueries.sum()+" fault="+(fault?1:0);
    }

    public static String movementStatus(){
        return "changes="+changes+" deferred="+deferrals+" poses="+poses+" rejected="+rejections+" admissions="+admissions+" "+motionStatus();
    }

    // A legal pose can move by at most three blocks from this tick's boundary position.
    static int reservation(ServerSubLevel ship){
        var e=epoch;
        var s=e==null?null:e.ships.get(ship);
        return s==null?0:s.route.live().radius();
    }

    static boolean coversOrigin(ServerSubLevel ship,ShipClearance.Volume bounds){
        var e=epoch;
        var s=e==null?null:e.ships.get(ship);
        return s!=null && s.route.live().radius()==bounds.radius() && bounds.close(s.x,s.y,s.z);
    }

    private enum Motion {
        TELEPORT, STEP, TICK_DRIFT, ROUTE, HULL_GROWTH, INVALID_TARGET, ROTATION, POSITION, HULL;

        boolean retryable(){
            return switch(this){
                case TELEPORT,STEP,TICK_DRIFT,ROUTE,HULL_GROWTH -> true;
                default -> false;
            };
        }
    }

    private static Motion boundaryMotion;
    private static long pauses;
    private static Motion lastMotion;

    private static boolean valid(Session s){return motion(s)==null;}

    // Each lease covers both poses and the entire step from the last tick boundary.
    // Never widen a published envelope while a worker might still use it.
    private static Motion motion(Session s){
        var now=s.ship.logicalPose().position();
        var last=s.ship.lastPose().position();
        if(!(Math.abs(s.ship.logicalPose().orientation().lengthSquared()-1)<0.001
                && Math.abs(s.ship.lastPose().orientation().lengthSquared()-1)<0.001))return Motion.ROTATION;
        if(!Double.isFinite(now.x()+now.y()+now.z()+last.x()+last.y()+last.z()))return Motion.POSITION;
        var box=s.ship.boundingBox();
        if(!IslandMotion.hull(s.route.live().radius(),now.x(),now.y(),now.z(),box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ())){
            if(!IslandMotion.hull(384,now.x(),now.y(),now.z(),box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ()))return Motion.HULL;
            return Motion.HULL_GROWTH;
        }
        if(!IslandMotion.step(now.x()-last.x(),now.y()-last.y(),now.z()-last.z()))return Motion.STEP;
        if(!IslandMotion.step(now.x()-s.x,now.y()-s.y,now.z()-s.z))return Motion.TICK_DRIFT;
        if(!s.route.contains(now.x(),now.z(),last.x(),last.z()))return Motion.ROUTE;
        return null;
    }

    // Discovery runs only after the drain. Keep FOLLOW pending while a complete
    // new route still cannot cover both physical poses of a fast body.
    static boolean inTransit(MinecraftServer server){
        for(var level:server.getAllLevels()){
            var container=SubLevelContainer.getContainer(level);
            if(container==null || container.getLoadedCount()!=container.getAllSubLevels().size())return false;
            for(var body:container.getAllSubLevels()){
                if(!(body instanceof ServerSubLevel ship) || ship.isRemoved())return false;
                var now=ship.logicalPose().position();
                var last=ship.lastPose().position();
                if(!IslandMotion.step(now.x()-last.x(),now.y()-last.y(),now.z()-last.z())
                        && Double.isFinite(now.x()+now.y()+now.z()+last.x()+last.y()+last.z()))return true;
            }
        }
        return false;
    }

    static String motionStatus(){
        return "motionPauses="+pauses+" lastMotion="+(lastMotion==null?"none":lastMotion.name());
    }

    private static void fence(MinecraftServer server,Motion cause){
        lastMotion=cause;
        String why="Sable motion "+cause.name();
        if(cause.retryable() && !fault){
            pauses++;
            Controller.motionChange(server,why);
        }else{
            reject();
            Controller.shipInterlock(server,why);
        }
    }

    static boolean fenceAtBoundary(MinecraftServer server){
        if(boundaryMotion==null)return false;
        fence(server,boundaryMotion);
        return true;
    }

    private static boolean reject(){
        fault=true;
        rejections++;
        return false;
    }

    public static void pose(ServerSubLevel ship){
        observe(ship,null);
    }

    public static void teleport(ServerSubLevel ship,org.joml.Vector3dc pos,org.joml.Quaterniondc rot){
        observe(ship,pos!=null && rot!=null && Double.isFinite(pos.x()+pos.y()+pos.z())
            && Math.abs(rot.lengthSquared()-1)<0.001 ? Motion.TELEPORT : Motion.INVALID_TARGET);
    }

    private static void observe(ServerSubLevel ship,Motion target){
        var e=epoch;
        var s=e==null?null:e.ships.get(ship);
        if(s==null)return;
        if(Thread.currentThread()!=s.level.getServer().getRunningThread() || Kernel.executingRegion()){
            fault=true;
            throw new IllegalStateException("moving Sable body outside server physics");
        }
        poses++;
        var cause=motion(s);
        if(target==Motion.INVALID_TARGET || cause==null)cause=target;
        if(cause!=null)fence(s.level.getServer(),cause);
    }

    private static boolean advance(Session s){
        var index=RegionTracker.index(s.level);
        if(index==null || index.regionizer().sectionShift()!=2)return reject();
        var cause=motion(s);
        if(cause!=null){
            if(epoch==null)return reject();
            boundaryMotion=cause;
            return false;
        }
        var now=s.ship.logicalPose().position();
        var last=s.ship.lastPose().position();
        var next=s.route.advance(now.x(),now.z(),last.x(),last.z(),(sx,sz)->{
            admissions++;
            var region=index.regionizer().regionForChunk(sx<<2,sz<<2);
            return region==null || index.regionIdle(region.id());
        });
        if(next==null)return reject();
        if(next.pending()!=null)deferrals++;
        if(next.live()!=s.route.live())changes++;
        s.route=next;
        s.x=now.x(); s.y=now.y(); s.z=now.z();
        return true;
    }

    static boolean ready(MinecraftServer server){
        try{return refresh(server,epoch);}
        catch(RuntimeException | LinkageError failure){
            LogUtils.getLogger().error("[RNR regions] Sable refresh failed",failure);
            return reject();
        }
    }

    private static boolean refresh(MinecraftServer server,Epoch e){
        if(fault || e==null || server.getRunningThread()!=Thread.currentThread() || ShipState.pending())return false;
        int seen=0;
        for(var level:server.getAllLevels()){
            var container=SubLevelContainer.getContainer(level);
            if(container==null || container.getLoadedCount()!=container.getAllSubLevels().size())return false;
            var domain=e.levels.get(level);
            if(domain==null){
                if(container.getLoadedCount()!=0)return false;
                continue;
            }
            if(level.getServer()!=server || domain.container!=container || domain.ships.size()!=container.getLoadedCount())return false;
            // Never advance a second physics step past an outstanding queue's frozen reservation.
            if(domain.queues!=null && !domain.queues.boundary())return reject();
            boolean changed=domain.routing==null;
            double floor=Double.POSITIVE_INFINITY;
            int i=0;
            for(var s:domain.ships){
                if(s.ship.isRemoved() || container.getAllSubLevels().get(i++)!=s.ship)return false;
                var old=s.route;
                if(!advance(s))return false;
                changed|=old!=s.route;
                // A hull fits its reservation, and the next valid pose can move at most 3.
                floor=Math.min(floor,Math.min(s.y,s.ship.lastPose().position().y())-s.route.live().radius()-4);
                seen++;
            }
            if(changed)domain.routing=new Routing(domain);
            domain.groundLimit=floor;
        }
        return !fault && seen==e.ships.size() && !ShipState.pending();
    }

    public static boolean applies(ServerLevel level){
        var e=epoch;
        return e!=null && e.levels.containsKey(level) && Controller.running();
    }

    // Inspect the published route without advancing it in the middle of terrain replay.
    static boolean remoteGround(ServerLevel level,ChunkPos chunk,long block){
        var e=epoch;
        if(fault || e==null || !Controller.running() || level.getServer().getRunningThread()!=Thread.currentThread())
            return false;
        var d=e.levels.get(level);
        var container=SubLevelContainer.getContainer(level);
        if(container==null || container.getLoadedCount()!=container.getAllSubLevels().size())return false;
        if(d==null)return container.getLoadedCount()==0;
        if(d.container!=container || d.ships.size()!=container.getLoadedCount() || d.routing==null
                || d.routing.local(chunk.x>>2,chunk.z>>2))return false;
        int i=0;
        for(var s:d.ships)if(s.ship.isRemoved() || container.getAllSubLevels().get(i++)!=s.ship)return false;
        return ShipState.ground(level,net.minecraft.core.BlockPos.of(block),java.util.List.of(chunk));
    }

    public static boolean local(ServerLevel level,Region region,int shift){
        var e=epoch;
        var domain=e==null?null:e.levels.get(level);
        if(domain==null || shift!=2 || region.sectionCount()==0)return true;
        var routing=domain.routing;
        var it=region.sections().iterator();
        while(it.hasNext()){
            long section=it.nextLong();
            if(routing.local(RegionSectionPos.x(section),RegionSectionPos.z(section)))return true;
        }
        return false;
    }

    static void dropQueues(){
        var e=epoch;
        if(e!=null)for(var d:e.levels.values())if(d.queues!=null)d.queues.clear();
    }

    static IslandQueues.Batch choose(ServerLevel level,Region region,List<TickingBlockEntity> list,
                               org.texboobcat.tessellate.region.LevelRegionIndex.RegionalLevelAccess access){
        var e=epoch;
        var d=e==null?null:e.levels.get(level);
        if(fault || d==null || !Controller.running() || d.queues==null || !Double.isFinite(d.groundLimit)){
            if(d!=null && d.queues!=null)d.queues.clear();
            access.tessellate$tickRegionalBlockEntities(region,list);
            return null;
        }
        return d.queues.choose(level,d.container,region,list,access);
    }

    static boolean ground(ServerLevel level,List<TickingBlockEntity> tickers){
        var e=epoch;
        var d=e==null?null:e.levels.get(level);
        if(fault || d==null || !Controller.running() || !Double.isFinite(d.groundLimit)
                || level.getServer().getRunningThread()!=Thread.currentThread())return false;
        double limit=d.groundLimit-32;
        for(var ticker:tickers){
            var p=ticker.getPos();
            if(p==null || p.getY()>=limit || d.container.inBounds(p))return false;
        }
        return true;
    }

    public static void count(IslandQueue batch,int total){
        passes++;
        local+=batch.size();
        remote+=total-batch.size();
        leases+=batch.leases();
    }

    // Array reads occur only after Sable has rejected coordinates outside plot storage.
    public static void direct(Object container){
        if(IslandQueues.ENABLED)IslandQueues.touch(container,null);
        var e=epoch;
        if(e==null || !RegionWorkers.isWorkerThread() || !e.containers.containsKey(container))return;
        fault=true;
        if(IslandQueues.ENABLED)IslandQueues.fault();
        throw new IllegalStateException("remote region attempted live Sable storage access");
    }

    public static void beforeRemoval(Object container){
        var e=epoch;
        var s=e==null?null:e.containers.get(container);
        if(s==null){
            if(!Controller.regional() && container instanceof SubLevelContainer c && c.getLevel() instanceof ServerLevel level)
                Controller.serialChange(level.getServer());
            return;
        }
        if(Thread.currentThread()!=s.level.getServer().getRunningThread() || Kernel.executingRegion()){
            fault=true;
            throw new IllegalStateException("ship removal inside region execution");
        }
        ShipState.beforeChange(s.level,"Sable ship removal");
    }

    // Do not touch the live ship list or shared spatial grid from a remote region.
    public static boolean outside(Object container,BoundingBox3dc box){
        if(IslandQueues.ENABLED){
            IslandQueues.touch(container,box);
            var mask=IslandTail.clearance();
            if(mask!=null && RegionWorkers.isWorkerThread()){
                if(fault || !mask.excludes(container,box)){
                    fault=true;
                    IslandQueues.fault();
                    throw new IllegalStateException("unexpected Sable contact in queue pilot");
                }
                emptyQueries.increment();
                return true;
            }
        }
        var e=epoch;
        if(e==null || !RegionWorkers.isWorkerThread())return false;
        var domain=e.containers.get(container);
        if(domain==null)return false;
        if(IslandTail.ENABLED && IslandTail.active(domain.level) && !fault && box.minY()<=box.maxY()
                && box.maxY()<domain.groundLimit && box.minX()<=box.maxX() && box.minZ()<=box.maxZ()
                && Double.isFinite(box.minX()+box.minY()+box.minZ()+box.maxX()+box.maxY()+box.maxZ())){
            emptyQueries.increment();
            return true;
        }
        if(!domain.routing.clear(box)){
            fault=true;
            throw new IllegalStateException("worker query entered protected ship envelope");
        }
        emptyQueries.increment();
        return true;
    }
}
