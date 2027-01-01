package bench105;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.satisfy.vinery.core.entity.ChairEntity;
import org.texboobcat.tessellate.api.TessellateApi;

// Lab-only real Vinery tick. Never registered, removed before the next save.
final class ChairCheck extends ChairEntity {
    private static ChairCheck witness;
    private final ServerLevel level;
    private int ticks;
    private volatile boolean wrongThread;

    private ChairCheck(ServerLevel level, EntityType<?> type) {
        super(type,level);
        this.level=level;
    }
    @Override public void tick() {
        if(Thread.currentThread()!=level.getServer().getRunningThread()){
            wrongThread=true;
            return;
        }
        super.tick();
        if(++ticks==1)setSeatPos(blockPosition().east());
        if(ticks==8)discard();
    }
    static void check(Probe p,ServerLevel level) {
        if(p.window!=0 || !p.ready)return;
        if(p.step==50){
            var id=ResourceLocation.fromNamespaceAndPath("vinery","chair");
            var type=BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElseThrow();
            Probe.check(TessellateApi.requiresMainThreadEntityTick(type),"chair rule missing");
            Probe.check(!TessellateApi.requiresMainThreadEntityTick(EntityType.COW),"global serialization");
            Probe.check(witness==null,"duplicate chair fixture");
            var site=p.sites[1];
            var pos=new BlockPos(16*site.x+8,156,16*site.z+8);
            Probe.check(level.hasChunkAt(pos),"witness site unavailable");
            witness=new ChairCheck(level,type);
            witness.setPos(pos.getX()+.5,pos.getY(),pos.getZ()+.5);
            Probe.check(level.addFreshEntity(witness),"witness rejected");
        }
        if(p.step==78){
            Probe.check(witness!=null && !witness.wrongThread && witness.ticks==8 && witness.isRemoved(),"chair tick mismatch");
            System.out.println("[chair] PASS main=8 worker=0 ordinary=parallel");
        }
    }
}
