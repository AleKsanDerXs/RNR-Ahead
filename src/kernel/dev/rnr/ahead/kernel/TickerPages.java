package dev.rnr.ahead.kernel;

import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.region.LevelRegionIndex;

/** Only used with the native removal scan and without Radar routing. */
public final class TickerPages extends OwnerPages<TickingBlockEntity,BlockPos> {
    private final LevelRegionIndex index;
    private final Reference2ObjectMap<TickingBlockEntity,BlockPos> positions;
    private final Consumer<TickingBlockEntity> missing;

    public TickerPages(LevelRegionIndex index,Reference2ObjectMap<TickingBlockEntity,BlockPos> positions,
                       Consumer<TickingBlockEntity> missing){
        this.index=index;
        this.positions=positions;
        this.missing=missing;
    }

    protected TickingBlockEntity[] array(int n){return new TickingBlockEntity[n];}
    protected BlockPos position(TickingBlockEntity ticker){return ticker.getPos();}
    protected boolean immutable(BlockPos pos){return pos.getClass()==BlockPos.class;}
    protected boolean sameChunk(BlockPos a,BlockPos b){
        return ((a.getX()^b.getX())>>4)==0 && ((a.getZ()^b.getZ())>>4)==0;
    }

    protected boolean current(BlockPos pos,int id){
        var owner=index.regionizer().regionForChunk(pos.getX()>>4,pos.getZ()>>4);
        return owner==null ? id==-1 : owner.id()==id && owner.tickDivisor()==1;
    }

    protected int route(TickingBlockEntity ticker,BlockPos pos){
        if(pos!=null)positions.putIfAbsent(ticker,pos);
        else pos=positions.get(ticker);
        if(pos==null){
            missing.accept(ticker);
            return -1;
        }
        var owner=index.regionizer().regionForChunk(pos.getX()>>4,pos.getZ()>>4);
        if(owner==null)return -1;
        int slice=owner.sliceOn(index.serverTick());
        return slice<0 || owner.memberInSlice(pos.hashCode(),slice) ? owner.id() : SKIP;
    }
}
