package dev.rnr.ahead;

import com.mojang.logging.LogUtils;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

@Mod("rnrahead")
public final class Ahead {
    static final Logger LOG = LogUtils.getLogger();
    private static volatile Ahead active;
    private MinecraftServer server;
    private ThreadPoolExecutor workers;
    private static final boolean LAB = Boolean.getBoolean("rnrahead.bench");
    private int benchMode = LAB ? 0 : -1;
    private long generation;
    NeighborBatch batch;
    long batchHits;
    private long priorBatchHits;
    private final long[] before = new long[5];
    private int tick = -1, submissions;
    private boolean failed;
    long submitted, budgetSkips, pending, hits, scans, candidates, moved, invalidations, mismatches;
    long captureNs, queryNs;

    public Ahead() {
        if (Boolean.getBoolean("rnrahead.shadow")) {
            NeoForge.EVENT_BUS.addListener(this::start);
            NeoForge.EVENT_BUS.addListener(this::stop);
        }
    }

    private void start(ServerStartingEvent event) {
        server = event.getServer();
        workers = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), Thread.ofPlatform().daemon().name("rnr-ahead-", 0).factory());
        workers.allowCoreThreadTimeOut(true);
        active = this;
        LOG.info("RNR Ahead shadow checks enabled");
    }

    private void stop(ServerStoppingEvent event) {
        if (event.getServer() != server) return;
        active = null;
        workers.shutdownNow();
        LOG.info("RNR Ahead shadow {}", report());
        server = null;
    }

    public static Ahead current() {
        Ahead a = active;
        return a != null && a.server != null && a.server.isSameThread() && !a.failed ? a : null;
    }

    public static void prepareNeighbors(net.minecraft.world.level.entity.EntityAccess[] members,
                                        net.minecraft.world.phys.AABB[] boxes, boolean parallel) {
        Ahead a = current();
        if (!LAB || a == null || a.benchMode != 0 || a.batch != null)
            throw new IllegalStateException("Invalid prefetch scope");
        if (parallel && a.workers.getQueue().remainingCapacity() < 2) return;
        try {
            a.batch = new NeighborBatch(members, boxes, parallel ? a.workers : Runnable::run);
        } catch (RejectedExecutionException ignored) {
            // The inline index remains available when the queue fills.
        }
    }

    // Only the fixture opens an indexed scope. Its predicates are read-only.
    public static void beginBenchmark(int mode, boolean fresh) {
        Ahead a = current();
        if (!LAB || a == null || mode < 0 || mode > 4 || a.benchMode != 0)
            throw new IllegalStateException("Invalid benchmark scope");
        if (fresh) a.generation++;
        a.benchMode = mode;
        a.priorBatchHits = a.batchHits;
        a.before[0] = a.hits;
        a.before[1] = a.pending;
        a.before[2] = a.submitted;
        a.before[3] = a.candidates;
        a.before[4] = a.moved;
    }

    public static long[] endBenchmark() {
        Ahead a = current();
        if (!LAB || a == null) throw new IllegalStateException("Benchmark disabled");
        boolean prepared = a.benchMode >= 3;
        a.benchMode = 0;
        a.batch = null;
        if (prepared) return new long[]{a.hits-a.before[0], a.pending-a.before[1], a.submitted-a.before[2],
            a.candidates-a.before[3], a.moved-a.before[4], a.batchHits-a.priorBatchHits};
        return new long[]{a.hits-a.before[0], a.pending-a.before[1], a.submitted-a.before[2],
                          a.candidates-a.before[3], a.moved-a.before[4]};
    }

    public int mode() { return benchMode; }
    long generation() { return generation; }

    boolean reserve() {
        int now = server.getTickCount();
        if (now != tick) {
            tick = now;
            submissions = 0;
        }
        if (submissions >= 4 || workers.getQueue().remainingCapacity() == 0) {
            budgetSkips++;
            return false;
        }
        submissions++;
        return true;
    }

    CompletableFuture<SpatialIndex> submit(double[] bounds) {
        submitted++;
        // Deliberately capture only the detached numeric buffer.
        if (benchMode == 1 || benchMode >= 3) return CompletableFuture.completedFuture(new SpatialIndex(bounds));
        return CompletableFuture.supplyAsync(() -> new SpatialIndex(bounds), workers);
    }

    void disable(RuntimeException ex) {
        if (!failed) LOG.error("RNR Ahead disabled for this server session", ex);
        failed = true;
    }

    public String report() {
        return "submitted=" + submitted + " budgetSkips=" + budgetSkips + " pending=" + pending
            + " hits=" + hits + " scans=" + scans + " candidates=" + candidates + " moved=" + moved
            + " invalidations=" + invalidations + " mismatches=" + mismatches
            + " captureNs=" + captureNs + " queryNs=" + queryNs + " disabled=" + failed;
    }
}
