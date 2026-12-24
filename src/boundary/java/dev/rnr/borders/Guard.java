package dev.rnr.borders;

import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.*;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.*;

@Mod("rnr_cog_border")
public final class Guard {
    // Disabled unless explicitly enabled in the test harness.
    public static boolean enabled=Boolean.getBoolean("rnr.cogBorder");
    public static long deferred,checked,replayed,stale,overflow,promotions,beltWait,direct,diagonal,noOwner;
    public static KineticBlockEntity probing;
    static final int LIMIT=4096;
    static final Map<ServerLevel,Pending> levels=new IdentityHashMap<>();
    static final class Pending {
        final Map<Long,Map<BlockPos,KineticBlockEntity>> waiting=new HashMap<>();
        final Set<Long> arrivals=new LinkedHashSet<>();
        int size;
    }
    public Guard(){
        NeoForge.EVENT_BUS.addListener(Guard::load);
        NeoForge.EVENT_BUS.addListener(Guard::unload);
        NeoForge.EVENT_BUS.addListener(Guard::end);
        NeoForge.EVENT_BUS.addListener(Guard::close);
    }
    static void close(LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel l)levels.remove(l);
    }
    static void load(ChunkEvent.Load event){
        if(!(event.getChunk() instanceof LevelChunk c&&c.getLevel() instanceof ServerLevel l&&l.getServer().isSameThread()))return;
        arrive(l,c.getPos(),false);
    }
    public static void arrive(ServerLevel l,ChunkPos pos,boolean promoted){
        if(!l.getServer().isSameThread())return;
        Pending p=levels.get(l);
        if(p!=null&&p.waiting.containsKey(pos.toLong())){
            if(promoted)promotions++;
            p.arrivals.add(pos.toLong());
        }
    }
    static void unload(ChunkEvent.Unload event){
        if(!(event.getChunk() instanceof LevelChunk c&&c.getLevel() instanceof ServerLevel l&&l.getServer().isSameThread()))return;
        Pending p=levels.get(l);
        if(p==null)return;
        var here=c.getPos();
        p.arrivals.remove(here.toLong());
        // A vanilla diagonal reaches only the eight adjacent chunks.
        for(int x=here.x-1;x<=here.x+1;x++)for(int z=here.z-1;z<=here.z+1;z++){
            long key=ChunkPos.asLong(x,z);
            var m=p.waiting.get(key);
            if(m==null)continue;
            int n=m.size();
            m.entrySet().removeIf(e->ChunkPos.asLong(e.getKey())==here.toLong());
            p.size-=n-m.size();
            if(m.isEmpty())p.waiting.remove(key);
        }
    }
    public static boolean defer(KineticBlockEntity be,BlockPos pos){
        if(!enabled||probing!=be||!(be.getLevel() instanceof ServerLevel l)
            ||!l.getServer().isSameThread()||be.isRemoved()||pos.getClass()!=BlockPos.class)return false;
        var from=be.getBlockPos();
        if(from.getClass()!=BlockPos.class||from.distSqr(pos)>2.0)return false;
        long key=ChunkPos.asLong(pos);
        if(key==ChunkPos.asLong(from))return false;
        var chunks=l.getChunkSource();
        if(chunks.getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null)return false;
        var owner=chunks.getChunkNow(from.getX()>>4,from.getZ()>>4);
        if(owner==null||owner.getBlockEntities().get(from)!=be){noOwner++;return false;}
        var p=levels.computeIfAbsent(l,x->new Pending());
        if(p.size>=LIMIT){overflow++;return false;}
        // One reattachment per source covers all its diagonals into the new chunk.
        var m=p.waiting.computeIfAbsent(key,k->new HashMap<>());
        if(m.put(from,be)==null)p.size++;
        deferred++;
        if(from.distSqr(pos)==1.0)direct++;else diagonal++;
        return true;
    }
    public static int pending(ServerLevel l){var p=levels.get(l);return p==null?0:p.size;}
    static void end(ServerTickEvent.Post event){
        if(levels.isEmpty())return;
        for(ServerLevel l:event.getServer().getAllLevels()){
            Pending p=levels.get(l);
            if(p==null||p.arrivals.isEmpty())continue;
            // Never enter propagation in ChunkEvent.Load: neighboring chunks can be incomplete.
            var batch=new ArrayList<>(p.arrivals);
            Set<KineticBlockEntity> wake=new LinkedHashSet<>();
            for(long key:batch){
                var target=l.getChunkSource().getChunkNow(ChunkPos.getX(key),ChunkPos.getZ(key));
                if(target==null)continue;
                p.arrivals.remove(key);
                var items=p.waiting.remove(key);
                if(items==null)continue;
                p.size-=items.size();
                for(var entry:items.entrySet()){
                    checked++;
                    var pos=entry.getKey();var be=entry.getValue();
                    var owner=l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                    if(owner==null||be.isRemoved()||owner.getBlockEntities().get(pos)!=be){stale++;continue;}
                    wake.add(be);
                }
            }
            for(var be:wake){
                if(be.isRemoved())continue;
                RotationPropagator.handleAdded(l,be.getBlockPos(),be);
                replayed++;
            }
        }
    }
}
