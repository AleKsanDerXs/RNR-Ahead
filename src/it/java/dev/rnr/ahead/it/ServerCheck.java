package dev.rnr.ahead.it;

import dev.rnr.ahead.Ahead;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.AbortableIterationConsumer.Continuation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("aheadcheck")
public class ServerCheck {
    private final List<ArmorStand> stands = new ArrayList<>();
    private final EntitySection<Entity> local = new EntitySection<>(Entity.class, Visibility.TICKING);
    private int step, queries, aborted;
    private boolean closed;

    public ServerCheck() {
        if (!Boolean.getBoolean("rnrahead.test") || !Files.exists(Path.of("excluded-mods-manifest.json")))
            throw new IllegalStateException("Isolated fixture only");
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    static void check(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
    }

    private static ArmorStand create(ServerLevel level, int id) {
        var stand = new ArmorStand(level, 0.5 + id % 12, 82.0, 0.5 + id / 12);
        stand.setNoGravity(true);
        return stand;
    }

    private void tick(ServerTickEvent.Post event) {
        if (closed) return;
        var server = event.getServer();
        var level = server.overworld();
        try {
            if (step == 0) {
                var ids = ModList.get().getMods().stream().map(m -> m.getModId()).sorted().toList();
                Files.write(Path.of("loaded.txt"), ids);
                check(Collections.disjoint(ids, List.of("authmod","dobbymod","worldedit")), "excluded ID");
                level.setChunkForced(0, 0, true);
            }
            if (++step < 30) return;
            if (step == 30) {
                level.getChunk(0, 0);
                for (int i = 0; i < 144; i++) {
                    var stand = create(level, i);
                    check(level.addFreshEntity(stand), "add");
                    stands.add(stand);
                    local.add(create(level, i));
                }
            }
            if (step == 65) stands.getFirst().setPos(14, 82, 14);
            if (step == 88) {
                stands.removeLast().discard();
                var replacement = create(level, 153);
                check(level.addFreshEntity(replacement), "replacement");
                stands.add(replacement);
            }
            if (step == 107) {
                local.updateChunkStatus(Visibility.HIDDEN);
                local.updateChunkStatus(Visibility.TICKING);
                for (int i = 0; i < 48; i++) stands.get(i).setPos(13.5, 82, 0.5 + i % 8);
            }
            var all = new AABB(-1, 80, -1, 16, 86, 16);
            for (int i = 0; i < 64; i++) {
                double x = (step * 17 + i * 37) % 64 / 4.0;
                double z = (step * 23 + i * 7) % 64 / 4.0;
                var query = i == 0 ? all : i == 1 ? new AABB(13,81,13,15,85,15) :
                    new AABB(x - 1, 81, z - 1, x + 1, 85, z + 1);
                var got = level.getEntities((Entity)null, query, e -> e instanceof ArmorStand);
                int n = 0;
                for (var stand : stands) if (stand.getBoundingBox().intersects(query)) {
                    check(n < got.size() && got.get(n) == stand, "identity or order at "+step);
                    n++;
                }
                check(got.size() == n, "extra result");
                queries++;
            }
            for (int j = 0; j < 8; j++) {
                int calls = aborted;
                var result = local.getEntities(all, e -> { aborted++; return Continuation.ABORT; });
                check(result.shouldAbort() && aborted == calls + 1, "abort");
            }
            var monitor = Ahead.current();
            check(monitor != null, "shadow inactive");
            if (step == 64 || step == 86 || step == 148)
                System.out.println("[aheadcheck] " + step + " " + monitor.report());
            if (step < 150) return;
            var report = "queries=" + queries + " aborts=" + aborted + " " + monitor.report();
            level.setChunkForced(0, 0, false);
            check(server.saveEverything(true, true, true), "save");
            Files.writeString(Path.of("result.txt"), report);
            closed = true;
            server.halt(false);
        } catch (Throwable ex) {
            closed = true;
            System.err.println("[aheadcheck] FAIL "+ex);
            ex.printStackTrace();
            server.halt(false);
        }
    }
}
