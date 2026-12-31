package dev.rnr.ahead.kernel;

import java.util.concurrent.atomic.LongAdder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.texboobcat.tessellate.region.RegionTracker;

/** Pinned 5.1.3 uses mutable, level-wide contact and emitter maps. */
public final class RadarOwner {
    static final boolean LINKS=Controller.ISLANDS && RadarOwner.class.getResource("/rnr-ship-links.marker")!=null;
    // Full island builds keep the shared registries on the server thread even without delivery hooks.
    public static final boolean ENABLED=LINKS || Boolean.getBoolean("rnr.regions.radarOwner");
    public interface Swivel {}
    public interface Winch {}
    public record Binding(TickingBlockEntity target,boolean ship){
        public Binding(TickingBlockEntity target){this(target,false);}
        public boolean active(){return !ship || ShipIslands.armed();}
    }
    private static long swivels,winches,linkWaitNs;
    public interface Slot {Object ahead$bindingEpoch();}

    public static boolean current(Object expected,Object epoch,TickingBlockEntity target,TickingBlockEntity live){
        return expected==epoch && live==target && (epoch instanceof Binding binding?binding.target()==target:epoch==target);
    }

    public static void changed(){rebound.increment();}
    private static final boolean MEASURE=ENABLED && Boolean.getBoolean("rnr.regions.measureRadar");
    private static long ticks,busy,waitNs,elapsedNs;
    private static int depth;
    private static final LongAdder rebound=new LongAdder();

    private RadarOwner(){}

    static void reset(){
        ticks=busy=waitNs=elapsedNs=0;
        swivels=winches=linkWaitNs=0;
        depth=0;
        rebound.reset();
    }

    public static boolean owns(BlockEntity source){
        var id=BlockEntityType.getKey(source.getType());
        return id!=null && id.getNamespace().equals("create_radar");
    }

    public static Object classify(TickingBlockEntity target,BlockEntity source){
        if(LINKS && (source instanceof Swivel || source instanceof Winch))return new Binding(target,true);
        return ENABLED && owns(source)?new Binding(target):target;
    }

    public static boolean routed(TickingBlockEntity ticker){
        return ENABLED && ticker instanceof Slot slot && slot.ahead$bindingEpoch() instanceof Binding binding
                && binding.active() && Controller.canGroup();
    }

    public static long beforeTick(ServerLevel level,BlockEntity source){
        if(level.getServer().getRunningThread()!=Thread.currentThread())
            throw new IllegalStateException("main-owned ticker outside the server thread");
        boolean link=LINKS && (source instanceof Swivel || source instanceof Winch);
        long begin=MEASURE && !link?System.nanoTime():0;
        // The previous owner may still be finishing. Only its chunk is a dependency.
        var index=RegionTracker.index(level);
        var pos=source.getBlockPos();
        long chunk=ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4);
        if(index!=null && !Kernel.executingRegion() && !index.chunkIdle(chunk)){
            long start=System.nanoTime();
            index.leaseChunk(chunk);
            if(link)linkWaitNs+=System.nanoTime()-start;
            else {waitNs+=System.nanoTime()-start;busy++;}
        }
        if(link){
            if(source instanceof Swivel)swivels++;
            else winches++;
            return 0;
        }
        ticks++;
        if(MEASURE)depth++;
        return begin;
    }

    public static void afterTick(long begin){
        if(begin!=0 && --depth==0)elapsedNs+=System.nanoTime()-begin;
    }

    public static long elapsedNs(){return elapsedNs;}
    public static long ticks(){return ticks;}
    public static long waitNs(){return waitNs;}

    public static void late(ServerLevel level,BlockEntity source,TickingBlockEntity target,
                            java.util.function.BooleanSupplier valid){
        // Rebinding after grouping is exceptional. Use the existing identity-checked handoff.
        rebound.increment();
        KineticHandoff.defer(level,source,target::tick,valid);
    }

    static String linkStatus(){
        return "swivel="+swivels+" winch="+winches+" waitNs="+linkWaitNs+" rebound="+rebound.sum();
    }

    static String status(){
        return "ticks="+ticks+" busy="+busy+" waitNs="+waitNs+" rebound="+rebound.sum();
    }
}
