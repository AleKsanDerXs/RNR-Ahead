package bench105;

import java.util.*;
import java.nio.file.*;
import dev.rnr.ahead.ChunkAhead;
import net.neoforged.bus.api.EventPriority;
import java.lang.management.ManagementFactory;
import net.minecraft.world.level.*;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("terrainfield")
public final class Probe {
    static final boolean full=Boolean.getBoolean("wide105");
    static final int COUNT=full?6:1;
    final List<Pilot> bots=new ArrayList<>();
    final List<ChunkPos> sites=new ArrayList<>();
    final StringBuilder times=new StringBuilder("stage,phase,wall,uptime,ns,cpu,factory,motion,fReady,mReady,waitTicks,approached,dropped,peak,live,hintNs,maxHintNs,fail\n");
    final StringBuilder stalls=new StringBuilder();
    final com.sun.management.ThreadMXBean mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    int stage,stable,waited,step,phase;
    boolean init,ready,done;
    long start,cpu,wall,uptime;
    volatile Thread main;
    volatile long started;
    volatile boolean closed;
    Thread sampler;

    public Probe(){
        check(Boolean.getBoolean("lab105") && Files.isRegularFile(Path.of("excluded-mods-manifest.json")),"disposable only");
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST,this::before);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,this::after);
    }
    static void check(boolean ok,String why){ if(!ok) throw new AssertionError(why); }
    void sample(){
        while(!closed){
            try { Thread.sleep(12); } catch(InterruptedException stop){return;}
            long t=started;
            if(t==0 || System.nanoTime()-t<45000000L) continue;
            long at=System.currentTimeMillis();
            var trace=main.getStackTrace();
            if(t!=started) continue;
            stalls.append(at);
            for(int i=0;i<Math.min(trace.length,28);i++)
                stalls.append(' ').append(trace[i].getClassName()).append('.').append(trace[i].getMethodName());
            stalls.append('\n');
        }
    }
    void before(ServerTickEvent.Pre event){
        if(!init||done)return;
        phase=stage>=3?stage:ready?1:0;
        wall=System.currentTimeMillis();
        uptime=ManagementFactory.getRuntimeMXBean().getUptime();
        cpu=mx.getCurrentThreadCpuTime();
        started=start=System.nanoTime();
    }
    void logout(){
        for(var bot:bots)bot.close();
        bots.clear();
    }
    ChunkPos destination(int i){
        if(stage!=1||i<3)return sites.get(i);
        ChunkPos a=sites.get(i-3);
        return new ChunkPos(a.x+2,a.z);
    }
    void after(ServerTickEvent.Post event){
        if(done)return;
        var s=event.getServer();var l=s.overworld();
        try{
            if(init){
                int measuredStage=stage;
                advance(l);
                long ns=System.nanoTime()-start;
                started=0;
                times.append(measuredStage).append(',').append(phase).append(',').append(wall).append(',').append(uptime)
                    .append(',').append(ns).append(',').append(mx.getCurrentThreadCpuTime()-cpu);
                long[] stats=ChunkAhead.counters();
                for(long v:stats)times.append(',').append(v);
                times.append('\n');
                check(stats[7]<=24 && stats[11]==0,"budget or failure");
                if(stage!=5)return;
                check(stats[8]==0 && l.players().isEmpty(),"leaked tickets or players");
                if(Boolean.getBoolean("rnrahead.chunks"))check(stats[0]>0&&stats[1]>0&&stats[2]+stats[3]>0,"missing predictions");
                closed=true;sampler.join(1000);
                Files.writeString(Path.of("ticks.csv"),times);
                Files.writeString(Path.of("stalls.txt"),stalls);
                check(s.saveEverything(true,true,true),"save");
                System.out.println("[field] PASS "+Arrays.toString(stats));done=true;s.halt(false);
                return;
            }
            if(s.getTickCount()<8)return;
            if(!init){
                var ids=ModList.get().getMods().stream().map(m->m.getModId()).sorted().toList();
                Files.write(Path.of("loaded.txt"),ids);
                check(Collections.disjoint(ids,List.of("authmod","dobbymod","worldedit")),"excluded");
                for(String row:Files.readAllLines(Path.of("sites.txt"))){
                    String[] p=row.split(" ");
                    sites.add(new ChunkPos(Integer.parseInt(p[0]),Integer.parseInt(p[1])));
                }
                check(sites.size()>=COUNT,"sites");
                l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,s);
                l.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,s);
                init=true;main=Thread.currentThread();
                sampler=Thread.ofPlatform().daemon().name("terrain-sampler").start(this::sample);
                System.out.println("[field] loaded="+ids.size());
            }
        }catch(Throwable err){
            done=closed=true;
            try{logout();}catch(Throwable close){err.addSuppressed(close);}
            err.printStackTrace();s.halt(false);
        }
    }
    void advance(ServerLevel l) throws Exception {
        var s=l.getServer();
        if(stage==4){if(++step>=80)stage=5;return;}
        for(var bot:bots){bot.receive();check(bot.player.chunkPosition().equals(bot.where),"moved");}
        if(stage==3){
            if(++step>200){logout();stage=4;step=0;return;}
            int blocks=step<=80?step:step<=100?80:step<=180?180-step:0;
            for(int i=0;i<Math.min(2,COUNT);i++){
                var bot=bots.get(i);var pos=sites.get(i);
                int x=pos.getMiddleBlockX()+blocks*(Math.floorMod(pos.x,32)>15?-1:1);
                bot.player.teleportTo(l,x+.5,246,pos.getMiddleBlockZ()+.5,Set.of(),0,0);
                l.getChunkSource().move(bot.player);
                bot.where=new ChunkPos(x>>4,pos.z);
                bot.receive();
            }
            return;
        }
        if(bots.size()<COUNT){
            if(s.getTickCount()%12==0){
                var bot=new Pilot(l,bots.size());bots.add(bot);bot.join();bot.move(destination(bot.id));
                System.out.println("[field] joined="+bots.size());
            }
            return;
        }
        if(!ready){
            boolean ok=true;
            for(var bot:bots){
                var p=bot.where;
                if(!l.shouldTickBlocksAt(p.toLong()))ok=false;
                var old=sites.get(bot.id);
                if(!old.equals(p)&&l.getChunkSource().getChunkNow(old.x,old.z)!=null)ok=false;
            }
            check(++waited<2000,"timeout");
            if(!ok){stable=0;return;}
            if(++stable<(full?180:35))return;
            for(var bot:bots)check(bot.accepted>0,"teleport");
            int be=0,create=0,fans=0;
            Set<ChunkPos> seen=new HashSet<>();
            for(var bot:bots)for(int dx=-4;dx<=4;dx++)for(int dz=-4;dz<=4;dz++){
                var ch=l.getChunkSource().getChunkNow(bot.where.x+dx,bot.where.z+dz);
                if(ch==null||!seen.add(ch.getPos()))continue;
                for(var b:ch.getBlockEntities().values()){
                    be++;String name=b.getClass().getName();
                    if(name.startsWith("com.simibubi.create."))create++;
                    if(name.endsWith(".EncasedFanBlockEntity"))fans++;
                }
            }
            System.out.println("[field] ready="+stage+" chunks="+seen.size()+" be="+be+" create="+create+" fans="+fans);
            step=0;ready=true;return;
        }
        if(++step<(full?432:40))return;
        ready=false;
        if(full&&stage<2){
            stage++;waited=stable=0;
            for(int i=3;i<6;i++)bots.get(i).move(destination(i));
            return;
        }
        stage=3;step=0;
    }
}
