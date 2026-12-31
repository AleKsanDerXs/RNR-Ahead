package dev.rnr.ahead.kernel;

/** Server-thread state. A permit never outlives its observation window. */
final class QueueWindow {
    static final int REQUIRED=64;
    private int clean;
    private long last;
    private boolean marked;

    boolean admit(long tick){
        if(tick-last!=1)clean=0;
        last=tick;
        marked=false;
        return clean>=REQUIRED;
    }

    void deny(){
        marked=true;
        clean=0;
    }

    void observed(){
        if(!marked && clean<REQUIRED)clean++;
    }

    boolean stale(long tick){return tick-last>1 || tick-last<0;}
}
