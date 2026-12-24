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
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("aheadbench")
public final class Benchmark {
    static final int LENGTH = 12, ROUNDS = 12, SCENES = 4, WARM = 288;
    static final int[][] ORDER = {{0,1,2},{2,1,0},{1,2,0},{0,2,1},{2,0,1},{1,0,2}};
    static final int[] CALLS = {192,192,2048,2048};
    static final String[] LABEL = {"small","dense","busy","moving"};
    static final int DISTINCT = 256;
    static final long SEED = 81477;
    final List<ArmorStand> small = new ArrayList<>(), dense = new ArrayList<>();
    final List<List<Entity>> results = new ArrayList<>(2048);
    final AABB[][] boxes = new AABB[SCENES][DISTINCT];
    final Entity[][][][] expected = new Entity[SCENES][LENGTH][DISTINCT][];
    final StringBuilder rows = new StringBuilder("scene,round,slot,mode,frame,queries,ns,searchNs,applied,pending,submitted,candidates,dirty,visits,step\n");
    final boolean mod = ModList.get().isLoaded("rnrahead");
    Method begin, end;
    long start, search;
    long[] counters;
    int age, step = -WARM, scene, frame, mode, round, slot, offset;
    boolean ready, closed;
    int checked;

    public Benchmark() throws Exception {
        if (!Boolean.getBoolean("rnrahead.bench") || !Files.isRegularFile(Path.of("excluded-mods-manifest.json")))
            throw new IllegalStateException("Isolated test only");
        if (Boolean.getBoolean("rnrahead.terrainTest")) {
            new TerrainCheck();
            return;
        }
        if (Boolean.getBoolean("rnrahead.herd")) {
            new AdaptiveCheck();
            return;
        }
        if (Boolean.getBoolean("rnrahead.neighbors")) {
            new NeighborCheck();
            return;
        }
        if (mod) {
            var hook = Class.forName("dev.rnr.ahead.Ahead");
            begin = hook.getMethod("beginBenchmark", int.class, boolean.class);
            end = hook.getMethod("endBenchmark");
        }
        NeoForge.EVENT_BUS.addListener(this::pre);
        NeoForge.EVENT_BUS.addListener(this::post);
    }

    private static void check(boolean test, String reason) {
        if (!test) throw new AssertionError(reason);
    }

    private static double delta(int scenario, int f, int id) {
        int wave = Math.abs((f + id % 12) % 12 - 6) - 3;
        return wave * (scenario == 3 ? 0.32 : 0.055);
    }

    private static void pose(ArmorStand stand, int scenario, int f, int i) {
        double d = delta(scenario, f, i);
        stand.setPos((scenario == 0 ? 48 : 0) + 2 + i % 12 + d, 82, 2 + i / 12 - d);
    }

    private void setup(ServerLevel level) {
        for (int s = 0; s < SCENES; s++) {
            var group = s == 0 ? small : dense;
            int total = s == 0 ? 48 : 144;
            int base = s == 0 ? 48 : 0;
            level.getChunk(base >> 4, 0);
            if (group.isEmpty()) for (int i = 0; i < total; i++) {
                var stand = new ArmorStand(level, base + 2 + i % 12, 82, 2 + i / 12);
                stand.setNoGravity(true);
                check(level.addFreshEntity(stand), "spawn failed");
                group.add(stand);
            }
            Random random = new Random(SEED);
            for (int q = 0; q < DISTINCT; q++) {
                double x = base + random.nextDouble(1,15);
                double z = random.nextDouble(1,s==0 ? 7 : 15);
                double r = q % 32 == 0 ? 6 : 0.75;
                boxes[s][q] = new AABB(x-r,81,z-r,x+r,85,z+r);
            }
            for (int f = 0; f < LENGTH; f++) {
                for (int i=0; i<total; i++) pose(group.get(i),s,f,i);
                for (int q=0; q<DISTINCT; q++) {
                    var box = boxes[s][q];
                    expected[s][f][q] = group.stream().filter(e->e.getBoundingBox().intersects(box)).toArray(Entity[]::new);
                }
            }
        }
    }

    private void pre(ServerTickEvent.Pre e) {
        if (!ready || closed) return;
        try {
            var level = e.getServer().overworld();
            int window = (step + WARM) / LENGTH;
            int modes = mod ? 3 : 1;
            int w = step < 0 ? window : step / LENGTH;
            frame = Math.floorMod(step, LENGTH);
            slot = w % modes;
            round = w / (modes * SCENES);
            scene = (w / modes + round) % SCENES;
            mode = mod ? ORDER[(round + scene) % ORDER.length][slot] : 0;
            offset = (round * 41 + frame * 19) % DISTINCT;
            var group = scene == 0 ? small : dense;
            results.clear();
            start = System.nanoTime();
            for (int i=0; i<group.size(); i++) pose(group.get(i),scene,frame,i);
            if (mod) begin.invoke(null, mode, frame == 0);
            try {
                long before = System.nanoTime();
                for (int i=0; i<CALLS[scene]; i++)
                    results.add(level.getEntities((Entity)null, boxes[scene][(offset+i) % DISTINCT], entity -> true));
                search = System.nanoTime() - before;
            } finally {
                if (mod) counters = (long[]) end.invoke(null);
            }
        } catch (Throwable t) { fail(e.getServer().overworld(), t); }
    }

    private void post(ServerTickEvent.Post e) {
        long elapsed = System.nanoTime() - start;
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
                    level.setChunkForced(3,0,true);
                }
                if (age >= 40 && level.shouldTickBlocksAt(0L) && level.shouldTickBlocksAt(3L)) {
                    setup(level);
                    ready = true;
                }
                check(age < 600, "chunk readiness");
                return;
            }
            // Verify every response after the end timestamp, including order and multiplicity.
            int visits = 0;
            for (int i=0; i<results.size(); i++) {
                Entity[] want = expected[scene][frame][(offset+i) % DISTINCT];
                List<Entity> got = results.get(i);
                if (got.size()!=want.length) throw new AssertionError("count at step "+step+" query "+i+" got "+got.size()+" expected "+want.length);
                for (int k=0; k<want.length; k++) check(got.get(k)==want[k],"wrong entity or order");
                visits += want.length;
            }
            check(results.size()==CALLS[scene],"missing queries");
            if (step>=0) {
                checked += results.size();
                rows.append(LABEL[scene]).append(',').append(round).append(',').append(slot).append(',').append(mode)
                    .append(',').append(frame).append(',').append(results.size()).append(',').append(elapsed).append(',').append(search);
                if (mod) for (long value:counters) rows.append(',').append(value);
                else rows.append(",0,0,0,0,0");
                rows.append(',').append(visits).append(',').append(step).append('\n');
            }
            if (++step % 288 == 0) System.out.println("[aheadbench] step="+step+" checked="+checked);
            if (step < LENGTH*ROUNDS*SCENES*(mod?3:1)) return;
            closed = true;
            level.setChunkForced(0,0,false);
            level.setChunkForced(3,0,false);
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
