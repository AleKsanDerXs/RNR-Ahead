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
