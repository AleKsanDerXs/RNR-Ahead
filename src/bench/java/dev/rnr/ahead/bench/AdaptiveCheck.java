package dev.rnr.ahead.bench;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.GameRules;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class AdaptiveCheck {
    static final int LENGTH=24, ROUNDS=6, WARM=144;
    static final int[][] ORDER={{0,1,5},{5,1,0},{1,5,0},{0,5,1},{5,0,1},{1,0,5}};
    static final String[] LABEL={"still","drift","switch"};
    final Cow[] actors = new Cow[196];
    final Method begin,end;
    final StringBuilder rows = new StringBuilder("scene,round,slot,mode,frame,step,ns,flushNs,hits,pending,submitted,candidates,dirty,batch,observed,recurring,forecasts,demotions,captureNs,queryNs,reused,contacts,positionHash\n");
    int age,step=-WARM,round,slot,frame,scene,mode;
    boolean ready,closed;
    long start,audited,applied;

    AdaptiveCheck() throws Exception {
        var hook = Class.forName("dev.rnr.ahead.Ahead");
        begin = hook.getMethod("beginBenchmark", int.class, boolean.class);
        end = hook.getMethod("endBenchmark");
        NeoForge.EVENT_BUS.addListener(this::pre);
        NeoForge.EVENT_BUS.addListener(this::post);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private void setup(ServerLevel level) {
        for (int i=0; i<actors.length; i++) {
            Cow cow = new Cow(EntityType.COW,level);
            cow.setNoAi(true);
            cow.setNoGravity(true);
            cow.setPersistenceRequired();
            cow.setPos(1+i%14,82,1+i/14);
            check(level.addFreshEntity(cow),"spawn failed");
            actors[i] = cow;
        }
    }

    // Only move the herd. All spatial queries, filters and callbacks belong to the game.
    private void pre(ServerTickEvent.Pre e) {
        if (!ready || closed) return;
        try {
            int w = (step < 0 ? step+WARM : step)/LENGTH;
            frame = Math.floorMod(step,LENGTH);
            round = w/9;
            slot = w%3;
            scene = step<0 ? w%3 : (w/3+round)%3;
            mode = step<0 ? 6 : ORDER[(round+scene)%6][slot];
            boolean drift = scene==1 || (scene==2 && frame>=8 && frame<16);
            double delta = drift ? .025*(1+frame%6) : 0;
            for (int i=0; i<actors.length; i++) {
                Cow cow = actors[i];
                cow.setDeltaMovement(Vec3.ZERO);
                cow.setPos(1+i%14+delta-(i%2)*.14,82,1+i/14);
            }
            start = System.nanoTime();
            begin.invoke(null,mode,frame==0);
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
            long beforeFlush = System.nanoTime();
            long[] data = (long[])end.invoke(null);
            long stop = System.nanoTime();
            if (step<0) audited += data[0];
            else if (mode==5) applied += data[5];
            long hash=1;
            int contacts=0;
            for (Cow cow:actors) {
                check(cow.isAlive() && cow.level()==level,"lost actor");
                Vec3 v = cow.getDeltaMovement();
                if (v.horizontalDistanceSqr()>0) contacts++;
                hash=31*hash+cow.position().hashCode();
                hash=31*hash+v.hashCode();
            }
            rows.append(LABEL[scene]).append(',').append(round).append(',').append(slot).append(',').append(mode)
                .append(',').append(frame).append(',').append(step).append(',').append(stop-start).append(',').append(stop-beforeFlush);
            for (long v:data) rows.append(',').append(v);
            for (int i=data.length; i<13; i++) rows.append(",0");
            rows.append(',').append(contacts).append(',').append(hash).append('\n');
            if (++step % 216==0) System.out.println("[aheadbench] step="+step+" audited="+audited+" batch="+applied);
            if (step < LENGTH*ROUNDS*9) return;
            closed = true;
            level.setChunkForced(0,0,false);
            check(server.saveEverything(true,true,true),"save failed");
            Files.writeString(Path.of("measure.csv"),rows);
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
