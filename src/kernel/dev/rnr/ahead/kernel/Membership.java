package dev.rnr.ahead.kernel;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.region.LevelRegionIndex;

/** Only the server thread edits the cache. Published membership is immutable,
 * even while an earlier regional generation is still processing its list. */
public final class Membership {
    private final long topology;
    private final TickingBlockEntity[] order;
    private final BlockPos[] positions;
    private final Map<Integer,List<TickingBlockEntity>> owners;

    private Membership(long version, List<TickingBlockEntity> list, BlockPos[] pos,
                       Map<Integer,List<TickingBlockEntity>> groups) {
        topology=version;
        order=list.toArray(TickingBlockEntity[]::new);
        positions=pos;
        owners=new HashMap<>();
        groups.forEach((id,group)->owners.put(id,List.copyOf(group)));
    }
    public static Membership capture(LevelRegionIndex index,List<TickingBlockEntity> list,
                                     Map<Integer,List<TickingBlockEntity>> groups) {
        if(groups.isEmpty() || groups.containsKey(-1))return null;
        var positions=new BlockPos[list.size()];
        var cursor=new HashMap<Integer,Integer>();
        for(int i=0;i<list.size();i++){
            var ticker=list.get(i);
            var pos=ticker.getPos();
            if(pos==null || pos.getClass()!=BlockPos.class)return null;
            positions[i]=pos;
            var region=index.regionizer().regionForChunk(pos.getX()>>4,pos.getZ()>>4);
            if(region==null || region.tickDivisor()!=1)return null;
            int id=region.id(), j=cursor.getOrDefault(id,0);
            var group=groups.get(id);
            if(group==null || j>=group.size() || group.get(j)!=ticker)return null;
            cursor.put(id,j+1);
        }
        if(cursor.size()!=groups.size())return null;
        for(var e:cursor.entrySet())if(e.getValue().intValue()!=groups.get(e.getKey()).size())return null;
        return new Membership(index.topologyVersion(),list,positions,groups);
    }
    public boolean matches(LevelRegionIndex index,List<TickingBlockEntity> list){
        if(topology!=index.topologyVersion() || list.size()!=order.length)return false;
        for(int id:owners.keySet()){
            var r=index.regionizer().regionForId(id);
            if(r==null || r.tickDivisor()!=1)return false;
        }
        for(int i=0;i<order.length;i++){
            var t=list.get(i);
            if(t!=order[i] || t.getPos()!=positions[i])return false;
        }
        return true;
    }
    public void copy(Map<Integer,List<TickingBlockEntity>> groups){ groups.putAll(owners); }
    public void verify(Map<Integer,List<TickingBlockEntity>> groups,int orphans){
        if(orphans!=0 || !groups.keySet().equals(owners.keySet()))throw new AssertionError("regional keys");
        owners.forEach((k,v)->{
            var actual=groups.get(k);
            if(actual.size()!=v.size())throw new AssertionError("regional length");
            for(int i=0;i<v.size();i++)if(actual.get(i)!=v.get(i))throw new AssertionError("regional order");
        });
    }
}
