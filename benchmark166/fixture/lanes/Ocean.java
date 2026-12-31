package bench105;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.server.level.ServerLevel;
import org.texboobcat.tessellate.region.RegionWorkers;

public final class Ocean {
    static final ThreadMXBean cpu=ManagementFactory.getThreadMXBean();
    static final boolean move=Boolean.getBoolean("rnr.regions.queuePilot");
    static final int count=1520;
    static final long[][] at=new long[6][count], done=new long[6][count], cost=new long[6][count], tids=new long[6][count];
    static final int[][] executor=new int[6][count];
    static volatile int step=-1;
    static volatile long start;
    static volatile boolean end;
    static boolean armed;

    static void begin(Probe p,ServerLevel level) {
        if(!p.ready || p.window!=0)return;
        int n=p.step;
        if(n==0) {
            Probe.check(cpu.isCurrentThreadCpuTimeSupported() && cpu.isThreadCpuTimeEnabled(),"missing cpu");
            Thread driver=Thread.currentThread();
            Thread.ofPlatform().daemon().name("island-wall-sampler").start(()->watch(driver));
        }
        start=System.nanoTime();
        ContactRun.observe(p,level,n);
        MillLanes.observe(p,n);
        Corridor.observe(p,level,n);
        step=n;
        if(move && n>=5 && n<90 && !armed && n%5==0){
            var s=level.getServer();
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(),"rnrregions queues-on");
            armed=true;
            if(n==5)s.getCommands().performPrefixedCommand(s.createCommandSourceStack(),"rnrregions status");
        }
        if(n==1519){
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(),"rnrregions status");
            System.out.println("[ship-tails] "+dev.rnr.ahead.kernel.IslandTail.status());
        }
    }
    static void watch(Thread driver){
        int previous=-1,samples=0;
        while(!end){
            LockSupport.parkNanos(15_000_000);
            int n=step;
            long elapsed=System.nanoTime()-start;
            if(n<0 || elapsed<95_000_000 || n!=step)continue;
            if(n!=previous){previous=n;samples=0;}
            if(samples++>=7)continue;
            var trace=driver.getStackTrace();
            var text=new StringBuilder("[sea-wall] ").append(n).append(" ms=").append(elapsed/1_000_000);
            for(int i=0;i<Math.min(trace.length,58);i++)
                text.append(" ").append(trace[i].getClassName()).append('.').append(trace[i].getMethodName());
            System.out.println(text);
        }
    }
    // Fixed additional CPU demand on the two ship sites, including a merge and a split elsewhere.
    public static void mark(int id){
        int n=step;
        if(n<0 || end)return;
        Probe.check(n<count && id>=0 && id<6 && at[id][n]==0,"duplicate mill mark "+id+" "+n);
        boolean worker=RegionWorkers.isWorkerThread();
        Probe.check(worker==(Thread.currentThread()!=Probe.serverThread),"unrecognized owner");
        executor[id][n]=worker?1:0;
        tids[id][n]=Thread.currentThread().threadId();
        at[id][n]=System.nanoTime();
        done[id][n]=System.nanoTime();
    }
    public static void verify(boolean original,String message,int id,long age,long remote,int steps,int window){
        if(window!=0){Probe.check(original,message);return;}
        Probe.check(steps==count && age==steps,message);
        int workers=0;
        for(int n=0;n<steps;n++){
            Probe.check(at[id][n]>0 && done[id][n]>=at[id][n],"missing mill mark "+id+" "+n);
            workers+=executor[id][n];
        }
        Probe.check(remote==workers,message+" observed="+workers);
        if(!move || (id!=0 && id!=2))Probe.check(original,message);
        System.out.println("[sea-site] site="+id+" age="+age+" worker="+remote);
        if(id==5){
            end=true;
            ContactRun.save();
            Corridor.save();
            MillLanes.save();
            var out=new StringBuilder("site,step,worker,start,end,busy,thread\n");
            for(int i=0;i<6;i++)for(int n=0;n<count;n++)
                out.append(i).append(',').append(n).append(',').append(executor[i][n]).append(',').append(at[i][n]).append(',').append(done[i][n]).append(',').append(cost[i][n]).append(',').append(tids[i][n]).append('\n');
            try{Files.writeString(Path.of("sea.csv"),out.toString());}catch(Exception bad){throw new IllegalStateException(bad);}
        }
    }
}