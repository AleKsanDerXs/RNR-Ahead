package dev.rnr.ahead;

import net.minecraft.world.phys.AABB;

/** Retains no reference to the owning section, world or other entities. */
public final class Watch {
    public interface Target {
        void ahead$watch(Watch watch);
    }

    private final AABB envelope;
    private final long[] dirty, changed;
    private final int slot;

    Watch(AABB envelope, long[] dirty, long[] changed, int slot) {
        this.envelope = envelope;
        this.dirty = dirty;
        this.changed = changed;
        this.slot = slot;
    }

    public void update(AABB b) {
        if (changed != null) changed[slot >>> 6] |= 1L << (slot & 63);
        if (b.minX < envelope.minX || b.maxX > envelope.maxX ||
            b.minY < envelope.minY || b.maxY > envelope.maxY ||
            b.minZ < envelope.minZ || b.maxZ > envelope.maxZ) {
            dirty[slot >>> 6] |= 1L << (slot & 63);
        }
    }
}
