package dev.rnr.ahead.kernel;

// Immutable for each published routing decision. Plot storage never moves.
public record IslandBounds(long x,long z,long plotX,long plotZ,long side,int radius){
    public IslandBounds(long x,long z,long plotX,long plotZ,long side){
        this(x,z,plotX,plotZ,side,16);
    }

    public IslandBounds {
        if(radius<16 || radius>384)throw new IllegalArgumentException("unbounded hull");
    }

    // Allow 16 blocks of centre drift and keep the same 64-block gap outside the hull.
    int buffer(){return radius+80;}

    public boolean local(int sx,int sz,int shift){
        if(shift<0 || shift>20 || side<=0)return true;
        long x0=(long)sx<<shift, z0=(long)sz<<shift;
        long x1=x0+(1L<<shift), z1=z0+(1L<<shift);
        return (x0<plotX+side && x1>plotX && z0<plotZ+side && z1>plotZ)
            || !clear(x0*16,z0*16,x1*16,z1*16);
    }

    public boolean clear(double x0,double z0,double x1,double z1){
        return Double.isFinite(x0+z0+x1+z1) && x0<=x1 && z0<=z1
            && (x1<x-buffer() || x0>x+buffer() || z1<z-buffer() || z0>z+buffer());
    }

    public boolean holds(double x0,double z0,double x1,double z1){
        int margin=radius+16;
        return x0<=x1 && z0<=z1 && x0>=x-margin && x1<=x+margin && z0>=z-margin && z1<=z+margin;
    }
}
