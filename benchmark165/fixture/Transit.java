package bench105;

import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;

public final class Transit {
    static int travelers, before, together, after, best, inRow;
    static int legs, moves, min = Integer.MAX_VALUE, max;
    static long start;
    static final ServerSubLevel[] ships = new ServerSubLevel[2];
    static final double[] x = new double[2], z = new double[2], dir = new double[2];
    static void prepare(Probe p, ServerLevel level) {
        for(int id=0;id<2;id++){
            var site=p.sites[id*2];
            for(var s:SubLevelContainer.getContainer(level).getAllSubLevels()){
                var body=(ServerSubLevel)s;
                var pos=body.logicalPose().position();
                if(Math.abs(pos.x()-site.getMiddleBlockX())>3 || Math.abs(pos.z()-site.getMiddleBlockZ())>3)continue;
                ships[id]=body;
                x[id]=pos.x(); z[id]=pos.z();
            }
            Probe.check(ships[id]!=null,"missing anchored ship");
            dir[id]=x[id]-64*Math.floor(x[id]/64)<32?-1:1;
            int first=dir[id]<0?-48:-2;
            for(int i=first;i<=first+65;i++)for(int j=-2;j<=17;j++){
                int bx=site.getMinBlockX()+i, bz=site.getMinBlockZ()+j;
                Probe.check(level.getChunkSource().getChunkNow(bx>>4,bz>>4)!=null,"runway outside loaded world");
                BlockPos floor=new BlockPos(bx,280,bz);
                if(level.getBlockState(floor).is(Blocks.STONE)) continue;
                Probe.check(level.isEmptyBlock(floor) && level.setBlock(floor,Blocks.STONE.defaultBlockState(),2),"occupied runway");
            }
        }
        System.out.println("[transit] prepared 2 ships");
    }
    static void tick(Probe p,ServerLevel level){
        Ocean.begin(p,level);
        if(!p.ready){
            if(p.warm==90 && ships[0]==null)prepare(p,level);
            return;
        }
        if(p.window!=0)return;
        int step=p.step;
        if(step==80 || step==400 || step==760 || step==1120){
            for(int i:new int[]{7,9}){
                var site=p.sites[i%6];
                int d=(step==80 || step==760)?(i==7?-2:2):0;
                p.bots.get(i).move(new ChunkPos(site.x+d,site.z));
                moves++;
            }
        }
        var left=p.sites[3];
        var right=p.sites[4];
        Probe.check(Math.max(Math.abs(right.x-left.x),Math.abs(right.z-left.z))==81,"unexpected bridge");
        for(int lead=112;lead>=16;lead-=32){
            int due=step+lead;
            if(due<132 || due>216 || (due-132)%12!=0)continue;
            int order=(due-132)/12+1;
            var dest=new ChunkPos(left.x+(right.x-left.x)*order/9,left.z+(right.z-left.z)*order/9);
            var pos=dest.getMiddleBlockPosition(64);
            boolean resident=level.getChunkSource().getChunkNow(dest.x,dest.z)!=null;
            Probe.check(dev.rnr.ahead.kernel.Arrival.prepare(level,pos),"destination not scheduled");
            Probe.check(!dev.rnr.ahead.kernel.Arrival.prepare(level,pos),"duplicate destination");
            System.out.println((lead==112?"[arrival]":"[renew]")+" order="+order+" at="+step+" resident="+resident);
        }
        if(step>=132 && step<=216 && (step-132)%12==0){
            int i=(step-132)/12+1;
            var dest=new ChunkPos(left.x+(right.x-left.x)*i/9,left.z+(right.z-left.z)*i/9);
            boolean ready=level.getChunkSource().getChunkNow(dest.x,dest.z)!=null;
            long t0=System.nanoTime();
            p.bots.get(11+i).move(dest);
            System.out.println("[arrived] order="+i+" at="+step+" ready="+ready+" ns="+(System.nanoTime()-t0));
            travelers++;
        }
        if(step>=760 && step<=844 && (step-760)%12==0){
            int id=19-(step-760)/12;
            p.bots.get(id).move(p.sites[id%6]);
            travelers++;
        }
        if(step==1519){
            Probe.check(travelers==16,"missing travelers");
            System.out.println("[bridge] arrivals=8 returns=8");
        }
        if(step>=100 && step<1220){
            int t=step-100, leg=t/280;
            for(int id=0;id<2;id++){
                var ship=ships[id];
                var handle=RigidBodyHandle.of(ship);
                Probe.check(handle!=null && handle.isValid(),"invalid body");
                var pos=ship.logicalPose().position();
                double distance=Math.min(44.,0.20*(1+t%280));
                double goal=x[id]+dir[id]*(leg%2==0?distance:44-distance);
                var v=handle.getLinearVelocity();
                double vx=Math.clamp(10*(goal-pos.x()),-20,20), vz=Math.clamp(10*(z[id]-pos.z()),-2,2);
                Probe.check(Double.isFinite(vx+vz+v.x()+v.z()),"invalid motion");
                ContactRun.pose(id,step,ship.boundingBox().minY(),v.x(),v.y());
                handle.addLinearAndAngularVelocity(new Vector3d(vx-v.x(),-1.25-v.y(),vz-v.z()),new Vector3d());
                if(t%280==279){
                    double miss=Math.hypot(goal-pos.x(),z[id]-pos.z());
                    boolean away=Math.floor(pos.x()/64)!=Math.floor(x[id]/64);
                    Probe.check(miss<=1 && away==(leg%2==0),"transit leg="+leg+" ship="+id+" miss="+miss);
                    legs++;
                }
            }
            if(t%280==279)System.out.println("[transit] crossed="+legs+" moves="+moves);
        }
                var index=org.texboobcat.tessellate.region.RegionTracker.index(level);
        var ra=index.regionizer().regionForChunk(left.x,left.z);
        var rb=index.regionizer().regionForChunk(right.x,right.z);
        if(step>0){
            Probe.check(ra!=null && rb!=null,"missing owner");
            if(ra==rb) {
                together++;
                best=Math.max(best,++inRow);
                after=0;
            }else{
                inRow=0;
                if(together==0)before++;
                else after++;
            }
            if(step==120 || step==520 || step==1120 || step==1519)
                System.out.printf("[ownership] step=%d together=%d best=%d before=%d after=%d merges=%d splits=%d%n",
                    step,together,best,before,after,index.regionizer().mergeCount(),index.regionizer().splitCount());
            if(step==1519)
                Probe.check(before>=120 && best>=120 && after>=120 && index.regionizer().mergeCount()>0
                     && index.regionizer().splitCount()>0,"no durable merge and split");
        }
        if(step==1)start=index.topologyVersion();
        if(step>0){min=Math.min(min,index.tickingChunkCount());max=Math.max(max,index.tickingChunkCount());}
        if(step==1519){
            var q=((dev.rnr.ahead.kernel.PromotionQueue.Owner)(Object)index).ahead$promotions();
            Probe.check(!q.active() && q.size()==0 && q.delayed()==q.replayed(),"unflushed promotion queue");
            System.out.println("[transit] chunks="+(max-min)+" revisions="+(index.topologyVersion()-start)
                +" deferred="+q.delayed()+" replayed="+q.replayed()+" early="+q.early()+" overflow="+q.overflows()
                +" "+dev.rnr.ahead.kernel.ShipIslands.movementStatus());
            Probe.check(max>min && index.topologyVersion()>start,"no real topology change");
        }
        if(step==1519) {
            Probe.check(legs==8 && moves==8,"incomplete transit");
            System.out.println("[transit] complete ships=2 crossings=8 moves=8");
        }
    }
}
