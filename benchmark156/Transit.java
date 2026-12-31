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
        if(step>=100 && step<1220){
            int t=step-100, leg=t/280;
            for(int id=0;id<2;id++){
                var ship=ships[id];
                var handle=RigidBodyHandle.of(ship);
                Probe.check(handle!=null && handle.isValid(),"invalid body");
                var pos=ship.logicalPose().position();
                double goal=x[id]+dir[id]*(leg%2==0?44:0);
                var v=handle.getLinearVelocity();
                double vx=Math.clamp(10*(goal-pos.x()),-20,20), vz=Math.clamp(10*(z[id]-pos.z()),-2,2);
                Probe.check(Double.isFinite(vx+vz+v.x()+v.z()),"invalid motion");
                handle.addLinearAndAngularVelocity(new Vector3d(vx-v.x(),0,vz-v.z()),new Vector3d());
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
