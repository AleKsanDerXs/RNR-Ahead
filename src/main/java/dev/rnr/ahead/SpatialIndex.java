package dev.rnr.ahead;

/** Immutable broad phase. One bit per entity in insertion order, 64 entities per word. */
final class SpatialIndex {
    private static final int BINS = 8;
    private final int words;
    private final long[] masks;
    private final double x, y, z;

    // Input rows are minX, minY, minZ, maxX, maxY, maxZ, including movement allowance.
    SpatialIndex(double[] bounds) {
        if (bounds.length == 0 || bounds.length % 6 != 0) throw new IllegalArgumentException();
        words = (bounds.length / 6 + 63) >>> 6;
        masks = new long[6 * BINS * words];
        x = origin(bounds[0], bounds[3]);
        y = origin(bounds[1], bounds[4]);
        z = origin(bounds[2], bounds[5]);
        for (int i = 0; i < bounds.length / 6; i++) {
            int row = i * 6;
            mark(i, 0, bounds[row] - x, bounds[row + 3] - x);
            mark(i, 1, bounds[row + 1] - y, bounds[row + 4] - y);
            mark(i, 2, bounds[row + 2] - z, bounds[row + 5] - z);
        }
    }

    private static double origin(double lo, double hi) {
        return Math.floor((lo + hi) / 32.0) * 16;
    }

    // Saturation keeps oversized and out-of-section boxes in the edge bins.
    private static int bin(double relative) {
        return Math.clamp((int) (relative * 0.5), 0, BINS - 1);
    }

    private void mark(int index, int axis, double lo, double hi) {
        int base = axis * BINS * 2;
        long bit = 1L << (index & 63);
        for (int b = bin(lo); b < BINS; b++) masks[(base + b) * words + (index >>> 6)] |= bit;
        for (int b = 0; b <= bin(hi); b++) masks[(base + BINS + b) * words + (index >>> 6)] |= bit;
    }

    void select(double x0, double y0, double z0, double x1, double y1, double z1,
                long[] dirty, long[] out) {
        int a = bin(x1 - x) * words, b = (BINS + bin(x0 - x)) * words;
        int c = (2 * BINS + bin(y1 - y)) * words, d = (3 * BINS + bin(y0 - y)) * words;
        int e = (4 * BINS + bin(z1 - z)) * words, f = (5 * BINS + bin(z0 - z)) * words;
        for (int i = 0; i < words; i++) {
            out[i] = dirty[i] | (masks[a+i] & masks[b+i] & masks[c+i] & masks[d+i] & masks[e+i] & masks[f+i]);
        }
    }
}
