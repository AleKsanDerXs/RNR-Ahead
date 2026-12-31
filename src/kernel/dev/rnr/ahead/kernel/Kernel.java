package dev.rnr.ahead.kernel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.*;

/** Main-thread controls and one completion clock per live Tessellate region.
 * A new owner never inherits a numeric ID's timing history after a topology change. */
public final class Kernel {
    private Kernel() {}
    public interface PagedIndex { void ahead$dropGroups(); }
    public interface Timed {
        Clock ahead$clock();
    }
    public static final class Clock {
        private final AtomicBoolean running = new AtomicBoolean();
        boolean outstanding(){return running.get();}
        private long started;
        // Coordinator-only hint. No reference to a worker task or a claim survives the tick.
        int shipSubmittedAt=Integer.MIN_VALUE;
        private volatile long cost;
        private Epoch epoch;
        public volatile long completed;
        public volatile long finished;
        private long score;
        GroundUpdates terrain;
        final AtomicLong queueEdits=IslandQueues.ENABLED?new AtomicLong():null;
        volatile long ownerGeneration;
        TickerSwap.Window registrations;
        TickerSwap.Load posting;
        boolean swapping;
    }
    /** Set on the server thread before submission, even if a worker starts in a later tick.
     * Read counters only after quiescence. No barrier between epochs. */
    public static final class Epoch {
        private int issued;
        private final AtomicInteger done = new AtomicInteger();
        private final AtomicLong last = new AtomicLong(Long.MIN_VALUE);
        public int issued(){return issued;}
        public long finish(long serverPost){
            if(done.get()!=issued)throw new IllegalStateException("missing regional completion");
            return Math.max(serverPost,last.get());
        }
    }
    private static Epoch recording;
    public static void record(Epoch epoch){recording=epoch;}
    public static void assign(Region region){
        Clock c=clock(region);
        c.epoch=recording;
        if(recording!=null)recording.issued++;
    }
    private static volatile boolean ordered;
    public static boolean ordered(){return ordered;}
    public static boolean membershipCache;
    public static boolean groupRuns=Boolean.getBoolean("rnr.regions.groupRuns");
    public static boolean checkRuns;
    public static final boolean OWNER_PAGES=Boolean.getBoolean("rnr.regions.ownerPages");
    public static long pagesReused, pagesBuilt, pagesCleared;
    public static long passes, slots, remembered;
    public static long hits, rebuilds, checked;
    private static final ThreadLocal<Clock> current = new ThreadLocal<>();

    static boolean executingRegion(){return current.get()!=null;}
    static Clock currentClock(){return current.get();}

    public static void drain() {
        if (RegionWorkers.isWorkerThread()) throw new IllegalStateException("worker drain");
        RegionTracker.quiesceAndDrain();
        if (RegionWorkers.anyTaskInFlight()) throw new IllegalStateException("undrained owner");
    }
    /** Only call from a server-thread boundary. This does not reset a degraded runtime. */
    public static void switchTo(boolean parallel, boolean async, boolean priority) {
        if (priority && !async || async && !parallel) throw new IllegalArgumentException("mode");
        drain();
        if (parallel && !RegionTracker.parallelAllowed())
            throw new IllegalStateException("degraded: " + RegionTracker.degradeReason());
        // A stopped index may no longer be visited by the regional ticker hooks.
        if(OWNER_PAGES && !priority)
            for(var index:List.copyOf(RegionTracker.indexes()))
                ((PagedIndex)(Object)index).ahead$dropGroups();
        Config.parallelTicking = parallel;
        Config.asyncRegionLoops = async;
        ordered = priority;
    }
    public static Clock clock(Region region) {
        return ((Timed)(Object)region).ahead$clock();
    }
    public static List<Region> schedule(List<Region> regions) {
        if (!ordered || regions.size() < 2) return regions;
        var copy = new ArrayList<>(regions);
        // Freeze comparator keys before sorting. An old generation can still finish here.
        for (Region region : copy) {
            Clock c = clock(region);
            c.score = c.cost;
        }
        // Give the longest predicted path first access to the shared pool.
        copy.sort(Comparator.comparingLong((Region r) -> clock(r).score).reversed());
        return copy;
    }
    public static void enter(Region region) {
        Clock c = clock(region);
        if (current.get()!=null || !c.running.compareAndSet(false,true))
            throw new IllegalStateException("duplicate regional owner");
        current.set(c);
        c.started = System.nanoTime();
    }
    static Clock detach(Region region){
        Clock c=current.get();
        if(c==null || c!=clock(region) || !c.running.get())throw new IllegalStateException("missing regional owner");
        current.remove();
        return c;
    }

    static void attach(Region region,Clock c){
        if(current.get()!=null || c!=clock(region) || !c.running.get())
            throw new IllegalStateException("invalid regional transfer");
        current.set(c);
    }

    public static void leave(boolean success) {
        Clock c = current.get();
        if (c==null) throw new IllegalStateException("missing owner");
        try {
            if(c.terrain!=null)GroundUpdates.publish(c);
            if(!success)return;
            long now = System.nanoTime();
            long elapsed = now-c.started;
            c.cost = c.cost==0 ? elapsed : (3*c.cost+elapsed)/4;
            c.finished = now;
            c.completed++;
            Epoch e=c.epoch;
            if(e!=null){
                e.last.accumulateAndGet(now,Math::max);
                e.done.incrementAndGet();
            }
        } finally {
            c.swapping=false;
            c.epoch=null;
            current.remove();
            c.running.set(false);
        }
    }
}
