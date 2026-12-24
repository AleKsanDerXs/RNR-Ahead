package dev.rnr.ahead;

import java.util.Arrays;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.phys.AABB;

/** Predict a short repeating sequence, scoped to the current section membership. */
final class QueryHistory {
    private static final int LIMIT = 256;
    private AABB[] last = new AABB[LIMIT], current = new AABB[LIMIT];
    private int tick, size, previous, cursor, requests, repeats, served;
    private NeighborBatch forecast;

    QueryHistory(int tick) { this.tick = tick; }

    boolean read(SectionPlan plan, EntityAccess[] live, long[] changed, AABB query, long[] out, Ahead owner) {
        if (tick != owner.now()) return false;
        requests++;
        if (size < LIMIT) current[size++] = query;
        if (previous == 0) return false;
        int row = cursor;
        // A new leading query need not shift the rest. Never trust sequence position alone.
        if (!last[row].equals(query)) {
            if (row == 0 || !last[0].equals(query)) return false;
            row = 0;
        }
        cursor = row+1 == previous ? 0 : row+1;
        repeats++;
        if (forecast == null || !forecast.readRow(plan, live, changed, query, row, out, owner)) return false;
        served++;
        return true;
    }

    boolean finish(Ahead owner, EntityAccess[] members) {
        if (requests == 0 || tick != owner.now()) return false;
        owner.observed += requests;
        owner.recurring += repeats;
        boolean warm = forecast != null;
        if (!choose(requests, repeats, served, warm)) {
            if (warm) owner.demotions++;
            forecast = null;
        } else if (warm && previous == size && served == requests &&
                Arrays.equals(last,0,size,current,0,size) && forecast.reuse()) {
            owner.reused++;
        } else {
            forecast = owner.schedule(members, Arrays.copyOf(current,size));
            if (forecast != null) owner.forecasts++;
            else if (warm) owner.demotions++;
        }
        AABB[] old = last;
        last = current;
        current = old;
        Arrays.fill(current,0,previous,null);
        previous = size;
        cursor = size = requests = repeats = served = 0;
        tick++;
        return true;
    }

    static boolean choose(int count, int repeats, int served, boolean warm) {
        return count >= 64 && (warm ? served >= count*.60 : repeats >= count*.75);
    }
}
