package dev.rnr.ahead.kernel;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.texboobcat.tessellate.region.RegionTracker;

/** Optional full-build adapter. Only the server thread owns the batch and the read set. */
public final class RadarDelivery {
    public static final boolean ENABLED=Boolean.getBoolean("rnr.regions.radarDelivery");
    private static final long[] chunks=new long[16];
    private static final RadarBatch batch=new RadarBatch();
    private static volatile MinecraftServer owner;
    private static ServerLevel world;
    private static int size,tick;
    private static long gameTime,pairs,delayed,next,forced,early,completed,outside,nested;
    private static long queuedAt,waitNs,maxWaitNs,over50;
    private static boolean frame,carryAllowed;

    private RadarDelivery(){}

    static void start(MinecraftServer server){
        if(!ENABLED)return;
        if(world!=null || batch.running() || batch.pending())throw new IllegalStateException("unfinished Radar session");
        owner=server;
        frame=false;
        size=0;
        queuedAt=waitNs=maxWaitNs=over50=0;
        pairs=delayed=next=forced=early=completed=outside=nested=0;
    }

    public static long issued(){return pairs;}
    public static long delivered(){return completed;}
    public static long carried(){return next;}
    public static boolean inFrame(){return frame;}

    // An island scheduler must opt in afresh for each frame. Once ships are armed,
    // Radar runs in its original phase even if ordinary regions are still parallel.
    public static void allowCarryThisFrame(){
        if(!ENABLED || !onMain() || !frame || !Controller.ISLANDS || world!=null || carryAllowed || ShipIslands.armed())
            throw new IllegalStateException("invalid Radar overlap window");
        carryAllowed=true;
    }

    public static boolean pending(){
        return ENABLED && onMain() && !batch.running() && batch.pending();
    }

    private static boolean onMain(){
        return owner!=null && Thread.currentThread()==owner.getRunningThread();
    }

    private static boolean current(){
        return onMain() && world==owner.overworld() && owner.getTickCount()==tick && world.getGameTime()==gameTime;
    }

    public static void touch(ServerLevel level,BlockPos pos){
        if(!ENABLED || !onMain() || world!=level || !batch.running() || size==chunks.length)return;
        long key=ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4);
        for(int i=0;i<size;i++)if(chunks[i]==key)return;
        chunks[size++]=key;
    }

    private static boolean busy(ServerLevel level){
        if(size==0)return false;
        var index=RegionTracker.index(level);
        if(index==null)return false;
        for(int i=0;i<size;i++)if(!index.chunkIdle(chunks[i]))return true;
        return false;
    }

    public static boolean offer(LevelTickEvent.Post event,int phase,Runnable callback){
        if(!ENABLED || !onMain() || batch.running() || event.getLevel()!=owner.overworld())return false;
        if(world==null){
            if(!Controller.running() || !frame)return false;
            world=owner.overworld();
            tick=owner.getTickCount();
            gameTime=world.getGameTime();
            boolean defer=carryAllowed && (!Controller.ISLANDS || !ShipIslands.armed()) && busy(world);
            size=0;
            batch.start(defer,RadarDelivery::current);
            pairs++;
            if(defer){
                delayed++;
                queuedAt=System.nanoTime();
            }
        }
        // A save between handlers drains the first and disarms deferral for the second.
        batch.offer(phase,callback);
        finish();
        return true;
    }

    private static void finish(){
        if(batch.paired() && !batch.pending()){
            batch.close();
            completed+=batch.completed();
            world=null;
        }
    }

    public static void begin(MinecraftServer server){
        if(!ENABLED || server!=owner)return;
        if(!onMain())throw new IllegalStateException("foreign Radar tick");
        frame=true;
        carryAllowed=!Controller.ISLANDS;
        if(world==null)return;
        if(!batch.paired())throw new IllegalStateException("missing Radar handler");
        next++;
        deliver();
    }

    public static void end(MinecraftServer server){
        if(ENABLED && server==owner)frame=false;
    }

    public static void flush(){
        if(!pending())return;
        if(!frame)outside++;
        if(!batch.paired())early++;
        forced++;
        deliver();
    }

    private static void deliver(){
        long age=System.nanoTime()-queuedAt;
        waitNs+=age;
        maxWaitNs=Math.max(maxWaitNs,age);
        if(age>50_000_000L)over50++;
        batch.drain();
        finish();
    }

    public static boolean beforeSave(MinecraftServer server){
        if(!ENABLED || server!=owner || world==null)return true;
        if(!onMain())return false;
        if(batch.running()){
            nested++;
            return false;
        }
        flush();
        return true;
    }

    // An unload may not retry a cancelled chunk write. Preserve it and reject the trial if nested.
    public static void beforeChunkWrite(MinecraftServer server){
        if(!ENABLED || server!=owner || !onMain() || world==null)return;
        if(batch.running())nested++;
        else flush();
    }

    static String status(){
        return "pairs="+pairs+" delayed="+delayed+" next="+next+" forced="+forced+" early="+early
                +" completed="+completed+" outside="+outside+" nested="+nested+" open="+(world!=null?1:0)
                +" ageNs="+waitNs+" maxAgeNs="+maxWaitNs+" over50="+over50;
    }

    static String stop(){
        flush();
        if(world!=null || batch.running() || batch.pending() || completed!=2*pairs || delayed!=next+forced)
            throw new IllegalStateException("unfinished Radar delivery: "+status());
        owner=null;
        return status();
    }
}
