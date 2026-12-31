package bench105;

import dev.rnr.ahead.kernel.PromotionQueue;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;

/** An isolated Tessellate index, not registered with the server. No test tickets touch the world. */
public final class PromotionFixture {
    public static void run(ServerLevel level) {
        var real=RegionTracker.index(level);
        var shadow=new LevelRegionIndex(level);
        var grid=shadow.regionizer();
        var q=((PromotionQueue.Owner)(Object)shadow).ahead$promotions();
        int delta=grid.mergeRadius()<<grid.sectionShift();
        Probe.check(delta>=4 && grid.sectionShift()==2 && real!=shadow,"section configuration");
        long home=ChunkPos.asLong(0,0),far=ChunkPos.asLong(2*delta,0),bridge=ChunkPos.asLong(delta,0);
        shadow.onChunkStatusChange(home,true);
        shadow.onChunkStatusChange(far,true);
        grid.update();
        Probe.check(grid.regionCount()==2 && !grid.hasPendingChanges(),"independent sections");
        long a=ChunkPos.asLong(1,0), b=ChunkPos.asLong(2,0), c=ChunkPos.asLong(3,0);
        q.begin();
        shadow.onChunkStatusChange(a,true);
        shadow.onChunkStatusChange(a,true);
        shadow.onChunkStatusChange(b,true);
        Probe.check(q.size()==2 && shadow.tickingChunkCount()==4 && !grid.hasPendingChanges(),"duplicate promotion");
        var seen=new ArrayList<Long>();
        q.close(seen::add,false);
        Probe.check(seen.equals(List.of(a,b)),"wrong promotion order");
        q.begin();
        shadow.onChunkStatusChange(c,true);
        shadow.onChunkStatusChange(c,false);
        Probe.check(!q.active() && q.early()==1 && shadow.tickingChunkCount()==4,"unsafe demotion");
        q.begin();
        shadow.onChunkStatusChange(c,true);
        shadow.onChunkStatusChange(bridge,true);
        Probe.check(!q.active() && q.early()==2 && grid.hasPendingChanges(),"bridge not fenced");
        grid.update();
        Probe.check(grid.regionCount()==1 && grid.mergeCount()>0,"merge");
        shadow.onChunkStatusChange(bridge,false);
        grid.update();
        Probe.check(grid.regionCount()==2 && grid.splitCount()>0 && q.size()==0 &&
             q.delayed()==4 && q.replayed()==4 && RegionTracker.index(level)==real,"split or queue");
        System.out.println("[shadow] merged=1 split=1 notifications=4 early=2 duplicate=0 pending=0");
    }
}