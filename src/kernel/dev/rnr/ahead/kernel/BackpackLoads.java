package dev.rnr.ahead.kernel;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.texboobcat.tessellate.guard.RegionThreadContext;

/** Server-thread FIFO for cold NBT restoration. No world reference survives a shutdown. */
public final class BackpackLoads {
    private static final Logger LOG=LogUtils.getLogger();
    private static final TicketType<Long> FULL=TicketType.create("rnr_backpack",Long::compare,140);
    private static final int CAP=64, RADIUS=3, TIMEOUT=80;
    private static volatile BackpackLoads instance;
    private final MinecraftServer server;
    private final ArrayDeque<Notice> queue=new ArrayDeque<>();
    private boolean enabled,draining,stopping;
    private static final BlockEntity[] NONE={};
    private volatile BlockEntity[] waiting=NONE;
    private volatile boolean unsafeAccess;
    private int disabled,saveRefusals;
    private BlockEntity restoring;
    private Notice delivering;
    private int movementTick=-1;
    private long serial;
    private long signals,sent,discarded,neighbors;

    // Only the owning server thread enters the disk restore scope, including nested loads.
    public static BlockEntity restoring(BlockEntity source){
        var q=local();
        if(q==null)return null;
        var previous=q.restoring;
        q.restoring=source;
        return previous;
    }
    public static boolean deferSignal(net.minecraft.world.level.Level level,BlockPos pos,Block block,Runnable signal){
        var q=local();
        if(q==null || q.restoring==null || !(level instanceof ServerLevel server)
            || q.restoring.getLevel()!=level || !q.restoring.getBlockPos().equals(pos))return false;
        var source=q.restoring;
        var n=reserve(server,source,pos,block);
        if(n==null){
            beforeAccess(source);
            return false;
        }
        n.signals.addLast(signal);
        q.signals++;
        return true;
    }
    private void publish(){
        waiting=queue.isEmpty()?NONE:queue.stream().map(n->n.source).toArray(BlockEntity[]::new);
    }
    private static boolean bound(){
        return RegionThreadContext.currentBinding()!=null || Kernel.executingRegion();
    }
    private int saves;
    private long checked,queued,delivered,registered,done,opened,released,stale,forced,active,access,maxDelay,maxNs;

    private BackpackLoads(MinecraftServer server, boolean enabled){
        this.server=server;
        this.enabled=enabled;
    }

    static void start(MinecraftServer server,boolean installed){
        instance=installed?new BackpackLoads(server,Boolean.getBoolean("rnr.regions.backpacks")):null;
    }
    private static BackpackLoads local(){
        var q=instance;
        return q!=null && q.server.getRunningThread()==Thread.currentThread()?q:null;
    }
    public static boolean accepting(){
        var q=local();
        return q!=null && q.enabled && !q.unsafeAccess && !q.stopping && !q.draining && q.saves==0
            && !Controller.draining() && q.movementTick!=q.server.getTickCount()
            && (Controller.running() || Controller.serialLoads());
    }
    public static boolean accepting(BlockEntity source){
        return accepting() && source.getLevel() instanceof ServerLevel level && level==level.getServer().overworld()
                && ShipState.ground(level,source.getBlockPos(),java.util.List.of());
    }
    static boolean outstanding(){
        var q=instance;
        return q!=null && q.waiting.length!=0;
    }
    static boolean busy(){
        var q=local();
        return q!=null && (q.draining || q.restoring!=null);
    }
    static void closeTick(MinecraftServer server){
        var q=local();
        if(q!=null && server==q.server)q.movementTick=server.getTickCount();
    }
    static void beforeMove(MinecraftServer server){
        var q=instance;
        if(q==null || q.server!=server)return;
        closeTick(server);
        if(!outstanding())return;
        if(local()==null || bound() || q.draining)
            throw new IllegalStateException("unsafe Sable move with pending backpack notifications");
        flush();
    }
    static boolean enable(boolean on){
        var q=local();
        if(q==null || q.stopping)return false;
        q.enabled=on;
        if(!on)flush();
        return true;
    }
    static void stop(){
        var q=local();
        if(q==null)return;
        q.stopping=true;
        q.service(q.queue.size());
        LOG.info("[RNR backpacks] {}",status());
        instance=null;
    }
    public static String status(){
        var q=local();
        if(q==null)return "absent";
        return "enabled="+q.enabled+" pending="+q.queue.size()+" checked="+q.checked+" queued="+q.queued
            +" serial="+q.serial+" delivered="+q.delivered+" registered="+q.registered+" done="+q.done+" opened="+q.opened
            +" released="+q.released+" stale="+q.stale+" forced="+q.forced+" active="+q.active
            +" signals="+q.signals+" sent="+q.sent+" discarded="+q.discarded+" neighbors="+q.neighbors
            +" disabled="+q.disabled+" refused="+q.saveRefusals+" access="+q.access+" maxDelay="+q.maxDelay+" maxNs="+q.maxNs;
    }

