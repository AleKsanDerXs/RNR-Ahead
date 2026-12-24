package bench105;

import java.util.*;
import java.nio.file.*;
import java.lang.reflect.Method;
import java.lang.management.ManagementFactory;
import net.minecraft.world.level.*;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("terrainfield")
public final class Probe {
    static final boolean full=true;
    static final int LENGTH=24;
    static final int[][] ORDER={{1,0,2},{2,1,0},{0,2,1},{1,2,0},{0,1,2},{2,0,1}};
    final List<Pilot> bots=new ArrayList<>();
    final List<ChunkPos> sites=new ArrayList<>();
    final StringBuilder times=new StringBuilder("stage,round,slot,frame,mode,ms,uptime,ns,cpu,alloc,flush,stats\n");
    final StringBuilder stalls=new StringBuilder();
    final com.sun.management.ThreadMXBean mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    final Method begin,end;
    int stage,stable,waited,step,mode;
    boolean init,ready,done;
    long start,cpu,alloc,wall,uptime;
    volatile Thread main;
    volatile long started;
    volatile boolean closed;
    Thread sampler;

    public Probe() throws Exception {
        check(Boolean.getBoolean("lab105") && Files.isRegularFile(Path.of("excluded-mods-manifest.json")),"disposable only");
        Class<?> type=Class.forName("dev.rnr.ahead.Terrain");
        begin=type.getMethod("begin",int.class,boolean.class);
        end=type.getMethod("end");
        NeoForge.EVENT_BUS.addListener(this::before);
        NeoForge.EVENT_BUS.addListener(this::after);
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
        if(!ready||done)return;
        try{
            int w=step/LENGTH;
            mode=ORDER[(stage*2+w/3)%6][w%3];
            wall=System.currentTimeMillis();
            uptime=ManagementFactory.getRuntimeMXBean().getUptime();
            alloc=mx.getCurrentThreadAllocatedBytes();cpu=mx.getCurrentThreadCpuTime();
            started=start=System.nanoTime();
            begin.invoke(null,mode,step%LENGTH==0);
        }catch(Throwable err){abort(event.getServer().overworld(),err);}
    }
    void close(){
        closed=true;started=0;
        for(var bot:bots)try{bot.close();}catch(Throwable t){t.printStackTrace();}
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
            if(ready){
                long mid=System.nanoTime();
                long[] data=(long[])end.invoke(null);
                long stop=System.nanoTime();started=0;
                long used=mx.getCurrentThreadCpuTime()-cpu;
                long bytes=mx.getCurrentThreadAllocatedBytes()-alloc;
                times.append(stage).append(',').append(step/(3*LENGTH)).append(',').append(step/LENGTH%3)
                    .append(',').append(step%LENGTH).append(',').append(mode).append(',').append(wall)
                    .append(',').append(uptime).append(',').append(stop-start).append(',').append(used)
                    .append(',').append(bytes).append(',').append(stop-mid);
                for(long n:data)times.append(',').append(n);
                times.append('\n');step++;
                if(step%144==0)System.out.println("[field] stage="+stage+" step="+step+" stats="+Arrays.toString(data));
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
                check(sites.size()==6,"sites");
                l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,s);
                l.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,s);
                init=true;main=Thread.currentThread();
                sampler=Thread.ofPlatform().daemon().name("terrain-sampler").start(this::sample);
                System.out.println("[field] loaded="+ids.size());
            }
            for(var bot:bots){bot.receive();check(bot.player.chunkPosition().equals(bot.where),"moved");}
            if(bots.size()<6){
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
                if(++stable<180)return;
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
            if(step<6*3*LENGTH)return;
            ready=false;
            if(stage<2){
                stage++;waited=stable=0;
                for(int i=3;i<6;i++)bots.get(i).move(destination(i));
                return;
            }
            if (ModList.get().isLoaded("rnr_cog_border")) {
                var guard=Class.forName("dev.rnr.borders.Guard");
                String counters="[field] border";
                for (String name:new String[]{"deferred","checked","replayed","stale","overflow","promotions","beltWait","direct","diagonal","noOwner"}) {
                    try { counters+=" "+name+"="+guard.getField(name).getLong(null); }
                    catch (NoSuchFieldException olderGuard) { /* 0.1.0 has only the first six fields. */ }
                }
                System.out.println(counters);
            }
            close();sampler.join(1000);
            check(l.players().isEmpty(),"bots remain");
            Files.writeString(Path.of("ticks.csv"),times);
            Files.writeString(Path.of("stalls.txt"),stalls);
            check(s.saveEverything(true,true,true),"save");
            System.out.println("[field] PASS");done=true;s.halt(false);
        }catch(Throwable err){abort(l,err);}
    }
    void abort(ServerLevel l,Throwable t){
        done=true;ready=false;close();System.err.println("[field] FAIL "+t);t.printStackTrace();l.getServer().halt(false);
    }
}
