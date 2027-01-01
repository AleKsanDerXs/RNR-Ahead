package bench105;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.rnr.ahead.kernel.ShipIslands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;
import org.joml.Quaterniond;

final class Fleet {
    static final int N=64;
    static final ServerSubLevel[] fleet=new ServerSubLevel[N];
    static final double[] x=new double[N],z=new double[N],last=new double[N],travel=new double[N];
    static int shifts, moving, peak, active, paused, gap, longest, jumped, fast;
    static double maxStep;
    static int serialPost;
    static void mode(boolean ok,String message,Probe p){
        if(ok)return;
        boolean transition=p.window==0 && (p.step>=1020 && p.step<1028 || p.step>=1260 && p.step<1268);
        Probe.check(transition && !dev.rnr.ahead.kernel.Controller.running() && ShipIslands.activeShips()==0,message+" step="+p.step);
        serialPost++;
        System.out.println("[fleet] pause step="+p.step);
    }
    static void ownership(boolean ok,String message,Probe p,int site,long age,long workers){
        System.out.println("[fleet-owner] window="+p.window+" site="+site+" age="+age+" workers="+workers+" pauses="+serialPost);
        if(p.window!=0){Probe.check(ok,message);return;}
        int ticks=p.step;
        Probe.check(age==ticks && serialPost<=16 && (site==0 || site==2 ? workers==0 :
            workers<=ticks && workers>=ticks-serialPost-2),message);
    }
    static void prepare(Probe p, ServerLevel level){
        var all=SubLevelContainer.getContainer(level);
        Probe.check(all.getLoadedCount()==2,"initial pair");
        for(int i=0;i<N;i++){
            var site=p.sites[2*((i/16)%2)];
            int cx=site.getMiddleBlockX(),cz=site.getMiddleBlockZ()-56+(i%16)*7;
            int y=i<32?300+i%3*4:293;
            var lo=new BlockPos(cx-1,y,cz-1);
            var blocks=new java.util.ArrayList<BlockPos>();
            for(int dx=0;dx<3;dx++)for(int dz=0;dz<3;dz++){
                var pos=lo.offset(dx,0,dz);
                Probe.check(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null
                    && level.isEmptyBlock(pos) && level.setBlock(pos,Blocks.STONE.defaultBlockState(),3),"occupied fleet source "+i);
                blocks.add(pos);
            }
            fleet[i]=SubLevelAssemblyHelper.assembleBlocks(level,lo,blocks,new BoundingBox3i(cx-1,y,cz-1,cx+2,y+1,cz+2));
            Probe.check(fleet[i]!=null,"assembly "+i);
            for(var pos:blocks)Probe.check(level.isEmptyBlock(pos),"duplicate hull "+i);
            var v=fleet[i].logicalPose().position();
            x[i]=last[i]=v.x();z[i]=v.z();
        }
        Probe.check(all.getLoadedCount()==N+2,"fresh fleet");
        System.out.println("[fleet] assembled=64 total=66");
    }
    static void drive(Probe p,ServerLevel level){
        if(fleet[0]==null || p.window!=0)return;
        int t=p.ready?p.step:-1;
        var all=SubLevelContainer.getContainer(level);
        Probe.check(all.getLoadedCount()==N+2,"roster "+t);
        if(t>=1){
            if(ShipIslands.activeShips()==N+2){active++;gap=0;}
            else {paused++;longest=Math.max(longest,++gap);}
        }
        int nowMoving=0;
        for(int i=0;i<N;i++){
            var ship=fleet[i];
            var h=RigidBodyHandle.of(ship);
            Probe.check(h!=null && h.isValid() && !ship.isRemoved(),"lost body "+i);
            var pos=ship.logicalPose().position();
            double dx=Math.abs(pos.x()-last[i]);
            if(t>0){
                if(dx>0.06){nowMoving++;moving++;}
                if(Math.floor(pos.x()/64)!=Math.floor(last[i]/64))shifts++;
                if(dx>9)jumped++;
                else if(dx>3)fast++;
                maxStep=Math.max(dx,maxStep);
                travel[i]+=dx;
            }
            last[i]=pos.x();
            int u=Math.max(0,t)%400;
            double offset=Math.min(u,400-u)*(i<32?0.24:0.30);
            double dir=x[i]-64*Math.floor(x[i]/64)<32?-1:1;
            var v=h.getLinearVelocity();
            var av=h.getAngularVelocity();
            double vx=Math.clamp(9*(x[i]+dir*offset-pos.x()),-18,18);
            if(t==1020 && i%4==0)vx=dir*94;
            if(t==1260 && i%2==0)
                h.teleport(new Vector3d(pos).add(dir*20,0,0),new Quaterniond(ship.logicalPose().orientation()));
            double vy=Math.clamp(8*((i<32?300.5+i%3*4:293.5)-pos.y())+0.6,-16,16);
            double vz=Math.clamp(8*(z[i]-pos.z()),-4,4);
            Probe.check(Double.isFinite(vx+vy+vz+av.x()+av.y()+av.z()) && Math.abs(pos.z()-z[i])<2 && pos.y()>288 && pos.y()<317,"drift "+i+" step "+t);
            h.addLinearAndAngularVelocity(new Vector3d(vx-v.x(),vy-v.y(),vz-v.z()),new Vector3d(-av.x(),(i%2==0?1:-1)*0.6-av.y(),-av.z()));
        }
        peak=Math.max(peak,nowMoving);
        if(t>=0 && (t%300==0 || t==1019 || t==1022 || t==1259 || t==1262 || t==1519))
            System.out.printf(java.util.Locale.ROOT,"[fleet] step=%d parallel=%d paused=%d longest=%d moving=%d peak=%d samples=%d transitions=%d fast=%d jumps=%d max=%.2f minTravel=%.1f %s%n",
                t,active,paused,longest,nowMoving,peak,moving,shifts,fast,jumped,maxStep,java.util.Arrays.stream(travel).min().getAsDouble(),ShipIslands.movementStatus());
        if(t==1519){
            Probe.check(peak==N && moving>80000 && shifts>=N*5 && java.util.Arrays.stream(travel).min().getAsDouble()>290,"insufficient motion");
            Probe.check(fast>=16 && jumped>=32,"missing impulse or teleport");
            Probe.check(ShipIslands.activeShips()==66 && active>=1490 && longest<=8,"fleet did not recover");
        }
    }
}