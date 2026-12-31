package dev.rnr.ahead.kernel;

import java.util.ArrayList;

public final class PromotionCheck {
    public static void main(String[] args) {
        PromotionQueue q = new PromotionQueue();
        var seen = new ArrayList<Long>();
        if (q.offer(1)) throw new AssertionError();
        for (int cycle = 0; cycle < 100; cycle++) {
            q.begin();
            for (int i = 0; i < 256; i++)
                if (!q.offer(i - 128L)) throw new AssertionError();
            if (q.offer(99)) throw new AssertionError();
            q.close(seen::add, (cycle & 1) == 0);
            q.close(seen::add, false);
            if (seen.size() != 256 || q.active() || q.size() != 0) throw new AssertionError();
            for (int i = 0; i < 256; i++) if (seen.get(i) != i - 128L) throw new AssertionError();
            seen.clear();
        }
        if (q.early() != 12800 || q.overflows() != 100 || q.delayed() != 25600 || q.replayed()!=q.delayed())
            throw new AssertionError();
        System.out.println("[promotions] FIFO PASS");
    }
}
