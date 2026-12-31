package dev.rnr.ahead.kernel;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/** A server-side hint for known destinations. No change to teleport eligibility or timing. */
public final class Arrival {
    private static final TicketType<Long> DESTINATION =
        TicketType.create("rnr_expected_arrival", Long::compare, 40);
    private static int lastTick = Integer.MIN_VALUE;

    private Arrival() {}

    /** Submit on the coordinator before a scheduled trip. A hint never guarantees readiness. */
    public static boolean prepare(ServerLevel level, BlockPos target) {
        var server = level.getServer();
        if (!server.isSameThread() || Kernel.executingRegion() || !Controller.running() || Controller.draining()
                || !level.isInWorldBounds(target) || !level.getWorldBorder().isWithinBounds(target)) return false;
        int tick = server.getTickCount();
        if (lastTick == tick) return false;
        var chunk = new ChunkPos(target);
        // Distance zero requests FULL only. Leave the main loop free to process completions.
        lastTick = tick;
        var cache = level.getChunkSource();
        cache.addRegionTicket(DESTINATION, chunk, 0, chunk.toLong());
        // A ticket alone may not schedule the FULL target before a caller asks for it.
        // Use the main-thread scheduling entry directly, without the public managed wait.
        if (cache.getChunkNow(chunk.x, chunk.z) == null)
            ((dev.rnr.ahead.kernel.mixin.ArrivalRequest)(Object)cache).ahead$request(chunk.x, chunk.z,
                    net.minecraft.world.level.chunk.status.ChunkStatus.FULL, true);
        return true;
    }
}
