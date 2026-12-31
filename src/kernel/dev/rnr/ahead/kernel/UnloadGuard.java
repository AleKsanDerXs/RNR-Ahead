package dev.rnr.ahead.kernel;

import com.mojang.logging.LogUtils;

/** Shutdown only. No chunk, queue or server reference survives the final event. */
public final class UnloadGuard {
    public static final boolean ENABLED=Boolean.getBoolean("rnr.regions.unloadGuard");
    private static volatile Thread owner;
    private static long started,lastLog,passes,scheduled,obsolete,held,yields,maxPassNs;
    private static int outstanding,peakPending,peakDrop;

    private UnloadGuard(){}

    static void start(){
        if(owner!=null)throw new IllegalStateException("overlapping shutdown");
        started=lastLog=System.nanoTime();
        passes=scheduled=obsolete=held=yields=maxPassNs=0;
        outstanding=peakPending=peakDrop=0;
        owner=Thread.currentThread();
    }

    public static boolean active(){return ENABLED && Thread.currentThread()==owner;}

    public static boolean expired(Object pending,Object holder){
        scheduled++;
        if(pending==holder)return false;
        // A later unload of the same key registers its own callback.
        obsolete++;
        return true;
    }

    public static boolean defer(int references,boolean completed){
        if(references<=0 || !completed)return false;
        held++;
        return true;
    }

    public static void yielded(){yields++;}

    public static long begin(int drop,int pending){
        peakPending=Math.max(peakPending,pending);
        peakDrop=Math.max(peakDrop,drop);
        long now=System.nanoTime();
        if(now-lastLog>=5_000_000_000L){
            lastLog=now;
            LogUtils.getLogger().info("[RNR unload progress] {}",status());
        }
        return now;
    }

    public static void end(long begin,boolean previous,boolean current){
        passes++;
        maxPassNs=Math.max(maxPassNs,System.nanoTime()-begin);
        if(previous!=current)outstanding+=current?1:-1;
    }

    static String status(){
        return "passes="+passes+" scheduled="+scheduled+" obsolete="+obsolete+" held="+held+" yields="+yields
                +" peakDrop="+peakDrop+" peakPending="+peakPending+" outstanding="+outstanding
                +" maxPassNs="+maxPassNs+" elapsedMs="+((System.nanoTime()-started)/1_000_000L);
    }

    static void finish(){
        if(owner!=null){
            owner=null;
            LogUtils.getLogger().info("[RNR unload] {}",status());
        }
    }
}
