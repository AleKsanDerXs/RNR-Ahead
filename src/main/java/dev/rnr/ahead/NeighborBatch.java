package dev.rnr.ahead;

import java.util.concurrent.*;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.phys.AABB;

/** One server-thread batch. Workers own only numeric snapshots and publish ordered bit sets. */
final class NeighborBatch {
    private final EntityAccess[] members;
    private final AABB[] queries;
    private final double[] bounds;
    private final int words, split;
    private final CompletableFuture<long[]> first, second;
    private SectionPlan bound;
    private int cursor;
    private boolean tooManyChanges;

    NeighborBatch(EntityAccess[] group, AABB[] areas, Executor executor) {
        if (group.length < 32 || group.length > 256 || areas.length < 2 || areas.length > 4096)
            throw new IllegalArgumentException("Unsupported batch size");
        members = group.clone();
        queries = areas.clone();
        words = (group.length + 63) >>> 6;
        split = queries.length / 2;
        bounds = new double[group.length * 6];
        double[] boxes = new double[queries.length * 6];
        for (int i=0; i<members.length; i++) write(bounds, i*6, members[i].getBoundingBox());
        for (int i=0; i<queries.length; i++) write(boxes, i*6, queries[i]);
        first = submit(executor, bounds, boxes, 0, split);
        second = submit(executor, bounds, boxes, split, queries.length);
    }

    private static void write(double[] dst, int i, AABB b) {
        dst[i] = b.minX; dst[i+1] = b.minY; dst[i+2] = b.minZ;
        dst[i+3] = b.maxX; dst[i+4] = b.maxY; dst[i+5] = b.maxZ;
    }

    private static CompletableFuture<long[]> submit(Executor executor, double[] bounds, double[] boxes, int lo, int hi) {
        return CompletableFuture.supplyAsync(() -> compute(bounds, boxes, lo, hi), executor);
    }

    static long[] compute(double[] b, double[] q, int lo, int hi) {
        SpatialIndex index = new SpatialIndex(b);
        int words = (b.length/6 + 63) >>> 6;
        long[] result = new long[(hi-lo)*words], empty = new long[words], selected = new long[words];
        for (int row=lo; row<hi; row++) {
            int k = row*6;
            index.select(q[k], q[k+1], q[k+2], q[k+3], q[k+4], q[k+5], empty, selected);
            for (int w=0; w<words; w++) {
                long bits = selected[w];
                for (long mask=bits; mask!=0; mask &= mask-1) {
                    int j = ((w<<6) + Long.numberOfTrailingZeros(mask))*6;
                    if (!(b[j] < q[k+3] && b[j+3] > q[k] && b[j+1] < q[k+4] && b[j+4] > q[k+1]
                            && b[j+2] < q[k+5] && b[j+5] > q[k+2])) bits &= ~(mask & -mask);
                }
                result[(row-lo)*words+w] = bits;
            }
        }
        return result;
    }

    // A section may change while the tasks run. Rebind only to an identical ordered membership.
    private boolean bind(SectionPlan plan, EntityAccess[] live, long[] changed) {
        if (live.length != members.length || changed == null) return false;
        for (int i=0; i<live.length; i++) if (live[i] != members[i]) return false;
        java.util.Arrays.fill(changed, 0);
        for (int i=0; i<live.length; i++) {
            AABB b = live[i].getBoundingBox();
            int j = i*6;
            if (bounds[j]!=b.minX || bounds[j+1]!=b.minY || bounds[j+2]!=b.minZ ||
                    bounds[j+3]!=b.maxX || bounds[j+4]!=b.maxY || bounds[j+5]!=b.maxZ)
                changed[i>>>6] |= 1L << (i&63);
        }
        bound = plan;
        return true;
    }

    boolean read(SectionPlan plan, EntityAccess[] live, long[] changed, AABB box, long[] out, Ahead owner) {
        // Sequential dispatch is the common case. Unscheduled requests stay on the inline index.
        if (queries[cursor] != box) {
            int row = 0;
            while (row < queries.length && queries[row] != box) row++;
            if (row == queries.length) return false;
            cursor = row;
        }
        int row = cursor;
        if (++cursor == queries.length) cursor = 0;
        return readRow(plan, live, changed, box, row, out, owner);
    }

    boolean reuse() {
        if (tooManyChanges || !first.isDone() || !second.isDone()) return false;
        // Force a fresh comparison against the original snapshot before using any cached bit.
        bound = null;
        return true;
    }

    boolean readRow(SectionPlan plan, EntityAccess[] live, long[] changed, AABB box, int row, long[] out, Ahead owner) {
        if (plan != bound && !bind(plan, live, changed)) return false;
        if (tooManyChanges) return false;
        int count = 0;
        for (long word : changed) count += Long.bitCount(word);
        if (count > live.length / 16) {
            tooManyChanges = true;
            return false;
        }
        long[] rows = (row < split ? first : second).getNow(null);
        if (rows == null) {
            owner.pending++;
            return false;
        }
        int pos = (row < split ? row : row-split)*words;
        for (int w=0; w<words; w++) {
            long moved = changed[w];
            long bits = rows[pos+w] & ~moved;
            owner.moved += Long.bitCount(moved);
            while (moved != 0) {
                int bit = Long.numberOfTrailingZeros(moved);
                if (live[(w<<6)+bit].getBoundingBox().intersects(box)) bits |= 1L << bit;
                moved &= moved-1;
            }
            out[w] = bits;
        }
        owner.batchHits++;
        return true;
    }
}
