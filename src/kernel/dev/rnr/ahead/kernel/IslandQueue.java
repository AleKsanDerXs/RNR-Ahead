package dev.rnr.ahead.kernel;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.function.Consumer;

// Only the dispatching thread can observe its local claims. Other threads still see inFlight.
public final class IslandQueue implements AutoCloseable {
    private static final ThreadLocal<IslandQueue> scope=new ThreadLocal<>();
    private record Entry(Object state,Runnable run,Consumer<Throwable> failed){}
    private final ArrayList<Entry> order=new ArrayList<>();
    private final IdentityHashMap<Object,Boolean> local=new IdentityHashMap<>();
    private boolean executing;
    private long leases;

    public IslandQueue(){
        if(scope.get()!=null)throw new IllegalStateException("nested island dispatch");
        scope.set(this);
    }

    public static IslandQueue current(){return scope.get();}
    public void add(Object state,Runnable task,Consumer<Throwable> failed){
        if(scope.get()!=this || executing || state==null || local.put(state,true)!=null)
            throw new IllegalStateException("invalid local claim");
        order.add(new Entry(state,task,failed));
    }

    public static boolean owns(Object state){
        var batch=scope.get();
        return batch!=null && batch.local.containsKey(state);
    }

    public static boolean lease(Object state){
        var batch=scope.get();
        if(batch==null || !batch.executing || !batch.local.containsKey(state))return false;
        batch.leases++;
        return true;
    }

    public long leases(){return leases;}
    public int size(){return order.size();}

    @Override public void close(){
        if(scope.get()!=this || executing)throw new IllegalStateException("island dispatch order");
        executing=true;
        Throwable failure=null;
        try{
            // The original task owns release and the phase countdown, even if it throws.
            for(var entry:order){
                try{entry.run.run();}
                catch(Throwable t){
                    if(failure==null)failure=t;
                    try{entry.failed.accept(t);}
                    catch(Throwable handler){if(handler!=t)t.addSuppressed(handler);}
                }finally{local.remove(entry.state);}
            }
        }finally{scope.remove();}
        if(failure!=null)throw new IllegalStateException("local region failed",failure);
    }
}
