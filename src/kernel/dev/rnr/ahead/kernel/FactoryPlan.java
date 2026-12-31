package dev.rnr.ahead.kernel;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.gearbox.GearboxBlockEntity;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.simpleRelays.SimpleKineticBlockEntity;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.region.Region;

/** Valid for one claim. Never enumerate Create's live world-wide network map. */
public final class FactoryPlan {
    public interface Membership { int ahead$networkSize(); }

    private static final Direction[] SIDES=Direction.values();
    private static final int MAX_MEMBERS=128;
    private final ServerLevel level;
    private final Region region;
    private final Long2ObjectOpenHashMap<LevelChunk> chunks=new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Group> networks=new Long2ObjectOpenHashMap<>();
    private final BlockPos.MutableBlockPos adjacent=new BlockPos.MutableBlockPos();
    final ArrayList<TickingBlockEntity> local;
    final ArrayList<TickingBlockEntity> remote=new ArrayList<>();
    int accepted,closedMembers,kinetic;

    private static final class Group {
        final long id;
        final ArrayList<KineticBlockEntity> blocks=new ArrayList<>(2);
        final ArrayList<TickingBlockEntity> wrappers=new ArrayList<>(2);
        boolean eligible;
        Group(long id){this.id=id;}

        KineticBlockEntity at(BlockPos pos){
            for(var b:blocks)if(pos.equals(b.getBlockPos()))return b;
            return null;
        }
    }

    private static KineticBlockEntity receiver(TickingBlockEntity ticker){
        return ticker instanceof TickerSwap.Binding b && b.ahead$receiver() instanceof KineticBlockEntity k?k:null;
    }

    private static boolean known(KineticBlockEntity k){
        var type=k.getClass();
        var state=k.getBlockState();
        return type==CreativeMotorBlockEntity.class && AllBlocks.CREATIVE_MOTOR.has(state)
            || type==MillstoneBlockEntity.class && AllBlocks.MILLSTONE.has(state)
            || type==SimpleKineticBlockEntity.class && AllBlocks.SHAFT.has(state)
            || type==GearboxBlockEntity.class && AllBlocks.GEARBOX.has(state);
    }

    private LevelChunk loaded(BlockPos pos){
        int x=pos.getX()>>4,z=pos.getZ()>>4;
        long key=net.minecraft.world.level.ChunkPos.asLong(x,z);
        var c=chunks.get(key);
        if(c==null && region.ownsChunk(x,z)){
            c=level.getChunkSource().getChunkNow(x,z);
            if(c!=null)chunks.put(key,c);
        }
        return c;
    }

    private boolean closed(Group g){
        int count=g.blocks.size();
        if(count<2 || count>MAX_MEMBERS)return false;
        int motors=0;
        for(int i=0;i<count;i++){
            var b=g.blocks.get(i);
            var ticker=g.wrappers.get(i);
            var p=b.getBlockPos();
            if(receiver(ticker)!=b || b.getLevel()!=level || b.isRemoved() || ticker.isRemoved()
                    || !p.equals(ticker.getPos()) || b.network==null || b.network.longValue()!=g.id
                    || ((Membership)(Object)b).ahead$networkSize()!=count || b.networkDirty || b.updateSpeed
                    || b.getSpeed()==0 || !known(b) || g.at(p)!=b)return false;
            for(int j=0;j<i;j++)if(g.blocks.get(j)==b)return false;
            if(b instanceof CreativeMotorBlockEntity){
                if(++motors>1 || b.source!=null)return false;
            }else{
                // Every source path must terminate at the sole motor, without loops or wireless edges.
                var current=b;
                int left=count;
                while(!(current instanceof CreativeMotorBlockEntity)){
                    var src=current.source;
                    if(--left==0 || src==null || current.getBlockPos().distManhattan(src)!=1)return false;
                    current=g.at(src);
                    if(current==null)return false;
                }
            }
            var chunk=loaded(p);
            if(chunk==null || chunk.getBlockEntity(p,LevelChunk.EntityCreationType.CHECK)!=b
                    || chunk.getBlockState(p)!=b.getBlockState())return false;
            for(var side:SIDES){
                adjacent.setWithOffset(p,side);
                if(g.at(adjacent)!=null)continue;
                var other=loaded(adjacent);
                if(other==null || !other.getBlockState(adjacent).isAir())return false;
            }
        }
        return motors==1;
    }

    FactoryPlan(ServerLevel level,Region region,List<TickingBlockEntity> list){
        this.level=level;
        this.region=region;
        local=new ArrayList<>(list.size());
        // Seed by exact source type. Mixed networks fail the member count or the type check.
        for(var t:list){
            var b=receiver(t);
            if(b==null)continue;
            kinetic++;
            if(b.getClass()==CreativeMotorBlockEntity.class && b.network!=null)
                networks.put(b.network.longValue(),new Group(b.network));
        }
        if(networks.isEmpty())return;
        for(var t:list){
            var b=receiver(t);
            if(b==null || b.network==null)continue;
            var g=networks.get(b.network.longValue());
            if(g!=null && g.blocks.size()<=MAX_MEMBERS){
                g.blocks.add(b);
                g.wrappers.add(t);
            }
        }
        for(var g:networks.values()){
            if(closed(g)){
                g.eligible=true;
                accepted++;
                closedMembers+=g.blocks.size();
            }
        }
        if(closedMembers<64)return;
        for(var t:list){
            var b=receiver(t);
            var g=b==null || b.network==null?null:networks.get(b.network.longValue());
            (g!=null && g.eligible?remote:local).add(t);
        }
        if(remote.size()!=closedMembers)throw new IllegalStateException("factory membership changed during grouping");
    }

    boolean stillClosed(){
        chunks.clear();
        for(var g:networks.values())if(g.eligible && !closed(g))return false;
        return true;
    }
}
