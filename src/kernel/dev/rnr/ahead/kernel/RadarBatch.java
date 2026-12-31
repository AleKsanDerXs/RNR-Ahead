package dev.rnr.ahead.kernel;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** One main-thread batch. The original event order can be either 1,2 or 2,1. */
public final class RadarBatch {
    private final Runnable[] pending=new Runnable[2];
    private int seen,queued,completed;
    private boolean deferred,running,failed;
    private BooleanSupplier valid;

    public void start(boolean defer,BooleanSupplier valid){
        if(this.valid!=null || running || failed || queued!=0 || seen!=0)throw new IllegalStateException("undelivered Radar batch");
        this.valid=Objects.requireNonNull(valid);
        deferred=defer;
        completed=0;
    }

    public void offer(int phase,Runnable action){
        if(valid==null || failed || running || (phase!=1 && phase!=2) || (seen&phase)!=0)
            throw new IllegalStateException("invalid Radar event");
        Objects.requireNonNull(action);
        seen|=phase;
        pending[queued++]=action;
        if(!deferred)drain();
    }

    public boolean paired(){return seen==3;}
    public boolean pending(){return queued!=0;}
    public boolean running(){return running;}
    public int completed(){return completed;}

    public void drain(){
        if(running || failed)throw new IllegalStateException("unsafe Radar delivery");
        deferred=false;
        running=true;
        try{
            while(queued!=0){
                if(!valid.getAsBoolean())throw new IllegalStateException("expired Radar event");
                Runnable action=pending[0];
                pending[0]=pending[1];
                pending[1]=null;
                queued--;
                action.run();
                completed++;
            }
        }catch(RuntimeException|Error error){
            // A callback may have mutated the world before throwing. Never replay a partial batch.
            failed=true;
            throw error;
        }finally{running=false;}
    }

    public void close(){
        if(failed || running || seen!=3 || completed!=2 || queued!=0)
            throw new IllegalStateException("incomplete Radar batch");
        seen=0;
        valid=null;
    }
}
