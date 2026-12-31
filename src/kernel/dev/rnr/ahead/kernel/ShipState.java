package dev.rnr.ahead.kernel;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.util.concurrent.ConcurrentLinkedQueue;
import dev.rnr.ahead.kernel.mixin.ReplayScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

public final class ShipState {
    private ShipState() {}

    static final String ACTIVE="active Sable ship";
    private static final String UNKNOWN="unknown Sable container";

    static String issue(MinecraftServer server) {
        if (server.getRunningThread()!=Thread.currentThread()) return UNKNOWN;
        if (!ModList.get().isLoaded("sable")) return null;
        try {
            return Installed.issue(server);
        } catch (RuntimeException | LinkageError failure) {
            LogUtils.getLogger().error("[RNR regions] cannot inspect Sable",failure);
            return UNKNOWN;
        }
    }

    // Never submit plot storage, including unallocated plots. Recheck moving hulls before delivery.
    public static boolean ground(ServerLevel level,BlockPos pos,Iterable<net.minecraft.world.level.ChunkPos> targets){
        if(level.getServer().getRunningThread()!=Thread.currentThread())return false;
        if(!ModList.get().isLoaded("sable"))return true;
        try{return Installed.ground(level,pos,targets);}
        catch(RuntimeException | LinkageError error){
            LogUtils.getLogger().error("[RNR regions] cannot inspect backpack boundary",error);
            return false;
        }
    }

    private static final class Installed {
        static boolean ground(ServerLevel level,BlockPos pos,Iterable<net.minecraft.world.level.ChunkPos> targets){
            var container=SubLevelContainer.getContainer(level);
            if(container==null || container.inBounds(pos))return false;
            double x0=pos.getX(),z0=pos.getZ(),x1=x0+1,z1=z0+1;
            for(var p:targets){
                if(container.inBounds(p))return false;
                x0=Math.min(x0,p.x*16d);
                z0=Math.min(z0,p.z*16d);
                x1=Math.max(x1,p.x*16d+16);
                z1=Math.max(z1,p.z*16d+16);
            }
            if(container.getLoadedCount()==0)return true;
            for(var ship:container.getAllSubLevels()){
                var box=ship.boundingBox();
                var now=ship.logicalPose().position();
                var last=ship.lastPose().position();
                // Sweep the pivot plus a conservative radius for rotation and two chunks of clearance.
                double dx=Math.max(Math.abs(box.minX()-now.x()),Math.abs(box.maxX()-now.x()));
                double dy=Math.max(Math.abs(box.minY()-now.y()),Math.abs(box.maxY()-now.y()));
                double dz=Math.max(Math.abs(box.minZ()-now.z()),Math.abs(box.maxZ()-now.z()));
                if(!ShipSweep.clear(x0,z0,x1,z1,last.x(),last.z(),now.x(),now.z(),
                        Math.sqrt(dx*dx+dy*dy+dz*dz)))return false;
            }
            return true;
        }

        static String issue(MinecraftServer server) {
            boolean active=false;
            for (ServerLevel level : server.getAllLevels()) {
                // Reflection resolves the ClientLevel overload on a dedicated server.
                var container = SubLevelContainer.getContainer(level);
                if (container == null) {
                    LogUtils.getLogger().warn("[RNR regions] missing Sable container {}",level.dimension().location());
                    return UNKNOWN;
                }
                if (container.getLoadedCount() != 0) active=true;
            }
            return active ? ACTIVE : null;
        }
    }

    private record Request(ServerLevel level,BlockPos p,BlockEntity source,Runnable action) {
        void run(MinecraftServer server){
            if(!source.getBlockPos().equals(p) || level.getServer()!=server || server.getLevel(level.dimension())!=level
                    || source.isRemoved() || source.getLevel()!=level)return;
            var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            if(chunk==null || chunk.getBlockEntity(p,LevelChunk.EntityCreationType.CHECK)!=source)return;
            action.run();
        }
    }

    // Global replay may itself be draining a partial batch. Only let assembly run after that batch.
    private static final ConcurrentLinkedQueue<Request> requests=new ConcurrentLinkedQueue<>();
    private static volatile boolean replaying;
    private static boolean bound(){
        return Kernel.executingRegion() || RegionThreadContext.currentBinding()!=null
                || ReplayScope.ahead$getBoundary().get()!=null;
    }

