package bench105;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.ChunkPos;

public final class ContactRun {
    private static final int N=1520;
    private static final long[] nativeNs=new long[N],nativeCpu=new long[N], pipelineNs=new long[N];
    private static final int[] substeps=new int[N], collisions=new int[N];
    private static final double[][] gap=new double[2][N],speed=new double[2][N],vertical=new double[2][N];
    private static final int[][] size=new int[2][N];
    private static final long[][] first=new long[2][N],last=new long[2][N],owner=new long[2][N];
    private static long begin,nt,nc;
    private static int frame=-1;
    private static ServerLevel home;
    private static ChunkPos a,b;

    static void observe(Probe p,ServerLevel level,int n){
        if(n==0){
            home=level; a=p.sites[0]; b=p.sites[2];
            Probe.check(Probe.PER==704 && !Probe.stress,"wrong fixture");
        }
    }
    static void pose(int i,int n,double y,double vx,double vy){
        gap[i][n]=y-281;
        speed[i][n]=vx;
        vertical[i][n]=vy;
    }
    public static void enter(ServerLevel level){
        if(level!=home || Ocean.end)return;
        Probe.check(Thread.currentThread()==Probe.serverThread,"scene off server thread");
        frame=Ocean.step;
        begin=System.nanoTime();
    }
    public static void before(ServerLevel level){
        if(level!=home || frame<0)return;
        nc=Ocean.cpu.getCurrentThreadCpuTime();nt=System.nanoTime();
    }
    public static void after(ServerLevel level){
        if(level!=home || frame<0)return;
        nativeNs[frame]+=System.nanoTime()-nt;
        nativeCpu[frame]+=Ocean.cpu.getCurrentThreadCpuTime()-nc;
        substeps[frame]++;
    }
    public static void leave(ServerLevel level){
        if(level!=home || frame<0)return;
        pipelineNs[frame]+=System.nanoTime()-begin; frame=-1;
    }
    public static double[] contacts(ServerLevel level,double[] data){
        int n=Ocean.step;
        if(level==home && n>=0 && !Ocean.end){
            Probe.check(data.length%15==0,"unexpected contact width");
            collisions[n]+=data.length/15;
        }
        return data;
    }
    // Each measured site has one owner. Read by the server only after the region barrier.
    public static void mill(BlockEntity be){
        int n=Ocean.step;
        if(n<0 || Ocean.end || be.getLevel()!=home)return;
        var p=be.getBlockPos();
        int y=p.getY();
        if(y<200 || y>240 || (y&3)!=0 || ((p.getX()|p.getZ())&1)!=0)return;
        int x=p.getX()>>4,z=p.getZ()>>4;
        int i=x==a.x && z==a.z?0:x==b.x && z==b.z?1:-1;
        if(i<0)return;
        int count=++size[i][n];
        if(count==1){
            first[i][n]=System.nanoTime();
            owner[i][n]=Thread.currentThread().threadId();
        }
        if(count==704)last[i][n]=System.nanoTime();
        Probe.check(owner[i][n]==Thread.currentThread().threadId(),"owner changed inside site");
    }
    static void save(){
        var out=new StringBuilder("step,substeps,stepNs,stepCpu,phaseNs,records");
        for(int i=0;i<2;i++) for(String key:new String[]{"count","start","end","owner","gap","vx","vy"})out.append(',').append(key).append(i);
        out.append('\n');
        for(int n=0;n<N;n++){
            out.append(n).append(',').append(substeps[n]).append(',').append(nativeNs[n]).append(',').append(nativeCpu[n])
                .append(',').append(pipelineNs[n]).append(',').append(collisions[n]);
            for(int i=0;i<2;i++){
                out.append(',').append(size[i][n]).append(',').append(first[i][n]).append(',').append(last[i][n])
                    .append(',').append(owner[i][n]).append(',').append(gap[i][n]).append(',').append(speed[i][n]).append(',').append(vertical[i][n]);
            }
            out.append('\n');
        }
        try{Files.writeString(Path.of("contact.csv"),out.toString());}catch(Exception e){throw new IllegalStateException(e);}
    }
}