    public static final class Notice {
        private final ServerLevel level;
        private final BlockEntity source;
        private final BlockPos pos;
        private final Block block;
        private final long created,id;
        private final LinkedHashSet<ChunkPos> target=new LinkedHashSet<>();
        private final ArrayDeque<Runnable> signals=new ArrayDeque<>();
        private boolean neighbors;
        private Runnable register;
        private boolean invalid;

        private Notice(ServerLevel level,BlockEntity source,Block block,long id){
            this.level=level;
            this.source=source;
            this.block=block;
            this.id=id;
            pos=source.getBlockPos().immutable();
            created=level.getGameTime();
            // The six faces, the neighbor's signal and a conducting block's direct signal.
            for(int x=-RADIUS;x<=RADIUS;x++)for(int z=-RADIUS;z<=RADIUS;z++)
                if(Math.abs(x)+Math.abs(z)<=RADIUS)
                    target.add(new ChunkPos((pos.getX()+x)>>4,(pos.getZ()+z)>>4));
        }
        private boolean simulated(){
            for(var p:target)if(level.shouldTickBlocksAt(p.toLong()))return true;
            return false;
        }
        private boolean ready(){
            for(var p:target)if(level.getChunkSource().getChunkNow(p.x,p.z)==null)return false;
            return true;
        }
        private boolean current(){
            if(invalid || source.isRemoved() || source.getLevel()!=level)return false;
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            return chunk!=null && chunk.getBlockState(pos).is(block)
                && chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK)==source;
        }
    }

    public static boolean follow(BlockEntity source,Runnable action){
        var q=local();
        if(q==null || q.restoring!=source || q.draining)return false;
        for(var it=q.queue.descendingIterator();it.hasNext();){
            var n=it.next();
            if(n.source!=source)continue;
            if(n.invalid || n.register!=null)return false;
            n.register=action;
            q.registered++;
            return true;
        }
        return false;
    }

    public static boolean offer(ServerLevel level,BlockEntity source,BlockPos pos,Block block){
        var n=reserve(level,source,pos,block);
        if(n==null){
            beforeAccess(source);
            return false;
        }
        n.neighbors=true;
        local().neighbors++;
        return true;
    }
    private static Notice reserve(ServerLevel level,BlockEntity source,BlockPos pos,Block block){
        if(!accepting() || level!=level.getServer().overworld() || source.getLevel()!=level
            || !pos.equals(source.getBlockPos()) || source.isRemoved())return null;
        var q=local();
        if(level.getServer()!=q.server || bound())return null;
        // Only consecutive comparator calls can share a ticket before a neighbor notification.
        var tail=q.queue.peekLast();
        if(tail!=null && tail.source==source && tail.level==level && tail.block==block && !tail.neighbors
            && tail.register==null && tail.current() && !tail.simulated())return tail;
        if(q.queue.size()>=CAP)return null;
        q.checked++;
        int x=pos.getX()&15,z=pos.getZ()&15;
        if(x>=RADIUS && x<16-RADIUS && z>=RADIUS && z<16-RADIUS)return null;
        var n=new Notice(level,source,block,q.queued+1);
        if(!ShipState.ground(level,pos,n.target) || n.ready() || !n.current())return null;
        if(n.simulated()){q.active++;return null;}
        // DistanceManager only queues the request. Never block waiting inside onLoad.
        for(var p:n.target){
            level.getChunkSource().addRegionTicket(FULL,p,0,n.id);
            q.opened++;
        }
        if(!Controller.running())q.serial++;
        q.queued++;
        q.queue.addLast(n);
        q.publish();
        return n;
    }

    private void deliver(Notice n){
        long start=System.nanoTime();
        try{
            if(!n.current()){stale++;return;}
            maxDelay=Math.max(maxDelay,n.level.getGameTime()-n.created);
            while(!n.signals.isEmpty()){
                n.signals.removeFirst().run();
                sent++;
                if(!n.current()){stale++;return;}
            }
            if(n.neighbors)n.level.updateNeighborsAt(n.pos,n.block);
            delivered++;
            if(n.register!=null && n.current()){
                n.register.run();
                done++;
            }
        }finally{
            discarded+=n.signals.size();
            for(var p:n.target){
                n.level.getChunkSource().removeRegionTicket(FULL,p,0,n.id);
                released++;
            }
            maxNs=Math.max(maxNs,System.nanoTime()-start);
        }
    }

    // Only the server thread mutates the queue. Worker removal is rechecked by identity
    // after quiescence. Never touch the world from ChunkMap's unload callback.
    public static void removed(BlockEntity source){
        var q=local();
        if(q!=null && !q.queue.isEmpty())for(var n:q.queue)if(n.source==source)n.invalid=true;
    }
    public static void beforeAccess(BlockEntity source){
        var q=instance;
        if(q==null)return;
        var waiting=q.waiting;
        if(waiting.length==0)return;
        if(Thread.currentThread()!=q.server.getRunningThread() || bound()){
            // A region must never wait for its own release. Stop admission immediately.
            for(var entity:waiting)if(entity==source){q.unsafeAccess=true;break;}
            return;
        }
        if(q.draining)return;
        int through=0;
        for(int i=0;i<waiting.length;i++)if(waiting[i]==source)through=i+1;
        if(through>0){
            q.access++;
            q.service(through);
        }
    }
    public static boolean beforeSave(MinecraftServer server){
        var q=local();
        if(q==null)return ShipState.beforeSave(server);
        if(q.draining || (!q.queue.isEmpty() && bound())){
            q.saveRefusals++;
            LOG.error("[RNR backpacks] rejected save inside a regional callback or delivery");
            return false;
        }
        if(!ShipState.beforeSave(server))return false;
        q.saves++;
        boolean accepted=false;
        try{
            q.service(q.queue.size());
            // A neighbor callback can enqueue assembly after the first save check.
            if(!ShipState.savingAllowed() || outstanding()){
                q.saveRefusals++;
                LOG.warn("[RNR backpacks] postponed save for newly queued work");
                return false;
            }
            accepted=true;
            return true;
        }finally{if(!accepted)q.saves--;}
    }
    public static void afterSave(){
        var q=local();
        if(q!=null)q.saves--;
    }
    public static boolean pending(ServerLevel level,ChunkPos pos){
        var q=local();
        if(q!=null && q.delivering!=null && q.delivering.level==level && q.delivering.target.contains(pos))return true;
        if(q!=null && !q.queue.isEmpty())
            for(var n:q.queue)if(n.level==level && n.target.contains(pos))return true;
        return false;
    }
    static void tick(){
        var q=local();
        if(q!=null){
            settle();
            q.service(0);
        }
    }
    static void settle(){
        var q=local();
        if(q==null || (!q.unsafeAccess && (q.enabled || q.queue.isEmpty())) || bound())return;
        if(q.unsafeAccess){
            q.unsafeAccess=false;
            q.enabled=false;
            q.disabled++;
            LOG.warn("[RNR backpacks] region accessed a pending load, disabled until operator retry");
        }
        if(!q.enabled)q.service(q.queue.size());
    }
    static void flush(){
        var q=local();
        if(q!=null)q.service(q.queue.size());
    }

    private void service(int required){
        if(draining || queue.isEmpty() || bound())return;
        draining=true;
        try{
            int count=0;
            // Keep event order when a later source becomes active first.
            if(required==0)for(var n:queue){
                count++;
                if(!n.invalid && (n.simulated() || n.level.getGameTime()-n.created>=TIMEOUT
                    || (Controller.shipMode() && !ShipState.ground(n.level,n.pos,n.target))))
                    required=count;
            }
            var head=queue.getFirst();
            if(required==0 && !head.invalid && !head.ready())return;
            Kernel.drain();
            while(!queue.isEmpty()){
                var n=queue.getFirst();
                if(!n.invalid && !n.ready()){
                    if(required<=0)break;
                    forced++;
                }
                required--;
                // A failed callback may already have side effects. Never retry it.
                delivering=queue.removeFirst();
                try{deliver(delivering);}finally{delivering=null;}
            }
        }finally{
            if(waiting.length!=queue.size())publish();
            draining=false;
        }
    }
}
