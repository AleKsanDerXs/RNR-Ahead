package dev.rnr.ahead;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.*;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.nio.file.*;
import java.util.*;

/** Optional overworld hints. No future joins or direct chunk generation on the caller. */
public final class ChunkAhead {
    private static final int LIMIT=16, TTL=400, PER_TICK=1;
    private static final TicketType<Long> HINT=TicketType.create("rnrahead_hint",Long::compare,TTL+1);
    private static ChunkAhead instance;
    private final Long2IntOpenHashMap atlas=new Long2IntOpenHashMap();
    private final Map<Long,Lease> leases=new LinkedHashMap<>();
    private final Map<UUID,Track> tracks=new LinkedHashMap<>();
    private final long[] stats=new long[12];
    private boolean enabled;
    private FactoryMemory memory;
    private int rotation, quietTicks;
    private long tickStart;
    private static final int EXTRA=3;
    private static final class Track {
        double x,z;
        int lastX,lastZ,dx,dz,seen=Integer.MIN_VALUE,view;
        long directed=Long.MIN_VALUE, previous=Long.MIN_VALUE;
        final ArrayList<FactoryMemory.Edge> learned=new ArrayList<>(8);
        final ArrayDeque<Long> factories=new ArrayDeque<>();
    }
    private static final class Lease {
        final ChunkPos pos;
        final int start;
        final boolean moving;
        FactoryMemory.Edge edge;
        boolean ready;
        Lease(ChunkPos p,int t,boolean m){pos=p;start=t;moving=m;}
    }
    static void install(){
        if(!Boolean.getBoolean("rnrahead.chunks"))return;
        var engine=new ChunkAhead();
        NeoForge.EVENT_BUS.addListener(engine::start);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,engine::pre);
        NeoForge.EVENT_BUS.addListener(engine::post);
        NeoForge.EVENT_BUS.addListener(engine::stop);
    }
    private void start(ServerStartingEvent event){
        tracks.clear(); leases.clear(); atlas.clear(); Arrays.fill(stats,0);
        quietTicks=rotation=0;
        enabled=true;
        instance=this;
        // In learning mode only observed dependencies and motion can create tickets.
        if(Boolean.getBoolean("rnrahead.learn")){
            memory=new FactoryMemory(event.getServer());
            return;
        }
        Path file=Path.of("ahead-factories.tsv");
        if(!Files.isRegularFile(file))return;
        try(var rows=Files.newBufferedReader(file)){
            if(Files.size(file)>4_000_000)throw new IllegalArgumentException("factory atlas size");
            int count=0;
            for(String line;(line=rows.readLine())!=null;){
                String[] p=line.split("\\t");
                if(p.length!=3 || ++count>100000||atlas.size()>=100000)throw new IllegalArgumentException("factory atlas");
                int x=Integer.parseInt(p[0]), z=Integer.parseInt(p[1]), weight=Integer.parseInt(p[2]);
                if(weight>0){
                    // A factory near a region seam can read a chunk with no block entities.
                    int sx=outward(x),sz=outward(z);
                    if(sx!=0)hint(x+sx,z,weight);
                    if(sz!=0)hint(x,z+sz,weight);
                    if(sx!=0&&sz!=0)hint(x+sx,z+sz,weight);
                }
            }
        }catch(Exception bad){
            atlas.clear();
            LogUtils.getLogger().warn("RNR Ahead ignored invalid factory atlas",bad);
        }
    }
    private static int outward(int coord){
        return switch(coord&31){case 0 -> -1;case 31 -> 1;default -> 0;};
    }
    private void hint(int x,int z,int weight){
        long key=ChunkPos.asLong(x,z);
        atlas.put(key,Math.max(atlas.get(key),Math.min(weight,4096)));
    }

    private void stop(ServerStoppingEvent event){
        var l=event.getServer().overworld();
        if(l!=null)release(l);
        if(memory!=null){memory.close();memory=null;}
        tracks.clear();atlas.clear();instance=null;
    }
    private void release(ServerLevel l){
        for(var e:leases.entrySet())l.getChunkSource().removeRegionTicket(HINT,e.getValue().pos,0,e.getKey());
        leases.clear();
    }
    public static long[] counters(){
        var current=instance;
        if(current==null)return new long[12];
        current.stats[8]=current.leases.size();
        return current.stats.clone();
    }
    private void pre(ServerTickEvent.Pre event){
        tickStart=System.nanoTime();
    }

    private void post(ServerTickEvent.Post event){
        if(!enabled)return;
        var s=event.getServer();
        if(!s.isSameThread())return;
        var level=s.overworld();
        if(level==null)return;
        long start=System.nanoTime();
        try{
            if(memory!=null && memory.failed()){
                enabled=false;
                stats[11]++;
                memory.close();memory=null;
                release(level);
                tracks.clear();
                return;
            }
            int radius=s.getPlayerList().getViewDistance();
            if(radius<2||radius>16){release(level);tracks.clear();return;}
            update(level,radius,s.getTickCount());
        }catch(RuntimeException failure){
            enabled=false;stats[11]++;
            if(memory!=null){memory.close();memory=null;}
            release(level);
            LogUtils.getLogger().error("RNR Ahead chunk prediction disabled",failure);
        }finally{
            long dt=System.nanoTime()-start;
            stats[9]+=dt;stats[10]=Math.max(stats[10],dt);
        }
    }
    private void update(ServerLevel l,int radius,int now){
        quietTicks=Math.min(40,quietTicks+1);
        for(var player:l.players()){
            if(player.isSpectator()||player.isRemoved())continue;
            Track track=tracks.computeIfAbsent(player.getUUID(),k->new Track());
            ChunkPos here=player.chunkPosition();
            double dx=player.getX()-track.x,dz=player.getZ()-track.z;
            int distance=Math.max(Math.abs(here.x-track.lastX),Math.abs(here.z-track.lastZ));
            boolean reset=track.view!=radius||track.seen!=now-1||Math.abs(dx)>8||Math.abs(dz)>8;
            if(reset||distance>0){
                if(memory!=null)memory.approach(track.learned,here,radius,now,track.lastX,track.lastZ,reset);
                track.view=radius;
                track.lastX=here.x;track.lastZ=here.z;track.factories.clear();
                factoryRing(track,here,radius);
                track.directed=Long.MIN_VALUE;
            }
            track.x=player.getX();track.z=player.getZ();track.seen=now;
            if(reset){quietTicks=0;track.previous=Long.MIN_VALUE;track.dx=track.dz=0;continue;}
            double speed=Math.max(Math.abs(dx),Math.abs(dz));
            if(speed<0.06)continue;
            int sx=Math.abs(dx)>=speed*.5?(dx>0?1:-1):0;
            int sz=Math.abs(dz)>=speed*.5?(dz>0?1:-1):0;
            if(sx==track.dx&&sz==track.dz){
                long ahead=ChunkPos.asLong(here.x+sx*(radius+2),here.z+sz*(radius+2));
                if(ahead!=track.previous){track.directed=ahead;track.previous=ahead;}
            }else track.directed=Long.MIN_VALUE;
            track.dx=sx;track.dz=sz;
        }
        tracks.values().removeIf(t->t.seen!=now);
        var cache=l.getChunkSource();
        int pending=0;
        var it=leases.entrySet().iterator();
        while(it.hasNext()){
            var e=it.next();var h=e.getValue();var pos=h.pos;
            if(!h.ready && cache.getChunkNow(pos.x,pos.z)!=null){
                h.ready=true;stats[h.moving?3:2]++;stats[4]+=now-h.start;
            }
            boolean near=false,entered=false;
            for(var t:tracks.values()){
                int d=Math.max(Math.abs(t.lastX-pos.x),Math.abs(t.lastZ-pos.z));
                if(d<=radius+(h.moving?2:EXTRA))near=true;
                if(d<=radius && h.ready){stats[5]++;near=false;entered=true;break;}
            }
            if(!near || now-h.start>=TTL){
                if(!h.ready)stats[6]++;
                if(h.edge!=null && !entered)h.edge.outstanding=false;
                cache.removeRegionTicket(HINT,pos,0,e.getKey());it.remove();
            }else if(!h.ready)pending++;
        }
        // Synchronous teleports and player joins already saturate generation. Don't compete
        // with the actual requests or queue a burst while previous targets are still cold.
        if(tracks.isEmpty()||leases.size()>=LIMIT||quietTicks<40||pending>=2||
                System.nanoTime()-tickStart>=50_000_000L)return;
        int skip=Math.floorMod(rotation++,tracks.size()),budget=PER_TICK;
        int i=0;
        for(var t:tracks.values()){
            if(i++<skip)continue;
            long key=t.directed;
            boolean moving=key!=Long.MIN_VALUE;
            FactoryMemory.Edge edge=null;
            if(moving)t.directed=Long.MIN_VALUE;
            else if(leases.size()<LIMIT-2 && !t.learned.isEmpty()){
                edge=t.learned.remove(t.learned.size()-1);
                if(!memory.valid(edge,cache,now))continue;
                key=edge.target;
            }else if(leases.size()<LIMIT-2 && !t.factories.isEmpty())key=t.factories.removeFirst();
            else continue;
            if(leases.containsKey(key))continue;
            var pos=new ChunkPos(key);
            if(!l.getWorldBorder().isWithinBounds(pos) || cache.getChunkNow(pos.x,pos.z)!=null)continue;
            Lease lease=new Lease(pos,now,moving);
            lease.edge=edge;
            leases.put(key,lease);
            cache.addRegionTicket(HINT,pos,0,key);
            if(edge!=null)memory.request(edge,now);
            stats[moving?1:0]++;
            stats[7]=Math.max(stats[7],leases.size());
            if(--budget==0||leases.size()>=LIMIT)return;
        }
    }

    // Consider only the three rings beyond the player's view. A hint never spawns more hints.
    private void factoryRing(Track t,ChunkPos p,int radius){
        if(atlas.isEmpty())return;
        int reach=radius+EXTRA;
        var candidates=new ArrayList<Long>();
        for(int x=-reach;x<=reach;x++)for(int z=-reach;z<=reach;z++){
            int d=Math.max(Math.abs(x),Math.abs(z));
            if(d<=radius)continue;
            long key=ChunkPos.asLong(p.x+x,p.z+z);
            if(atlas.get(key)>0)candidates.add(key);
        }
        candidates.sort(Comparator.comparingInt((Long k)->atlas.get(k.longValue())).reversed());
        for(int i=0;i<Math.min(8,candidates.size());i++)t.factories.add(candidates.get(i));
    }
}
