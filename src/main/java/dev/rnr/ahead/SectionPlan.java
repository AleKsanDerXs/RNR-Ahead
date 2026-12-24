package dev.rnr.ahead;

import java.util.concurrent.CompletableFuture;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.ClassInstanceMultiMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.phys.AABB;

/** Mutable only on the server thread. Only read-only benchmark queries may consume predictions. */
public final class SectionPlan {
    private final Ahead owner;
    private final long generation;
    private final EntityAccess[] members;
    private final long[] dirty, selected, changed;
    private final int[] expected;
    private final CompletableFuture<SpatialIndex> future;
    private QueryHistory history;
    private boolean invalid;
    private int expectedCount, seen;
    private boolean mismatch;

    private SectionPlan(Ahead owner, ClassInstanceMultiMap<?> storage) {
        this.owner = owner;
        generation = owner.generation();
        members = new EntityAccess[storage.size()];
        dirty = new long[(members.length + 63) >>> 6];
        selected = new long[dirty.length];
        changed = owner.mode() >= 3 || owner.adaptive() ? new long[dirty.length] : null;
        expected = new int[members.length];
        double[] bounds = new double[6 * members.length];
        int i = 0;
        for (Object item : storage) {
            var entity = (EntityAccess) item;
            var b = entity.getBoundingBox().inflate(0.5);
            members[i] = entity;
            ((Watch.Target) entity).ahead$watch(new Watch(b, dirty, changed, i));
            int offset = 6 * i++;
            bounds[offset] = b.minX;
            bounds[offset+1] = b.minY;
            bounds[offset+2] = b.minZ;
            bounds[offset+3] = b.maxX;
            bounds[offset+4] = b.maxY;
            bounds[offset+5] = b.maxZ;
        }
        future = owner.submit(bounds);
    }

    public static SectionPlan capture(Ahead a, ClassInstanceMultiMap<?> storage) {
        if (!a.reserve()) return null;
        long start = System.nanoTime();
        try {
            for (Object item : storage) if (!(item instanceof Watch.Target)) return null;
            return new SectionPlan(a, storage);
        } catch (RuntimeException ex) {
            a.disable(ex);
            return null;
        } finally {
            a.captureNs += System.nanoTime() - start;
        }
    }

    public void invalidate() {
        invalid = true;
        future.cancel(false);
        if (Ahead.current() == owner) owner.invalidations++;
    }

    public boolean expired(Ahead a, int size) {
        if (invalid || generation != a.generation() || owner != a || size != members.length) return true;
        int count = 0;
        for (long word : dirty) count += Long.bitCount(word);
        return count > size / 4;
    }

    boolean finishTick() {
        if (!invalid && owner.generation() == generation && history.finish(owner, members)) return true;
        history = null;
        return false;
    }

    public boolean predict(AABB query) {
        long start = System.nanoTime();
        try {
            var index = future.getNow(null);
            if (index == null) {
                owner.pending++;
                return false;
            }
            if (history == null && owner.adaptive()) history = owner.track(this);
            boolean ready = history != null ? history.read(this, members, changed, query, selected, owner)
                : owner.batch != null && owner.batch.read(this, members, changed, query, selected, owner);
            if (!ready) index.select(query.minX, query.minY, query.minZ, query.maxX, query.maxY, query.maxZ, dirty, selected);
            expectedCount = seen = 0;
            mismatch = false;
            for (int w = 0; w < selected.length; w++) {
                long mask = selected[w];
                owner.candidates += Long.bitCount(mask);
                if (!ready) owner.moved += Long.bitCount(dirty[w]);
                while (mask != 0) {
                    int slot = (w << 6) + Long.numberOfTrailingZeros(mask);
                    if (ready || members[slot].getBoundingBox().intersects(query)) expected[expectedCount++] = slot;
                    mask &= mask - 1;
                }
            }
            owner.scans += members.length;
            return true;
        } catch (RuntimeException ex) {
            owner.disable(ex);
            return false;
        } finally {
            owner.queryNs += System.nanoTime() - start;
        }
    }

    @SuppressWarnings("unchecked")
    public <T extends EntityAccess> AbortableIterationConsumer.Continuation deliver(AbortableIterationConsumer<T> sink) {
        // Members come from the same typed storage as the original consumer.
        if (owner.mode() <= 0 || invalid) throw new IllegalStateException("Not a read-only trial");
        owner.hits++;
        for (int i = 0; i < expectedCount; i++) {
            if (sink.accept((T) members[expected[i]]).shouldAbort())
                return AbortableIterationConsumer.Continuation.ABORT;
        }
        return AbortableIterationConsumer.Continuation.CONTINUE;
    }

    public void observe(EntityAccess actual) {
        if (seen >= expectedCount || members[expected[seen]] != actual) mismatch = true;
        seen++;
    }

    public void finish(AbortableIterationConsumer.Continuation result) {
        if (invalid) return; // Callback changed the section during iteration.
        owner.hits++;
        if (mismatch || !result.shouldAbort() && seen != expectedCount) {
            owner.mismatches++;
            owner.disable(new IllegalStateException("Spatial prediction disagrees with vanilla at result " + seen));
        }
    }
}
