package dev.rnr.ahead;

import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.phys.AABB;

/** Predict demand for a section. Workers receive only a detached array of block categories. */
public final class Terrain {
    public interface Revision { long ahead$revision(); }
    static final boolean ENABLED=Boolean.getBoolean("rnrahead.terrain");
    private static final boolean LAB=Boolean.getBoolean("rnrahead.bench");
    private final Ahead owner;
    private final IdentityHashMap<LevelChunkSection,Entry> entries=new IdentityHashMap<>();
    private final long[] stats=new long[23];
    private final StaticGeometry shapes=new StaticGeometry();
    private final byte[] spare=new byte[4096];
    private long tickStart;
    private Entry capture;
    private int offset;
    private static final long BUDGET=250_000L;
    private int mode=LAB ? 0 : 1;
    private static final class Entry {
        int requests, last, heat;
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
        if (fresh) { t.entries.clear(); t.capture=null; }
        t.tickStart=System.nanoTime();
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
        return empty(world,b,0);
    }

    public static boolean lithium(Level world,AABB box) { return empty(world,box,10); }

    private static boolean empty(CollisionGetter world,AABB b,int lane) {
        Terrain t=current();
        if (t==null || t.mode==0) return false;
        t.stats[lane]++;
        if (!(b.maxX>b.minX && b.maxY>b.minY && b.maxZ>b.minZ)) return false;
        int x=Mth.floor(b.minX-1e-7), y=Mth.floor(b.minY-1e-7), z=Mth.floor(b.minZ-1e-7);
        int u=Mth.floor(b.maxX+1e-7), v=Mth.floor(b.maxY+1e-7), w=Mth.floor(b.maxZ+1e-7);
        if ((x-1>>4)!=(u+1>>4) || (y-1>>4)!=(v+1>>4) || (z-1>>4)!=(w+1>>4)) return false;
        t.stats[18]++;
        TerrainMask mask=t.lookup(world,x,y,z);
        if (mask==null) { t.stats[19]++; return false; }
        if (!mask.clear(x&15,y&15,z&15,u&15,v&15,w&15)) {
            int ox=x&~15, oy=y&~15, oz=z&~15;
            if (!mask.detailed(x&15,y&15,z&15,u&15,v&15,w&15,b.minX-ox,b.minY-oy,b.minZ-oz,
                               b.maxX-ox,b.maxY-oy,b.maxZ-oz)) { t.stats[20]++; return false; }
            t.stats[12]++;
        }
        t.stats[lane+1]++;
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

    private static boolean notAir(BlockState s) {
        return s!=Blocks.AIR.defaultBlockState() && s!=Blocks.CAVE_AIR.defaultBlockState()
            && s!=Blocks.VOID_AIR.defaultBlockState();
    }

    private final TerrainMask airMask=emptySection();
    private static TerrainMask emptySection() {
        byte[] cells=new byte[4096];
        Arrays.fill(cells,TerrainMask.AIR);
        return new TerrainMask(cells);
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
        // Empty palettes need no job. Check exact air states even if modded blocks count as air.
        if (section.hasOnlyAir() && !section.maybeHas(Terrain::notAir)) {
            stats[21]++;
            return airMask;
        }
        if (!(section instanceof Revision version)) return null;
        Entry e=entries.get(section);
        if (e==null) {
            if (entries.size()>=256) { stats[13]++; return null; }
            entries.put(section,e=new Entry());
        }
        e.requests++;
        stats[22]++;
        e.last=owner.now();
        if (e.revision!=version.ahead$revision()) {
            if (e.mask!=null || e.pending!=null) stats[7]++;
            if (capture==e) capture=null;
            e.heat=0;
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

    void startTick() { tickStart=System.nanoTime(); }

    void finish() {
        if (mode==0 || entries.isEmpty()) return;
        int now=owner.now();
        Entry target=null;
        LevelChunkSection section=null;
        int highest=0;
        var it=entries.entrySet().iterator();
        while (it.hasNext()) {
            var item=it.next();
            Entry e=item.getValue();
            if (now-e.last>20) { if (e==capture) capture=null; it.remove(); continue; }
            int requests=e.requests;
            e.requests=0;
            if (e.mask!=null || e.pending!=null) continue;
            e.heat=Math.min(4096,e.heat/2+requests);
            if (requests==0 || e.heat<8 && capture!=e) continue;
            int score=e==capture ? Integer.MAX_VALUE : e.heat;
            if (score>highest) { section=item.getKey(); target=e; highest=score; }
        }
        if (target==null) return;
        long start=System.nanoTime();
        if (start-tickStart>=45_000_000L) { stats[14]++; return; }
        if (capture!=target) { capture=target; offset=0; }
        long before=((Revision)section).ahead$revision();
        if (before!=target.revision) { capture=null; return; }
        try {
            // Never submit a partial or mixed-revision snapshot. Resume it on a later tick.
            while (offset<4096) {
                int stop=offset+128;
                while (offset<stop) {
                    int i=offset++;
                    byte code=shapes.classify(section.getBlockState(i&15,i>>>8,(i>>>4)&15));
                    spare[i]=code;
                    if ((code&255)>TerrainMask.FULL) stats[15]++;
                }
                if (System.nanoTime()-start>=BUDGET) { stats[16]++; return; }
            }
            if (before!=((Revision)section).ahead$revision()) { capture=null; return; }
            if (!owner.reserve()) return;
            try {
                target.pending=owner.terrainJob(spare.clone());
                stats[6]++;
            } catch (RejectedExecutionException ignored) {
                stats[17]++;
            }
            capture=null;
        } finally {
            stats[9]+=System.nanoTime()-start;
        }
    }

    String report() { return Arrays.toString(stats); }
}
