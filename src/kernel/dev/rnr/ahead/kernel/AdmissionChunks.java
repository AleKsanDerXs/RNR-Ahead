package dev.rnr.ahead.kernel;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;

/** Server thread, while a start is pending. These reads must never add a chunk ticket. */
final class AdmissionChunks {
    private final LongOpenHashSet seen = new LongOpenHashSet();

    boolean ready(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("off-thread region admission");
        int edge = server.getPlayerList().getSimulationDistance() + 1;
        for (var level : server.getAllLevels()) {
            seen.clear();
            var source = level.getChunkSource();
            for (var player : level.players()) {
                if (player.isSpectator() || player.isRemoved()) continue;
                var center = player.chunkPosition();
                // Block ticking extends one ring beyond entity simulation.
                for (int dx = -edge; dx <= edge; dx++) {
                    for (int dz = -edge; dz <= edge; dz++) {
                        int x = center.x + dx, z = center.z + dz;
                        long key = ChunkPos.asLong(x, z);
                        if (!seen.add(key)) continue;
                        if (!level.shouldTickBlocksAt(key) || !source.isPositionTicking(key)
                                || !level.areEntitiesLoaded(key)) return false;
                        var chunk = source.getChunkNow(x, z);
                        if (chunk == null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING))
                            return false;
                    }
                }
            }
        }
        return true;
    }
}
