package dev.rnr.ahead.bench;

import java.lang.invoke.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class TerrainCheck {
    static final int LENGTH=32, ROUNDS=10, WARM=96;
    final boolean mod=ModList.get().isLoaded("rnrahead");
    final StringBuilder rows=new StringBuilder("step,round,slot,frame,mode,ns,collisionNs,pathNs,fanNs,flushNs,collisionCalls,empty,pathCalls,walkable,fanCalls,open,builds,invalidations,pending,captureNs,collisions,nodes,routeHash,flowHash,blocked,uptime,cpuNs,lithiumHits\n");
    final AABB[] boxes=new AABB[768];
    final BlockPos[] fans=new BlockPos[12];
    final List<Set<BlockPos>> goals=new ArrayList<>();
    final MethodHandle flow;
    Method begin,end;
    Cow cow;
    PathNavigationRegion region;
    int step=-WARM,age,frame,slot,round,mode;
    long start,collisionNs,pathNs,fanNs;
    long partialHits;
    long cpuStart,uptime,lithiumHits;
    MethodHandle lithium;
    final java.lang.management.ThreadMXBean mx=java.lang.management.ManagementFactory.getThreadMXBean();
    private static final AABB ABOVE=new AABB(4.1,84.51,1.1,4.9,84.99,1.9);
    private static final AABB BELOW=new AABB(4.1,84.01,1.1,4.9,84.49,1.9);
    private static final AABB STEP_FREE=new AABB(6.05,84.55,1.1,6.45,84.95,1.9);
    private static final AABB STEP_SOLID=STEP_FREE.move(.5,0,0);
    int collisions,nodes,blocked;
    long flowHash,routeHash;
    boolean ready;
    volatile boolean closed;
    volatile long started;
    Thread sampler,main;
    final StringBuilder stalls=new StringBuilder();
    void sample(){
        while(!closed){
            try { Thread.sleep(12); } catch(InterruptedException stop){return;}
            long t=started;
            if(t==0 || System.nanoTime()-t<45000000L) continue;
            int at=step;
            var trace=main.getStackTrace();
            if(t!=started) continue;
            stalls.append(at);
            for(int i=0;i<Math.min(trace.length,28);i++)
                stalls.append(' ').append(trace[i].getClassName()).append('.').append(trace[i].getMethodName());
            stalls.append('\n');
        }
    }


    TerrainCheck() throws Exception {
        if (mod) {
            var hook=Class.forName("dev.rnr.ahead.Terrain");
            begin=hook.getMethod("begin",int.class,boolean.class);
            end=hook.getMethod("end");
        }
        if (ModList.get().isLoaded("lithium")) {
            Class<?> helper=Class.forName("net.caffeinemc.mods.lithium.common.entity.LithiumEntityCollisions");
            lithium=MethodHandles.publicLookup().findStatic(helper,"doesBoxCollideWithBlocks",
                MethodType.methodType(boolean.class,Level.class,net.minecraft.world.entity.Entity.class,AABB.class));
        }
        flow=MethodHandles.publicLookup().findStatic(Class.forName("com.simibubi.create.content.kinetics.fan.AirCurrent"),
            "getFlowLimit",MethodType.methodType(float.class,Level.class,BlockPos.class,float.class,Direction.class));
        NeoForge.EVENT_BUS.addListener(this::pre);
        NeoForge.EVENT_BUS.addListener(this::post);
    }

    private static void check(boolean ok,String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private void setup(ServerLevel level) {
        for (int x=0; x<16; x++) for (int z=0; z<16; z++)
            level.setBlock(new BlockPos(x,83,z),Blocks.STONE.defaultBlockState(),2);
        level.setBlock(new BlockPos(4,84,1),Blocks.STONE_SLAB.defaultBlockState(),2);
        level.setBlock(new BlockPos(6,84,1),Blocks.STONE_STAIRS.defaultBlockState()
            .setValue(net.minecraft.world.level.block.StairBlock.FACING, Direction.EAST),2);
        cow=new Cow(EntityType.COW,level);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        cow.setPos(2.5,84,8.5);
        cow.setOnGround(true);
        check(level.addFreshEntity(cow),"cow spawn failed");
        region=new PathNavigationRegion(level,new BlockPos(0,80,0),new BlockPos(15,95,15));
        for (int i=0; i<12; i++) {
            fans[i]=new BlockPos(1,84,i+2);
            goals.add(Set.of(new BlockPos(13,84,i+2)));
        }
        for (int i=0; i<boxes.length; i++) {
            double x=2+i%12+.11, z=2+i/12%12+.11;
            boxes[i]=new AABB(x,84.01,z,x+.78,85.85,z+.78);
        }
    }

    private void pre(ServerTickEvent.Pre e) {
        if (!ready || closed) return;
        var level=e.getServer().overworld();
        try {
            int window=Math.max(0,step)/LENGTH;
            frame=Math.floorMod(step,LENGTH);
            slot=mod ? window%2 : 0;
            round=mod ? window/2 : window;
            mode=!mod ? 0 : step<0 ? 1 : ((round+slot)%2)*2;
            if (frame==12 || frame==20) {
                for (int z=6; z<=10; z++) for (int y=84; y<=85; y++)
                    level.setBlock(new BlockPos(8,y,z),frame==12 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(),2);
            }
            cow.setOnGround(true);
            uptime=java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
            cpuStart=mx.getCurrentThreadCpuTime();
            start=System.nanoTime();
            started=start;
            if (mod) begin.invoke(null,mode,frame==0);
            check(!level.getBlockCollisions(cow,ABOVE).iterator().hasNext(),"slab above");
            check(level.getBlockCollisions(cow,BELOW).iterator().hasNext(),"slab below");
            check(!level.getBlockCollisions(cow,STEP_FREE).iterator().hasNext(),"stair empty");
            check(level.getBlockCollisions(cow,STEP_SOLID).iterator().hasNext(),"stair solid");
            if (lithium!=null) {
                check(!testLithium(level,ABOVE) && testLithium(level,BELOW),"Lithium slab");
                check(!testLithium(level,STEP_FREE) && testLithium(level,STEP_SOLID),"Lithium stairs");
            }
            long before=System.nanoTime();
            collisions=0;
            for (AABB box:boxes)
                if (level.getBlockCollisions(cow,box).iterator().hasNext()) collisions++;
            long mid=System.nanoTime();
            nodes=0;
            routeHash=1;
            for (var goalsForPath:goals) {
                var path=new PathFinder(new WalkNodeEvaluator(),256).findPath(region,cow,goalsForPath,24,0,1);
                check(path!=null && path.canReach(),"route failed");
                nodes+=path.getNodeCount();
                for (int i=0; i<path.getNodeCount(); i++)
                    routeHash=31*routeHash+path.getNodePos(i).asLong();
            }
            long after=System.nanoTime();
            blocked=0;
            flowHash=1;
            for (int i=0; i<384; i++) {
                float value=(float)flow.invokeExact((Level)level,fans[i%12],10.25f,Direction.EAST);
                if (value<10.25f) blocked++;
                flowHash=31*flowHash+Float.floatToIntBits(value);
            }
            collisionNs=mid-before;
            pathNs=after-mid;
            fanNs=System.nanoTime()-after;
        } catch (Throwable ex) { fail(level,ex); }
    }

    private boolean testLithium(Level level,AABB area) throws Throwable {
        return (boolean)lithium.invokeExact(level,(net.minecraft.world.entity.Entity)cow,area);
    }

    private void post(ServerTickEvent.Post e) {
        if (closed) return;
        var server = e.getServer();
        var level = server.overworld();
        try {
            if (!ready) {
                if (++age == 1) {
                    var ids = ModList.get().getMods().stream().map(m->m.getModId()).sorted().toList();
                    Files.write(Path.of("loaded.txt"),ids);
                    check(Collections.disjoint(ids,List.of("authmod","dobbymod","worldedit")), "excluded ID");
                    level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                    level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
                    level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
                    level.setChunkForced(0,0,true);
                }
                if (age >= 40 && level.shouldTickBlocksAt(0L)) {
                    setup(level);
                    main=Thread.currentThread();
                    sampler=Thread.ofPlatform().daemon().name("terrain-sampler").start(this::sample);
                    ready = true;
                }
                check(age < 600, "chunk readiness");
                return;
            }
            long t=System.nanoTime();
            long[] counters=mod ? (long[])end.invoke(null) : new long[10];
            long stop=System.nanoTime();
            started=0;
            long cpu=mx.getCurrentThreadCpuTime()-cpuStart;
            boolean wall=frame>=12 && frame<20;
            check(wall==(collisions>0) && blocked==(wall?160:0),"stale obstacle at "+step);
            rows.append(step).append(',').append(round).append(',').append(slot).append(',').append(frame)
                .append(',').append(mode).append(',').append(stop-start).append(',').append(collisionNs)
                .append(',').append(pathNs).append(',').append(fanNs).append(',').append(stop-t);
            for (int i=0; i<10; i++) rows.append(',').append(counters[i]);
            if (counters.length>12) { partialHits+=counters[12]; lithiumHits+=counters[11]; }
            rows.append(',').append(collisions).append(',').append(nodes).append(',').append(routeHash)
                .append(',').append(flowHash).append(',').append(blocked).append(',').append(uptime).append(',').append(cpu).append(',')
                .append(counters.length>11 ? counters[11] : 0).append('\n');
            if (++step%160==0) System.out.println("[aheadbench] step="+step+" stats="+Arrays.toString(counters));
            if (step<LENGTH*ROUNDS*(mod?2:1)) return;
            closed=true;
            sampler.join(1000);
            Files.writeString(java.nio.file.Path.of("stalls.txt"),stalls);
            level.setChunkForced(0,0,false);
            check(server.saveEverything(true,true,true),"save failed");
            Files.writeString(java.nio.file.Path.of("measure.csv"),rows);
            if (mod) check(partialHits>0,"no partial shape hits");
            if (mod && lithium!=null) check(lithiumHits>0,"Lithium prediction not exercised");
            System.out.println("[aheadbench] partial="+partialHits+" lithium="+lithiumHits);
            System.out.println("[aheadbench] PASS "+step);
            server.halt(false);
        } catch (Throwable t) { fail(level,t); }
    }

    private void fail(ServerLevel level, Throwable t) {
        closed = true;
        System.err.println("[aheadbench] FAIL "+t);
        t.printStackTrace();
        level.getServer().halt(false);
    }
}
