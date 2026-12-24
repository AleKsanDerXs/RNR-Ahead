package dev.rnr.ahead;

/** Local coordinates. Each bit represents one x position in a row of a 16³ section. */
final class TerrainMask {
    static final byte UNKNOWN=0, AIR=1, STONE=2, FULL=3;
    private final byte[] cells;
    private final int[] air = new int[256], known = new int[256], walk = new int[256];
    private final byte[] run = new byte[4096*6];

    TerrainMask(byte[] cells) {
        if (cells.length != 4096) throw new IllegalArgumentException();
        this.cells=cells; // Detached, handed off exactly once.
        for (int i=0; i<4096; i++) {
            int bit=1<<(i&15), row=i>>>4;
            if (cells[i]==AIR) air[row]|=bit;
            if (cells[i]!=UNKNOWN) known[row]|=bit;
        }
        int[] floor=new int[256];
        for (int i=0; i<4096; i++) if (cells[i]==STONE) floor[i>>>4] |= 1<<(i&15);
        for (int y=1; y<15; y++) for (int z=1; z<15; z++) {
            int row=y*16+z, ok=0xffff;
            for (int r=row-1; r<=row+1; r++)
                ok &= air[r] & air[r+16] & floor[r-16];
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

    // Octant index = x + 2*z + 4*y. A touched face alone has zero volume.
    boolean detailed(int x0,int y0,int z0,int x1,int y1,int z1,
                     double ax,double ay,double az,double bx,double by,double bz) {
        int shell=(4<<x1)-(1<<(x0-1));
        for (int y=y0-1; y<=y1+1; y++) for (int z=z0-1; z<=z1+1; z++) {
            int row=(y<<4)+z;
            if ((known[row]&shell)!=shell) return false;
            if (y<y0 || y>y1 || z<z0 || z>z1 || ay>=y+1 || by<=y || az>=z+1 || bz<=z) continue;
            int yz=(ay>=y+.5 ? 240 : by<=y+.5 ? 15 : 255) & (az>=z+.5 ? 204 : bz<=z+.5 ? 51 : 255);
            for (int x=x0; x<=x1; x++) {
                if (ax>=x+1 || bx<=x) continue;
                int cell=cells[row*16+x]&255;
                if (cell==AIR) continue;
                if (cell<=FULL || (cell & yz & (ax>=x+.5 ? 170 : bx<=x+.5 ? 85 : 255))!=0) return false;
            }
        }
        return true;
    }

    boolean clear(int x0,int y0,int z0,int x1,int y1,int z1) {
        // Unknown shapes may overhang. Only cells certified not to protrude are safe in the outer shell.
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
