package dev.rnr.ahead.kernel;

// Immutable for each published routing decision. Plot storage never moves.
public record IslandBounds(long x,long z,long plotX,long plotZ,long side){
    static final int BUFFER=96;

    public boolean local(int sx,int sz,int shift){
        if(shift<0 || shift>20 || side<=0)return true;
        long x0=(long)sx<<shift, z0=(long)sz<<shift;
        long x1=x0+(1L<<shift), z1=z0+(1L<<shift);
        return (x0<plotX+side && x1>plotX && z0<plotZ+side && z1>plotZ)
            || !clear(x0*16,z0*16,x1*16,z1*16);
    }

    public boolean clear(double x0,double z0,double x1,double z1){
        return Double.isFinite(x0+z0+x1+z1) && x0<=x1 && z0<=z1
            && (x1<x-BUFFER || x0>x+BUFFER || z1<z-BUFFER || z0>z+BUFFER);
    }

    public boolean holds(double x0,double z0,double x1,double z1){
        return x0<=x1 && z0<=z1 && x0>=x-32 && x1<=x+32 && z0>=z-32 && z1<=z+32;
    }
}