    static boolean idle(){return !replaying && !pending() && !bound();}

    // A cold ground wake runs inside its own replay. It never grants permission to assemble a ship.
    static boolean groundReplay(Object boundary){
        return boundary==org.texboobcat.tessellate.region.MainThreadBoundaries.Boundary.MOD_COMPATIBILITY
                && !replaying && !pending() && !Kernel.executingRegion() && RegionThreadContext.currentBinding()==null;
    }

    public static boolean handoff(BlockEntity source,Runnable action){
        if(!(source.getLevel() instanceof ServerLevel level))return false;
        var server=level.getServer();
        boolean main=server.getRunningThread()==Thread.currentThread();
        boolean regional=Controller.regional();
        // Only a nested call on the replay thread belongs to the current assembly.
        // Submissions on other threads must join the queue even while replaying.
        if(!regional && replaying && main && !bound() && !BackpackLoads.busy())return false;
        if(!regional && !replaying && !Controller.shipMode() && !BackpackLoads.outstanding() && !pending())
            return false;

        var request=new Request(level,source.getBlockPos().immutable(),source,action);
        if(!main || replaying || bound() || Controller.draining() || BackpackLoads.busy() || pending()){
            requests.add(request);
            return true;
        }
        beforeChange(level,"Simulated assembly");
        // Draining owners or a backpack notification can itself enqueue an older
        // request. Do not move its source first and silently invalidate that action.
        if(pending())requests.add(request);
        else if(regional)guardChange(()->{request.run(server);return true;});
        else return false;
        return true;
    }

    static boolean pending(){return !requests.isEmpty();}

    // A worker can submit after the previous Post. Do not write the old machine during this handoff.
    public static boolean savingAllowed(){
        return !replaying && !pending() && (!Controller.regional() || (!Controller.draining() && !bound()));
    }
    public static boolean beforeSave(MinecraftServer server){
        // An unbound helper is not the coordinator and cannot quiesce the owners.
        if(Controller.regional() && server.getRunningThread()!=Thread.currentThread()){
            LogUtils.getLogger().error("[RNR regions] refused off-thread save during regional ticking");
            return false;
        }
        if(!replaying && !Controller.draining() && Controller.regional() && !bound() && server.getRunningThread()==Thread.currentThread()){
            Kernel.drain();
            if(pending())Controller.rosterChange(server,"pending assembly before save");
        }
        if(savingAllowed())return true;
        LogUtils.getLogger().error("[RNR regions] refused save during assembly handoff");
        return false;
    }

    static void replay(MinecraftServer server){
        if(!pending() || replaying)return;
        if(server.getRunningThread()!=Thread.currentThread() || bound() || Controller.regional())
            throw new IllegalStateException("unsafe assembly replay");
        replaying=true;
        try{
            Request request;
            while((request=requests.poll())!=null)request.run(server);
        }finally{replaying=false;}
    }

    // The old owner must leave before Sable writes. A failed mutation cannot authorize a new epoch.
    public static <T> T guardChange(java.util.function.Supplier<T> operation){
        boolean completed=false;
        try{
            T result=operation.get();
            completed=result!=null;
            return result;
        }finally{
            if(!completed)Controller.failedChange();
        }
    }

    public static void beforeChange(ServerLevel level, String reason) {
        if (!Controller.regional()){
            Controller.serialChange(level.getServer());
            if(!replaying && (Controller.shipMode() || BackpackLoads.outstanding()))
                BackpackLoads.beforeMove(level.getServer());
            return;
        }
        MinecraftServer server = level.getServer();
        if (server.getRunningThread()!=Thread.currentThread() || bound() || Controller.draining()) {
            throw new IllegalStateException(reason + " must start outside region ownership");
        }
        Controller.rosterChange(server, reason);
        // A mid-tick switch keeps Tessellate's full-tick predicate until Post. Drain old
        // coordinates before Sable can move blocks even during that inline interval.
        if(Controller.inline()){
            Kernel.drain();
            BackpackLoads.flush();
        }
        BackpackLoads.closeTick(server);
    }
}
