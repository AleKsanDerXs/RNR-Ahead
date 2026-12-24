package dev.rnr.ahead;

/** Local coordinates. Each bit represents one x position in a row of a 16³ section. */
final class TerrainMask {
    static final byte UNKNOWN=0, AIR=1, STONE=2;
    private final int[] air = new int[256], known = new int[256], walk = new int[256];
    private final byte[] run = new byte[4096*6];

    TerrainMask(byte[] cells) {
        if (cells.length != 4096) throw new IllegalArgumentException();
        for (int i=0; i<4096; i++) {
            int bit=1<<(i&15), row=i>>>4;
            if (cells[i]==AIR) air[row]|=bit;
            if (cells[i]==AIR || cells[i]==STONE) known[row]|=bit;
        }
        for (int y=1; y<15; y++) for (int z=1; z<15; z++) {
            int row=y*16+z, ok=0xffff;
            for (int r=row-1; r<=row+1; r++)
                ok &= air[r] & air[r+16] & known[r-16] & ~air[r-16];
            walk[row] = ok & (ok>>>1) & (ok<<1);
        }
        // Direction.get3DDataValue order: down/up, north/south, west/east.
        for (int i=0; i<4096; i++) {
            if (cells[i]==AIR) {
                run[i]=(byte)(1+(i<256 ? 0 : run[i-256]));
                run[8192+i]=(byte)(1+((i&240)==0 ? 0 : run[8192+i-16]));
                run[16384+i]=(byte)(1+((i&15)==0 ? 0 : run[16384+i-1]));
            }
            int j=4095-i;
            if (cells[j]==AIR) {
                run[4096+j]=(byte)(1+(j>=3840 ? 0 : run[4096+j+256]));
                run[12288+j]=(byte)(1+((j&240)==240 ? 0 : run[12288+j+16]));
                run[20480+j]=(byte)(1+((j&15)==15 ? 0 : run[20480+j+1]));
            }
        }
    }

    boolean walkable(int x,int y,int z) {
        return (walk[y*16+z] & (1<<x))!=0;
    }

    boolean open(int x,int y,int z,int direction,int length) {
        return run[direction*4096 + y*256 + z*16 + x]>=length;
    }

    boolean clear(int x0,int y0,int z0,int x1,int y1,int z1) {
        // Unknown shapes may overhang. Only ordinary stone is safe in the outer shell.
        int core=(2<<x1)-(1<<x0);
        int shell=core | (core<<1) | (core>>>1);
        for (int y=y0-1; y<=y1+1; y++) for (int z=z0-1; z<=z1+1; z++) {
            int row=(y<<4)+z;
            if ((known[row]&shell)!=shell) return false;
            if (y>=y0 && y<=y1 && z>=z0 && z<=z1 && (air[row]&core)!=core) return false;
        }
        return true;
    }
}
