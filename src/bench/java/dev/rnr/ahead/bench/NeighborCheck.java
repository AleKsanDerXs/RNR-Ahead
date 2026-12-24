package dev.rnr.ahead.bench;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.minecraft.world.level.entity.EntityAccess;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class NeighborCheck {
    static final int N=240, LENGTH=12, ROUNDS=8, WARM=384;
    static final int[][] ORDER={{0,1,4,3},{1,3,0,4},{3,4,1,0},{4,0,3,1}};
    static final String[] LABEL={"once","repeat","moving","repair"};
    final ArmorStand[] actors = new ArmorStand[N];
    final AABB[] boxes = new AABB[N];
    final List<List<Entity>> results = new ArrayList<>(N*8);
    final StringBuilder rows = new StringBuilder("scene,round,slot,mode,frame,queries,ns,searchNs,prepareNs,applied,pending,submitted,candidates,dirty,batch,visits,step\n");
    final Method begin, end, prepare;
    long start, setupNs;
    int age, step=-WARM, scene, frame, mode, round, slot, checked;
    boolean ready, closed;

    NeighborCheck() throws Exception {
        var hook = Class.forName("dev.rnr.ahead.Ahead");
        begin = hook.getMethod("beginBenchmark", int.class, boolean.class);
        end = hook.getMethod("endBenchmark");
        prepare = hook.getMethod("prepareNeighbors",EntityAccess[].class,AABB[].class,boolean.class);
        NeoForge.EVENT_BUS.addListener(this::pre);
        NeoForge.EVENT_BUS.addListener(this::post);
    }

    private static void check(boolean test, String reason) {
        if (!test) throw new AssertionError(reason);
    }

    private void setup(ServerLevel level) {
        for (int i=0; i<N; i++) {
            ArmorStand stand = new ArmorStand(level,2+i%16*.8,82,2+i/16*.8);
            stand.setNoGravity(true);
            check(level.addFreshEntity(stand),"spawn failed");
            actors[i] = stand;
        }
    }

    private void move(int i, double extra) {
        double d = (Math.abs((frame+i)%12-6)-3)*(scene==2 ? .32 : .055);
        actors[i].setPos(2+i%16*.8+d+extra,82,2+i/16*.8-d);
    }

    private void pre(ServerTickEvent.Pre e) {
        if (!ready || closed) return;
        try {
            int w = (step < 0 ? step+WARM : step)/LENGTH;
            slot = w%4;
            round = w/16;
            frame = Math.floorMod(step,LENGTH);
            scene = (w/4+round)%4;
            mode = ORDER[(round+scene)%4][slot];
            results.clear();
            start = System.nanoTime();
            for (int i=0; i<N; i++) {
                move(i,0);
                boxes[i] = actors[i].getBoundingBox().inflate(.60,.125,.60);
            }
            long t = System.nanoTime();
            if (mode >= 3) prepare.invoke(null, actors, boxes, mode == 4);
            setupNs = System.nanoTime()-t;
            if (scene==3) move(19,.4);
        } catch (Throwable ex) { fail(e.getServer().overworld(),ex); }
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
                    ready = true;
                }
                check(age < 600, "chunk readiness");
                return;
            }
            AABB beforeMove = actors[138].getBoundingBox();
            int passes = scene==0 ? 1 : 8;
            long[] counts;
            long t = System.nanoTime();
            begin.invoke(null,mode,frame==0);
            try {
                for (int pass=0; pass<passes; pass++) {
                    if (scene==3 && pass==1) move(138,-.4);
                    for (int i=0; i<N; i++)
                        results.add(level.getEntities(actors[i], boxes[i], entity -> true));
                }
            } finally {
                counts = (long[])end.invoke(null);
            }
            long stop = System.nanoTime();
            int visits = 0;
            // Only one member changes between pass 0 and pass 1. Check both versions.
            for (int pass=0; pass<(scene==3 ? 2 : 1); pass++) {
                for (int i=0; i<N; i++) {
                    List<Entity> got = results.get(pass*N+i);
                    int k=0;
                    for (int j=0; j<N; j++) {
                        if (j==i) continue;
                        AABB bounds = actors[j].getBoundingBox();
                        if (scene==3 && pass==0 && j==138) bounds = beforeMove;
                        if (bounds.intersects(boxes[i])) {
                            if (k==got.size() || got.get(k)!=actors[j])
                                throw new AssertionError("wrong neighbor step="+step+" mode="+mode+" i="+i+" j="+j+" pass="+pass);
                            k++;
                        }
                    }
                    check(k==got.size(),"extra entity");
                    visits += k;
                }
            }
            for (int pass=scene==3 ? 2 : 1; pass<passes; pass++) {
                for (int i=0; i<N; i++) {
                    var actual = results.get(pass*N+i);
                    var expected = results.get((pass-1)*N+i);
                    check(actual.size()==expected.size(),"wrong count");
                    for (int j=0; j<actual.size(); j++) check(actual.get(j)==expected.get(j),"wrong order");
                    visits += actual.size();
                }
            }
            if (step>=0) {
                checked += results.size();
                rows.append(LABEL[scene]).append(',').append(round).append(',').append(slot).append(',').append(mode)
                    .append(',').append(frame).append(',').append(results.size()).append(',').append(stop-start)
                    .append(',').append(stop-t).append(',').append(setupNs);
                for (long value:counts) rows.append(',').append(value);
                if (counts.length==5) rows.append(",0");
                rows.append(',').append(visits).append(',').append(step).append('\n');
            }
            if (++step % 384 == 0) System.out.println("[aheadbench] step="+step+" checked="+checked);
            if (step < LENGTH*ROUNDS*16) return;
            closed = true;
            level.setChunkForced(0,0,false);
            check(server.saveEverything(true,true,true),"save failed");
            Files.writeString(Path.of("measure.csv"),rows);
            System.out.println("[aheadbench] PASS "+checked);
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
