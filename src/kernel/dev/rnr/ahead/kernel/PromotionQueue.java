package dev.rnr.ahead.kernel;

import java.util.function.LongConsumer;

/** A short FIFO of topology notices. Chunk and entity state still change immediately. */
public final class PromotionQueue {
    public interface Owner {
        PromotionQueue ahead$promotions();
    }

    public static final boolean ENABLED = Boolean.parseBoolean(
        System.getProperty("rnr.regions.deferPromotions", "true"));
    private final long[] keys = new long[256];
    private int size;
    private boolean open;
    private long delayed, replayed, early, overflows;

    public void begin() {
        if (open || size != 0) throw new IllegalStateException("nested topology capture");
        open = true;
    }

    public boolean active() { return open; }
    public boolean contains(long key) {
        for (int i=0;i<size;i++) if (keys[i]==key) return true;
        return false;
    }

    public int size() { return size; }
    public long delayed() { return delayed; }
    public long replayed() { return replayed; }
    public long early() { return early; }
    public long overflows() { return overflows; }

    public boolean offer(long key) {
        if (!open) return false;
        if (size == keys.length) {
            overflows++;
            return false;
        }
        keys[size++] = key;
        delayed++;
        return true;
    }

    /** Replay before claims on any conflict. Otherwise replay just after claims, before submission. */
    public void close(LongConsumer notify, boolean conflict) {
        open = false;
        if (conflict) early += size;
        for (int i = 0; i < size; i++) {
            notify.accept(keys[i]);
            replayed++;
        }
        size = 0;
    }
}
