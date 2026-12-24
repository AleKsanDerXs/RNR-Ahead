package dev.rnr.ahead;

import java.util.Random;
import static dev.rnr.ahead.TerrainMask.*;

final class TerrainMaskCheck {
    static void run() {
        Random rng=new Random(553721);
        int[][] directions={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
        byte[] cells=new byte[4096];
        for (int i=0; i<4096; i++)
            cells[i]=i/256==3 ? STONE : rng.nextInt(24)==0 ? UNKNOWN : AIR;
        TerrainMask mask=new TerrainMask(cells);
        for (int i=0; i<4096; i++) {
            int x=i&15, z=i/16&15, y=i/256;
            for (int d=0; d<6; d++) {
                int[] v=directions[d];
                int a=x,b=y,c=z;
                boolean open=true;
                for (int length=1; length<=16; length++) {
                    open &= (a|b|c)>=0 && a<16 && b<16 && c<16 && cells[a+16*c+256*b]==AIR;
                    if (mask.open(x,y,z,d,length)!=open) throw new AssertionError("air ray "+i+"/"+d+"/"+length);
                    a+=v[0]; b+=v[1]; c+=v[2];
                }
            }
            boolean walk=x>0 && x<15 && y>0 && y<15 && z>0 && z<15;
            if (walk) for (int a=-1; a<=1; a++) for (int b=-1; b<=1; b++) for (int c=-1; c<=1; c++)
                walk &= cells[i+a+16*c+256*b]==(b<0 ? STONE : AIR);
            if (mask.walkable(x,y,z)!=walk) throw new AssertionError("walk "+i);
        }
        for (int n=0; n<8192; n++) {
            int x=rng.nextInt(1,15), y=rng.nextInt(1,15), z=rng.nextInt(1,15);
            int u=Math.min(14,x+rng.nextInt(5)), v=Math.min(14,y+rng.nextInt(5)), w=Math.min(14,z+rng.nextInt(5));
            boolean clear=true;
            for (int a=x-1; a<=u+1; a++) for (int b=y-1; b<=v+1; b++) for (int c=z-1; c<=w+1; c++) {
                byte cell=cells[a+16*c+256*b];
                boolean shell=a<x||a>u||b<y||b>v||c<z||c>w;
                clear &= cell==AIR || (shell && cell==STONE);
            }
            if (mask.clear(x,y,z,u,v,w)!=clear) throw new AssertionError("collision "+n);
        }
        java.util.Arrays.fill(cells,AIR);
        cells[5*256+5*16+5]=15; // bottom slab
        mask=new TerrainMask(cells);
        if (!mask.detailed(5,5,5,5,5,5,5.1,5.5,5.1,5.9,5.9,5.9)
                || mask.detailed(5,5,5,5,5,5,5.1,5.49,5.1,5.9,5.9,5.9))
            throw new AssertionError("slab contact");
        for(int bits=4;bits<256;bits++){
            cells[5*256+5*16+5]=(byte)bits;
            mask=new TerrainMask(cells);
            for(int i=0;i<8;i++){
                double x=5.1+(i&1)*.5,z=5.1+(i&2)*.25,y=5.1+(i&4)*.125;
                if (mask.detailed(5,5,5,5,5,5,x,y,z,x+.3,y+.3,z+.3)!=((bits&(1<<i))==0))
                    throw new AssertionError("octant "+bits+"/"+i);
            }
        }
        cells[5*256+5*16+4]=UNKNOWN;
        cells[5*256+5*16+5]=AIR;
        if(new TerrainMask(cells).detailed(5,5,5,5,5,5,5.1,5.5,5.1,5.9,5.9,5.9))
            throw new AssertionError("unknown overhang");
        System.out.println("PASS terrain octants=2016");
        System.out.println("PASS terrain rays=393216 paths=4096 volumes=8192");
    }
}
