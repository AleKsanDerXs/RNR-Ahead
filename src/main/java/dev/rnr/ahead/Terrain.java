package dev.rnr.ahead;

import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.phys.AABB;

/** Predict demand for a section. Workers receive only a detached array of block categories. */
public final class Terrain {
    public interface Revision { long ahead$revision(); }
    static final boolean ENABLED=Boolean.getBoolean("rnrahead.terrain");
    private static final boolean LAB=Boolean.getBoolean("rnrahead.bench");
    private final Ahead owner;
    private final IdentityHashMap<LevelChunkSection,Entry> entries=new IdentityHashMap<>();
    private final long[] stats=new long[10];
    private int mode=LAB ? 0 : 1;
    private static final class Entry {
        int requests, last;
        long revision;
        CompletableFuture<TerrainMask> pending;
        TerrainMask mask;
    }

    Terrain(Ahead owner) { this.owner=owner; }

    private static Terrain current() {
        Ahead a=Ahead.current();
        return a==null ? null : a.terrain;
    }

    public static void begin(int mode,boolean fresh) {
        Terrain t=current();
        if (!LAB || t==null || mode<0 || mode>2) throw new IllegalStateException("Not a terrain trial");
        if (fresh) t.entries.clear();
        Arrays.fill(t.stats,0);
        t.mode=mode;
    }

    public static long[] end() {
        Terrain t=current();
        if (!LAB || t==null) throw new IllegalStateException("Terrain disabled");
        t.finish();
        t.mode=0;
        return t.stats.clone();
    }

    public static boolean apply() {
        Terrain t=current();
        return t!=null && t.mode==2;
    }

    public static void mismatch(String lane) {
        IllegalStateException error=new IllegalStateException("Terrain mismatch: "+lane);
        Terrain t=current();
        if (t!=null) t.owner.disable(error);
        if (LAB) throw error;
    }

    public static boolean empty(CollisionGetter world,AABB b) {
        Terrain t=current();
        if (t==null || t.mode==0) return false;
        t.stats[0]++;
        int x=Mth.floor(b.minX-1e-7), y=Mth.floor(b.minY-1e-7), z=Mth.floor(b.minZ-1e-7);
        int u=Mth.floor(b.maxX+1e-7), v=Mth.floor(b.maxY+1e-7), w=Mth.floor(b.maxZ+1e-7);
        if ((x-1>>4)!=(u+1>>4) || (y-1>>4)!=(v+1>>4) || (z-1>>4)!=(w+1>>4)) return false;
        TerrainMask mask=t.lookup(world,x,y,z);
        if (mask==null || !mask.clear(x&15,y&15,z&15,u&15,v&15,w&15)) return false;
        t.stats[1]++;
        return true;
    }

    public static boolean walk(CollisionGetter world,BlockPos pos) {
        Terrain t=current();
        if (t==null || t.mode==0) return false;
        t.stats[2]++;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        TerrainMask mask=t.lookup(world,x,y,z);
        if (mask==null || !mask.walkable(x&15,y&15,z&15)) return false;
        t.stats[3]++;
        return true;
    }

    public static boolean flow(Level world,BlockPos source,float range,Direction dir) {
        Terrain t=current();
        if (t==null || t.mode==0 || !(range>0 && range<=16)) return false;
        t.stats[4]++;
        int x=source.getX()+dir.getStepX(),y=source.getY()+dir.getStepY(),z=source.getZ()+dir.getStepZ();
        TerrainMask mask=t.lookup(world,x,y,z);
        if (mask==null || !mask.open(x&15,y&15,z&15,dir.get3DDataValue(),Mth.ceil(range))) return false;
        t.stats[5]++;
        return true;
    }

    private TerrainMask lookup(CollisionGetter world,int x,int y,int z) {
        if (world.isOutsideBuildHeight(y)) return null;
        LevelChunk chunk;
        if (world instanceof ServerLevel level) {
            chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
            if (chunk==null) return null;
        } else if (world instanceof PathNavigationRegion region &&
                   region.getChunkForCollisions(x>>4,z>>4) instanceof LevelChunk live) {
            chunk=live;
        } else return null;
        LevelChunkSection section=chunk.getSection(chunk.getSectionIndex(y));
        if (!(section instanceof Revision version)) return null;
        Entry e=entries.get(section);
        if (e==null) {
            if (entries.size()>=64) return null;
            entries.put(section,e=new Entry());
        }
        e.requests++;
        e.last=owner.now();
        if (e.revision!=version.ahead$revision()) {
            if (e.mask!=null || e.pending!=null) stats[7]++;
            e.mask=null;
            e.pending=null;
            e.revision=version.ahead$revision();
        }
        if (e.pending!=null) {
            try {
                e.mask=e.pending.getNow(null);
                if (e.mask!=null) e.pending=null;
                else stats[8]++;
            } catch (CompletionException ex) {
                owner.disable(ex);
                return null;
            }
        }
        return e.mask;
    }

    void finish() {
        int now=owner.now();
        var it=entries.entrySet().iterator();
        while (it.hasNext()) {
            var item=it.next();
            Entry e=item.getValue();
            if (now-e.last>40) { it.remove(); continue; }
            int requests=e.requests;
            e.requests=0;
            if (requests<32 || e.mask!=null || e.pending!=null) continue;
            LevelChunkSection section=item.getKey();
            long before=((Revision)section).ahead$revision();
            if (before!=e.revision || !owner.reserve()) continue;
            long start=System.nanoTime();
            byte[] cells=new byte[4096];
            var air=Blocks.AIR.defaultBlockState();
            var stone=Blocks.STONE.defaultBlockState();
            for (int i=0; i<4096; i++) {
                var state=section.getBlockState(i&15,i>>>8,(i>>>4)&15);
                cells[i]=state==air ? TerrainMask.AIR : state==stone ? TerrainMask.STONE : TerrainMask.UNKNOWN;
            }
            if (before==((Revision)section).ahead$revision()) {
                try {
                    e.pending=owner.terrainJob(cells);
                    stats[6]++;
                } catch (RejectedExecutionException ignored) {
                    // Try again only if demand persists.
                }
            }
            stats[9]+=System.nanoTime()-start;
        }
    }

    String report() { return Arrays.toString(stats); }
}
