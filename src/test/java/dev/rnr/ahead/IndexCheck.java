package dev.rnr.ahead;

import java.util.Random;

/** Compare every broad-phase answer with an exhaustive 3D intersection test. */
public final class IndexCheck {
    public static void main(String[] args) {
        if (QueryHistory.choose(63,63,0,false) || QueryHistory.choose(100,74,0,false)
                || !QueryHistory.choose(100,75,0,false) || QueryHistory.choose(100,100,59,true)
                || !QueryHistory.choose(100,60,60,true))
            throw new AssertionError("adaptive mode threshold");
        TerrainMaskCheck.run();
        Random random = new Random(3416961L);
        int queries = 0, checks = 0;
        for (int n : new int[]{1, 32, 63, 64, 65, 127, 128, 144, 256}) {
            double[] bounds = new double[6*n];
            for (int i=0; i<n; i++) {
                for (int axis=0; axis<3; axis++) {
                    int j = 6*i+axis;
                    bounds[j] = random.nextInt(-40, 41) / 2.0 - 16;
                    bounds[j+3] = bounds[j] + (i%19==0 ? 48 : random.nextDouble(3));
                }
            }
            var index = new SpatialIndex(bounds);
            long[] dirty = new long[(n+63) >>> 6];
            long[] selection = new long[dirty.length];
            for (int q=0; q<2048; q++) {
                double x = random.nextInt(-80, 81) / 2.0;
                double y = random.nextInt(-80, 81) / 2.0;
                double z = random.nextInt(-80, 81) / 2.0;
                double side = q%31 == 0 ? 100 : random.nextDouble(10);
                // Offset the slice by one row to cover the second worker's local numbering.
                double[] request = {0,0,0,0,0,0,x,y,z,x+side,y+side,z+side};
                long[] exact = NeighborBatch.compute(bounds, request, 1, 2);
                int moved = q%n;
                dirty[moved >>> 6] = 1L << (moved & 63);
                index.select(x,y,z,x+side,y+side,z+side,dirty,selection);
                for (int i=0; i<n; i++) {
                    int j = 6*i;
                    boolean overlap = bounds[j]<x+side && bounds[j+3]>x && bounds[j+1]<y+side
                        && bounds[j+4]>y && bounds[j+2]<z+side && bounds[j+5]>z;
                    if (overlap != ((exact[i>>>6] & (1L << (i&63))) != 0))
                        throw new AssertionError("wrong neighbor n="+n+" i="+i+" q="+q);
                    if ((overlap || moved==i) && (selection[i>>>6] & (1L << (i&63))) == 0)
                        throw new AssertionError("missing candidate n="+n+" i="+i+" q="+q);
                    checks++;
                }
                if (n%64!=0 && selection[selection.length-1] >>> (n%64) != 0)
                    throw new AssertionError("bits outside snapshot");
                dirty[moved >>> 6] = 0;
                queries++;
            }
        }
        System.out.println("PASS queries="+queries+" checks="+checks);
    }
}
